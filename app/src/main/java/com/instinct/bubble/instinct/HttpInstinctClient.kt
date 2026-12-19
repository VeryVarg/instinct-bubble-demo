package com.instinct.bubble.instinct

import android.os.Handler
import android.os.Looper
import com.instinct.bubble.chat.ContextItem
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Talks to Instinct over plain HTTPS. This is a GUESS at the API shape, written so it is trivial to adjust.
 *
 *   Text :  POST {baseUrl}{TEXT_PATH}   Content-Type: application/json
 *           body     {"user_id": "...", "message": "..."}
 *   Voice:  POST {baseUrl}{VOICE_PATH}  Content-Type: multipart/form-data
 *           fields   user_id, duration_ms, audio (file "voice.m4a", audio/mp4)
 *   Auth :  "Authorization: Bearer {apiKey}" (only if apiKey is not blank)
 *   Reply:  JSON with the answer under "reply" (also tries response / message / text / answer),
 *           or a plain-text body. See parseReply().
 *
 * If Instinct's real API differs, change this file only (paths in InstinctDefaults, field names below).
 */
class HttpInstinctClient(private val config: InstinctConfig) : InstinctClient {

    private val main = Handler(Looper.getMainLooper())

    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(if (config.usesOpenAiRelay) 180 else 60, TimeUnit.SECONDS)
        .build()

    override fun sendText(
        text: String,
        history: List<InstinctTurn>,
        callback: (Result<InstinctReply>) -> Unit
    ) {
        val json = JSONObject()
            .put("user_id", config.userId)
            .put("message", text)
        if (config.usesOpenAiRelay) {
            json.put("history", encodeHistory(history))
        }
        val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        execute(InstinctDefaults.TEXT_PATH, callback) { it.post(body) }
    }

    internal fun sendContext(
        text: String,
        history: List<InstinctTurn>,
        items: List<ContextItem>,
        callback: (Result<InstinctReply>) -> Unit
    ) {
        require(config.usesOpenAiRelay)
        val metadata = JSONObject()
            .put("message", text)
            .put("history", encodeHistory(history))
            .put("shared_text", JSONArray(items.filterIsInstance<ContextItem.Text>().map { it.value }))
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("metadata", metadata.toString())
        for (item in items.filterIsInstance<ContextItem.Media>()) {
            body.addFormDataPart(
                "attachment",
                "context.${item.extension}",
                item.file.asRequestBody(item.mimeType.toMediaType())
            )
        }
        execute("/v1/context", callback) { it.post(body.build()) }
    }

    private fun encodeHistory(history: List<InstinctTurn>): JSONArray = JSONArray().apply {
        for (turn in history) {
            put(JSONObject()
                .put("role", if (turn.fromUser) "user" else "assistant")
                .put("content", turn.text))
        }
    }

    override fun sendVoice(file: File, durationMs: Long, callback: (Result<InstinctReply>) -> Unit) {
        if (config.usesOpenAiRelay) {
            sendContext("", emptyList(), listOf(ContextItem.Media(file, "audio/mp4", "m4a")), callback)
            return
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("user_id", config.userId)
            .addFormDataPart("duration_ms", durationMs.toString())
            .addFormDataPart("audio", "voice.m4a", file.asRequestBody("audio/mp4".toMediaType()))
            .build()
        execute(InstinctDefaults.VOICE_PATH, callback) { it.post(body) }
    }

    private fun execute(
        path: String,
        callback: (Result<InstinctReply>) -> Unit,
        configure: (Request.Builder) -> Request.Builder
    ) {
        val endpoint = (config.baseUrl.trim().trimEnd('/') + path).toHttpUrlOrNull()
        if (endpoint == null || endpoint.username.isNotEmpty() || endpoint.password.isNotEmpty()) {
            main.post { callback(Result.failure(IOException("Check the Base URL in the setup screen"))) }
            return
        }
        if (!endpoint.isHttps && endpoint.host !in setOf("127.0.0.1", "10.0.2.2")) {
            main.post { callback(Result.failure(IOException("Use HTTPS for a remote server"))) }
            return
        }
        val request: Request = try {
            val builder = Request.Builder().url(endpoint)
            if (!config.usesOpenAiRelay && config.apiKey.isNotBlank()) {
                builder.header("Authorization", "Bearer ${config.apiKey.trim()}")
            }
            configure(builder).build()
        } catch (e: IllegalArgumentException) {
            // Malformed URL, e.g. the field is empty or missing "https://".
            main.post { callback(Result.failure(IOException("Check the Base URL in the setup screen"))) }
            return
        }

        http.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                val error = if (config.usesOpenAiRelay) {
                    IOException("Start the local OpenAI relay on your Mac and try again", e)
                } else {
                    e
                }
                main.post { callback(Result.failure(error)) }
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use { r ->
                        val bodyText = r.body?.string().orEmpty()
                        if (!r.isSuccessful) {
                            val detail = if (config.usesOpenAiRelay) {
                                runCatching { JSONObject(bodyText).optString("error") }
                                    .getOrNull()?.takeIf { it.isNotBlank() }
                            } else {
                                null
                            }
                            throw IOException(detail?.take(180) ?: "Server returned HTTP ${r.code}")
                        }
                        InstinctReply(parseReply(bodyText))
                    }
                }
                main.post { callback(result) }
            }
        })
    }

    private fun parseReply(body: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return "(empty reply)"
        return try {
            val obj = JSONObject(trimmed)
            listOf("reply", "response", "message", "text", "answer")
                .firstNotNullOfOrNull { key -> obj.optString(key).takeIf { it.isNotBlank() } }
                ?: trimmed
        } catch (e: JSONException) {
            trimmed
        }
    }
}
