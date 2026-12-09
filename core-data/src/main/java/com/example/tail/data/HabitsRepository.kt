package com.example.tail.data

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.tail.data.backup.HabitsSnapshotManager
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.FilterReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.PushbackReader
import java.io.Writer
import java.time.LocalDate

private const val TAG = "HabitsRepository"

/**
 * Result of attempting to load the habits database file. Distinguishing the
 * three states is CRITICAL because the difference between "file is genuinely
 * empty / brand-new" and "file exists but we couldn't read it" determines
 * whether writing back a near-empty skeleton is safe or catastrophic.
 *
 * See [HabitsRepository.loadDatabaseResult] for the full failure taxonomy.
 */
sealed class HabitsLoadResult {
    /** File was opened and parsed successfully. May still be an empty map if the file truly contained `{}`. */
    data class Success(val db: HabitsDatabase) : HabitsLoadResult()

    /**
     * The content resolver returned null for openInputStream (e.g. SAF permission
     * revoked, file deleted, transient SAF failure). The on-disk file may very
     * well still be intact — we just couldn't see it. ABSOLUTELY DO NOT write
     * back to this URI on this code path.
     */
    object UriNotReadable : HabitsLoadResult()

    /**
     * The stream opened and produced text, but the text wasn't valid JSON for
     * our schema (e.g. half-written file caught mid-sync, Syncthing conflict
     * file content, malformed bytes). Same as above: writing here would corrupt.
     */
    data class ParseFailure(val cause: Throwable, val rawBytesLen: Int) : HabitsLoadResult()

    /** A generic I/O exception while reading the stream. Treated as a failure. */
    data class IoFailure(val cause: Throwable) : HabitsLoadResult()
}

/**
 * Thrown by safety-checked write paths ([HabitsRepository.ensureDaysExist],
 * [HabitsRepository.incrementHabitForDate]) when the DB load failed and we
 * refuse to overwrite the on-disk file. Callers should keep their existing
 * cached in-memory DB and surface a non-blocking warning to the user.
 */
class HabitsLoadFailedException(val result: HabitsLoadResult) :
    RuntimeException("Refusing to save because load failed: $result")

/**
 * Handles all read/write operations for habitsdb.txt via SAF URI.
 * This is the single unified database shared between phone and desktop via Syncthing.
 *
 * IMPORTANT — anti-wipe protections (post-incident hardening):
 *   1. [loadDatabaseResult] distinguishes "load failed" from "file genuinely empty".
 *   2. [ensureDaysExist] refuses to save anything if the load failed.
 *   3. [saveDatabase] has an anti-shrinkage guard: if the file currently on disk
 *      has lots of habit data and we're about to write a near-empty skeleton,
 *      we abort and log loudly. This is the last line of defence.
 */
class HabitsRepository {

    companion object {
        /**
         * Process-wide mutex serialising every habits-file READ-MODIFY-WRITE
         * cycle (and the ViewModel's optimistic persist-verify, via
         * [withFileLock]). Without it, a concurrent reload such as the
         * HabitIncrementBus collector's ensureDaysExist could load the
         * PRE-increment file, then save its zero-fill back AFTER the tap's
         * persist landed — silently erasing the increment while the
         * timestamp (a separate file) survived: the intermittent
         * "square flashes on then off, timestamp kept, count lost" bug.
         *
         * NOTE: not reentrant — none of the locked RMW functions may call
         * another locked function.
         */
        private val fileMutex = Mutex()

        /**
         * Process-wide snapshot store, lazily built from the first save's context.
         * Shared across all [HabitsRepository] instances (widgets, receivers,
         * services each create their own repo) so retention is consistent.
         */
        @Volatile
        private var snapshotManagerRef: HabitsSnapshotManager? = null

        /**
         * Process-wide HIGH-WATER MARK of the largest healthy entry count we have
         * ever observed on disk this process. Used by the anti-shrinkage guard as a
         * fallback baseline when the on-disk read itself fails (e.g. a blank/partial
         * file during a Syncthing write). Without this, a failed on-disk read caused
         * the guard to "fail open" and a near-empty DB could clobber a healthy one --
         * exactly the 2026-07-19 chess-sync wipe. -1 means "not yet observed".
         */
        @Volatile
        private var lastKnownGoodEntryCount: Int = -1

        /** Records a healthy on-disk entry count, only ever increasing the mark. */
        fun recordGoodEntryCount(count: Int) {
            if (count > lastKnownGoodEntryCount) lastKnownGoodEntryCount = count
        }

        /** The high-water mark, or -1 if nothing healthy has been seen yet. */
        fun highWaterEntryCount(): Int = lastKnownGoodEntryCount

        /**
         * PROCESS-WIDE PARSED-DB CACHE (OOM fix, 2026-09-23).
         *
         * Every widget provider, receiver, service and the ViewModel creates
         * its own [HabitsRepository] and calls [loadDatabase] — 46 call sites,
         * a dozen of which fire within the first seconds of a cold start. Each
         * call used to parse the multi-MB file into its OWN ~20 MB object
         * graph; a burst of concurrent parses plus the save path's transient
         * Strings exhausted the 256 MB heap.
         *
         * The cache holds ONE immutable parsed graph, keyed by the file's
         * identity (URI + size + mtime as reported by the provider). A load
         * whose identity matches returns the shared instance without I/O or
         * parsing; any change on disk (our own save, Syncthing, the desktop)
         * changes size/mtime and misses. Because [HabitsDatabase] is a
         * read-only Map type and every mutator in this class copies before
         * writing, sharing the instance is safe.
         *
         * Our own saves publish the just-written graph directly with its new
         * identity, so the persist-verify re-read costs nothing.
         */
        private class CachedDb(val key: String, val db: HabitsDatabase)

        @Volatile
        private var cachedDb: CachedDb? = null

        /** Drops the shared parsed DB (e.g. after a restore or in tests). */
        fun invalidateCache() {
            cachedDb = null
        }

        /**
         * Identity of the current on-disk document, or null when the
         * provider cannot report size/mtime (then we always re-parse).
         */
        private fun fileIdentity(uri: Uri, context: Context): String? = try {
            context.contentResolver.query(
                uri,
                arrayOf(
                    android.provider.OpenableColumns.SIZE,
                    android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED
                ),
                null, null, null
            )?.use { c ->
                if (!c.moveToFirst()) return@use null
                val sizeIdx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                val mtimeIdx = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (sizeIdx < 0 || mtimeIdx < 0) return@use null
                if (c.isNull(sizeIdx) || c.isNull(mtimeIdx)) return@use null
                "$uri|${c.getLong(sizeIdx)}|${c.getLong(mtimeIdx)}"
            }
        } catch (e: Exception) {
            null
        }

        /**
         * A snapshot (or on-disk DB) must have more than this many entries to be
         * treated as a trustworthy baseline for the anti-shrinkage guard and for
         * AUTO-RESTORE. Keeps a small brand-new install from "restoring" over
         * legitimately tiny early data.
         */
        const val MIN_RESTORE_BASELINE: Int = 50
    }

    /**
     * Runs [block] while holding the process-wide habits-file mutex, so a
     * caller's custom load→modify→persist cycle (e.g. the ViewModel's
     * increment persist-verify) cannot interleave with the repository's own
     * locked read-modify-write functions.
     */
    suspend fun <T> withFileLock(block: suspend () -> T): T =
        Companion.fileMutex.withLock { block() }

