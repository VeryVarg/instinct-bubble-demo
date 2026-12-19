package com.instinct.bubble.bubble

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import com.instinct.bubble.R
import java.io.File
import java.io.IOException

internal data class Recording(val file: File, val durationMs: Long)

internal enum class VoiceRecordingFailure(@StringRes val message: Int) {
    PERMISSION(R.string.toast_need_mic),
    MUTED(R.string.toast_mic_muted),
    SILENCED(R.string.toast_mic_silenced),
    UNAVAILABLE(R.string.toast_mic_busy),
    TOO_SHORT(R.string.toast_hold_longer),
    SAVE_FAILED(R.string.toast_record_failed)
}

internal sealed interface VoiceRecordingResult {
    data class Saved(val recording: Recording) : VoiceRecordingResult
    data class Failed(val reason: VoiceRecordingFailure) : VoiceRecordingResult
}

/** Owns one user-initiated capture. Call from the main thread. */
internal class VoiceRecorder(
    private val context: Context,
    private val onInterrupted: (VoiceRecordingFailure) -> Unit
) {
    private data class Capture(
        val recorder: MediaRecorder,
        val audioCallback: AudioManager.AudioRecordingCallback,
        val file: File,
        val startedAt: Long
    )

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var active: Capture? = null

    /** A null result means the microphone started. */
    fun start(): VoiceRecordingFailure? {
        if (active != null) return VoiceRecordingFailure.UNAVAILABLE
        inputFailure()?.let { return it }

        val output = try {
            File.createTempFile("voice_", ".m4a", context.cacheDir)
        } catch (error: IOException) {
            Log.w(TAG, "Could not create the private recording file")
            return VoiceRecordingFailure.SAVE_FAILED
        }
        var created: MediaRecorder? = null
        var audioCallback: AudioManager.AudioRecordingCallback? = null
        try {
            val recorder = newRecorder()
            created = recorder
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioChannels(1)
            // Let the platform select an AAC sample rate supported by the current input.
            recorder.setOutputFile(output.absolutePath)
            recorder.prepare()

            val monitor = object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
                    if (active?.recorder === recorder) {
                        inputFailure(recorder)?.let { interrupt(recorder, it) }
                    }
                }
            }
            audioCallback = monitor
            recorder.registerAudioRecordingCallback(context.mainExecutor, monitor)
            recorder.setOnErrorListener { source, what, extra ->
                Log.w(TAG, "Android reported a recording interruption ($what, $extra)")
                interrupt(source, inputFailure() ?: VoiceRecordingFailure.UNAVAILABLE)
            }
            recorder.start()
            active = Capture(recorder, monitor, output, SystemClock.elapsedRealtime())
            return null
        } catch (error: IOException) {
            Log.w(TAG, "Could not prepare the recorder (${error.javaClass.simpleName})")
            return inputFailure() ?: VoiceRecordingFailure.UNAVAILABLE
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not start the recorder (${error.javaClass.simpleName})")
            return inputFailure() ?: VoiceRecordingFailure.UNAVAILABLE
        } finally {
            if (active == null) {
                created?.let { release(it, audioCallback) }
                output.delete()
            }
        }
    }

    fun elapsedMs(): Long = active?.let { SystemClock.elapsedRealtime() - it.startedAt } ?: 0L

    fun stop(): VoiceRecordingResult {
        val capture = active ?: return VoiceRecordingResult.Failed(VoiceRecordingFailure.SAVE_FAILED)
        val elapsed = elapsedMs()
        val failure = inputFailure(capture.recorder) ?:
            VoiceRecordingFailure.TOO_SHORT.takeIf { elapsed < MIN_RECORDING_MS }
        if (failure != null) {
            cancel()
            return VoiceRecordingResult.Failed(failure)
        }

        active = null
        val finalized = try {
            capture.recorder.stop()
            true
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not finalize the recorder (${error.javaClass.simpleName})")
            false
        } finally {
            release(capture.recorder, capture.audioCallback)
        }
        if (finalized && hasAudioSamples(capture.file)) {
            return VoiceRecordingResult.Saved(Recording(capture.file, elapsed))
        }
        capture.file.delete()
        return VoiceRecordingResult.Failed(VoiceRecordingFailure.SAVE_FAILED)
    }

    fun cancel() {
        val capture = active ?: return
        active = null
        release(capture.recorder, capture.audioCallback)
        capture.file.delete()
    }

    private fun interrupt(recorder: MediaRecorder, failure: VoiceRecordingFailure) {
        if (active?.recorder !== recorder) return
        cancel()
        onInterrupted(failure)
    }

    private fun inputFailure(recorder: MediaRecorder? = null): VoiceRecordingFailure? = when {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED -> VoiceRecordingFailure.PERMISSION
        audioManager.isMicrophoneMute -> VoiceRecordingFailure.MUTED
        recorder?.activeRecordingConfiguration?.isClientSilenced == true -> VoiceRecordingFailure.SILENCED
        else -> null
    }

    private fun hasAudioSamples(file: File): Boolean {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (track in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME)
                if (mime?.startsWith("audio/") == true) {
                    extractor.selectTrack(track)
                    return extractor.sampleTime >= 0
                }
            }
        } catch (error: IOException) {
            Log.w(TAG, "Could not read the recorded audio track")
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not validate the recorded audio track (${error.javaClass.simpleName})")
        } finally {
            extractor.release()
        }
        return false
    }

    private fun release(recorder: MediaRecorder, monitor: AudioManager.AudioRecordingCallback?) {
        if (monitor != null) runCatching { recorder.unregisterAudioRecordingCallback(monitor) }
        recorder.setOnErrorListener(null)
        recorder.release()
    }

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()

    companion object {
        const val MIN_RECORDING_MS = 600L
        private const val TAG = "InstinctVoiceRecorder"
    }
}
