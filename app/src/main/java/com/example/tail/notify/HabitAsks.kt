package com.example.tail.notify

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.tail.data.movie.BridgeMovie
import com.example.tail.data.HabitNotification
import com.example.tail.data.HabitTimestampRepository
import com.example.tail.data.HabitsRepository
import com.example.tail.data.NotificationStore
import com.example.tail.data.movie.MovieCacheStore
import com.example.tail.data.movie.OmdbService
import com.example.tail.data.SettingsRepository
import com.example.tail.data.TextInputRepository
import com.example.tail.data.HabitIncrementBus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalTime

private const val TAG = "HabitAsks"

/**
 * Shared logic for the habit-ask notification system, used by both the
 * background receivers (system-notification answers, scheduled alarms) and
 * the in-app catch-up path in [com.example.tail.ui.viewmodel.HabitViewModel].
 */
object HabitAsks {

    /** Ask id for a movie ask, embedding the existing handled-marker. */
    fun movieAskId(marker: String): String = "movie:$marker"

    /**
     * Posts an informational notice into the notification system (in-app
     * center + system notification). Unlike asks it has no Yes/No effect —
     * acknowledging it just removes it everywhere. Used for things the user
     * must not miss, e.g. quick-capture failures that previously disappeared
     * with a transient toast.
     *
     * @param id Stable unique id; a duplicate id is not re-added (no-op).
     * @param title Headline, e.g. "📸 Quick capture failed".
     * @param message Body text explaining what failed.
     * @param habitLabel Small label shown in the center (defaults to "Notice").
     */
    suspend fun postInfo(
        appContext: Context,
        id: String,
        title: String,
        message: String,
        habitLabel: String = "Notice"
    ): HabitNotification {
        val notice = HabitNotification(
            id = id,
            habitName = habitLabel,
            type = HabitNotification.TYPE_INFO,
            title = title,
            question = message,
            createdAtMillis = System.currentTimeMillis()
        )
        NotificationStore(appContext).add(notice)
        HabitNotifier.postAsk(appContext, notice)
        Log.i(TAG, "Posted info notification '$id': $title")
        return notice
    }

    /**
     * Fires the scheduled daily ask for [habitName]: creates the store record,
     * posts the system notification and marks the habit as fired today.
     * Skips (returns null) when this habit already fired today — this is what
     * keeps alarms, boot catch-up and app-open catch-up from double-asking.
     *
     * Also skips max-1 habits that are already incremented today: "Yes" would
     * be capped away by [applyAnswer] and "No" changes nothing, so the ask is
     * moot. The schedule is still marked as fired so catch-up paths don't
     * re-check (and re-load the habits file) for the rest of the day.
     */
    suspend fun fireScheduledAsk(
        appContext: Context,
        habitName: String,
        nowMillis: Long = System.currentTimeMillis()
    ): HabitNotification? {
        val store = NotificationStore(appContext)
        val today = LocalDate.now().toString()
        val lastFired = store.scheduleLastFired()[habitName]
        if (lastFired == today) return null

        val settings = SettingsRepository(appContext).settingsFlow.first()
        if (habitName in settings.maxOneHabits && settings.fileUri.isNotEmpty()) {
            val todayCount = HabitsRepository()
                .loadDatabase(Uri.parse(settings.fileUri), appContext)
                .get(habitName)?.get(today) ?: 0
            if (todayCount >= 1) {
                store.setScheduleFired(habitName, today)
                Log.i(TAG, "Skipping scheduled ask for '$habitName' — already at max 1 today")
                return null
            }
        }

        store.setScheduleFired(habitName, today)
        val ask = HabitNotification(
            id = HabitNotification.scheduleId(habitName, today),
            habitName = habitName,
            type = HabitNotification.TYPE_SCHEDULE,
            title = habitName,
            question = "Did you do \"$habitName\"?",
            createdAtMillis = nowMillis
        )
        store.add(ask)
        HabitNotifier.postAsk(appContext, ask)
        Log.i(TAG, "Fired scheduled ask for '$habitName'")
        return ask
    }

