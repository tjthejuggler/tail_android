package com.example.tail

import com.example.tail.data.effectiveMinutesEnabled
import com.example.tail.ui.timer.COUNTDOWN_MAX_SECONDS
import com.example.tail.ui.timer.HabitCountdownRun
import com.example.tail.ui.timer.CountdownClockFields
import com.example.tail.ui.timer.countdownFieldsOf
import com.example.tail.ui.timer.countdownIsFinished
import com.example.tail.ui.timer.countdownRecordedMinutes
import com.example.tail.ui.timer.countdownRemainingMillis
import com.example.tail.ui.timer.countdownSecondsOf
import com.example.tail.ui.timer.formatCountdownRemaining
import com.example.tail.ui.timer.withCountdownType
import com.example.tail.ui.timer.withStopwatchType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the pure logic behind the per-habit "Habit Timer"
 * (countdown) type — [`CountdownTimerLogic.kt`](app/src/main/java/com/example/tail/ui/timer/CountdownTimerLogic.kt):
 * the hours / minutes / seconds length input, the wall-clock countdown
 * arithmetic (remaining time is derived from the end timestamp, never from
 * ticks), the recorded whole minutes and the mutual exclusion with the
 * "Habit Stopwatch" type.
 */
class HabitCountdownTimerLogicTest {

    private val second = 1_000L
    private val minute = 60 * second

    // ── hours / minutes / seconds inputs ────────────────────────────────────

    @Test
    fun `the three clock fields add up to one length in seconds`() {
        assertEquals(1_505, countdownSecondsOf("0", "25", "5"))
        assertEquals(1_505, countdownSecondsOf("", "25", "5")) // blank hours count as 0
        assertEquals(3 * 3600, countdownSecondsOf("3", "", ""))
        assertEquals(7, countdownSecondsOf(null, null, "7"))
        assertEquals(90, countdownSecondsOf("0", "1", "30"))
        assertEquals(COUNTDOWN_MAX_SECONDS, countdownSecondsOf("99", "59", "59"))
        // Surrounding spaces are tolerated.
        assertEquals(1_505, countdownSecondsOf(" 0 ", "25 ", " 5"))
    }

    @Test
    fun `a length needs at least one second and clock-valid fields`() {
        assertNull(countdownSecondsOf("", "", ""))
        assertNull(countdownSecondsOf("0", "0", "0"))
        assertNull(countdownSecondsOf("0", "60", "0")) // minutes are 0–59
        assertNull(countdownSecondsOf("0", "0", "60")) // seconds are 0–59
        assertNull(countdownSecondsOf("100", "0", "0")) // hours are 0–99
        assertNull(countdownSecondsOf("1.5", "0", "0"))
        assertNull(countdownSecondsOf("-1", "0", "0"))
        assertNull(countdownSecondsOf("abc", "0", "0"))
        assertNull(countdownSecondsOf("1h", "0", "0"))
    }

    @Test
    fun `a stored length splits back into the three clock fields`() {
        assertEquals(CountdownClockFields(0, 25, 5), countdownFieldsOf(1_505))
        assertEquals(CountdownClockFields(1, 0, 0), countdownFieldsOf(3_600))
        assertEquals(CountdownClockFields(1, 30, 0), countdownFieldsOf(5_400))
        assertEquals(CountdownClockFields(99, 59, 59), countdownFieldsOf(COUNTDOWN_MAX_SECONDS))
        // Round trip: fields → seconds → fields.
        val fields = countdownFieldsOf(1_505)
        assertEquals(1_505, countdownSecondsOf(fields.hours.toString(), fields.minutes.toString(), fields.seconds.toString()))
    }

    @Test
    fun `a completed countdown records its length rounded to whole minutes like a stopwatch stop`() {
        assertEquals(25, countdownRecordedMinutes(25 * 60))
        assertEquals(1, countdownRecordedMinutes(30))       // 0:30 rounds up
        assertEquals(0, countdownRecordedMinutes(29))       // under half a minute records nothing
        assertEquals(2, countdownRecordedMinutes(90))       // 1:30 rounds up
        assertEquals(90, countdownRecordedMinutes(90 * 60))
    }

