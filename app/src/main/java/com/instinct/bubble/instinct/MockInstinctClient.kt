package com.instinct.bubble.instinct

import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * Fake Instinct for demos. Replies after a short delay so the "typing" state is visible.
 * Lets you show the whole UX with no server, no key and no network.
 */
class MockInstinctClient : InstinctClient {

    private val main = Handler(Looper.getMainLooper())

    override fun sendText(
        text: String,
        history: List<InstinctTurn>,
        callback: (Result<InstinctReply>) -> Unit
    ) {
        val reply = nextTextReply(text)
        main.postDelayed({ callback(Result.success(InstinctReply(reply))) }, 900L)
    }

    override fun sendVoice(file: File, durationMs: Long, callback: (Result<InstinctReply>) -> Unit) {
        // Read the size now: the caller may delete the file once the callback has run.
        val kb = (file.length() / 1024L).coerceAtLeast(1L)
        val secs = ((durationMs + 500L) / 1000L).coerceAtLeast(1L)
        val reply = "Got your ${secs}s voice note ($kb KB, m4a). With the real Instinct connected, " +
            "I would transcribe it and answer here."
        main.postDelayed({ callback(Result.success(InstinctReply(reply))) }, 1400L)
    }

    private var counter = 0

    private fun nextTextReply(userText: String): String {
        counter++
        val preview = if (userText.length > 60) userText.take(60) + "…" else userText
        return when (counter % 3) {
            1 -> "Mock Instinct: I read \"$preview\". Connect the real API and I'll answer for real."
            2 -> "Still the mock. The bubble, chat and mic are real; only my brain is fake."
            else -> "Mock reply #$counter. This is where Instinct's answer would appear."
        }
    }
}
