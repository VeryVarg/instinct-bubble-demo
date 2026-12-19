package com.instinct.bubble.chat

/**
 * In-memory chat history shared by the service and the panel. Main thread only.
 *
 * PLUG-IN POINT #3 (optional): in the real app, replace this with Instinct's own conversation state
 * so the bubble and the main app show the same thread.
 */
object ChatStore {

    data class Message(
        val fromUser: Boolean,
        val text: String,
        /** > 0 means this is a voice note of that length; [text] is ignored for display. */
        val voiceMs: Long = 0L,
        val isError: Boolean = false
    )

    val messages = mutableListOf<Message>()

    /** Number of requests in flight. The panel shows "typing…" while this is above zero. */
    var pending = 0
        private set

    val typing: Boolean get() = pending > 0

    /** Set by the panel while it is on screen. */
    var onChanged: (() -> Unit)? = null

    fun add(message: Message) {
        messages.add(message)
        onChanged?.invoke()
    }

    fun clear() {
        messages.clear()
        onChanged?.invoke()
    }

    fun requestStarted() {
        pending++
        onChanged?.invoke()
    }

    fun requestFinished() {
        if (pending > 0) pending--
        onChanged?.invoke()
    }
}
