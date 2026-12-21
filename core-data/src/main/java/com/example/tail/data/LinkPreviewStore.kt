package com.example.tail.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * Title / channel lookups for habit link associations, with a small on-disk
 * cache so the launcher popup and the edit panel show video names instantly.
 *
 * Only YouTube videos need a network call: their thumbnail is derived from the
 * video id ([HabitLink.thumbnailUrl]) but the title is not, so it is fetched
 * from YouTube's public oEmbed endpoint (no API key). Every other link kind
 * is fully described by its URL and never hits the network.
 *
 * Results live in one SharedPreferences JSON blob:
 * ```json
 * { "https://youtu.be/xyz": { "t": "Title", "a": "Channel", "f": 20812 } }
 * ```
 * `f` is the epoch day of the last attempt. An entry without `t` is a failed
 * lookup that is retried after [RETRY_AFTER_DAYS] — a flaky connection must not
 * turn into a request on every recomposition.
 */
object LinkPreviewStore {

    /** What is known about a link beyond its URL. */
    data class Preview(
        val title: String?,
        val author: String?,
        /** Thumbnail to show — derived from the video id, never fetched. */
        val thumbnailUrl: String?
    )

    private const val TAG = "LinkPreview"
    private const val PREFS = "link_previews"
    private const val KEY_PREVIEWS = "previews"
    private const val KEY_TITLE = "t"
    private const val KEY_AUTHOR = "a"
    private const val KEY_FETCHED = "f"
    private const val TIMEOUT_MS = 8_000

    /** Failed lookups are retried after this many days. */
    private const val RETRY_AFTER_DAYS = 1L

    /** Entries not refreshed for this long are dropped (links come and go). */
    private const val MAX_AGE_DAYS = 180L

    private val lock = Any()

    // ────────────────────────────────────────────────────────────────────
    // Pure logic — unit-testable
    // ────────────────────────────────────────────────────────────────────

    /** Parses a YouTube oEmbed response. Null when it carries no usable title. */
    fun parseOEmbed(body: String): Preview? = try {
        val o = JSONObject(body)
        val title = o.optString(KEY_TITLE, "").trim().takeIf { it.isNotEmpty() } ?: return null
        Preview(
            title = title,
            author = o.optString("author_name", "").trim().takeIf { it.isNotEmpty() },
            thumbnailUrl = null
        )
    } catch (_: Exception) {
        null
    }

    /** oEmbed request URL for a YouTube video link, null for anything else. */
    fun oEmbedUrlFor(link: HabitLink): String? = link.videoId?.let(::youtubeOEmbedUrl)

    // ────────────────────────────────────────────────────────────────────
    // Android glue
    // ────────────────────────────────────────────────────────────────────

    /**
     * Preview for [link]: the cached one when available, otherwise fetched
     * and persisted. Thumbnails never need a lookup, so a video always has
     * one; the title is null until it has been fetched. Falls back to a
     * thumbnail-only preview when the title cannot be looked up (non-video
     * link, offline, private video …).
     */
    suspend fun preview(context: Context, link: HabitLink): Preview? {
        val prefs = prefs(context)
        val entry = readRoot(prefs).optJSONObject(link.url)
        if (entry != null && entry.has(KEY_TITLE)) return toPreview(entry, link)

        val url = oEmbedUrlFor(link) ?: return thumbnailOnly(link)
        val today = LocalDate.now().toEpochDay()
        // Recently failed — do not hammer the endpoint on every recomposition.
        if (entry != null && today - entry.optLong(KEY_FETCHED, 0L) < RETRY_AFTER_DAYS) {
            return thumbnailOnly(link)
        }

        val fetched = withContext(Dispatchers.IO) { fetchOEmbed(url) }
        synchronized(lock) {
            // Re-read: another coroutine may have written while we were online.
            val root = readRoot(prefs)
            val updated = root.optJSONObject(link.url) ?: JSONObject()
            if (fetched != null) {
                updated.put(KEY_TITLE, fetched.title)
                fetched.author?.let { updated.put(KEY_AUTHOR, it) }
            }
            updated.put(KEY_FETCHED, today)
            root.put(link.url, updated)
            prune(root, today)
            prefs.edit().putString(KEY_PREVIEWS, root.toString()).apply()
        }
        return fetched?.copy(thumbnailUrl = link.thumbnailUrl) ?: thumbnailOnly(link)
    }

    private fun toPreview(entry: JSONObject, link: HabitLink) = Preview(
        title = entry.optString(KEY_TITLE),
        author = entry.optString(KEY_AUTHOR, "").takeIf { it.isNotEmpty() },
        thumbnailUrl = link.thumbnailUrl
    )

    private fun thumbnailOnly(link: HabitLink) =
        link.thumbnailUrl?.let { Preview(title = null, author = null, thumbnailUrl = it) }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readRoot(prefs: SharedPreferences): JSONObject = try {
        JSONObject(prefs.getString(KEY_PREVIEWS, "").orEmpty().ifEmpty { "{}" })
    } catch (_: Exception) {
        JSONObject()
    }

    /** Drops entries older than [MAX_AGE_DAYS]. */
    private fun prune(root: JSONObject, todayEpochDay: Long) {
        for (key in root.keys().asSequence().toList()) {
            val fetched = root.optJSONObject(key)?.optLong(KEY_FETCHED, 0L) ?: 0L
            if (todayEpochDay - fetched > MAX_AGE_DAYS) root.remove(key)
        }
    }

    private fun fetchOEmbed(url: String): Preview? {
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "GET"
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = TIMEOUT_MS
                conn.setRequestProperty("Accept", "application/json")
                if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                    Log.w(TAG, "oEmbed HTTP ${conn.responseCode} for $url")
                    return null
                }
                return parseOEmbed(conn.inputStream.bufferedReader().use { it.readText() })
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Log.w(TAG, "oEmbed lookup failed: ${e.message}")
            return null
        }
    }
}
