package com.instinct.bubble.chat

import java.io.File

sealed interface ContextItem {
    data class Text(val value: String) : ContextItem

    data class Media(val file: File, val mimeType: String, val extension: String) : ContextItem {
        val isImage: Boolean get() = mimeType.startsWith("image/")
    }
}

/** The composer owns these private cache copies until they are removed or sent. Main thread only. */
internal object ContextDraft {
    private const val MAX_ITEMS = 5
    private const val MAX_MEDIA_BYTES = 20L * 1024 * 1024
    private val pending = mutableListOf<ContextItem>()
    val items: List<ContextItem> get() = pending.toList()
    var onChanged: (() -> Unit)? = null

    var sending = false
        set(value) {
            field = value
            onChanged?.invoke()
        }

    fun add(items: List<ContextItem>): Int {
        var added = 0
        var bytes = pending.sumOf { (it as? ContextItem.Media)?.file?.length() ?: 0L }
        for (item in items) {
            val media = item as? ContextItem.Media
            val size = media?.file?.length() ?: 0L
            if (pending.size >= MAX_ITEMS || bytes + size > MAX_MEDIA_BYTES) {
                media?.file?.delete()
                continue
            }
            pending.add(item)
            added++
            bytes += size
        }
        if (added > 0) onChanged?.invoke()
        return added
    }

    fun clear() {
        pending.filterIsInstance<ContextItem.Media>().forEach { it.file.delete() }
        pending.clear()
        onChanged?.invoke()
    }

    fun remove(item: ContextItem) {
        val index = pending.indexOfFirst { it === item }
        if (index < 0) return
        (pending.removeAt(index) as? ContextItem.Media)?.file?.delete()
        onChanged?.invoke()
    }
}
