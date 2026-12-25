package com.example.tail.data.debug

import android.content.Context
import android.content.SharedPreferences

/**
 * What is left of Tail's debug tools: the folder the assist actions write
 * to when the bridge is out of reach, read by AssistActionRepository.
 *
 * The dev popup (the bubble's successor), its items and history moved to
 * their own app, OCDroid, on 2026-12-25 — see README.md. The file name
 * stays, so a folder chosen before then is still found.
 */
class DebugPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** User-chosen directory URI (from SAF folder picker), read by AssistActionRepository. */
    var debugFileDirUri: String
        get() = prefs.getString(KEY_DEBUG_DIR_URI, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_DEBUG_DIR_URI, value).apply()
        }

    companion object {
        private const val PREFS_NAME = "tail_debug_prefs"
        private const val KEY_DEBUG_DIR_URI = "debug_dir_uri"
    }
}