    // ── remaining time from the wall-clock end ──────────────────────────────

    @Test
    fun `remaining time is the distance to the end timestamp`() {
        assertEquals(10 * minute, countdownRemainingMillis(endAtMillis = 30 * minute, nowMillis = 20 * minute))
        assertEquals(0L, countdownRemainingMillis(endAtMillis = 30 * minute, nowMillis = 30 * minute))
    }

    @Test
    fun `remaining time never goes negative once the end has passed`() {
        assertEquals(0L, countdownRemainingMillis(endAtMillis = 30 * minute, nowMillis = 45 * minute))
        assertEquals(0L, countdownRemainingMillis(endAtMillis = 30 * minute, nowMillis = Long.MAX_VALUE))
    }

    @Test
    fun `a countdown is finished at, and only at or after, its end`() {
        assertFalse(countdownIsFinished(endAtMillis = 1_000L, nowMillis = 999L))
        assertTrue(countdownIsFinished(endAtMillis = 1_000L, nowMillis = 1_000L))
        assertTrue(countdownIsFinished(endAtMillis = 1_000L, nowMillis = 1_001L))
    }

    @Test
    fun `a started run ends at start plus the full length`() {
        val run = HabitCountdownRun.starting("Reading", 25 * 60, nowMillis = 1_000_000L)
        assertNotNull(run)
        run!!
        assertEquals("Reading", run.habit)
        assertEquals(25 * 60, run.lengthSeconds)
        assertEquals(1_000_000L + 25 * minute, run.endAtMillis)
        // The whole length is left at the start, however late the first tick is.
        assertEquals(25 * minute, run.remainingMillis(nowMillis = 1_000_000L))
        assertEquals(24 * minute, run.remainingMillis(nowMillis = 1_000_000L + 1 * minute))
        // A delayed tick (doze) can only observe the end, never move it.
        assertTrue(run.isFinished(nowMillis = 1_000_000L + 25 * minute + 60 * minute))
        assertEquals(0L, run.remainingMillis(nowMillis = 1_000_000L + 25 * minute + 60 * minute))
    }

    @Test
    fun `a run can be one second long but not zero, negative, over the maximum or nameless`() {
        assertNotNull(HabitCountdownRun.starting("Reading", 1, nowMillis = 0L))
        assertNotNull(HabitCountdownRun.starting("Reading", COUNTDOWN_MAX_SECONDS, nowMillis = 0L))
        assertNull(HabitCountdownRun.starting("Reading", 0, nowMillis = 0L))
        assertNull(HabitCountdownRun.starting("Reading", -5, nowMillis = 0L))
        assertNull(HabitCountdownRun.starting("Reading", COUNTDOWN_MAX_SECONDS + 1, nowMillis = 0L))
        assertNull(HabitCountdownRun.starting("  ", 25, nowMillis = 0L))
    }

    // ── m:ss / h:mm:ss display ──────────────────────────────────────────────

    @Test
    fun `remaining time renders as m_ss under an hour and h_mm_ss from one hour`() {
        assertEquals("25:00", formatCountdownRemaining(25 * minute))
        assertEquals("0:05", formatCountdownRemaining(5 * second))
        assertEquals("0:59", formatCountdownRemaining(59 * second))
        assertEquals("1:00", formatCountdownRemaining(60 * second))
        assertEquals("59:59", formatCountdownRemaining(60 * minute - second))
        assertEquals("1:00:00", formatCountdownRemaining(60 * minute))
        assertEquals("1:30:00", formatCountdownRemaining(90 * minute))
    }

    @Test
    fun `seconds round up so a fresh timer shows its full length and zero only at the end`() {
        // One millisecond in, a 25-minute timer still reads 25:00 — not 24:59.
        assertEquals("25:00", formatCountdownRemaining(25 * minute - 1L))
        assertEquals("25:00", formatCountdownRemaining(25 * minute - 999L))
        assertEquals("24:59", formatCountdownRemaining(25 * minute - 1_000L))
        // A fresh 60-minute timer is exactly one hour, not 59:59.
        assertEquals("1:00:00", formatCountdownRemaining(60 * minute - 1L))
    }

