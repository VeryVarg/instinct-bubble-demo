package com.instinct.bubble.chat

import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.DragAndDropPermissions
import android.view.DragEvent
import androidx.core.content.IntentCompat
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.roundToInt

internal data class IncomingContext(
    val text: List<String>,
    val uris: List<Uri>,
    val mimeType: String? = null
) {
    companion object {
        fun accepts(description: ClipDescription): Boolean =
            listOf("text/plain", "image/*", "audio/*", "application/ogg").any(description::hasMimeType)

        fun fromClip(clip: ClipData): IncomingContext {
            val items = (0 until minOf(clip.itemCount, 6)).map(clip::getItemAt)
            val mimeType = clip.description.takeIf { it.mimeTypeCount == 1 }?.getMimeType(0)
            return IncomingContext(
                items.mapNotNull { it.text?.take(4000)?.toString() },
                items.mapNotNull { it.uri },
                mimeType
            )
        }

        fun fromShare(intent: Intent): IncomingContext? {
            if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) {
                return null
            }
            val mimeType = intent.type ?: return null
            if (mimeType != "text/plain" && mimeType != "application/ogg" &&
                !mimeType.startsWith("image/") && !mimeType.startsWith("audio/")
            ) {
                return null
            }
            val clip = intent.clipData?.let(::fromClip)
            val extraText = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT).orEmpty().take(6)
            } else {
                listOfNotNull(intent.getCharSequenceExtra(Intent.EXTRA_TEXT))
            }
            val streams = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    .orEmpty().take(6)
            } else {
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            }
            return IncomingContext(
                (clip?.text.orEmpty() + extraText.map { it.take(4000).toString() }).distinct().take(6),
                (clip?.uris.orEmpty() + streams).distinct().take(6),
                mimeType
            )
        }
    }
}

internal object ContextImporter {
    private const val MAX_INPUT_BYTES = 16L * 1024 * 1024
    private const val IMAGE_SIDE = 1536
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun copyDrop(
        context: Context,
        event: DragEvent,
        requestPermissions: () -> DragAndDropPermissions?,
        onResult: (List<ContextItem>, Boolean) -> Unit
    ): Boolean {
        val clip = event.clipData ?: return false
        val incoming = IncomingContext.fromClip(clip)
        val permissions = if (incoming.uris.isEmpty()) null else runCatching(requestPermissions).getOrNull()
        if (incoming.text.none { it.isNotBlank() } && incoming.uris.none { hasReadGrant(context, it) }) {
            permissions?.release()
            onResult(emptyList(), true)
            return false
        }
        copy(context, incoming, permissions, onResult)
        return true
    }

    fun copy(
        context: Context,
        incoming: IncomingContext,
        permissions: DragAndDropPermissions? = null,
        onResult: (List<ContextItem>, Boolean) -> Unit
    ) {
        val app = context.applicationContext
        io.execute {
            val items = incoming.text.mapNotNull { text ->
                text.trim().takeIf { it.isNotEmpty() }?.let { ContextItem.Text(it) }
            }.toMutableList<ContextItem>()
            var skipped = false
            try {
                for (uri in incoming.uris) {
                    val item = runCatching { readMedia(app, uri, incoming.mimeType) }.getOrNull()
                    if (item == null) skipped = true else items.add(item)
                }
            } finally {
                main.post {
                    permissions?.release()
                    onResult(items, skipped)
                }
            }
        }
    }

    private fun hasReadGrant(context: Context, uri: Uri): Boolean =
        uri.scheme == ContentResolver.SCHEME_CONTENT &&
            context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED

    private fun readMedia(context: Context, uri: Uri, hint: String?): ContextItem.Media? {
        if (!hasReadGrant(context, uri)) return null
        val resolver = context.contentResolver
        val declared = resolver.getType(uri)
        val mime = declared?.takeUnless { it == "application/octet-stream" || it.endsWith("/*") } ?: hint
        val isImage = mime?.startsWith("image/") == true
        val audio = when (mime) {
            "audio/ogg", "audio/opus", "application/ogg" -> "audio/ogg" to "ogg"
            "audio/mp4", "audio/m4a", "audio/x-m4a" -> "audio/mp4" to "m4a"
            "audio/mpeg", "audio/mp3" -> "audio/mpeg" to "mp3"
            "audio/wav", "audio/x-wav" -> "audio/wav" to "wav"
            "audio/webm" -> "audio/webm" to "webm"
            "audio/flac", "audio/x-flac" -> "audio/flac" to "flac"
            else -> null
        }
        if (!isImage && audio == null) return null

        val temporary = File.createTempFile("context_", ".tmp", context.cacheDir)
        var keep = false
        try {
            resolver.openInputStream(uri)?.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var size = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        if (size > MAX_INPUT_BYTES) throw IOException("Attachment too large")
                        output.write(buffer, 0, count)
                    }
                }
            } ?: return null
            if (temporary.length() == 0L) return null
            if (isImage) return normalizeImage(context, temporary)
            val (audioMime, extension) = checkNotNull(audio)
            keep = true
            return ContextItem.Media(temporary, audioMime, extension)
        } finally {
            if (!keep) temporary.delete()
        }
    }

    private fun normalizeImage(context: Context, source: File): ContextItem.Media {
        val image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
            val scale = minOf(1f, IMAGE_SIDE.toFloat() / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize(
                (info.size.width * scale).roundToInt().coerceAtLeast(1),
                (info.size.height * scale).roundToInt().coerceAtLeast(1)
            )
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val result = File.createTempFile("context_", ".jpg", context.cacheDir)
        try {
            result.outputStream().use { output ->
                if (!image.compress(Bitmap.CompressFormat.JPEG, 90, output)) {
                    throw IOException("Could not encode image")
                }
            }
            return ContextItem.Media(result, "image/jpeg", "jpg")
        } catch (error: IOException) {
            result.delete()
            throw error
        } finally {
            image.recycle()
        }
    }
}
