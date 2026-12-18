package com.instinct.bubble.instinct

import android.content.Context
import java.io.File

data class InstinctReply(val text: String)
data class InstinctTurn(val fromUser: Boolean, val text: String)

/**
 * PLUG-IN POINT #2: the only interface the bubble knows about.
 *
 * To connect the real Instinct, implement this (or edit [HttpInstinctClient]) and return it from [InstinctClients.create].
 * Nothing else in the app needs to change.
 *
 * Contract:
 *  - Callbacks MUST be invoked on the main thread.
 *  - Exactly one callback per call: Result.success(reply) or Result.failure(error).
 */
interface InstinctClient {
    fun sendText(text: String, history: List<InstinctTurn>, callback: (Result<InstinctReply>) -> Unit)

    /** [file] is an AAC-in-MP4 recording (.m4a, mono, 16 kHz). The caller deletes it after the callback. */
    fun sendVoice(file: File, durationMs: Long, callback: (Result<InstinctReply>) -> Unit)
}

object InstinctClients {
    /** Read fresh on every send, so toggling mock/live in the setup screen takes effect immediately. */
    fun create(context: Context): InstinctClient {
        val config = InstinctConfig.load(context)
        return if (config.useMock) MockInstinctClient() else HttpInstinctClient(config)
    }
}