    @Test
    fun `zero, negative and past-the-end remaining time all render as 0_00`() {
        assertEquals("0:00", formatCountdownRemaining(0L))
        assertEquals("0:00", formatCountdownRemaining(-1L))
        assertEquals("0:00", formatCountdownRemaining(Long.MIN_VALUE))
    }

    // ── mutual exclusion of the two tap-timer types ─────────────────────────

    @Test
    fun `enabling the countdown turns the stopwatch of the same habit off`() {
        val out = withCountdownType(
            stopwatch = setOf("Reading", "Chess"),
            countdown = setOf("Meditations"),
            habit = "Reading",
            enabled = true
        )
        assertEquals(setOf("Chess"), out.stopwatch)
        assertEquals(setOf("Meditations", "Reading"), out.countdown)
    }

    @Test
    fun `enabling the stopwatch turns the countdown of the same habit off`() {
        val out = withStopwatchType(
            stopwatch = setOf("Chess"),
            countdown = setOf("Reading", "Meditations"),
            habit = "Reading",
            enabled = true
        )
        assertEquals(setOf("Chess", "Reading"), out.stopwatch)
        assertEquals(setOf("Meditations"), out.countdown)
    }

    @Test
    fun `disabling either type leaves the other untouched`() {
        val off = withCountdownType(
            stopwatch = setOf("Chess"), countdown = setOf("Reading"), habit = "Reading", enabled = false
        )
        assertEquals(setOf("Chess"), off.stopwatch)
        assertEquals(emptySet<String>(), off.countdown)

        val swOff = withStopwatchType(
            stopwatch = setOf("Reading"), countdown = setOf("Meditations"), habit = "Reading", enabled = false
        )
        assertEquals(emptySet<String>(), swOff.stopwatch)
        assertEquals(setOf("Meditations"), swOff.countdown)
    }

    @Test
    fun `toggles only ever touch the one habit they are called for`() {
        val twice = withCountdownType(
            stopwatch = emptySet(), countdown = setOf("Reading", "Meditations"), habit = "Reading", enabled = true
        )
        assertEquals(setOf("Reading", "Meditations"), twice.countdown)
        val removed = withCountdownType(
            stopwatch = emptySet(), countdown = setOf("Reading", "Meditations"), habit = "Reading", enabled = false
        )
        assertEquals(setOf("Meditations"), removed.countdown)
        val absent = withStopwatchType(
            stopwatch = setOf("Chess"), countdown = setOf("Meditations"), habit = "Reading", enabled = false
        )
        assertEquals(setOf("Chess"), absent.stopwatch)
        assertEquals(setOf("Meditations"), absent.countdown)
    }

    // ── minutes invariant (parity with the stopwatch) ───────────────────────

    @Test
    fun `a countdown habit always has its minutes value`() {
        assertTrue(
            effectiveMinutesEnabled(
                habitName = "Reading", minutesEnabledHabits = emptySet(), pcWidgetHabits = emptySet(),
                widgetTriggerHabits = emptySet(), mediaHabits = emptySet(), movieBridgeHabits = emptySet(),
                minutesPrimaryHabits = emptySet(), maxOneHabits = emptySet(), habitTimerHabits = emptySet(),
                habitCountdownHabits = setOf("Reading")
            )
        )
        assertFalse(
            effectiveMinutesEnabled(
                habitName = "Reading", minutesEnabledHabits = emptySet(), pcWidgetHabits = emptySet(),
                widgetTriggerHabits = emptySet(), mediaHabits = emptySet(), movieBridgeHabits = emptySet(),
                minutesPrimaryHabits = emptySet(), maxOneHabits = emptySet(), habitTimerHabits = emptySet(),
                habitCountdownHabits = setOf("Meditations")
            )
        )
    }
}
