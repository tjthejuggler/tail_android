package com.example.tail.data.debug

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The dev tools' settings and storage.
 *
 * Three preference files, split by how often they change: settings (rarely),
 * the items being typed (every keystroke), and the laptop's last answers
 * (only when the popup talks to it) — so a keystroke does not rewrite the
 * history cache.
 *
 * [debugModeEnabled] and [debugFileDirUri] predate the dev popup: the first
 * shows the floating bubble inside Tail, the second is a folder the assist
 * actions still write to when the bridge is out of reach.
 */
class DebugPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val itemsPrefs: SharedPreferences =
        context.getSharedPreferences(ITEMS_PREFS_NAME, Context.MODE_PRIVATE)
    private val cachePrefs: SharedPreferences =
        context.getSharedPreferences(CACHE_PREFS_NAME, Context.MODE_PRIVATE)

    /** The floating bubble inside Tail. */
    var debugModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_DEBUG_MODE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DEBUG_MODE, value).apply()
            refresh()
        }

    /** User-chosen directory URI (from SAF folder picker), read by AssistActionRepository. */
    var debugFileDirUri: String
        get() = prefs.getString(KEY_DEBUG_DIR_URI, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_DEBUG_DIR_URI, value).apply()
            refresh()
        }

    /**
     * Long-pressing the side key in one of the user's own apps opens that
     * app's dev popup instead of Quick Capture. On by default: with the
     * phone locked, or in anyone else's app, the side key is unchanged.
     */
    var devSideKeyEnabled: Boolean
        get() = prefs.getBoolean(KEY_SIDE_KEY, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SIDE_KEY, value).apply()
            refresh()
        }

    /**
     * The always-on server is the laptop's backup for new dev jobs: when it
     * is set up and has the project, it takes the work the laptop cannot.
     * Off: the laptop alone, as it always was. (Until 2026-12-24 this sent
     * new jobs to the server first; a switch left on from then now means
     * the backup.)
     */
    var devJobsOnServer: Boolean
        get() = prefs.getBoolean(KEY_JOBS_ON_SERVER, true)
        set(value) {
            prefs.edit().putBoolean(KEY_JOBS_ON_SERVER, value).apply()
            refresh()
        }

    /** Versioned cleanup flag from the first dev-bubble version. */
    var legacyDataV2Cleared: Boolean
        get() = prefs.getBoolean(KEY_LEGACY_V2_CLEARED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_LEGACY_V2_CLEARED, value).apply()
        }

    // ── items ────────────────────────────────────────────────────────────────

    /**
     * Every item. The first read on a phone that still has the old "saved
     * notes" carries them over as drafts, so nothing typed before the popup
     * existed is lost.
     */
    fun loadDevItems(): List<DevItem> {
        val current = DevItemJson.decode(itemsPrefs.getString(KEY_ITEMS, null))
        if (current.isNotEmpty()) return current
        val legacy = legacyNotes(prefs.getString(KEY_SAVED_NOTES, null))
        if (legacy.isEmpty()) return emptyList()
        saveDevItems(legacy)
        prefs.edit().remove(KEY_SAVED_NOTES).apply()
        return legacy
    }

    fun saveDevItems(items: List<DevItem>) {
        itemsPrefs.edit().putString(KEY_ITEMS, DevItemJson.encode(items)).apply()
    }

    private fun legacyNotes(raw: String?): List<DevItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(DevItemJson::fromLegacyNote) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** The laptop's last answers, as one JSON document (see [DevCache]). */
    var devCacheJson: String
        get() = cachePrefs.getString(KEY_CACHE, null) ?: ""
        set(value) {
            cachePrefs.edit().putString(KEY_CACHE, value).apply()
        }

    /** Apps marked "not my app": the side key opens Quick Capture there. */
    var ignoredApps: Set<String>
        get() = DevStringSet.decode(prefs.getString(KEY_IGNORED_APPS, null))
        set(value) {
            prefs.edit().putString(KEY_IGNORED_APPS, DevStringSet.encode(value)).apply()
        }

    /**
     * Once per install: remove what the Syncthing-era bubble left behind
     * (a `debug_tail.json` in app storage or the chosen folder, and its
     * drafts key). Nothing reads them any more.
     */
    fun cleanLegacyOnce(context: Context) {
        if (legacyDataV2Cleared) return
        runCatching { java.io.File(context.filesDir, LEGACY_FILE_NAME).delete() }
        runCatching { deleteLegacySafFile(context) }
        prefs.edit().remove(KEY_DRAFTS).apply()
        legacyDataV2Cleared = true
    }

    private fun deleteLegacySafFile(context: Context) {
        val dirUri = debugFileDirUri
        if (dirUri.isBlank()) return
        val docFile = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, Uri.parse(dirUri))
        docFile?.findFile(LEGACY_FILE_NAME)?.delete()
    }

    // ── snapshot ─────────────────────────────────────────────────────────────

    private val _snapshot = MutableStateFlow(buildSnapshot())
    val snapshot: StateFlow<DebugPrefsSnapshot> = _snapshot.asStateFlow()

    fun refresh() {
        _snapshot.value = buildSnapshot()
    }

    private fun buildSnapshot() = DebugPrefsSnapshot(
        debugModeEnabled = debugModeEnabled,
        debugFileDirUri = debugFileDirUri,
        devSideKeyEnabled = devSideKeyEnabled,
        devJobsOnServer = devJobsOnServer
    )

    companion object {
        private const val PREFS_NAME = "tail_debug_prefs"
        private const val ITEMS_PREFS_NAME = "tail_dev_items"
        private const val CACHE_PREFS_NAME = "tail_dev_cache"
        private const val KEY_DEBUG_MODE = "debug_mode_enabled"
        private const val KEY_DEBUG_DIR_URI = "debug_dir_uri"
        private const val KEY_SIDE_KEY = "dev_side_key_enabled"
        private const val KEY_JOBS_ON_SERVER = "dev_jobs_on_server"
        private const val KEY_DRAFTS = "debug_drafts_json"
        private const val KEY_SAVED_NOTES = "debug_saved_notes_json"
        private const val KEY_LEGACY_V2_CLEARED = "debug_legacy_v2_cleared"
        private const val KEY_ITEMS = "dev_items_json"
        private const val KEY_CACHE = "dev_cache_json"
        private const val KEY_IGNORED_APPS = "dev_ignored_apps"
        private const val LEGACY_FILE_NAME = "debug_tail.json"
    }
}

data class DebugPrefsSnapshot(
    val debugModeEnabled: Boolean = false,
    val debugFileDirUri: String = "",
    val devSideKeyEnabled: Boolean = true,
    val devJobsOnServer: Boolean = true
)
