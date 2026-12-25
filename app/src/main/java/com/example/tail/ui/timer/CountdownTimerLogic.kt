package com.example.tail.ui.timer

import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Pure, JVM-testable logic for the per-habit "Habit Timer" type — the
 * COUNTDOWN sibling of "Habit Stopwatch" ([com.example.tail.data.AppSettings.habitCountdownHabits]).
 *
 * Contains the clock-style length input (hours / minutes / seconds), the
 * wall-clock countdown arithmetic used by the floating bubble, and the mutual
 * exclusion of the two tap-timer types. No Android / Compose imports on
 * purpose: this file is compiled and tested against the plain JVM
 * (`app/src/test/java/com/example/tail/HabitCountdownTimerLogicTest.kt`).
 *
 * The length is stored in SECONDS ([com.example.tail.data.AppSettings.habitCountdownSeconds]).
 */

/** Longest countdown the inputs accept: 99:59:59 (two digits in the hours field). */
const val COUNTDOWN_MAX_SECONDS: Int = 99 * 3600 + 59 * 60 + 59

/**
 * Total length in seconds of the three clock-style inputs, or null when a
 * field is not a whole number, is outside its clock range (hours 0–99,
 * minutes and seconds 0–59), or when all three are zero — the caller keeps
 * its Start / apply action disabled for those. Blank fields count as 0.
 */
fun countdownSecondsOf(hours: String?, minutes: String?, seconds: String?): Int? {
    fun field(raw: String?, max: Int): Int? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return 0
        return text.toIntOrNull()?.takeIf { it in 0..max }
    }
    val h = field(hours, 99) ?: return null
    val m = field(minutes, 59) ?: return null
    val s = field(seconds, 59) ?: return null
    return (h * 3600 + m * 60 + s).takeIf { it > 0 }
}

/**
 * Exact length of the built-in countdown alert (`res/raw/skibidi_alert.mp3`),
 * measured with ffprobe. 1 minute of timer = this much of the MP3.
 */
const val COUNTDOWN_ALERT_CLIP_MILLIS: Double = 1664.059

/**
 * How much of an MP3 plays from its start at the end of a countdown of
 * [lengthSeconds]: directly proportional — a 1-minute timer plays exactly the
 * length of the built-in alert, 10 minutes ten times that, 30 seconds half.
 */
fun countdownMp3PlayMillis(lengthSeconds: Int): Long =
    (lengthSeconds / 60.0 * COUNTDOWN_ALERT_CLIP_MILLIS).roundToLong()

/** The three clock fields of a length in seconds, for filling the inputs. */
data class CountdownClockFields(val hours: Int, val minutes: Int, val seconds: Int)

fun countdownFieldsOf(totalSeconds: Int): CountdownClockFields = CountdownClockFields(
    hours = totalSeconds / 3600,
    minutes = (totalSeconds % 3600) / 60,
    seconds = totalSeconds % 60
)

/**
 * Whole minutes a completed countdown of [lengthSeconds] records. The habit
 * database stores whole minutes, so the length is rounded to the nearest one
 * exactly like every stopwatch stop (WidgetTimerStore.roundMillisToMinutes):
 * 0:30 records 1 minute, 1:30 records 2.
 */
fun countdownRecordedMinutes(lengthSeconds: Int): Int = (lengthSeconds / 60.0).roundToInt()

/** Milliseconds left until the wall-clock end [endAtMillis], never below zero. */
fun countdownRemainingMillis(endAtMillis: Long, nowMillis: Long): Long =
    (endAtMillis - nowMillis).coerceAtLeast(0L)

/** True once the wall clock has reached (or passed) the countdown's end. */
fun countdownIsFinished(endAtMillis: Long, nowMillis: Long): Boolean =
    nowMillis >= endAtMillis

/**
 * Formats a remaining-millis value like the stopwatch chip's elapsed time
 * (WidgetTimerStore.formatElapsed): "m:ss" under an hour, "h:mm:ss" from one
 * hour up. Seconds are rounded UP so a freshly started 25-minute timer reads
 * "25:00" (not "24:59") and "0:00" is only shown once the end has actually
 * been reached.
 */
fun formatCountdownRemaining(remainingMillis: Long): String {
    val left = remainingMillis.coerceAtLeast(0L)
    // Ceiling division (no "+ 999" trick: that would overflow near Long.MAX_VALUE).
    val totalSeconds = left / 1000L + if (left % 1000L != 0L) 1L else 0L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/**
 * One live countdown: the habit it times, the FULL length in seconds — what
 * a completion records — and the wall-clock instant it ends. The remaining
 * time is always derived from [endAtMillis], never from accumulated ticks,
 * so a delayed tick or a suspended process can make the completion LATE but
 * never change what gets recorded.
 */
data class HabitCountdownRun(
    val habit: String,
    val lengthSeconds: Int,
    val endAtMillis: Long
) {
    fun remainingMillis(nowMillis: Long): Long = countdownRemainingMillis(endAtMillis, nowMillis)

    fun isFinished(nowMillis: Long): Boolean = countdownIsFinished(endAtMillis, nowMillis)

    companion object {
        /**
         * A countdown of [lengthSeconds] starting "now" ([nowMillis]); null
         * when the length is outside 1..[COUNTDOWN_MAX_SECONDS] — such a
         * countdown cannot exist (the bubble then simply runs as a stopwatch).
         */
        fun starting(habit: String, lengthSeconds: Int, nowMillis: Long): HabitCountdownRun? {
            if (habit.isBlank() || lengthSeconds !in 1..COUNTDOWN_MAX_SECONDS) return null
            return HabitCountdownRun(habit, lengthSeconds, nowMillis + lengthSeconds * 1_000L)
        }
    }
}

/**
 * The two per-habit tap-timer types (sets of habit names). They are
 * MUTUALLY EXCLUSIVE per habit: [com.example.tail.data.AppSettings.habitTimerHabits]
 * is the stopwatch (legacy "timer" name), `countdown` is the "Habit Timer".
 */
data class HabitTapTimerTypes(
    val stopwatch: Set<String>,
    val countdown: Set<String>
)

/**
 * Sets after turning the Habit STOPWATCH type of [habit] [enabled]: enabling
 * it turns the habit's countdown type OFF (they cannot both own the tap);
 * disabling it leaves the countdown set untouched.
 */
fun withStopwatchType(
    stopwatch: Set<String>,
    countdown: Set<String>,
    habit: String,
    enabled: Boolean
): HabitTapTimerTypes = HabitTapTimerTypes(
    stopwatch = if (enabled) stopwatch + habit else stopwatch - habit,
    countdown = if (enabled) countdown - habit else countdown
)

/**
 * Sets after turning the Habit TIMER (countdown) type of [habit] [enabled]:
 * enabling it turns the habit's stopwatch type OFF; disabling it leaves the
 * stopwatch set untouched. Mirror of [withStopwatchType].
 */
fun withCountdownType(
    stopwatch: Set<String>,
    countdown: Set<String>,
    habit: String,
    enabled: Boolean
): HabitTapTimerTypes = HabitTapTimerTypes(
    stopwatch = if (enabled) stopwatch - habit else stopwatch,
    countdown = if (enabled) countdown + habit else countdown - habit
)
