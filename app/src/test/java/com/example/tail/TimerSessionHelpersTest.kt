package com.example.tail

import com.example.tail.widget.parseTimerSessionEndTime
import com.example.tail.widget.timerSessionStamp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Tests for the timer-session dialog's pure helpers (the "minutes + end
 * time" review every timer habit uses — see TimerSessionWriter.kt):
 *  - [timerSessionStamp]: the wheel's (hour, minute) → "HH:mm:ss" store stamp;
 *  - [parseTimerSessionEndTime]: a bubble-passed "HH:mm" end time → wheel
 *    prefill values, clamped/fallback-safe for malformed input.
 */
class TimerSessionHelpersTest {

    // ── timerSessionStamp ─────────────────────────────────────────────────

    @Test
    fun `stamp pads hour and minute and zeroes seconds`() {
        assertEquals("09:05:00", timerSessionStamp(9, 5))
        assertEquals("23:59:00", timerSessionStamp(23, 59))
        assertEquals("00:00:00", timerSessionStamp(0, 0))
    }

    @Test
    fun `stamp matches the format the timestamp store parses`() {
        // The store keys stamps as "HH:mm:ss"; a malformed stamp would
        // surface as a phantom card in the timestamp editor.
        val stamp = timerSessionStamp(14, 30)
        assertEquals(8, stamp.length)
        assertEquals(':', stamp[2])
        assertEquals(':', stamp[5])
    }

    // ── parseTimerSessionEndTime ──────────────────────────────────────────

    @Test
    fun `parses hour colon minute end time`() {
        assertEquals(14 to 30, parseTimerSessionEndTime("14:30"))
    }

    @Test
    fun `parses full-stamp end time ignoring seconds`() {
        // The bubble may pass a full stamp; seconds are not wheel-editable.
        assertEquals(9 to 7, parseTimerSessionEndTime("09:07:45"))
    }

    @Test
    fun `clamps out-of-range hour and minute`() {
        assertEquals(23 to 59, parseTimerSessionEndTime("99:99"))
    }

    @Test
    fun `falls back to noon for null or malformed input`() {
        assertEquals(12 to 0, parseTimerSessionEndTime(null))
        assertEquals(12 to 0, parseTimerSessionEndTime(""))
        assertEquals(12 to 0, parseTimerSessionEndTime("nope"))
    }

    @Test
    fun `minute falls back to zero when only the hour parses`() {
        assertEquals(8 to 0, parseTimerSessionEndTime("08"))
    }

    @Test
    fun `round trip stamp then parse keeps the wheel values`() {
        val stamp = timerSessionStamp(6, 45)
        assertEquals(6 to 45, parseTimerSessionEndTime(stamp))
    }
}
