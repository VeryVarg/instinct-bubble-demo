package com.instinct.bubble.instinct

import android.os.Handler
import android.os.Looper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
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
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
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
            json.put("history", JSONArray().apply {
                for (turn in history) {
                    put(JSONObject()
                        .put("role", if (turn.fromUser) "user" else "assistant")
                        .put("content", turn.text))
                }
            })
        }
        val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        execute(InstinctDefaults.TEXT_PATH, callback) { it.post(body) }
    }

    override fun sendVoice(file: File, durationMs: Long, callback: (Result<InstinctReply>) -> Unit) {
        if (config.usesOpenAiRelay) {
            MockInstinctClient().sendVoice(file, durationMs, callback)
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
        val request: Request = try {
            val builder = Request.Builder().url(config.baseUrl.trim().trimEnd('/') + path)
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
                                JSONObject(bodyText).optString("error").takeIf { it.isNotBlank() }
                            } else {
                                null
                            }
                            throw IOException(detail ?: "HTTP ${r.code} ${bodyText.take(120)}".trim())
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
