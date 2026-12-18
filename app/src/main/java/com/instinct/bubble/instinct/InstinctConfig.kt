package com.instinct.bubble.instinct

import android.content.Context
import android.content.SharedPreferences

/**
 * PLUG-IN POINT #1: defaults for talking to Instinct.
 *
 * Everything here can also be changed at runtime from the setup screen (stored in SharedPreferences),
 * so you can demo against a real server without rebuilding the app.
 */
object InstinctDefaults {
    /** TODO: replace with Instinct's API host. */
    const val BASE_URL = "https://YOUR-INSTINCT-HOST"

    /** TODO: leave empty until you have a key. Sent as "Authorization: Bearer <key>" when not blank. */
    const val API_KEY = ""

    /** TODO: whatever identifies the user on Instinct's side (phone number, account id, ...). */
    const val USER_ID = "demo-user"

    /** TODO: paths to match Instinct's real endpoints. */
    const val TEXT_PATH = "/v1/messages"
    const val VOICE_PATH = "/v1/voice"
}

data class InstinctConfig(
    val useMock: Boolean,
    val baseUrl: String,
    val apiKey: String,
    val userId: String
) {
    companion object {
        private const val PREFS = "instinct_demo"
        private const val K_MOCK = "use_mock"
        private const val K_URL = "base_url"
        private const val K_KEY = "api_key"
        private const val K_USER = "user_id"

        fun prefs(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun load(context: Context): InstinctConfig {
            val p = prefs(context)
            return InstinctConfig(
                useMock = p.getBoolean(K_MOCK, true), // demo mode by default: works with no server
                baseUrl = p.getString(K_URL, null) ?: InstinctDefaults.BASE_URL,
                apiKey = p.getString(K_KEY, null) ?: InstinctDefaults.API_KEY,
                userId = p.getString(K_USER, null) ?: InstinctDefaults.USER_ID
            )
        }

        fun save(context: Context, config: InstinctConfig) {
            prefs(context).edit()
                .putBoolean(K_MOCK, config.useMock)
                .putString(K_URL, config.baseUrl)
                .putString(K_KEY, config.apiKey)
                .putString(K_USER, config.userId)
                .apply()
        }
    }
}
