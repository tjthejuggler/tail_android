package com.example.tail.data

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val gson = Gson()
private val prettyGson = GsonBuilder().setPrettyPrinting().create()
private val textLogType = object : TypeToken<Map<String, String>>() {}.type
private val TEXT_LOG_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private const val TAG = "TextInputRepo"
private const val BACKUP_DIR = "text_input_backups"

/**
 * Parses a stored URI string into a [Uri], or null when the habit has no
 * external file association (or it is blank). Central helper for the
 * internal-first model: a null result simply means "internal only".
 */
fun textUriOrNull(uriString: String?): Uri? =
    uriString?.takeIf { it.isNotBlank() }?.let(Uri::parse)


/**
 * Handles reading and writing per-habit text-log JSON files.
 *
 * File format:
 * {
 *   "2023-07-07 10:00:17": "Cant Stop Me by David Goggins",
 *   "2023-07-08 10:00:17": "Advanced Bird Language by Jon Young"
 * }
 *
 * Keys are "YYYY-MM-DD HH:mm:ss" timestamps; values are the user's free-text entries.
 *
 * ## Internal backup
 * Every write method accepts an optional [habitName]. When provided, the updated
 * log is also mirrored to `filesDir/text_input_backups/<habitName>.json` so that
 * the data survives even if the external SAF file is deleted or corrupted.
 * Use [loadInternalBackup] / [restoreFromInternalBackup] to recover.
 */
class TextInputRepository {

    companion object {
        /** See the top-level [textUriOrNull]. Kept on the companion so
         *  `TextInputRepository.textUriOrNull(...)` call sites resolve. */
        fun textUriOrNull(uriString: String?): Uri? =
            com.example.tail.data.textUriOrNull(uriString)
        /**
         * Process-wide parse cache for text logs. [loadTextLog] is called in
         * hot paths — twice per movie habit on every schedule day switch,
         * for every habit on app open — and each call is a full SAF stream
         * read plus JSON parse. The cache is keyed on the document's
         * (size, lastModified) SAF metadata (one tiny cursor query, no
         * stream open — the same change-detection strategy DatedEntryRepository
         * already uses), so any external writer (e.g. the movie bridge via
         * Syncthing) changes the stamps and the cache invalidates itself.
         */
        private class LogCacheKey(val uri: String, val size: Long, val lastModified: Long) {
            override fun equals(other: Any?): Boolean =
                other is LogCacheKey && other.uri == uri &&
                    other.size == size && other.lastModified == lastModified
            override fun hashCode(): Int = (uri.hashCode() * 31 + size.hashCode()) * 31 + lastModified.hashCode()
        }

        private class TextLogCache(val key: LogCacheKey, val log: Map<String, String>)

        @Volatile
        private var textLogCache: TextLogCache? = null
    }

    // ───────────────────────────────────────────────────────────────────────
    //  External SAF file operations
    // ───────────────────────────────────────────────────────────────────────

