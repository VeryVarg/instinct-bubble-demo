package com.instinct.bubble.bubble

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import java.io.File

data class Recording(val file: File, val durationMs: Long)

/**
 * Records one voice note to an .m4a file (AAC in MP4, mono, 16 kHz, 64 kbps).
 * Small files, plays everywhere, and any speech-to-text service accepts it.
 */
class VoiceRecorder(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    /** Returns false if recording could not start (mic busy, permission missing, ...). */
    fun start(): Boolean {
        val out = File(context.cacheDir, "voice_${System.currentTimeMillis()}.m4a")
        val r = newRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(64_000)
            r.setOutputFile(out.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            file = out
            startedAt = SystemClock.elapsedRealtime()
            true
        } catch (e: Exception) {
            r.release()
            out.delete()
            false
        }
    }

    fun elapsedMs(): Long = if (recorder == null) 0L else SystemClock.elapsedRealtime() - startedAt

    /** Stops and returns the recording, or null if the platform failed to finalize the file. */
    fun stop(): Recording? {
        val r = recorder ?: return null
        val out = file ?: return null
        val duration = elapsedMs()
        recorder = null
        return try {
            r.stop()
            Recording(out, duration)
        } catch (e: RuntimeException) {
            // MediaRecorder throws if stopped before any audio was captured.
            out.delete()
            null
        } finally {
            r.release()
        }
    }

    /** Stops and throws the recording away. */
    fun cancel() {
        val r = recorder ?: return
        recorder = null
        try {
            r.stop()
        } catch (ignored: RuntimeException) {
            // nothing captured yet, fine
        }
        r.release()
        file?.delete()
    }

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
}