    /**
     * Applies the effect of answering [ask] from a background context
     * (system-notification action). The caller is responsible for cancelling
     * the system notification, and must only remove the record from the store
     * when this returns true (see [NotificationActionReceiver]).
     *
     * - Movie + Yes  → appends the title as a text entry at the stored entry
     *   time AND increments the habit count (with retry — see below)
     * - Movie + No   → nothing (marker still persisted so it is never re-asked)
     * - Schedule + Yes → increments the ask day's count by 1 (respecting max-1)
     * - Schedule + No  → nothing
     *
     * DATE SEMANTICS: an ask is about the event's day, not the day it happens
     * to be answered. Movies carry their watch day in the payload (a movie
     * started late yesterday and confirmed this morning must land on
     * yesterday); scheduled asks belong to the day embedded in their id
     * (an alarm fired at 23:50 but answered at 00:10 counts for the firing
     * day). Asks without any embedded day fall back to today.
     *
     * ROBUSTNESS: the SAF-backed habits/text files can transiently fail to
     * load or write (provider busy, sync in flight). Both effects are
     * therefore retried with backoff and VERIFIED by reading the file back —
     * a write that neither threw nor landed is treated as a failure. The
     * handled marker is only persisted once the movie is fully logged, so a
     * half-applied answer can be retried instead of being silently dropped.
     *
     * @return true when the ask is fully resolved and its store record can be
     *   removed; false when the effect failed and the ask must stay so the
     *   user can answer it again (the caller re-posts the notification).
     */
    suspend fun applyAnswer(appContext: Context, ask: HabitNotification, yes: Boolean): Boolean {
        // Informational notices carry no effect — the caller removes the
        // record and cancels the system notification (dismiss-everywhere).
        if (ask.type == HabitNotification.TYPE_INFO) return true
        if (ask.type == HabitNotification.TYPE_MISSED || ask.type == HabitNotification.TYPE_DEADLINE) {
            return answerMissed(appContext, ask, yes)
        }
        val settingsRepo = SettingsRepository(appContext)
        if (ask.type == HabitNotification.TYPE_MOVIE) {
            val marker = ask.id.removePrefix("movie:")
            /** Persists the handled marker so the movie is never re-asked. */
            suspend fun markHandled() {
                try {
                    val handled = settingsRepo.getMoviePromptHandled()
                    settingsRepo.saveMoviePromptHandled(handled + marker)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to save movie handled marker: ${e.message}")
                }
            }
            if (!yes) {
                markHandled()
                return true
            }
            val settings = settingsRepo.settingsFlow.first()
            // Internal-first: no external file needed — null URI means internal-only.
            val uriStr = settings.textInputFileUris[ask.habitName]
            val (payloadTime, payloadMinutesRaw) = HabitNotification.parseMoviePayload(ask.payload)
            // The payload length is baked at DETECTION time, when the movie
            // had just started and the bridge often reports 0 watched minutes.
            // Resolve the CURRENT watched length from the phone-local cache
            // (kept fresh by the background sync worker) so a system-shade
            // "Yes" — which has no length editor — still auto-sets the
            // actually-watched minutes.
            val payloadMinutes = resolveMovieMinutes(appContext, ask.title, payloadMinutesRaw)
            val time = payloadTime?.let { parseTime(it) } ?: LocalTime.now()
            // The movie's watch day: embedded in the payload when the ask was
            // created, falling back to the id's marker day (legacy asks), then
            // today. A movie watched yesterday but confirmed today must land
            // on YESTERDAY.
            val watchDay = HabitNotification.movieAskWatchDay(ask.id, ask.payload)
                ?: LocalDate.now()
            // Carry the watch length onto the logged entry so the minutes
            // slot fills from the annotation at the next sync.
            val text = if (payloadMinutes > 0) "${ask.title} ($payloadMinutes min)" else ask.title
            val entryUri = TextInputRepository.textUriOrNull(uriStr)
            var entryLogged = false
            var lastEntryError: Exception? = null
            for (attempt in 1..ANSWER_RETRY_ATTEMPTS) {
                try {
                    TextInputRepository().appendTextEntry(
                        entryUri, appContext, text, watchDay, time, ask.habitName
                    )
                    // Verify: the entry must actually be on disk — a silently
                    // dropped SAF write must not count as logged. Verified on
                    // the WATCH day, where the entry was just written.
                    val dayPrefix = watchDay.toString()
                    val onDisk = TextInputRepository()
                        .loadTextLog(entryUri, appContext, ask.habitName)
                        .filterKeys { it.startsWith(dayPrefix) }
                        .values.map { OmdbService.parseTitle(it).cacheKey }
                    if (OmdbService.parseTitle(text).cacheKey in onDisk) {
                        entryLogged = true
                        break
                    }
                    Log.w(TAG, "Movie entry verify failed (attempt $attempt) — write did not land")
                } catch (e: Exception) {
                    lastEntryError = e
                    Log.e(TAG, "Failed to log movie answer (attempt $attempt): ${e.message}", e)
                }
                if (attempt < ANSWER_RETRY_ATTEMPTS) delay(ANSWER_RETRY_BACKOFF_MS shl (attempt - 1))
            }
            if (!entryLogged) {
                // Nothing was logged — keep the ask so the user can answer it
                // again later; do NOT mark handled or we lose the movie.
                Log.e(TAG, "Movie entry failed after $ANSWER_RETRY_ATTEMPTS attempts — keeping ask", lastEntryError)
                return false
            }
            Log.i(TAG, "Logged movie '${ask.title}' for '${ask.habitName}' from system notification")

            // Mirror the in-app confirm path (HabitViewModel.saveTextEntry):
            // a confirmed movie also increments the habit count so the day
            // registers as watched, records the increment timestamp and
            // notifies any running UI. IMDb rating/runtime enrichment can be
            // filled in afterwards via the IMDb backlog buttons in settings.
            val habitsUriStr = settings.fileUri
            if (habitsUriStr.isEmpty()) {
                Log.w(TAG, "No habits file URI configured — cannot increment '${ask.habitName}'")
                postInfo(
                    appContext, "movie-inc-failed:${ask.id}",
                    "🎬 Movie logged, habit not incremented",
                    "'${ask.title}' was logged but the habit '${ask.habitName}' could not " +
                        "be incremented — no habits file is configured. Increment it manually.",
                    ask.habitName
                )
                markHandled()
                return true
            }
            val habitsUri = Uri.parse(habitsUriStr)
            // Respect the "max 1" cap: skip when already done on the WATCH day.
            if (ask.habitName in settings.maxOneHabits) {
                val db = HabitsRepository().loadDatabase(habitsUri, appContext)
                val watchDayCount = db[ask.habitName]?.get(watchDay.toString()) ?: 0
                if (watchDayCount >= 1) {
                    Log.i(TAG, "Skipping movie increment for '${ask.habitName}' — already at max 1 on $watchDay")
                    markHandled()
                    return true
                }
            }
            val incremented = incrementHabitVerified(habitsUri, appContext, ask.habitName, watchDay)
            if (incremented) {
                HabitIncrementBus.emit(ask.habitName)
                try {
                    HabitTimestampRepository(appContext)
                        .addTimestamp(ask.habitName, watchDay, time.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")))
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to record timestamp for '${ask.habitName}': ${e.message}")
                }
                Log.i(TAG, "Incremented '${ask.habitName}' for confirmed movie on $watchDay")
                try {
                    com.example.tail.ipc.HabitIncrementAnnouncer.announce(appContext, ask.habitName, 1)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to announce increment for '${ask.habitName}': ${e.message}")
                }
                markHandled()
                return true
            }
            // The title IS logged, so re-asking would duplicate the text
            // entry — mark handled, but surface the missing increment loudly
            // instead of silently dropping it (the old behaviour).
            Log.e(TAG, "Increment for '${ask.habitName}' failed after $ANSWER_RETRY_ATTEMPTS attempts")
            postInfo(
                appContext, "movie-inc-failed:${ask.id}",
                "🎬 Movie logged, habit not incremented",
                "'${ask.title}' was logged but incrementing '${ask.habitName}' failed " +
                    "repeatedly. Please increment it manually.",
                ask.habitName
            )
            markHandled()
            return true
        }

        if (!yes) return true
        val settings = settingsRepo.settingsFlow.first()
        val uriStr = settings.fileUri
        if (uriStr.isEmpty()) {
            Log.w(TAG, "No habits file URI configured — cannot increment '${ask.habitName}'")
            return true
        }
        val uri = Uri.parse(uriStr)
        val habitsRepo = HabitsRepository()
        // The ask belongs to the day its schedule fired (embedded in the id),
        // not the day the user gets around to answering it — an alarm fired
        // at 23:50 and answered at 00:10 counts for the FIRING day.
        val askDay = HabitNotification.scheduleDay(ask.id) ?: LocalDate.now()
        // Respect the "max 1" cap: skip when already done on the ask day.
        if (ask.habitName in settings.maxOneHabits) {
            val db = habitsRepo.loadDatabase(uri, appContext)
            val askDayCount = db[ask.habitName]?.get(askDay.toString()) ?: 0
            if (askDayCount >= 1) {
                Log.i(TAG, "Skipping answer increment for '${ask.habitName}' — already at max 1 on $askDay")
                return true
            }
        }
        if (!incrementHabitVerified(uri, appContext, ask.habitName, askDay)) {
            Log.e(TAG, "Schedule-answer increment for '${ask.habitName}' failed — keeping ask")
            return false
        }
        HabitIncrementBus.emit(ask.habitName)
        try {
            HabitTimestampRepository(appContext).addTimestamp(ask.habitName, askDay)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to record timestamp for '${ask.habitName}': ${e.message}")
        }
        Log.i(TAG, "Incremented '${ask.habitName}' from notification answer for $askDay")
        try {
            com.example.tail.ipc.HabitIncrementAnnouncer.announce(appContext, ask.habitName, 1)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to announce increment for '${ask.habitName}': ${e.message}")
        }
        return true
    }

    /**
     * Answers a missed-habit or not-done-by-this-time reminder from the
     * notification shade. "No"
     * only dismisses it (tomorrow's check posts a fresh one). "Yes" logs
     * the habit for today — the whole habit, or for the pill flavour the
     * pill named in the payload, mirrored into the raw text log and the
     * dose sidecar exactly like the in-app pill dialog.
     */
    private suspend fun answerMissed(
        appContext: Context,
        ask: HabitNotification,
        yes: Boolean
    ): Boolean {
        if (!yes) return true
        val settings = SettingsRepository(appContext).settingsFlow.first()
        val pill = ask.payload.takeIf { it.isNotBlank() }
        if (pill != null) {
            val uriStr = settings.textInputFileUris[ask.habitName]
            val entryUri = TextInputRepository.textUriOrNull(uriStr)
            val today = LocalDate.now()
            try {
                TextInputRepository().appendTextEntry(entryUri, appContext, pill, null, null, ask.habitName)
                val log = TextInputRepository().loadTextLog(entryUri, appContext, ask.habitName)
                val catalog = com.example.tail.data.PillLogParser.DEFAULT_CATALOG +
                    settings.pillCatalog.filterKeys {
                        it !in com.example.tail.data.PillLogParser.LEGACY_REMOVED_CATALOG_KEYS
                    }
                com.example.tail.data.PillDoseRepository().backfillFromTextLog(
                    appContext, ask.habitName, log, catalog
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to log pill '${ask.payload}' from reminder: ${e.message}", e)
                return false
            }
        }
        val uriStr = settings.fileUri
        if (uriStr.isEmpty()) {
            Log.w(TAG, "No habits file URI configured — cannot increment '${ask.habitName}'")
            return true
        }
        // A reminder is about NOW, unlike a scheduled ask (which belongs to
        // the day it fired): the answer always counts for today.
        val uri = Uri.parse(uriStr)
        if (ask.habitName in settings.maxOneHabits) {
            val todayCount = HabitsRepository().loadDatabase(uri, appContext)
                .get(ask.habitName)?.get(LocalDate.now().toString()) ?: 0
            if (todayCount >= 1) return true
        }
        if (!incrementHabitVerified(uri, appContext, ask.habitName)) {
            Log.e(TAG, "Missed-reminder increment for '${ask.habitName}' failed — keeping ask")
            return false
        }
        HabitIncrementBus.emit(ask.habitName)
        try {
            HabitTimestampRepository(appContext).addTimestamp(ask.habitName, LocalDate.now())
        } catch (e: Exception) {
            Log.w(TAG, "Failed to record timestamp for '${ask.habitName}': ${e.message}")
        }
        try {
            com.example.tail.ipc.HabitIncrementAnnouncer.announce(appContext, ask.habitName, 1)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to announce increment for '${ask.habitName}': ${e.message}")
        }
        Log.i(TAG, "Logged '${ask.habitName}' from missed reminder")
        return true
    }

    /** Retry attempts for notification-answer effects (text log / increment). */
    private const val ANSWER_RETRY_ATTEMPTS = 3

    /** Base backoff between retries; doubles each attempt (1 s, 2 s, …). */
    private const val ANSWER_RETRY_BACKOFF_MS = 1000L

    /**
     * Increments [habitName]'s count on [date] with retries and read-back
     * verification: each attempt performs the atomic read-modify-write of
     * [HabitsRepository.incrementHabitForDate], then reloads the file and
     * confirms the count on [date] actually increased. Transient SAF failures
     * (which previously escaped as exceptions and silently lost the
     * increment) are retried with backoff instead.
     *
     * @return true when the increment is verified on disk.
     */
    private suspend fun incrementHabitVerified(
        uri: Uri,
        appContext: Context,
        habitName: String,
        date: LocalDate = LocalDate.now()
    ): Boolean {
        val repo = HabitsRepository()
        val dateStr = date.toString()
        for (attempt in 1..ANSWER_RETRY_ATTEMPTS) {
            try {
                val before = repo.loadDatabase(uri, appContext)[habitName]?.get(dateStr) ?: 0
                repo.incrementHabitForDate(uri, appContext, habitName, 1, date)
                val after = repo.loadDatabase(uri, appContext)[habitName]?.get(dateStr) ?: 0
                if (after > before) return true
                Log.w(TAG, "Increment verify failed for '$habitName' (attempt $attempt): " +
                    "before=$before after=$after — write did not land")
            } catch (e: Exception) {
                Log.e(TAG, "Increment attempt $attempt for '$habitName' failed: ${e.message}", e)
            }
            if (attempt < ANSWER_RETRY_ATTEMPTS) delay(ANSWER_RETRY_BACKOFF_MS shl (attempt - 1))
        }
        return false
    }

    private fun parseTime(hms: String): LocalTime? {
        return try {
            val parts = hms.split(":")
            LocalTime.of(
                parts.getOrNull(0)?.toIntOrNull() ?: return null,
                parts.getOrNull(1)?.toIntOrNull() ?: 0,
                parts.getOrNull(2)?.toIntOrNull() ?: 0
            )
        } catch (e: Exception) {
            null
        }
    }

    // ── Movie-ask detection (shared by app-open path and background sync) ────

    /** Max age (ms) of a desktop-detected movie before we stop asking about it. */
    const val MOVIE_PROMPT_MAX_AGE_MS = 48 * 60 * 60 * 1000L

    /**
     * Up to how many new asks one check may post. Bounded so a long unwatched
     * backlog (e.g. first sync after days away) cannot flood the notification
     * shade in a single pass; the rest are picked up by later checks.
     */
    const val MAX_NEW_ASKS_PER_CHECK = 5

    /**
     * Clock skew tolerated by [isMoviePromptRecent]: the desktop's clock can
     * be slightly ahead of the phone's, making a just-started movie look like
     * it starts "in the future" (negative age). Anything within this window
     * still counts as recent.
     */
    private val CLOCK_SKEW_TOLERANCE_MS = 10 * 60 * 1000L

    /**
     * Stable marker identifying a prompted movie ("title@watchDate"). Keyed on
     * the watch DAY (not lastWatched) because the desktop watcher can merge or
     * extend sessions of the same play, which shifts lastWatched — the day
     * never changes, so an answered movie is never re-asked.
     */
    fun moviePromptMarker(movie: BridgeMovie): String {
        val day = movie.date.ifBlank { movie.lastWatched.take(10) }
        return "${movie.title.trim().lowercase()}@$day"
    }

    /** True when the movie's most recent session started within the prompt window. */
    fun isMoviePromptRecent(
        movie: BridgeMovie,
        maxAgeMs: Long = MOVIE_PROMPT_MAX_AGE_MS
    ): Boolean {
        val lastStartUnix = movie.sessions.maxOfOrNull { it.startUnix }?.takeIf { it > 0 }
        if (lastStartUnix != null) {
            val ageMs = System.currentTimeMillis() - lastStartUnix * 1000L
            // Negative age down to the skew tolerance = desktop clock slightly
            // ahead; still a just-started/ongoing watch.
            return ageMs in -CLOCK_SKEW_TOLERANCE_MS..maxAgeMs
        }
        val parsed = try {
            java.time.LocalDateTime.parse(
                movie.lastWatched,
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            )
        } catch (e: Exception) { null }
        return parsed?.let {
            java.time.Duration.between(it, java.time.LocalDateTime.now()).toMillis()
                .let { age -> age in -CLOCK_SKEW_TOLERANCE_MS..maxAgeMs }
        } ?: true // unparseable → assume recent so the user still gets asked once
    }

    /**
     * Case/whitespace-insensitive title match against logged entry texts.
     * Compares parsed cache keys so entries carrying a "(N min)" length
     * annotation still match the bare suggested title.
     */
    fun titleLogged(title: String, entries: List<Pair<String, String>>): Boolean {
        val needle = OmdbService.parseTitle(title).cacheKey
        return entries.any { OmdbService.parseTitle(it.second).cacheKey == needle }
    }

    /** Entry time for a confirmed movie: its last start time today, else now. */
    fun moviePromptEntryTime(movie: BridgeMovie): LocalTime {
        val parsed = try {
            java.time.LocalDateTime.parse(
                movie.lastWatched,
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            )
        } catch (e: Exception) { null }
        return if (parsed != null && parsed.toLocalDate() == LocalDate.now()) {
            parsed.toLocalTime()
        } else {
            LocalTime.now()
        }
    }

    /**
     * The day a confirmed movie must be logged on: the movie's own watch day
     * (from the bridge's date field, falling back to the last session start's
     * day), NEVER the day the confirmation happens. A film started at 23:30
     * and confirmed the next morning lands on its watch day.
     */
    fun movieWatchDay(movie: BridgeMovie): LocalDate {
        movie.date.takeIf { it.isNotBlank() }?.let { day ->
            return parseDateOrNull(day) ?: LocalDate.now()
        }
        val parsed = try {
            java.time.LocalDateTime.parse(
                movie.lastWatched,
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            )
        } catch (e: Exception) { null }
        return parsed?.toLocalDate() ?: LocalDate.now()
    }

    /**
     * Time-of-day pre-fill for a movie added MANUALLY (habit tap → suggestion
     * dialog): the last session's start time when the movie was watched on
     * [forDate], else null so the dialog keeps its default time. Unlike
     * [moviePromptEntryTime] this never falls back to "now" — the manual
     * dialog's default time must not silently masquerade as a watch time.
     * The dialog wheel stays editable, so the pre-fill is only a starting
     * point.
     */
    fun movieSuggestionEntryTime(movie: BridgeMovie, forDate: LocalDate): LocalTime? {
        if (movieWatchDay(movie) != forDate) return null
        return movieWatchTimeOfDay(movie)
    }

    /**
     * The movie's last watch-session start as a time-of-day, regardless of
     * which day it falls on. Used when a movie is picked from the
     * recently-watched list in the manual increment dialog: the wheel is
     * pre-filled with when it was actually watched, even when the user is
     * logging it onto a different day than the bridge recorded.
     */
    fun movieWatchTimeOfDay(movie: BridgeMovie): LocalTime? {
        movie.sessions.maxByOrNull { it.startUnix }?.startUnix?.takeIf { it > 0 }?.let { unix ->
            return java.time.Instant.ofEpochSecond(unix)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalTime()
        }
        return try {
            java.time.LocalDateTime.parse(
                movie.lastWatched,
                java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            ).toLocalTime()
        } catch (e: Exception) { null }
    }

    /**
     * Scans [movies] (newest-first, as served by the bridge / kept in the
     * phone-local cache) for ones worth asking about, and registers an ask in
     * the notification system (in-app center + system notification) for EVERY
     * newly askable movie — not just the first. Shared by the app-open
     * catch-up path and the background bridge-sync worker ([TailCueSyncWorker]), so the "Watched
     * this?" notification can appear without the app being opened at all.
     *
     * A movie is askable when its most recent session started within the
     * prompt window, its handled marker is absent (never answered), no ask
     * for it is already waiting in the store, and its title is not already
     * logged for the habit on the watch day. Continuing past movies whose
     * ask already exists matters: several episodes are often watched before
     * the phone checks, and stopping at the first pending ask would starve
     * the older ones forever.
     *
     * @return The first movie an ask was newly posted for (the one the
     *   in-app flash should surface), or null when there is nothing to ask.
     */
    suspend fun checkAndPostMovieAsk(
        appContext: Context,
        habitName: String,
        movies: List<BridgeMovie>,
        maxAgeMs: Long = MOVIE_PROMPT_MAX_AGE_MS
    ): BridgeMovie? {
        if (movies.isEmpty()) return null
        val settingsRepo = SettingsRepository(appContext)
        val settings = try {
            settingsRepo.settingsFlow.first()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read settings for movie ask: ${e.message}")
            return null
        }
        val handled = try {
            settingsRepo.getMoviePromptHandled()
        } catch (e: Exception) {
            emptySet()
        }
        val store = NotificationStore(appContext)
        val pendingAskIds = try {
            store.notificationsFlow.first().map { it.id }.toSet()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read pending asks: ${e.message}")
            emptySet()
        }

        var firstPosted: BridgeMovie? = null
        var postedCount = 0
        for (movie in movies) {
            if (postedCount >= MAX_NEW_ASKS_PER_CHECK) break
            if (!isMoviePromptRecent(movie, maxAgeMs)) continue
            val marker = moviePromptMarker(movie)
            if (marker in handled) continue
            // An ask for this movie is already waiting to be answered —
            // skip it but keep scanning so other watched titles get theirs.
            if (movieAskId(marker) in pendingAskIds) continue
            // Skip titles already logged on the movie's own watch day (the
            // day the ask would log it on).
            val watchDay = parseDateOrNull(movie.date.ifBlank { movie.lastWatched.take(10) })
                ?: LocalDate.now()
            val dayEntries = loadDayTextEntries(settings, habitName, watchDay, appContext)
            if (titleLogged(movie.title, dayEntries)) continue

            val entryTime = moviePromptEntryTime(movie)
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
            val ask = HabitNotification(
                id = movieAskId(marker),
                habitName = habitName,
                type = HabitNotification.TYPE_MOVIE,
                title = movie.title,
                question = "Watched this?",
                createdAtMillis = System.currentTimeMillis(),
                // "HH:mm:ss|<minutes>|<yyyy-MM-dd>" — the length lets the
                // answer path annotate the entry so the minutes slot fills
                // automatically; the day makes a LATE answer (next morning)
                // land the movie on its watch day, not the answer day.
                payload = HabitNotification.moviePayload(
                    entryTime, movie.totalWatchMin ?: 0, watchDay.toString()
                )
            )
            store.add(ask)
            HabitNotifier.postAsk(appContext, ask)
            Log.i(TAG, "Posted movie ask '${movie.title}' for '$habitName'")
            if (firstPosted == null) firstPosted = movie
            postedCount++
        }
        return firstPosted
    }

    /**
     * The effective watch minutes for answering a movie ask: [payloadMinutes]
     * when the ask already carries a length, else the CURRENT length from the
     * phone-local movie cache (kept fresh by the background sync worker and
     * the app-open refresh). The ask payload's length is baked at DETECTION
     * time — the movie had often just started, so the bridge reported 0
     * watched minutes then; by answer time the cache holds the real total.
     * Matching is by parsed cache key so an annotated title still matches.
     */
    suspend fun resolveMovieMinutes(
        appContext: Context,
        title: String,
        payloadMinutes: Int
    ): Int {
        if (payloadMinutes > 0) return payloadMinutes
        return try {
            val key = OmdbService.parseTitle(title).cacheKey
            MovieCacheStore.load(appContext).movies
                .firstOrNull { OmdbService.parseTitle(it.title).cacheKey == key }
                ?.totalWatchMin?.takeIf { it > 0 } ?: 0
        } catch (e: Exception) {
            Log.w(TAG, "Failed to resolve movie minutes from cache: ${e.message}")
            0
        }
    }

    /**
     * Re-bakes a movie ask's payload length from the current movie cache when
     * the ask carries none (detected at movie start). Persists the update so
     * EVERY surface that later shows the ask — flash, bell center, system
     * shade — seeds its length wheel with the actually-watched minutes.
     * Returns the (possibly updated) ask; non-movie asks pass through.
     */
    suspend fun refreshMovieAskMinutes(
        appContext: Context,
        ask: HabitNotification
    ): HabitNotification {
        if (ask.type != HabitNotification.TYPE_MOVIE) return ask
        val (time, minutes) = HabitNotification.parseMoviePayload(ask.payload)
        if (minutes > 0) return ask
        val fresh = resolveMovieMinutes(appContext, ask.title, 0)
        if (fresh <= 0) return ask
        val day = HabitNotification.parseMoviePayloadDate(ask.payload)
        val updated = ask.copy(
            payload = HabitNotification.moviePayload(time ?: "", fresh, day)
        )
        try {
            NotificationStore(appContext).update(updated)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist refreshed movie minutes: ${e.message}")
        }
        Log.i(TAG, "Refreshed movie ask '${ask.title}' length to $fresh min from cache")
        return updated
    }

    private fun parseDateOrNull(dateStr: String): LocalDate? = try {
        LocalDate.parse(dateStr)
    } catch (e: Exception) {
        null
    }

    /** Text entries logged for [habitName] on [day], as (timestamp, text) pairs. */
    private suspend fun loadDayTextEntries(
        settings: com.example.tail.data.AppSettings,
        habitName: String,
        day: LocalDate,
        appContext: Context
    ): List<Pair<String, String>> {
        // Internal-first: no external file needed — null URI means internal-only.
        val uri = TextInputRepository.textUriOrNull(settings.textInputFileUris[habitName])
        return try {
            val prefix = day.toString()
            TextInputRepository()
                .loadTextLog(uri, appContext, habitName)
                .filterKeys { it.startsWith(prefix) }
                .map { (ts, text) -> ts to text }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load text entries for movie ask: ${e.message}")
            emptyList()
        }
    }
}