    /**
     * Queries the document's (size, lastModified) metadata without opening a
     * stream. Returns null when the stamps cannot be determined — callers
     * then bypass the cache entirely and behave exactly as before.
     */
    private fun queryStamps(uri: Uri, context: Context): LogCacheKey? {
        return try {
            val cursor = context.contentResolver.query(
                uri,
                arrayOf(
                    android.provider.OpenableColumns.SIZE,
                    android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED
                ),
                null, null, null
            ) ?: return null
            cursor.use {
                if (!it.moveToFirst()) return null
                val size = it.getLong(0)
                val lastModified = try { it.getLong(1) } catch (_: Exception) { -1L }
                LogCacheKey(uri.toString(), size, lastModified)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Loads the text log — INTERNAL FIRST, external mirror merged when present.
     *
     * [uri] may be null: the habit then has no external file at all and the
     * internal storage (files/text_input_backups) is the sole source. This is
     * the normal case for newly enabled text-input habits; users never need
     * to pick an external file.
     *
     * Returns an empty map if nothing exists yet. Served from the
     * metadata-keyed cache when the document is unchanged since the last
     * parse; the returned map is unmodifiable (callers that mutate copy it
     * first, e.g. via toMutableMap()).
     *
     * Grant-loss resilience: SAF persistable URI grants do NOT survive an
     * app reinstall, so a restored URI string can throw SecurityException
     * here even though the association (and the mirrored internal backup
     * under files/text_input_backups) is intact. When [habitName] is given:
     *  - on read failure/empty external file → the internal backup is
     *    returned instead, so history never appears lost;
     *  - on a successful external read → keys present ONLY in the internal
     *    backup (entries added while grants were dead) are merged in, so
     *    nothing written during the outage is hidden once access returns.
     */
    suspend fun loadTextLog(
        uri: Uri?,
        context: Context,
        habitName: String? = null
    ): Map<String, String> =
        withContext(Dispatchers.IO) {
            fun internalFallback(): Map<String, String> =
                if (habitName == null) emptyMap()
                else loadInternalBackup(context, habitName) ?: emptyMap()

            if (uri == null) return@withContext internalFallback()
            val key = queryStamps(uri, context)
            if (key != null) {
                textLogCache?.let { cache ->
                    if (cache.key == key) return@withContext cache.log
                }
            }
            val external: Map<String, String>? = try {
                val cr = context.contentResolver
                cr.openInputStream(uri)?.use { stream ->
                    val text = stream.bufferedReader().readText()
                    if (text.isBlank()) null
                    else gson.fromJson(text, textLogType)
                }
            } catch (e: Exception) {
                null
            }
            when {
                external == null -> internalFallback()
                external.isEmpty() && habitName != null ->
                    loadInternalBackup(context, habitName) ?: emptyMap()
                habitName != null -> {
                    val internal = loadInternalBackup(context, habitName)
                    val extras = internal?.filterKeys { it !in external }
                    if (extras.isNullOrEmpty()) external
                    else java.util.Collections.unmodifiableMap(external + extras)
                }
                else -> external
            }.also { result ->
                if (key != null && external != null) {
                    textLogCache = TextLogCache(key, result)
                }
            }
        }

    /**
     * Appends a new text entry to the log file at [uri], keyed by a timestamp.
     * Performs atomic read-modify-write.
     *
     * @param uri The SAF URI of the text log file
     * @param context Android context
     * @param text The text entry to save
     * @param date The date to use for the timestamp. If null, uses current date.
     * @param time The time-of-day to use for the timestamp. If null, uses current time
     *             (when [date] is also null) or noon (when [date] is provided but [time] is null).
     * @param habitName If provided, also mirrors the updated log to internal storage.
     * Returns the updated log map.
     */
    suspend fun appendTextEntry(
        uri: Uri?,
        context: Context,
        text: String,
        date: LocalDate? = null,
        time: LocalTime? = null,
        habitName: String? = null
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val existing = loadTextLog(uri, context, habitName).toMutableMap()
        val timestamp = when {
            date != null && time != null -> LocalDateTime.of(date, time)
            date != null -> LocalDateTime.of(date, LocalTime.NOON)
            time != null -> LocalDateTime.of(LocalDate.now(), time)
            else -> LocalDateTime.now()
        }.format(TEXT_LOG_DATE_FMT)
        existing[timestamp] = text
        saveTextLog(uri, context, existing, habitHint = habitName)
        if (habitName != null) saveInternalBackup(context, habitName, existing)
        existing
    }

    /**
     * Appends multiple text entries to the log file at [uri], each keyed by a unique
     * timestamp. Entries are offset by 1 second to avoid key collisions.
     *
     * @param uri The SAF URI of the text log file
     * @param context Android context
     * @param texts The list of text entries to save
     * @param date The date to use for timestamps. If null, uses current date.
     * @param time The base time-of-day. If null, uses current time (when [date] is also null)
     *             or noon (when [date] is provided but [time] is null).
     * @param habitName If provided, also mirrors the updated log to internal storage.
     * Returns the updated log map.
     */
    suspend fun appendMultipleTextEntries(
        uri: Uri?,
        context: Context,
        texts: List<String>,
        date: LocalDate? = null,
        time: LocalTime? = null,
        habitName: String? = null
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (texts.isEmpty()) return@withContext loadTextLog(uri, context, habitName)
        val existing = loadTextLog(uri, context, habitName).toMutableMap()
        val baseDateTime = when {
            date != null && time != null -> LocalDateTime.of(date, time)
            date != null -> LocalDateTime.of(date, LocalTime.NOON)
            time != null -> LocalDateTime.of(LocalDate.now(), time)
            else -> LocalDateTime.now()
        }
        texts.forEachIndexed { index, text ->
            // Offset each entry by 1 second to guarantee unique keys
            val ts = baseDateTime.plusSeconds(index.toLong()).format(TEXT_LOG_DATE_FMT)
            existing[ts] = text
        }
        saveTextLog(uri, context, existing, habitHint = habitName)
        if (habitName != null) saveInternalBackup(context, habitName, existing)
        existing
    }

    /**
     * Writes the full text log map back to the SAF URI as formatted JSON.
     * Entries are sorted chronologically by timestamp key before saving.
     * Write-through: on a successful write the metadata cache is refreshed
     * with the persisted content under the document's post-write stamps, so
     * the next load skips the SAF stream read. When the stamps cannot be
     * queried the cache is dropped, forcing a fresh read (never stale data).
     */
    private suspend fun saveTextLog(
        uri: Uri?,
        context: Context,
        log: Map<String, String>,
        /** Habit the write belongs to, when the caller knows it — used only for the companion change broadcast. */
        habitHint: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        // Sort entries chronologically by timestamp (keys are "YYYY-MM-DD HH:mm:ss")
        val sortedLog = log.toSortedMap()
        if (uri == null) return@withContext false // internal-only habit — mirror handled by caller
        val json = prettyGson.toJson(sortedLog)
        val cr = context.contentResolver
        var saved = false
        try {
            cr.openOutputStream(uri, "wt")?.use { stream ->
                stream.bufferedWriter().use { it.write(json) }
                saved = true
            }
        } catch (_: Exception) {
            // Lost URI grant (reinstall) or vanished file — never fatal: the
            // internal mirror written by the caller remains the source of truth.
            saved = false
        }
        if (saved) {
            val key = queryStamps(uri, context)
            if (key != null) {
                textLogCache = TextLogCache(key, java.util.Collections.unmodifiableMap(sortedLog))
            } else {
                textLogCache = null
            }
            // Companion read API change feed — fire-and-forget, never breaks the save.
            try {
                TailChangeLog.noteChange(context, habitHint)
            } catch (_: Exception) {
            }
        } else {
            // External write failed — drop the cache so the next load re-reads
            // rather than serving content that never reached the document.
            textLogCache = null
        }
        saved
    }

    /**
     * Returns all unique text values ever entered for this habit (from the log
     * file), ordered MOST-LIKELY-FIRST by [TextOptionScorer]: overall usage
     * frequency (recency-weighted) plus a time-of-day affinity boost for
     * options historically chosen around the current clock time. Applies to
     * every text-input habit with options enabled (the increment picker, the
     * suggestion flash prefill, and the options editor all read through
     * here); the picker's search box still filters this list unchanged.
     */
    suspend fun loadUniqueOptions(uri: Uri?, context: Context, habitName: String? = null): List<String> =
        withContext(Dispatchers.IO) {
            TextOptionScorer.orderOptions(loadTextLog(uri, context, habitName), LocalTime.now())
        }

    /**
     * Inventory of an option list for the options editor popup.
     *
     * Multi-option submits are stored as ONE log value whose parts are joined
     * with '\n' (the shared-timestamp change), so a raw unique-values listing
     * shows "Iron\nC\nB12" as a single item. Instead:
     *  - [singles] lists every individual option text (parts of combos count
     *    toward their own identity) with how many log values contain it.
     *  - [groupings] lists the multi-part combo values themselves with how
     *    often each exact grouping occurs.
     */
    data class TextOptionInventory(
        val singles: List<Pair<String, Int>>,
        val groupings: List<Pair<String, Int>>
    )

    /**
     * Builds the decomposed option inventory (see [TextOptionInventory]).
     * Both lists are sorted alphabetically.
     */
    suspend fun loadOptionInventory(uri: Uri?, context: Context, habitName: String? = null): TextOptionInventory =
        withContext(Dispatchers.IO) {
            val singleCounts = mutableMapOf<String, Int>()
            val groupingCounts = mutableMapOf<String, Int>()
            for (text in loadTextLog(uri, context, habitName).values) {
                if (text.contains('\n')) {
                    groupingCounts[text] = (groupingCounts[text] ?: 0) + 1
                    for (part in text.split('\n')) {
                        val p = part.trim()
                        if (p.isNotEmpty()) singleCounts[p] = (singleCounts[p] ?: 0) + 1
                    }
                } else {
                    singleCounts[text] = (singleCounts[text] ?: 0) + 1
                }
            }
            TextOptionInventory(
                singles = singleCounts.entries.sortedBy { it.key }.map { it.key to it.value },
                groupings = groupingCounts.entries.sortedBy { it.key }.map { it.key to it.value }
            )
        }

    /**
     * Retroactively renames an option value: EVERY entry in the log whose text
     * equals [oldText] is rewritten to [newText] in one atomic read-modify-write.
     * Multi-part combo values (parts joined with '\n') are handled line-wise:
     * renaming a part rewrites just that line inside every combo containing it,
     * so "Iron\nC\nB12" becomes "Iron 25\nC\nB12" after Iron → Iron 25.
     * When [newText] already occurs in the log, those entries simply merge into
     * the same value (the options list is unique values, so nothing is lost).
     * @param habitName If provided, also mirrors the updated log to internal storage.
     * Returns the updated log map.
     */
    suspend fun renameOptionValues(
        uri: Uri?,
        context: Context,
        oldText: String,
        newText: String,
        habitName: String? = null
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val existing = loadTextLog(uri, context, habitName).toMutableMap()
        var changed = false
        for ((ts, text) in existing) {
            if (text == oldText || text.trim() == oldText) {
                existing[ts] = newText
                changed = true
            } else if (text.contains('\n')) {
                val parts = text.split('\n')
                // Trim-tolerant: the options editor lists parts trimmed, so a
                // line with stray leading/trailing whitespace must still match.
                if (parts.any { it == oldText || it.trim() == oldText }) {
                    existing[ts] = parts.joinToString("\n") { if (it.trim() == oldText) newText else it }
                    changed = true
                }
            }
        }
        if (changed) {
            saveTextLog(uri, context, existing)
            if (habitName != null) saveInternalBackup(context, habitName, existing)
        }
        existing
    }

    /**
     * Updates an existing text entry in the log file.
     * [oldTimestamp] is the exact key to match; [newText] replaces the old value.
     * If the key is not found, it will be added (for adding text to increments without text).
     * @param habitName If provided, also mirrors the updated log to internal storage.
     * Returns the updated log map.
     */
    suspend fun updateTextEntry(
        uri: Uri?,
        context: Context,
        oldTimestamp: String,
        newText: String,
        habitName: String? = null
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val existing = loadTextLog(uri, context, habitName).toMutableMap()
        existing[oldTimestamp] = newText
        saveTextLog(uri, context, existing)
        if (habitName != null) saveInternalBackup(context, habitName, existing)
        existing
    }

    /**
     * Moves one text entry to a different timestamp key ("yyyy-MM-dd HH:mm:ss").
     * Removes [oldTimestamp] and re-inserts its text at [newTimestamp]; when
     * the destination second is already occupied, the key advances one second
     * at a time until free — keys stay canonical "yyyy-MM-dd HH:mm:ss" (the
     * editor reads the time from the key's last 8 chars, so no suffixing).
     * Returns true when the entry moved.
     */
    suspend fun moveTextEntry(
        uri: Uri?,
        context: Context,
        oldTimestamp: String,
        newTimestamp: String,
        habitName: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val existing = loadTextLog(uri, context, habitName).toMutableMap()
        val text = existing[oldTimestamp] ?: return@withContext false
        existing.remove(oldTimestamp)
        val parsed = runCatching { LocalDateTime.parse(newTimestamp, TEXT_LOG_DATE_FMT) }.getOrNull()
        var key = newTimestamp
        if (parsed != null) {
            var candidate: LocalDateTime = parsed
            while (key in existing) {
                candidate = candidate.plusSeconds(1)
                key = candidate.format(TEXT_LOG_DATE_FMT)
            }
        } else {
            var n = 1
            while (key in existing) {
                key = "$newTimestamp-$n"
                n++
            }
        }
        existing[key] = text
        saveTextLog(uri, context, existing)
        if (habitName != null) saveInternalBackup(context, habitName, existing)
        true
    }

    /**
     * Updates multiple existing text entries in one atomic read-modify-write.
     * Keys in [updates] that don't exist yet are added (same semantics as
     * [updateTextEntry]). Used by the movie-minutes backlog, which rewrites
     * many entries at once and must not perform one file write per entry.
     * @param habitName If provided, also mirrors the updated log to internal storage.
     * Returns the updated log map.
     */
    suspend fun updateTextEntries(
        uri: Uri?,
        context: Context,
        updates: Map<String, String>,
        habitName: String? = null
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (updates.isEmpty()) return@withContext loadTextLog(uri, context, habitName)
        val existing = loadTextLog(uri, context, habitName).toMutableMap()
        existing.putAll(updates)
        saveTextLog(uri, context, existing)
        if (habitName != null) saveInternalBackup(context, habitName, existing)
        existing
    }

    /**
     * Deletes an existing text entry from the log file.
     * [timestamp] is the exact key to remove.
     * @param habitName If provided, also mirrors the updated log to internal storage.
     * Returns the updated log map.
     */
    suspend fun deleteTextEntry(
        uri: Uri?,
        context: Context,
        timestamp: String,
        habitName: String? = null
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val existing = loadTextLog(uri, context, habitName).toMutableMap()
        existing.remove(timestamp)
        saveTextLog(uri, context, existing)
        if (habitName != null) saveInternalBackup(context, habitName, existing)
        existing
    }

    /**
     * Deletes MULTIPLE text entries from the log file in one atomic
     * read-modify-write (used by the media per-show removal, which clears
     * every logged play of one show for a day). Keys not present are
     * ignored. @param habitName If provided, also mirrors the updated log to internal storage.
     * Returns the updated log map.
     */
    suspend fun deleteTextEntries(
        uri: Uri?,
        context: Context,
        timestamps: Collection<String>,
        habitName: String? = null
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (timestamps.isEmpty()) return@withContext loadTextLog(uri, context, habitName)
        val existing = loadTextLog(uri, context, habitName).toMutableMap()
        timestamps.forEach { existing.remove(it) }
        saveTextLog(uri, context, existing)
        if (habitName != null) saveInternalBackup(context, habitName, existing)
        existing
    }

    /**
     * Rolls forward a text entry to multiple dates.
     * Copies the text from [sourceTimestamp] to all dates in the range [startDate] to [endDate] (inclusive).
     * For each date in the range, uses noon (12:00:00) as the time.
     * [includeDate] optionally filters target dates — a roll-forward habit day
     * with 0 points must not receive rolled text (data-corruption guard).
     * @param habitName If provided, also mirrors the updated log to internal storage.
     * Returns the updated log map.
     */
    suspend fun rollForwardTextEntry(
        uri: Uri?,
        context: Context,
        sourceTimestamp: String,
        startDate: LocalDate,
        endDate: LocalDate,
        habitName: String? = null,
        includeDate: (LocalDate) -> Boolean = { _ -> true }
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val existing = loadTextLog(uri, context, habitName).toMutableMap()
        val sourceText = existing[sourceTimestamp] ?: return@withContext existing

        var currentDate = startDate
        while (!currentDate.isAfter(endDate)) {
            if (includeDate(currentDate)) {
                val targetTimestamp = LocalDateTime.of(currentDate, LocalTime.NOON).format(TEXT_LOG_DATE_FMT)
                existing[targetTimestamp] = sourceText
            }
            currentDate = currentDate.plusDays(1)
        }

        saveTextLog(uri, context, existing)
        if (habitName != null) saveInternalBackup(context, habitName, existing)
        existing
    }

    // ───────────────────────────────────────────────────────────────────────
    //  Internal backup (crash / external-file-loss recovery)
    // ───────────────────────────────────────────────────────────────────────

    /**
     * Saves a copy of the text-log map to internal storage so it survives
     * even if the external SAF file is deleted or corrupted.
     *
     * Stored at `filesDir/text_input_backups/<safeHabitName>.json`.
     */
    private fun saveInternalBackup(
        context: Context,
        habitName: String,
        log: Map<String, String>
    ) {
        try {
            val dir = File(context.filesDir, BACKUP_DIR)
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, sanitizeFileName(habitName) + ".json")
            val sortedLog = log.toSortedMap()
            file.writeText(prettyGson.toJson(sortedLog))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save internal backup for '$habitName': ${e.message}")
        }
    }

    /**
     * Loads the internal backup copy of the text-log for [habitName].
     * Returns null if no internal backup exists.
     */
    /** Moves the habit's internal backup to [newName] (no-op when it has none). */
    fun renameInternalBackup(context: Context, oldName: String, newName: String) {
        val dir = File(context.filesDir, BACKUP_DIR)
        val from = File(dir, sanitizeFileName(oldName) + ".json")
        val to = File(dir, sanitizeFileName(newName) + ".json")
        if (!from.exists() || from == to) return
        try {
            to.delete()
            if (!from.renameTo(to)) {
                to.writeText(from.readText())
                from.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to rename internal backup for '$oldName': ${e.message}")
        }
    }

    fun loadInternalBackup(context: Context, habitName: String): Map<String, String>? {
        val file = File(context.filesDir, "$BACKUP_DIR/${sanitizeFileName(habitName)}.json")
        if (!file.exists()) return null
        return try {
            val text = file.readText()
            if (text.isBlank()) null
            else gson.fromJson<Map<String, String>>(text, textLogType)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read internal backup for '$habitName': ${e.message}")
            null
        }
    }

    /**
     * Restores the internal backup for [habitName] back to the external SAF URI.
     * Returns true if the restore succeeded, false if no backup exists or the write failed.
     */
    suspend fun restoreFromInternalBackup(
        context: Context,
        uri: Uri,
        habitName: String
    ): Boolean = withContext(Dispatchers.IO) {
        val backup = loadInternalBackup(context, habitName) ?: return@withContext false
        try {
            saveTextLog(uri, context, backup)
            Log.i(TAG, "Restored text log for '$habitName' from internal backup (${backup.size} entries)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to restore internal backup for '$habitName': ${e.message}")
            false
        }
    }

    /**
     * Bootstraps internal backups for all habits that have a text-input file URI
     * configured but don't yet have an internal backup (or whose external file
     * has newer data). Should be called once on app foreground/startup.
     *
     * @param fileUris Map of habit name → SAF URI string
     * @return number of habits that were backed up
     */
    suspend fun bootstrapInternalBackups(
        context: Context,
        fileUris: Map<String, String>
    ): Int = withContext(Dispatchers.IO) {
        var count = 0
        for ((habitName, uriStr) in fileUris) {
            if (uriStr.isBlank()) continue
            try {
                val external = loadTextLog(Uri.parse(uriStr), context, habitName)
                val internal = loadInternalBackup(context, habitName)
                // Only save if external has more entries than internal (or no internal exists)
                if (external.isNotEmpty() && (internal == null || external.size > internal.size)) {
                    saveInternalBackup(context, habitName, external)
                    count++
                    Log.i(TAG, "Bootstrapped internal backup for '$habitName' (${external.size} entries)")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Bootstrap failed for '$habitName': ${e.message}")
            }
        }
        if (count > 0) Log.i(TAG, "Bootstrapped $count text-input internal backups")
        count
    }

    /**
     * Sanitizes a habit name for use as a file name.
     * Replaces characters that are problematic on Android's file system.
     */
    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(100)
    }
}

/**
 * Most-likely-first ordering for text-habit option lists.
 *
 * Every option (a unique log VALUE — multi-option groupings keep their
 * combined identity, exactly like the old alphabetical list) is scored from
 * the habit's full timestamped history:
 *
 *  1. FREQUENCY TERM — the option's share of the log's total recency-weighted
 *     occurrence mass (exponential decay, half-life ~30 days; entries older
 *     than 90 days only count with a small floor weight so they stay listed).
 *  2. TIME-OF-DAY TERM — occurrences within ±[TIME_WINDOW_MINUTES] of the
 *     CURRENT clock time (circular midnight distance, linearly decaying to
 *     the window edge, same recency weighting) divided by the option's total
 *     weighted count: an option ALWAYS taken around now scores ~1, one that
 *     merely has many entries scores ~0 — a single lucky timestamp cannot
 *     carry the term.
 *  3. FINAL SCORE = frequencyShare + [TIME_WEIGHT] × timeAffinity, so a
 *     strongly time-matched option outranks a somewhat-more-frequent one,
 *     while overall frequency still dominates among equal time matches.
 *
 * Ties break alphabetically so the list is deterministic.
 */
object TextOptionScorer {

    /** History window feeding the scoring, in days. */
    private const val HISTORY_DAYS = 90L

    /** Recency decay half-life, in days (occurrence weight = e^(−daysAgo/halfLife)). */
    private const val HALF_LIFE_DAYS = 30.0

    /** Half-width of the "around now" time-of-day window, in minutes. */
    const val TIME_WINDOW_MINUTES = 150

    /** Contribution multiplier of the time-of-day term relative to frequency. */
    const val TIME_WEIGHT = 1.4

    private val TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /**
     * Orders the log's unique values most-likely-first for the given [now]
     * clock time. [today] is injectable for tests. Malformed timestamp keys
     * are skipped; an empty log yields an empty list.
     *
     * [halfLifeDays], [floorWeight] and [timeWindowMinutes] tune the scoring:
     * a shorter half-life makes RECENT usage dominate the frequency term
     * (e.g. pill suggestions, where the current few-day regimen should beat a
     * months-old one), while [floorWeight] keeps older options alive with a
     * small constant mass so they stay listed but ranked low. A wider
     * [timeWindowMinutes] treats time-of-day affinity as a rough period match
     * rather than a tight window.
     */
    fun orderOptions(
        log: Map<String, String>,
        now: LocalTime,
        today: LocalDate = LocalDate.now(),
        halfLifeDays: Double = HALF_LIFE_DAYS,
        floorWeight: Double = Math.exp(-HISTORY_DAYS / HALF_LIFE_DAYS),
        timeWindowMinutes: Int = TIME_WINDOW_MINUTES
    ): List<String> {
        val nowMinutes = now.hour * 60 + now.minute

        data class Occ(val minutesOfDay: Int, val weight: Double)

        val byOption = LinkedHashMap<String, MutableList<Occ>>()
        var totalWeightAll = 0.0
        for ((ts, text) in log) {
            val dt = runCatching { LocalDateTime.parse(ts, TS_FMT) }.getOrNull() ?: continue
            val daysAgo = java.time.temporal.ChronoUnit.DAYS.between(dt.toLocalDate(), today)
            if (daysAgo < 0) continue // future keys are ignored
            val weight = if (daysAgo > HISTORY_DAYS) floorWeight
            else maxOf(Math.exp(-daysAgo / halfLifeDays), floorWeight)
            totalWeightAll += weight
            byOption.getOrPut(text) { mutableListOf() }
                .add(Occ(dt.hour * 60 + dt.minute, weight))
        }

        data class Scored(val option: String, val score: Double)
        return byOption.map { (option, occs) ->
            val total = occs.sumOf { it.weight }
            var windowed = 0.0
            for (o in occs) {
                var dist = kotlin.math.abs(nowMinutes - o.minutesOfDay)
                if (dist > 720) dist = 1440 - dist // circular across midnight
                if (dist <= timeWindowMinutes) {
                    windowed += o.weight * (1.0 - dist.toDouble() / timeWindowMinutes)
                }
            }
            val share = total / totalWeightAll.coerceAtLeast(1e-9)
            val timeAffinity = if (total > 0) (windowed / total).coerceIn(0.0, 1.0) else 0.0
            Scored(option, share + TIME_WEIGHT * timeAffinity)
        }.sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.option })
            .map { it.option }
    }
}