    /**
     * Reads and parses the habits JSON file from the given SAF URI.
     * Returns an empty map if the file is missing or malformed — for
     * BACKWARDS COMPATIBILITY with existing callers that only care about the
     * happy path. If you need to know whether the load *failed* (vs the file
     * just being empty), use [loadDatabaseResult] instead.
     */
    suspend fun loadDatabase(uri: Uri, context: Context): HabitsDatabase {
        return when (val r = loadDatabaseResult(uri, context)) {
            is HabitsLoadResult.Success -> r.db
            else -> emptyMap()
        }
    }

    /**
     * Reads and parses the habits JSON file with full failure information.
     * The caller can use this to AVOID writing back to a URI that just failed
     * to load — which would otherwise overwrite a perfectly good on-disk file
     * with an empty skeleton.
     */
    suspend fun loadDatabaseResult(uri: Uri, context: Context): HabitsLoadResult =
        withContext(Dispatchers.IO) {
            // Shared-graph fast path: same file identity ⇒ same parsed DB.
            val identity = fileIdentity(uri, context)
            if (identity != null) {
                cachedDb?.let { if (it.key == identity) return@withContext HabitsLoadResult.Success(it.db) }
            }

            val cr = context.contentResolver
            val stream = try {
                cr.openInputStream(uri)
            } catch (e: Exception) {
                Log.w(TAG, "loadDatabaseResult: openInputStream threw ${e.javaClass.simpleName}: ${e.message}")
                return@withContext HabitsLoadResult.IoFailure(e)
            }
            if (stream == null) {
                Log.w(TAG, "loadDatabaseResult: openInputStream returned null for $uri")
                return@withContext HabitsLoadResult.UriNotReadable
            }

            // ── STREAMING PARSE ───────────────────────────────────────────────
            // The document goes straight from the stream into the object graph
            // via HabitsDbCodec (JsonReader with interned date keys); no full
            // String copy ever exists. Peak memory is the graph alone.
            stream.use { s ->
                val tracking = object : FilterReader(BufferedReader(InputStreamReader(s, Charsets.UTF_8), 64 * 1024)) {
                    var charsRead = 0L
                    override fun read(): Int {
                        val r = super.read(); if (r != -1) charsRead++; return r
                    }
                    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
                        val r = super.read(cbuf, off, len); if (r != -1) charsRead += r; return r
                    }
                }
                val countingReader = PushbackReader(tracking, 1)
                // Detect a genuinely blank file WITHOUT materialising it: skip
                // leading whitespace one char at a time (pushback reader), then
                // let Gson stream from the first real token. This preserves the
                // exact ParseFailure taxonomy the anti-shrinkage guard depends
                // on (blank ⇒ suspicious ⇒ never write back a skeleton).
                while (true) {
                    val c = countingReader.read()
                    if (c == -1) {
                        Log.w(TAG, "loadDatabaseResult: file is blank/empty — treating as ParseFailure")
                        return@use HabitsLoadResult.ParseFailure(
                            IllegalStateException("file is blank"),
                            rawBytesLen = tracking.charsRead.toInt()
                        )
                    }
                    if (!c.toChar().isWhitespace()) {
                        countingReader.unread(c)
                        break
                    }
                }
                try {
                    val db: HabitsDatabase = HabitsDbCodec.read(countingReader)
                    // Track the largest healthy DB we've ever seen so the anti-shrinkage
                    // guard has a baseline even when a later read fails mid-Syncthing-write.
                    recordGoodEntryCount(HabitsDbCodec.countEntries(db))
                    // Publish for every other loader in the process. Re-check the
                    // identity AFTER the read: if the file changed underneath us
                    // (mid-Syncthing write) we must not cache a stale graph.
                    if (identity != null && fileIdentity(uri, context) == identity) {
                        cachedDb = CachedDb(identity, db)
                    }
                    HabitsLoadResult.Success(db)
                } catch (e: Throwable) {
                    // Throwable, not Exception: an OutOfMemoryError while parsing a
                    // multi-MB DB must surface as a (recoverable) ParseFailure, never
                    // kill the process — this exact path OOM-crash-looped the app on
                    // 2026-09-10.
                    Log.w(TAG, "loadDatabaseResult: JSON parse failed (${tracking.charsRead} chars): ${e.message}")
                    HabitsLoadResult.ParseFailure(e, rawBytesLen = tracking.charsRead.toInt())
                }
            }
        }

    /**
     * Writes the habits database back to the SAF URI as formatted JSON.
     * Validates the data before writing to prevent corruption.
     *
     * Also includes an ANTI-SHRINKAGE GUARD: if the file currently on disk is
     * substantially larger than what we're about to write (rough heuristic: the
     * new payload has fewer than half the total entries of the on-disk one),
     * the write is ABORTED and logged. This is the last line of defence against
     * accidentally overwriting a healthy DB with a skeleton/empty one.
     *
     * DURABILITY (post-incident hardening, 2026-07-05):
     *   The SAF write uses truncate-then-stream ("wt"). If it is interrupted
     *   mid-stream the file is left truncated — this is exactly how the DB
     *   collapsed to ~100 KB. Two defences:
     *     1. Every healthy on-disk state we read for the guard is captured to a
     *        [HabitsSnapshotManager] snapshot in PRIVATE internal storage BEFORE
     *        we overwrite it, and the new state is snapshotted AFTER a confirmed
     *        successful write. Snapshots are recoverable via the Settings UI.
     *     2. The output stream is explicitly flushed and its file descriptor
     *        synced ("wts") so the bytes are on stable storage before we return,
     *        shrinking the interruption window as much as SAF allows.
     */
    suspend fun saveDatabase(uri: Uri, context: Context, db: HabitsDatabase): Boolean =
        withContext(Dispatchers.IO) {
            // ── ZERO-COPY SAVE PATH (OOM fix, 2026-09-23) ─────────────────────
            // Nothing in this function ever holds the document as a String.
            // The previous implementation serialised the DB to a String
            // (~4× file size in transient heap through StringBuilder growth),
            // re-read the on-disk file as a second String for the guard, and
            // then hashed/copied both again for the two snapshots — ~6× the
            // file size per save, several saves per startup, on top of every
            // concurrent reader's parsed graph. That is the 256 MB OOM.
            //
            // Now: (1) the on-disk file is tee-copied into a staged snapshot
            // WHILE being stream-counted for the guard; (2) the new document
            // is streamed from the graph into the SAF output AND a second
            // staged snapshot simultaneously. Heap cost: I/O buffers.
            val newEntryCount = HabitsDbCodec.countEntries(db)
            val mgr = snapshotManager(context)

            // ── Anti-shrinkage guard + pre-write snapshot in one pass ─────────
            val onDiskEntryCount: Int? = mgr.captureAndCount(
                open = { context.contentResolver.openInputStream(uri) },
                reason = "pre-write"
            )

            if (onDiskEntryCount != null) {
                // Tuning: only trigger the guard when the on-disk DB is non-trivial
                // (>50 entries) AND we'd be writing fewer than half as many entries.
                // This catches the full-wipe scenario (writing 0..76 entries on top
                // of thousands) without blocking legitimate small edits or first writes.
                if (onDiskEntryCount > MIN_RESTORE_BASELINE && newEntryCount * 2 < onDiskEntryCount) {
                    Log.e(
                        TAG,
                        "saveDatabase: ANTI-SHRINKAGE GUARD TRIPPED. Refusing to overwrite " +
                                "$onDiskEntryCount on-disk entries with only $newEntryCount new entries. " +
                                "This save has been BLOCKED to prevent data loss."
                    )
                    // The guard BLOCKED this write. Report it: a caller that
                    // assumes success would record a timestamp / emit events
                    // for a count that never reached the file (the
                    // "timestamp but no point" bug).
                    return@withContext false
                }
                recordGoodEntryCount(onDiskEntryCount)
            } else {
                // ── FAIL-CLOSED FALLBACK (2026-07-19 wipe fix) ────────────────────
                // The on-disk read did NOT succeed (unreadable / blank file /
                // unparseable JSON, e.g. a Syncthing partial write mid-flight).
                // This is EXACTLY the dangerous window: previously a guard that
                // "failed open" let a near-empty payload clobber a healthy DB. We
                // refuse to write a shrinking payload whenever we cannot
                // positively confirm what is on disk, using the high-water mark
                // of the largest DB we've seen this process as the baseline.
                val baseline = highWaterEntryCount()
                if (baseline > MIN_RESTORE_BASELINE && newEntryCount * 2 < baseline) {
                    Log.e(
                        TAG,
                        "saveDatabase: ANTI-SHRINKAGE GUARD TRIPPED (on-disk unreadable/unparseable). " +
                                "Refusing to overwrite with only $newEntryCount " +
                                "entries when high-water mark is $baseline. BLOCKED to prevent " +
                                "the transient-read-failure wipe."
                    )
                    return@withContext false
                }
                Log.w(
                    TAG,
                    "saveDatabase: on-disk read not usable but new payload " +
                            "($newEntryCount entries vs high-water $baseline) is not a shrink; proceeding."
                )
            }

            // ── Durable write ─────────────────────────────────────────────────
            // Use the plain "wt" (write+truncate) mode — the same mode the app has
            // always used and the only one guaranteed to be supported by every SAF
            // provider (some, e.g. Samsung's, reject the "wts" sync-mode string with
            // an exception, which previously caused writes to be silently dropped
            // and increments to "disappear"). We still flush explicitly, and if the
            // provider hands us a real FileOutputStream we fsync its descriptor so
            // the bytes reach stable storage before we return.
            //
            // The post-save snapshot is written in the SAME pass: the encoder
            // streams into a tee of the SAF stream and a staged snapshot file.
            val staged = try { mgr.stage() } catch (e: Exception) { null }
            val wrote = writeDbToUri(uri, context, db, tee = staged?.stream)

            if (wrote) {
                // Snapshot the newly-written state only after a confirmed write.
                if (staged != null) mgr.commit(staged, newEntryCount, reason = "post-save")
                recordGoodEntryCount(newEntryCount)
                // Publish the graph we just wrote under the file's new identity
                // so the ViewModel's persist-verify re-read (and every widget
                // refresh that follows) reuses it instead of re-parsing.
                fileIdentity(uri, context)?.let { cachedDb = CachedDb(it, db) }

                // Points-driven wallpaper: recompute after every successful
                // save so the wallpaper tracks the day's points as they
                // accrue. No-op when the feature is disabled or the resolved
                // image hasn't changed. Never allowed to break the save.
                try {
                    AppHooks.refreshWallpaperAfterSave?.invoke(context, db)
                } catch (e: Exception) {
                    Log.w(TAG, "post-save wallpaper refresh failed: ${e.message}")
                }

                // Off-device backup: request a (debounced) push of the new
                // state to the Tail Bridge. Best-effort — never breaks the
                // save (see BridgeBackupManager for the debounce/retry logic).
                try {
                    AppHooks.refreshBackupAfterSave?.invoke(context)
                } catch (e: Exception) {
                    Log.w(TAG, "post-save backup request failed: ${e.message}")
                }

                // Companion read API change feed: bump the last-change stamp,
                // notify ContentObservers and fire ACTION_ENTRY_ADDED. Pure
                // notification — must never break the save itself.
                try {
                    TailChangeLog.noteChange(context)
                } catch (e: Exception) {
                    Log.w(TAG, "companion change notification failed: ${e.message}")
                }
            } else {
                staged?.discard()
            }
            wrote
        }

    /**
     * Streams [db] to [uri] using SAF "wt" mode, optionally duplicating every
     * byte into [tee] (a staged snapshot). Flushes and, when possible, fsyncs
     * the underlying file descriptor. Returns true only on a confirmed,
     * exception-free write. Never throws. Closes [tee] on success; the caller
     * discards it on failure.
     */
    private fun writeDbToUri(uri: Uri, context: Context, db: HabitsDatabase, tee: OutputStream?): Boolean {
        val cr = context.contentResolver
        return try {
            val stream = cr.openOutputStream(uri, "wt") ?: return false
            stream.use { out ->
                val target: OutputStream = if (tee != null) TeeOutputStream(out, tee) else out
                val w: Writer = BufferedWriter(OutputStreamWriter(target, Charsets.UTF_8), 64 * 1024)
                HabitsDbCodec.write(db, w)
                w.flush()
                tee?.flush()
                // Best-effort durability: fsync the fd if this is a plain file stream.
                if (out is java.io.FileOutputStream) {
                    try { out.fd.sync() } catch (_: Exception) {}
                }
            }
            try { tee?.close() } catch (_: Exception) {}
            true
        } catch (e: Exception) {
            Log.e(TAG, "writeDbToUri: write failed: ${e.message}", e)
            false
        }
    }

    /** Writes every byte to both [a] and [b]; closes only [a]. */
    private class TeeOutputStream(private val a: OutputStream, private val b: OutputStream) : OutputStream() {
        override fun write(byte: Int) { a.write(byte); b.write(byte) }
        override fun write(buf: ByteArray, off: Int, len: Int) { a.write(buf, off, len); b.write(buf, off, len) }
        override fun flush() { a.flush(); b.flush() }
        override fun close() { a.close() }
    }

    // Lazily-created, process-wide snapshot store. Uses the application context
    // so it's safe to build from any call site (widgets, receivers, services).
    private fun snapshotManager(context: Context): HabitsSnapshotManager {
        val existing = snapshotManagerRef
        if (existing != null) return existing
        val created = HabitsSnapshotManager(context.applicationContext)
        snapshotManagerRef = created
        return created
    }

    /** Public accessor so the Settings UI can list/restore snapshots. */
    fun snapshots(context: Context): HabitsSnapshotManager = snapshotManager(context)

    /**
     * DELIBERATE restore: writes [db] to [uri] unconditionally, bypassing the
     * anti-shrinkage guard (the user is intentionally rolling back, which may
     * legitimately shrink the file). The current on-disk state is still
     * snapshotted first so an accidental restore is itself recoverable.
     *
     * Returns true on a confirmed write.
     */
    suspend fun restoreDatabaseRaw(uri: Uri, context: Context, db: HabitsDatabase): Boolean =
        withContext(Dispatchers.IO) {
            val mgr = snapshotManager(context)
            // Snapshot whatever is currently on disk before we clobber it
            // (streamed tee-copy; nothing parsed, nothing held in memory).
            mgr.captureAndCount(
                open = { context.contentResolver.openInputStream(uri) },
                reason = "pre-restore"
            )

            val staged = try { mgr.stage() } catch (e: Exception) { null }
            val ok = writeDbToUri(uri, context, db, tee = staged?.stream)
            if (ok) {
                if (staged != null) mgr.commit(staged, HabitsDbCodec.countEntries(db), reason = "post-restore")
                fileIdentity(uri, context)?.let { cachedDb = CachedDb(it, db) }
            } else {
                staged?.discard()
            }
            ok
        }

    /**
     * Ensures every habit has an entry for every date from the latest recorded date
     * up to and including [today]. Missing dates are added with value 0.
     * Iterates ALL habits present in the DB so that habits added outside the canonical
     * list also get their missing days filled in.
     * Returns the updated database (and saves it if any dates were added).
     *
     * SAFETY: If the load fails (URI not readable, parse error, blank file), this
     * function ABORTS without writing anything and returns an empty map. This
     * prevents the catastrophic "load returned empty → save skeleton on top of
     * good data" failure mode that occurred during a Syncthing partial write.
     */
    suspend fun ensureDaysExist(
        uri: Uri,
        context: Context,
        today: LocalDate = LocalDate.now()
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        fileMutex.withLock {
        val loadResult = loadDatabaseResult(uri, context)
        if (loadResult !is HabitsLoadResult.Success) {
            Log.w(TAG, "ensureDaysExist: load did not succeed ($loadResult), refusing to save and throwing")
            throw HabitsLoadFailedException(loadResult)
        }
        val db = loadResult.db.toMutableMap()
        val todayStr = dateString(today)
        var anyAdded = false

        // Only habits that actually need a fill are copied/re-sorted. The
        // previous version rebuilt a sorted copy of EVERY habit's map on
        // every call (~150k entries) — on a cold start this ran several
        // times back-to-back and fed the heap burst.
        val allHabitNames = LinkedHashSet<String>(db.keys.size + HABIT_ORDER.size)
        allHabitNames.addAll(db.keys)
        allHabitNames.addAll(HABIT_ORDER)
        for (name in allHabitNames) {
            val existing = db[name]
            var latestExisting: String? = null
            if (existing != null) {
                for (k in existing.keys) if (latestExisting == null || k > latestExisting) latestExisting = k
            }
            if (latestExisting != null && latestExisting >= todayStr) continue

            val entries = existing?.toMutableMap() ?: mutableMapOf()
            if (latestExisting == null) {
                entries[todayStr] = 0
                anyAdded = true
            } else {
                var cursor = parseDate(latestExisting)?.plusDays(1) ?: today
                while (!cursor.isAfter(today)) {
                    val ds = dateString(cursor)
                    if (!entries.containsKey(ds)) {
                        entries[ds] = 0
                        anyAdded = true
                    }
                    cursor = cursor.plusDays(1)
                }
            }
            db[name] = entries.toSortedMap()
        }

        if (anyAdded) {
            saveDatabase(uri, context, db)
        }
        db
        }
    }

    /**
     * Result of an auto-restore attempt, for logging / UI surfacing.
     */
    sealed class AutoRestoreResult {
        /** On-disk DB was healthy; nothing to do. [db] is the on-disk data. */
        data class Healthy(val db: HabitsDatabase, val entryCount: Int) : AutoRestoreResult()

        /** A catastrophic loss was detected and repaired from a snapshot. */
        data class Restored(
            val db: HabitsDatabase,
            val onDiskEntryCount: Int,
            val restoredEntryCount: Int,
            val snapshotName: String
        ) : AutoRestoreResult()

        /** Loss suspected but no healthy snapshot was available to restore from. */
        data class Unrecoverable(val onDiskEntryCount: Int) : AutoRestoreResult()
    }

    /**
     * AUTOMATIC RESTORE-ON-CATASTROPHIC-LOSS.
     *
     * Loads the on-disk DB and compares its entry count against the newest
     * HEALTHY snapshot in private storage. If the on-disk DB has catastrophically
     * fewer entries than the best snapshot (or is entirely unreadable/blank while
     * a healthy snapshot exists), the snapshot is written back to [uri]
     * automatically via [restoreDatabaseRaw] (which also snapshots the corrupt
     * state first, so the auto-restore is itself reversible).
     *
     * This is the top-level defence for requirement 3: a wipe from ANY cause is
     * self-healed on the next load before the user ever sees empty data.
     *
     * Heuristic: a snapshot with more than [MIN_RESTORE_BASELINE] entries is a
     * trustworthy baseline; the on-disk DB is "catastrophically small" when twice
     * its entry count still does not reach that baseline.
     */
    suspend fun loadWithAutoRestore(uri: Uri, context: Context): AutoRestoreResult =
        withContext(Dispatchers.IO) {
            val loadResult = loadDatabaseResult(uri, context)
            val onDiskDb: HabitsDatabase? =
                if (loadResult is HabitsLoadResult.Success) loadResult.db else null
            val onDiskCount = onDiskDb?.values?.sumOf { it.size } ?: 0

            // Find the best (largest) recent healthy snapshot to compare against.
            val mgr = snapshotManager(context)
            val snapshots = mgr.listSnapshots()
            var bestCount = 0
            var bestName = ""
            // Scan the newest handful; snapshots are content-addressed and GFS-pruned
            // so the healthiest large one is almost always among the most recent.
            for (info in snapshots.take(12)) {
                val cnt = mgr.entryCountOf(info.file)
                if (cnt > bestCount) {
                    bestCount = cnt
                    bestName = info.file.name
                }
            }

            val baselineTrustworthy = bestCount > MIN_RESTORE_BASELINE
            val catastrophic = baselineTrustworthy && (onDiskCount * 2 < bestCount)

            if (!catastrophic) {
                // Healthy, or no trustworthy baseline to justify a scary rollback.
                return@withContext AutoRestoreResult.Healthy(onDiskDb ?: emptyMap(), onDiskCount)
            }

            // Parse the winning snapshot's full contents now that a repair is warranted.
            val winner = snapshots.firstOrNull { it.file.name == bestName }
            val restoreDb = winner?.let { mgr.readSnapshot(it.file) }
            if (restoreDb == null || restoreDb.values.sumOf { it.size } < MIN_RESTORE_BASELINE) {
                Log.e(
                    TAG,
                    "loadWithAutoRestore: CATASTROPHIC LOSS detected (on-disk=" + onDiskCount +
                            ", baseline=" + bestCount + ") but NO usable snapshot to restore from!"
                )
                return@withContext AutoRestoreResult.Unrecoverable(onDiskCount)
            }

            val restoredCount = restoreDb.values.sumOf { it.size }
            Log.e(
                TAG,
                "loadWithAutoRestore: CATASTROPHIC LOSS detected (on-disk=" + onDiskCount +
                        " entries, best snapshot=" + restoredCount + " entries '" + bestName +
                        "'). AUTO-RESTORING from snapshot."
            )
            val ok = restoreDatabaseRaw(uri, context, restoreDb)
            if (!ok) {
                Log.e(TAG, "loadWithAutoRestore: restore write FAILED; returning snapshot in-memory anyway.")
            } else {
                recordGoodEntryCount(restoredCount)
            }
            AutoRestoreResult.Restored(restoreDb, onDiskCount, restoredCount, bestName)
        }

    /**
     * Applies an increment to [db] in memory only — no disk I/O.
     * Returns the updated database. Safe to call on the main thread.
     */
    fun applyIncrementToDb(
        db: HabitsDatabase,
        habitName: String,
        amount: Int,
        date: LocalDate
    ): HabitsDatabase {
        val dateStr = dateString(date)
        val mutable = db.toMutableMap()
        val habitEntries = mutable[habitName]?.toMutableMap() ?: mutableMapOf()
        habitEntries[dateStr] = (habitEntries[dateStr] ?: 0) + amount
        mutable[habitName] = habitEntries.toSortedMap()
        return mutable
    }

    /**
     * Writes [db] to disk at [uri]. Call this after an optimistic in-memory update.
     * Returns true only on a confirmed write — see [saveDatabase].
     */
    suspend fun persistDatabase(uri: Uri, context: Context, db: HabitsDatabase): Boolean =
        saveDatabase(uri, context, db)

    /**
     * Persists a WHOLE-FILE snapshot built from [base] (the caller's view of
     * the file when it started) with 3-WAY REBASE semantics.
     *
     * Background syncs (chess.com, Garmin, GitHub, phone usage, environment)
     * build a new DB from the ViewModel's cached snapshot, mutate it and
     * persist the whole file. If an increment (widget tap, bubble timer, IPC
     * broadcast) landed on disk in the meantime, that persist wrote the
     * increment back out of existence — verified on disk: the 2026-11-25
     * sync-conflict copy holds `Blitz Chess 11-17 = 29`, the live file `14`.
     *
     * Here, [base] is the caller's stale snapshot and [desired] its edited
     * version. Under the file mutex, the CURRENT disk state is loaded and,
     * for every slot the caller did not change (`desired == base`), the disk
     * value wins; slots the caller DID change keep its value. Nothing that
     * changed on disk behind the caller's back is reverted. The write is
     * then verified with a fresh read (see [mutateHabitFileVerified]).
     *
     * [forceHabits]: habits whose entries are taken WHOLESALE from [desired]
     * (authoritative SET-style writers, e.g. a reset-to-zero or an absolute
     * value sync — those legitimately lower values and own the whole habit).
     *
     * @return true on a verified write; false if the write did not land.
     */
    suspend fun persistDatabaseRebased(
        uri: Uri,
        context: Context,
        base: HabitsDatabase,
        desired: HabitsDatabase,
        label: String,
        forceHabits: Set<String> = emptySet()
    ): Boolean {
        val outcome = mutateHabitFileVerified(uri, context, label = label) { disk ->
            rebaseSnapshot(base, desired, disk, forceHabits)
        }
        if (!outcome.wrote) {
            Log.e(TAG, "$label: rebased persist FAILED (kept on-disk state intact): ${outcome.error?.message}")
        }
        return outcome.wrote
    }

    /** Outcome of a [mutateHabitFileVerified] cycle. */
    data class VerifiedWrite(
        /** True when the mutation is reflected on disk (written+verified, or nothing to write). */
        val wrote: Boolean,
        /** Fresh on-disk DB after the attempt (pre-write state on failure). */
        val onDisk: HabitsDatabase,
        /** The state the mutation proposed, or null when it made no change. */
        val proposed: HabitsDatabase?,
        /** Why the write failed — null on success. */
        val error: Throwable? = null
    )

    /** Retry attempts for the verified read-modify-write cycle. */
    private val VERIFIED_WRITE_ATTEMPTS = 4
    private val VERIFIED_WRITE_BACKOFF_MS = 250L

    /**
     * VERIFIED read-modify-write of the habits file — the one primitive every
     * count-changing path should go through.
     *
     * Per attempt, under the file mutex:
     *  1. load the CURRENT file from disk (fresh — never the identity cache),
     *  2. let [mutate] produce the new state (null = nothing to write),
     *  3. write it,
     *  4. re-read the file FROM DISK (cache bypassed) and hand it to [verify].
     *
     * A failed write or verification is retried with backoff; [mutate] always
     * sees the newest disk state, so a concurrent writer that landed in
     * between is never clobbered.
     *
     * WHY: `saveDatabase` used to return Unit and silently do nothing when the
     * SAF write failed or the anti-shrinkage guard blocked, and the old
     * "verify" re-read the identity-cached graph the save had just published
     * — it confirmed the in-memory state, not the disk. Callers then recorded
     * a timestamp for a point that never landed.
     */
    suspend fun mutateHabitFileVerified(
        uri: Uri,
        context: Context,
        label: String,
        verify: (freshDisk: HabitsDatabase, proposed: HabitsDatabase) -> Boolean =
            { fresh, proposed -> proposed.all { (k, dates) -> dates.all { (d, v) -> (fresh[k]?.get(d) ?: 0) == v } } },
        mutate: (HabitsDatabase) -> HabitsDatabase?
    ): VerifiedWrite = withContext(Dispatchers.IO) {
        var lastDisk: HabitsDatabase = emptyMap()
        var lastProposed: HabitsDatabase? = null
        var lastError: Throwable? = null
        repeat(VERIFIED_WRITE_ATTEMPTS) { i ->
            val attempt = i + 1
            val res: VerifiedWrite? = try {
                fileMutex.withLock {
                    val load = loadDatabaseFresh(uri, context)
                    if (load !is HabitsLoadResult.Success) {
                        throw HabitsLoadFailedException(load)
                    }
                    val proposed = mutate(load.db)
                    lastProposed = proposed
                    if (proposed == null) return@withLock VerifiedWrite(true, load.db, null)
                    val ok = saveDatabase(uri, context, proposed)
                    if (!ok) {
                        Log.w(TAG, "$label: write did not land (attempt $attempt)")
                        return@withLock VerifiedWrite(false, load.db, null,
                            IOException("saveDatabase reported failure (SAF write or anti-shrinkage guard)"))
                    }
                    val fresh = loadDatabaseFresh(uri, context)
                    if (fresh !is HabitsLoadResult.Success) {
                        Log.w(TAG, "$label: post-write read failed (attempt $attempt): $fresh")
                        return@withLock VerifiedWrite(false, load.db, null, HabitsLoadFailedException(fresh))
                    }
                    if (!verify(fresh.db, proposed)) {
                        Log.w(TAG, "$label: post-write verify FAILED (attempt $attempt)")
                        return@withLock VerifiedWrite(false, fresh.db, null,
                            IOException("post-write verification failed"))
                    }
                    VerifiedWrite(true, fresh.db, proposed)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Throwable: an OutOfMemoryError mid-write must be retried /
                // reported, never take the process down mid-increment.
                Log.w(TAG, "$label: attempt $attempt failed: ${e.message}")
                null
            }
            if (res != null) {
                lastDisk = res.onDisk
                lastError = res.error
                if (res.wrote) return@withContext res
            }
            if (attempt < VERIFIED_WRITE_ATTEMPTS) delay(VERIFIED_WRITE_BACKOFF_MS shl (attempt - 1))
        }
        VerifiedWrite(false, lastDisk, lastProposed, lastError ?: IOException("write did not land"))
    }

    /**
     * Reads the habits file from disk WITHOUT the parsed-DB cache. The cache is
     * keyed on (size, mtime) and our own save publishes the just-written graph
     * under the new identity — so a cached read "confirms" whatever we wrote,
     * whether or not it reached the disk. The verification read in
     * [mutateHabitFileVerified] must bypass it.
     */
    suspend fun loadDatabaseFresh(uri: Uri, context: Context): HabitsLoadResult =
        withContext(Dispatchers.IO) {
            cachedDb = null
            loadDatabaseResult(uri, context)
        }

    /**
     * Increments the count for a habit on [date] by [amount], then saves.
     * Verified read-modify-write (reads from disk first, confirms the result
     * with a second fresh read); THROWS when the increment could not be
     * landed — callers must not record timestamps or emit events for an
     * increment that threw. The increment is journaled first so a failure is
     * healed by the next successful write (see [IncrementJournal]).
     *
     * [stamps] / [stampsHandledByCaller]: see [PendingIncrement]. Pass the
     * event's stamps here when the caller cannot record them itself after a
     * verified write (e.g. the bubble widget's automatic increments).
     */
    suspend fun incrementHabitForDate(
        uri: Uri,
        context: Context,
        habitName: String,
        amount: Int,
        date: LocalDate,
        stamps: List<String> = emptyList(),
        stampsHandledByCaller: Boolean = false
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        incrementHabitSlotsForDate(
            uri, context, mapOf(habitName to amount), date, stamps, stampsHandledByCaller
        ).let { full -> full[habitName]?.let { mapOf(habitName to it) } ?: emptyMap() }
    }

    /**
     * Like [incrementHabitForDate] but returns the WHOLE written database,
     * for callers that read other slots' new totals afterwards.
     */
    suspend fun incrementHabitForDateFull(
        uri: Uri,
        context: Context,
        habitName: String,
        amount: Int,
        date: LocalDate
    ): HabitsDatabase =
        incrementHabitSlotsForDate(uri, context, mapOf(habitName to amount), date)

    /**
     * Increments today's count for a habit by [amount], then saves.
     * Verified; throws when the increment did not land (see
     * [incrementHabitForDate]).
     */
    suspend fun incrementHabit(
        uri: Uri,
        context: Context,
        habitName: String,
        amount: Int,
        stamps: List<String> = emptyList(),
        stampsHandledByCaller: Boolean = false
    ): HabitsDatabase = incrementHabitForDate(
        uri, context, habitName, amount, LocalDate.now(), stamps, stampsHandledByCaller
    )

    /**
     * Atomically increments BOTH value slots of a timer-tracked habit for
     * today in a single read-modify-write: +[sessions] in the habit's own
     * slot and +[minutes] in its first-class minutes slot
     * (`minutes:<habitName>`). Verified; throws when it did not land.
     *
     * Returns the whole written database (useful for reading back the new
     * day totals).
     */
    suspend fun incrementHabitWithMinutes(
        uri: Uri,
        context: Context,
        habitName: String,
        minutes: Int,
        sessions: Int,
        stamps: List<String> = emptyList(),
        stampsHandledByCaller: Boolean = false
    ): HabitsDatabase = incrementHabitWithMinutesForDate(
        uri, context, habitName, minutes, sessions, LocalDate.now(), stamps, stampsHandledByCaller
    )

    /**
     * Date-aware variant of [incrementHabitWithMinutes]: the session lands on
     * [date] instead of today. Used by the timer-session dialog (a session
     * reviewed/entered for a past day, or a just-stopped timer whose end time
     * the user adjusted). Verified + journaled; throws when it did not land.
     */
    suspend fun incrementHabitWithMinutesForDate(
        uri: Uri,
        context: Context,
        habitName: String,
        minutes: Int,
        sessions: Int,
        date: LocalDate,
        stamps: List<String> = emptyList(),
        stampsHandledByCaller: Boolean = false
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        val increments = linkedMapOf<String, Int>()
        if (sessions > 0) increments[habitName] = sessions
        if (minutes > 0) increments[minutesKey(habitName)] = minutes
        incrementHabitSlotsForDate(
            uri, context, increments, date, stamps, stampsHandledByCaller
        )
    }

    /**
     * Applies a SIGNED [deltaMinutes] adjustment to the habit's first-class
     * `minutes:<habitName>` slot for TODAY, leaving the primary session count
     * untouched. Used by the Protocol v3 minutes-only broadcast (Wags duration
     * corrections: the user shortens a just-completed session, so minutes must
     * be subtracted without un-counting the session).
     *
     * The resulting day total is clamped at zero — an over-correction can
     * never produce negative minutes. No-op for a zero delta. Verified;
     * throws when the adjustment did not land. Not journaled: a replayed
     * negative adjustment could not be told apart from one that already ran.
     */
    suspend fun adjustHabitMinutesSlot(
        uri: Uri,
        context: Context,
        habitName: String,
        deltaMinutes: Int
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        if (deltaMinutes == 0) return@withContext loadDatabase(uri, context)
        val outcome = mutateHabitFileVerified(uri, context, label = "adjustHabitMinutesSlot") { disk ->
            val db = disk.toMutableMap()
            val dateStr = dateString(LocalDate.now())
            val minKey = minutesKey(habitName)
            val minEntries = db[minKey]?.toMutableMap() ?: mutableMapOf()
            val current = minEntries[dateStr] ?: 0
            val updated = (current + deltaMinutes).coerceAtLeast(0)
            if (updated == current) return@mutateHabitFileVerified null
            if (updated == 0) minEntries.remove(dateStr) else minEntries[dateStr] = updated
            if (minEntries.isEmpty()) db.remove(minKey) else db[minKey] = minEntries.toSortedMap()
            db
        }
        if (!outcome.wrote) throw outcome.error ?: IOException("minutes adjustment did not land")
        outcome.onDisk
    }

    /**
     * Atomically increments MULTIPLE storage keys for today in a single
     * read-modify-write cycle: +[amount] for each entry of [increments]
     * (storage key → amount). Verified; throws when it did not land.
     *
     * Used by the JugCoach integration receiver, which feeds the habit's own
     * count plus its six secondary-value slots (juggling time / catches totals
     * and their catch-ended / drop-ended breakdowns) from ONE broadcast. Doing
     * this as one atomic write instead of seven back-to-back [incrementHabit]
     * calls prevents concurrent readers/writers from interleaving between the
     * writes, loading half-updated state and later persisting it — silently
     * losing some of the increments (same rationale as
     * [incrementHabitWithMinutes]).
     */
    suspend fun incrementHabitSlots(
        uri: Uri,
        context: Context,
        increments: Map<String, Int>
    ): HabitsDatabase = incrementHabitSlotsForDate(uri, context, increments, LocalDate.now())

    /**
     * Re-applies the journal's pending increments of ANY writer that have not
     * reached the file yet (see [IncrementJournal.replay]). Runs at most one
     * read-modify-write; a failure leaves the entries in the journal for the
     * next pass. Returns the storage keys that were healed by THIS call, so
     * the caller can emit UI refresh events for them.
     *
     * @param onReplayedStamp receives each healed entry that still carries
     *        stamps to record ([PendingIncrement.stampsHandledByCaller] =
     *        false) — after its verified write.
     */
    suspend fun replayPendingIncrements(
        uri: Uri,
        context: Context,
        onReplayedStamp: suspend (PendingIncrement) -> Unit = {}
    ): Set<String> {
        val pending = try {
            IncrementJournal.snapshot(context)
        } catch (e: Exception) {
            Log.w(TAG, "replayPendingIncrements: journal unreadable: ${e.message}")
            return emptySet()
        }
        if (pending.isEmpty()) return emptySet()
        val result = IncrementJournal.replay(context, this, uri, onReplayedStamp)
        return if (result.appliedCount > 0) result.appliedKeys else emptySet()
    }

    /**
     * Date-aware, verified, journaled multi-key increment — the implementation
     * behind every increment in this class.
     *
     * WRITE-AHEAD: each key/amount pair is journaled BEFORE the file is
     * touched and forgotten only after the written state was confirmed by a
     * fresh disk read. On failure the entries stay journaled and are healed by
     * the next successful write of any habit or by [replayPendingIncrements].
     *
     * Idempotent per slot: an amount is only added when the slot has not yet
     * reached the value this increment builds toward (a previous attempt may
     * have landed without its confirmation being seen).
     */
    suspend fun incrementHabitSlotsForDate(
        uri: Uri,
        context: Context,
        increments: Map<String, Int>,
        date: LocalDate,
        stamps: List<String> = emptyList(),
        stampsHandledByCaller: Boolean = false
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        val deltas = increments.filterValues { it != 0 }
        if (deltas.isEmpty()) return@withContext loadDatabase(uri, context)

        val dateStr = dateString(date)
        val now = System.currentTimeMillis()
        val pending = deltas.map { (key, amount) ->
            PendingIncrement(
                key = key, amount = amount, date = dateStr, eventAt = now,
                stamps = stamps, stampsHandledByCaller = stampsHandledByCaller
            )
        }
        IncrementJournal.addAll(context, pending)

        val outcome = mutateHabitFileVerified(uri, context, label = "increment(${deltas.keys})") { disk ->
            val db = disk.toMutableMap()
            var touched = false
            for ((key, amount) in deltas) {
                val entries = db[key]?.toMutableMap() ?: mutableMapOf()
                val before = entries[dateStr] ?: 0
                val after = if (amount >= 0) maxOf(before, before + amount) else before + amount
                if (after != before) {
                    entries[dateStr] = after
                    db[key] = entries.toSortedMap()
                    touched = true
                }
            }
            if (!touched) null else db
        }
        if (!outcome.wrote) {
            // The journal keeps the increment; the next successful write
            // replays it. Surface the failure so NO timestamp is recorded for
            // a point that is not (yet) on disk.
            throw outcome.error ?: IOException("increment did not land")
        }
        // Verified on disk: the journal entries have served their purpose.
        IncrementJournal.remove(context, pending)
        outcome.onDisk
    }

    /**
     * Pure in-memory transform applying one weights-habit log entry's SLOT
     * writes to [db] for [date] (no disk IO):
     *
     * - the category's WEIGHT slot (grams) keeps the day's MAXIMUM — logging
     *   "60 kg × 8" twice, or after "50 kg", still shows 60 kg for the day,
     * - the category's REPS slot adds [reps] (total reps of the day).
     *
     * Machine weights live in `secondary_value:` / `secondary_value2:`,
     * free weights in `secondary_value3:` / `secondary_value4:`.
     *
     * The habit's own count (+1 per logged entry) is NOT touched here — the
     * caller routes it through the regular increment path so timestamps,
     * broadcasts and conditional feeds all fire (see
     * HabitViewModel.saveWeightsEntry, which applies this to the in-memory
     * cache FIRST so the increment path's single disk persist carries
     * count + slots in one atomic write).
     */
    fun applyWeightsSlotsToDb(
        db: HabitsDatabase,
        habitName: String,
        weightGrams: Int,
        reps: Int,
        machine: Boolean,
        date: LocalDate
    ): HabitsDatabase {
        val mutable = db.toMutableMap()
        val dateStr = dateString(date)

        // Weight slot: keep the day's heaviest value (max-merge)
        if (weightGrams > 0) {
            val weightKey = if (machine) secondaryValueKey(habitName)
            else secondaryValueSlotKey(habitName, 3)
            val entries = mutable[weightKey]?.toMutableMap() ?: mutableMapOf()
            entries[dateStr] = maxOf(entries[dateStr] ?: 0, weightGrams)
            mutable[weightKey] = entries.toSortedMap()
        }

        // Reps slot: accumulate the day's total
        if (reps > 0) {
            val repsKey = if (machine) secondaryValueSlotKey(habitName, 2)
            else secondaryValueSlotKey(habitName, 4)
            val entries = mutable[repsKey]?.toMutableMap() ?: mutableMapOf()
            entries[dateStr] = (entries[dateStr] ?: 0) + reps
            mutable[repsKey] = entries.toSortedMap()
        }

        return mutable
    }

    /**
     * Signed variant of [incrementHabitSlotsForDate] for PC-widget history
     * corrections: NEGATIVE deltas remove, positive ones add, and every
     * value clamps at zero (a correction must be able to undo an earlier
     * increment, but never drive a slot negative). Keys whose value lands
     * on zero drop out entirely, exactly like [adjustHabitMinutesSlot].
     */
    suspend fun adjustHabitSlotsForDate(
        uri: Uri,
        context: Context,
        deltas: Map<String, Int>,
        date: LocalDate
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        if (deltas.values.all { it == 0 }) return@withContext loadDatabase(uri, context)
        fileMutex.withLock {

        val loadResult = loadDatabaseResult(uri, context)
        if (loadResult !is HabitsLoadResult.Success) {
            Log.w(TAG, "adjustHabitSlots: load did not succeed ($loadResult), refusing to save and throwing")
            throw HabitsLoadFailedException(loadResult)
        }
        val db = loadResult.db.toMutableMap()
        val dateStr = dateString(date)

        for ((key, amount) in deltas) {
            if (amount == 0) continue
            val entries = db[key]?.toMutableMap() ?: mutableMapOf()
            val updated = ((entries[dateStr] ?: 0) + amount).coerceAtLeast(0)
            if (updated == 0) entries.remove(dateStr) else entries[dateStr] = updated
            if (entries.isEmpty()) db.remove(key) else db[key] = entries.toSortedMap()
        }

        saveDatabase(uri, context, db)
        db
        }
    }

    /**
     * **Protocol v2** — SETS (replaces) the stored value for a habit on [date]
     * to [value], then saves. Unlike [incrementHabitForDate] which adds, this
     * method overwrites whatever value was previously stored for that date.
     *
     * This makes the operation **idempotent**: setting the same date to the same
     * value multiple times produces the same result. Used by the retroactive
     * backfill broadcast ([HabitValueSetReceiver]) to replace old "1" values
     * with actual minute totals.
     *
     * SAFETY: If the load fails for any reason, this method throws
     * [HabitsLoadFailedException] WITHOUT writing — so a transient SAF error
     * never wipes out the file.
     */
    suspend fun setHabitValueForDate(
        uri: Uri,
        context: Context,
        habitName: String,
        value: Int,
        date: LocalDate
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        fileMutex.withLock {
        val loadResult = loadDatabaseResult(uri, context)
        if (loadResult !is HabitsLoadResult.Success) {
            Log.w(TAG, "setHabitValueForDate: load did not succeed ($loadResult), refusing to save and throwing")
            throw HabitsLoadFailedException(loadResult)
        }
        val db = loadResult.db.toMutableMap()
        val dateStr = dateString(date)

        val habitEntries = db[habitName]?.toMutableMap() ?: mutableMapOf()
        habitEntries[dateStr] = value  // SET, not add

        db[habitName] = habitEntries.toSortedMap()

        saveDatabase(uri, context, db)
        db
        }
    }

    /**
     * **Protocol v2** — SETS (replaces) the stored values for a habit across
     * multiple dates in a **single** read-modify-write cycle.
     *
     * This is the batch version of [setHabitValueForDate], designed for the
     * retroactive backfill where WAGS sends many dates at once. Using a single
     * load+save avoids the lost-update race condition that would occur if two
     * concurrent broadcasts (e.g. resonance + meditation) interleaved their
     * per-date read-modify-write cycles.
     *
     * SAFETY: If the load fails, throws [HabitsLoadFailedException] WITHOUT writing.
     */
    suspend fun setHabitValuesForDates(
        uri: Uri,
        context: Context,
        habitName: String,
        dateValues: Map<LocalDate, Int>
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        fileMutex.withLock {
        val loadResult = loadDatabaseResult(uri, context)
        if (loadResult !is HabitsLoadResult.Success) {
            Log.w(TAG, "setHabitValuesForDates: load did not succeed ($loadResult), refusing to save and throwing")
            throw HabitsLoadFailedException(loadResult)
        }
        val db = loadResult.db.toMutableMap()

        val habitEntries = db[habitName]?.toMutableMap() ?: mutableMapOf()
        for ((date, value) in dateValues) {
            if (value <= 0) {
                // 0 = clear: remove the date's entry entirely (Skin Tracker
                // sends 0 for days whose photos were all deleted).
                habitEntries.remove(dateString(date))
            } else {
                habitEntries[dateString(date)] = value  // SET, not add
            }
        }
        db[habitName] = habitEntries.toSortedMap()

        saveDatabase(uri, context, db)
        db
        }
    }

    /**
     * **SET (not increment)** absolute values for multiple keys at once, each
     * key carrying its own date→value map, in ONE atomic read-modify-write.
     * Used by the JugCoach history backfill so re-running it is idempotent.
     *
     * Keys with an empty date map are ignored.
     *
     * SAFETY: If the load fails, throws [HabitsLoadFailedException] WITHOUT writing.
     */
    suspend fun setHabitSlotsForDates(
        uri: Uri,
        context: Context,
        slotValues: Map<String, Map<LocalDate, Int>>
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        fileMutex.withLock {
        val loadResult = loadDatabaseResult(uri, context)
        if (loadResult !is HabitsLoadResult.Success) {
            Log.w(TAG, "setHabitSlotsForDates: load did not succeed ($loadResult), refusing to save and throwing")
            throw HabitsLoadFailedException(loadResult)
        }
        val db = loadResult.db.toMutableMap()

        for ((key, dateValues) in slotValues) {
            if (dateValues.isEmpty()) continue
            val entries = db[key]?.toMutableMap() ?: mutableMapOf()
            for ((date, value) in dateValues) {
                entries[dateString(date)] = value  // SET, not add
            }
            db[key] = entries.toSortedMap()
        }

        saveDatabase(uri, context, db)
        db
        }
    }

    /**
     * **Inverts** all stored values for a habit: 0 → 1, any value ≥ 1 → 0.
     *
     * This is a binary flip intended for habits whose data is purely 0/1.
     * Values greater than 1 (2, 3, …) will collapse to 0 — the caller MUST
     * warn the user about this data loss before invoking.
     *
     * SAFETY: If the load fails, throws [HabitsLoadFailedException] WITHOUT writing.
     */
    suspend fun invertHabit(
        uri: Uri,
        context: Context,
        habitName: String
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        fileMutex.withLock {
        val loadResult = loadDatabaseResult(uri, context)
        if (loadResult !is HabitsLoadResult.Success) {
            Log.w(TAG, "invertHabit: load did not succeed ($loadResult), refusing to save and throwing")
            throw HabitsLoadFailedException(loadResult)
        }
        val db = loadResult.db.toMutableMap()

        val habitEntries = db[habitName]?.toMutableMap() ?: mutableMapOf()
        for ((date, value) in habitEntries.toList()) {
            habitEntries[date] = if (value == 0) 1 else 0
        }
        db[habitName] = habitEntries.toSortedMap()

        saveDatabase(uri, context, db)
        db
        }
    }

    /**
     * Adds a new habit to the JSON database file.
     * Reads the file, adds the habit with today's date = 0 if not already present, then saves.
     *
     * SAFETY: Each URI is loaded with the failure-aware path; URIs that fail
     * to load are skipped so we never write a skeleton over a working DB.
     */
    suspend fun addHabitToFiles(
        uris: List<Uri>,
        context: Context,
        habitName: String,
        today: LocalDate = LocalDate.now()
    ) = withContext(Dispatchers.IO) {
        val todayStr = dateString(today)
        for (uri in uris) {
            try {
                val loadResult = loadDatabaseResult(uri, context)
                if (loadResult !is HabitsLoadResult.Success) {
                    Log.w(TAG, "addHabitToFiles: skipping $uri because load did not succeed ($loadResult)")
                    continue
                }
                val db = loadResult.db.toMutableMap()
                if (!db.containsKey(habitName)) {
                    db[habitName] = sortedMapOf(todayStr to 0)
                    saveDatabase(uri, context, db)
                }
            } catch (e: Exception) {
                // Best-effort: skip files that can't be written
                Log.w(TAG, "addHabitToFiles: skipping $uri after exception: ${e.message}")
            }
        }
    }

    /**
     * Renames a habit in the database.
     * Reads the file, creates a new entry with the new name, copies all data from the old name,
     * removes the old entry, then saves.
     *
     * SAFETY: If the load fails for any reason, this method LOGS and returns
     * the empty map WITHOUT writing — so a transient SAF error never wipes out the file.
     */
    suspend fun renameHabit(
        uri: Uri,
        context: Context,
        oldName: String,
        newName: String
    ): HabitsDatabase = withContext(Dispatchers.IO) {
        val loadResult = loadDatabaseResult(uri, context)
        if (loadResult !is HabitsLoadResult.Success) {
            Log.w(TAG, "renameHabit: load did not succeed ($loadResult), refusing to save and throwing")
            throw HabitsLoadFailedException(loadResult)
        }
        val db = loadResult.db.toMutableMap()
        
        // Check if old name exists
        if (!db.containsKey(oldName)) {
            Log.w(TAG, "renameHabit: old name '$oldName' not found in database")
            throw IllegalArgumentException("Habit '$oldName' not found in database")
        }
        
        // Check if new name already exists
        if (db.containsKey(newName)) {
            Log.w(TAG, "renameHabit: new name '$newName' already exists in database")
            throw IllegalArgumentException("Habit '$newName' already exists in database")
        }
        
        // Copy data from old name to new name
        val entries = db[oldName] ?: emptyMap()
        db[newName] = entries.toSortedMap()
        
        // Remove old name
        db.remove(oldName)

        // Also rename secondary-value entries if they exist (all slots,
        // including the JugCoach-fed numbered slots 3–6)
        for (prefix in SECONDARY_VALUE_SLOT_PREFIXES) {
            val oldKey = prefix + oldName
            if (db.containsKey(oldKey)) {
                db[prefix + newName] = db[oldKey]!!
                db.remove(oldKey)
            }
        }

        // Also rename the first-class minutes slot (`minutes:<habit>`)
        val oldMinutesKey = minutesKey(oldName)
        if (db.containsKey(oldMinutesKey)) {
            db[minutesKey(newName)] = db[oldMinutesKey]!!
            db.remove(oldMinutesKey)
        }

        saveDatabase(uri, context, db)
        db
    }

    /**
     * Builds the display [Habit] list from raw database + settings for a specific [targetDate].
     * Uses the full unified habitsdb.txt — no merging with separate historical DB needed.
     */
    fun buildHabitList(
        db: HabitsDatabase,
        settings: AppSettings,
        targetDate: LocalDate = LocalDate.now()
    ): List<Habit> {
        val order = if (settings.habitOrder.isNotEmpty()) settings.habitOrder else HABIT_ORDER
        return order.map { name ->
            val entries = db[name] ?: emptyMap()
            val minutesPrimary = name in settings.widgetTimerMinutesPrimary
            val useFallback = name in settings.secondaryValueFallbackHabits || minutesPrimary
            // Minutes-primary: the minutes slot drives points (sessions are the
            // zero-minutes fallback). Sessions-primary fallback: the legacy
            // generic secondary slot when the habit uses it or has data there
            // (e.g. Meditations/Apnea/Resonance sessions, chess.com games,
            // JugCoach seconds), otherwise the minutes slot.
            val fallbackEntries = when {
                minutesPrimary -> db[minutesKey(name)] ?: emptyMap()
                useFallback -> db[fallbackSlotKey(name, settings.secondaryValueHabits, db)]
                    ?: emptyMap()
                else -> emptyMap()
            }
            buildHabit(
                name = name,
                entries = entries,
                useCustomInput = name in settings.customInputHabits,
                // Garmin-linked habits store BAKED points (divider applied at
                // sync time by applyGarminData), so the read-time divider must
                // not run again — that would double-divide.
                divider = if (name in settings.garminHabitLinks) 1
                    else settings.habitDividers[name] ?: 1,
                targetDate = targetDate,
                secondaryEntries = fallbackEntries,
                useSecondaryFallback = useFallback,
                swapPrimarySecondary = minutesPrimary,
                invertedBinary = name in settings.invertedBinaryHabits
            )
        }
    }
}
