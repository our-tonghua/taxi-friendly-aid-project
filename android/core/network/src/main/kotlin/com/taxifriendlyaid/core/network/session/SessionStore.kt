package com.taxifriendlyaid.core.network.session

import android.content.Context

/** Where the encrypted session text is kept. */
interface SessionStore {
    fun read(): String?

    fun write(value: String)

    fun clear()
}

/** A private SharedPreferences file of its own, so nothing else in the app touches it. Backups are disabled app-wide. */
internal class SharedPreferencesSessionStore(context: Context) : SessionStore {
    private val preferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    override fun read(): String? = preferences.getString(KEY, null)

    // commit, not apply: callers run on the IO dispatcher and must know the write happened.
    override fun write(value: String) {
        preferences.edit().putString(KEY, value).commit()
    }

    override fun clear() {
        preferences.edit().remove(KEY).commit()
    }

    private companion object {
        const val FILE_NAME = "tfa_session"
        const val KEY = "session"
    }
}
