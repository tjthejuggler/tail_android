package com.example.tail.widget

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.tail.data.HabitTimestampRepository
import com.example.tail.data.HabitsRepository
import com.example.tail.data.HabitIncrementBus
import com.example.tail.data.SettingsRepository
import com.example.tail.data.dateString
import com.example.tail.data.effectiveConditionalLinkValueKey
import com.example.tail.data.conditionalLinkStorageKey
import com.example.tail.data.conditionalTapFeedAmount
import com.example.tail.data.conditionalCappedFeedAmount
import com.example.tail.data.secondaryValueKey
import kotlinx.coroutines.flow.first
import java.time.LocalDate

/**
 * One completed timer session: [minutes] long, ended at [endTime]
 * ("HH:mm:ss") on [date]. The unit the timer-session dialog edits and the
 * persistence core below writes.
 */
data class TimerSession(
    val habitName: String,
    val minutes: Int,
    val date: LocalDate,
    val endTime: String
)

/** Formats an hour/minute pair as the "HH:mm:ss" stamp the stores use. */
fun timerSessionStamp(hour: Int, minute: Int): String =
    String.format(java.util.Locale.US, "%02d:%02d:00", hour, minute)

/**
 * Parses an "HH:mm" (or "HH:mm:ss") end time into (hour24, minute), with
 * sane fallbacks (hour → 12, minute → 0) for malformed input.
 */
fun parseTimerSessionEndTime(s: String?): Pair<Int, Int> {
    val parts = s?.split(":").orEmpty()
    val h = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 12
    val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
    return h to m
}

/**
 * Persistence core for a reviewed timer session — the ONE write path shared
 * by the floating-bubble stop ([FloatingBubbleService.writeMinutesToHabit])
 * and the in-app timer-session dialog confirm. Mirrors the manual-tap
 * semantics exactly (see FloatingBubbleService.writeMinutesToHabit):
 *
 *  1. VERIFIED + JOURNALED write of +[sessions] on the habit's own slot and
 *     +[minutes] on its first-class `minutes:<habit>` slot for [session.date]
 *     (throws when the session did not reach the file — no stamp is then
 *     recorded for a point that is not on disk).
 *  2. Conditional linked-habit feeds, computed from the source's count
 *     BEFORE the write (feed-max1 cap / feed-points divider delta).
 *  3. The session stamp at [session.endTime] in the timestamp store, with
 *     the session's minutes parked AT that stamp (timestamp editor / daily
 *     schedule show them). [sessions] = 0 records minutes only.
 *
 * @param announceUi Refresh the widgets / listeners when true (false for
 *        headless sweeps that must not touch UI).
 * @return the whole written database, or null when the configured habits
 *         file is missing (the session could not be saved).
 * @throws Exception when the verified write did not land — the caller must
 *         surface this and must NOT treat the session as recorded.
 */
suspend fun writeTimerSession(
    context: Context,
    session: TimerSession,
    sessions: Int,
    announceUi: Boolean = true
): com.example.tail.data.HabitsDatabase? {
    val settingsRepo = SettingsRepository(context.applicationContext)
    val habitsRepo = HabitsRepository()
    val settings = settingsRepo.settingsFlow.first()
    val uriStr = settings.fileUri
    if (uriStr.isEmpty()) return null

    val habit = session.habitName
    val minutes = session.minutes
    val date = session.date

    // Conditional feeds: capture the source's primary count BEFORE the
    // write — the linked-habit feed below needs it for the "feed max1" cap
    // (first increment of the day) and the "feed points" divider delta
    // (points(before+amount) minus points(before)).
    var sourceCountBefore = -1
    if (sessions > 0 && habit in settings.conditionalHabits) {
        sourceCountBefore = habitsRepo.loadDatabase(Uri.parse(uriStr), context)[habit]
            ?.get(dateString(date)) ?: 0
    }

    val db = habitsRepo.incrementHabitWithMinutesForDate(
        Uri.parse(uriStr), context, habit, minutes, sessions, date,
        stamps = if (sessions > 0) listOf(session.endTime) else emptyList()
    )

    // Conditional linked habits — same semantics as the manual tap path: the
    // session count is the source delta ("feed points" sources send their
    // divider-applied POINTS delta, others the raw amount, with the
    // "feed max1" cap on Points targets). Minutes-only writes feed nothing.
    if (sourceCountBefore >= 0) {
        val linkedHabits = settings.conditionalLinkedHabits[habit] ?: emptySet()
        val dateStr = dateString(date)
        val feedPoints = habit in settings.conditionalFeedPointsHabits
        val sourceDivider = settings.habitDividers[habit] ?: 1
        for (linkedName in linkedHabits) {
            val valueKey = effectiveConditionalLinkValueKey(
                settings.conditionalLinkValues, settings.secondaryValueHabits,
                settings.chessComHabitLinks, habit, linkedName
            )
            val targetKey = conditionalLinkStorageKey(linkedName, valueKey)
            val linkAmount = settings.conditionalLinkAmounts[habit]?.get(linkedName) ?: 1
            val baseFeedAmount = conditionalTapFeedAmount(
                sourceCountBefore, sessions, feedPoints, sourceDivider, linkAmount
            )
            val feedAmount = if (
                targetKey == linkedName && habit in settings.conditionalFeedMaxOneHabits
            ) {
                conditionalCappedFeedAmount(sourceCountBefore, baseFeedAmount)
            } else baseFeedAmount
            if (feedAmount == 0) continue
            if (targetKey == linkedName && linkedName in settings.maxOneHabits) {
                val currentCount = db[linkedName]?.get(dateStr) ?: 0
                if (currentCount >= 1) {
                    Log.i("TimerSessionWriter", "Skipping linked increment for '$linkedName' — already at max 1")
                    continue
                }
            }
            habitsRepo.incrementHabitForDate(
                Uri.parse(uriStr), context, targetKey, feedAmount, date,
                stamps = if (targetKey == linkedName) listOf(session.endTime) else emptyList()
            )
            HabitIncrementBus.emit(linkedName)
            Log.i("TimerSessionWriter", "Incremented linked habit '$linkedName' (conditional on '$habit', feeds $valueKey +$feedAmount)")

            // Record the timestamp for the linked habit too — only reached
            // when the verified increment above did not throw.
            try {
                HabitTimestampRepository(context).addTimestamp(linkedName, date, session.endTime)
            } catch (e: Exception) {
                Log.w("TimerSessionWriter", "Failed to record timestamp for linked '$linkedName': ${e.message}")
            }
        }
    }

    // The session stamp with its minutes parked AT the stamp — same
    // convention as every timer-fed increment path. Reached only when the
    // verified write above did NOT throw: never a stamp without a point.
    try {
        val tsRepo = HabitTimestampRepository(context)
        if (sessions > 0) {
            tsRepo.addTimestamps(habit, sessions, date, session.endTime)
        }
        tsRepo.addMinutesAtTime(habit, date, session.endTime, minutes)
    } catch (e: Exception) {
        Log.w("TimerSessionWriter", "Failed to record timestamp for '$habit': ${e.message}")
    }

    if (announceUi) {
        // The save HAS landed here — everything below is UI refresh and must
        // never surface as "save failed".
        try {
            HabitIncrementBus.emit(habit)
            HabitListWidgetProvider.refreshAll(context)
        } catch (e: Exception) { /* UI-only — save already succeeded */ }
    }
    return db
}
