package com.example.tail

import com.example.tail.data.debug.DevFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale
import java.util.TimeZone

/**
 * How the dev popup says times, durations and paths. Run in UTC and English
 * so that neither the phone's zone nor the build machine's is assumed.
 */
class DevFormatTest {

    private lateinit var zone: TimeZone
    private lateinit var locale: Locale

    @Before
    fun utcEnglish() {
        zone = TimeZone.getDefault()
        locale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.US)
    }

    @After
    fun restore() {
        TimeZone.setDefault(zone)
        Locale.setDefault(locale)
    }

    /** A moment in December 2026 as epoch ms. The 22nd is a Tuesday. */
    private fun t(day: Int, hour: Int, minute: Int = 0, second: Int = 0): Long =
        LocalDateTime.of(2026, 12, day, hour, minute, second).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun `timestamps are written as the laptop writes them, UTC to the second`() {
        val at = t(22, 7, 20)
        assertEquals(1_797_924_000_000L, at)
        assertEquals("2026-12-22T07:20:00Z", DevFormat.isoTimestamp(at))
        assertEquals("2026-12-22T07:20:00Z", DevFormat.isoTimestamp(at + 999))          // truncated, not rounded
        for (epoch in listOf(0L, at, 1_900_000_000_000L)) {
            assertEquals(epoch / 1000 * 1000, DevFormat.parseIso(DevFormat.isoTimestamp(epoch)))
        }
    }

    @Test
    fun `a bridge timestamp is read whatever its offset, and unreadable ones are null`() {
        val at = t(22, 7, 20)
        assertEquals(at, DevFormat.parseIso("2026-12-22T07:20:00+00:00"))
        assertEquals(at, DevFormat.parseIso("2026-12-22T12:50:00+05:30"))
        assertEquals(at + 1000, DevFormat.parseIso("2026-12-22T07:20:01Z"))
        assertNull(DevFormat.parseIso("yesterday"))
        assertNull(DevFormat.parseIso(""))
        assertNull(DevFormat.parseIso(null))
    }

    @Test
    fun `durations`() {
        assertEquals("0s", DevFormat.elapsed(0))
        assertEquals("45s", DevFormat.elapsed(45))
        assertEquals("59s", DevFormat.elapsed(59))
        assertEquals("1m 00s", DevFormat.elapsed(60))
        assertEquals("4m 05s", DevFormat.elapsed(245))
        assertEquals("59m 59s", DevFormat.elapsed(3599))
        assertEquals("1h 00m", DevFormat.elapsed(3600))
        assertEquals("1h 02m", DevFormat.elapsed(3720))
        assertEquals("45h 17m", DevFormat.elapsed(45 * 3600 + 17 * 60 + 59))
    }

    @Test
    fun `clock and date`() {
        assertEquals("07:20", DevFormat.clock(t(22, 7, 20)))
        assertEquals("00:05", DevFormat.clock(t(1, 0, 5)))
        assertEquals("22 Dec 2026", DevFormat.date(t(22, 7, 20)))
    }

    private val now = t(22, 14)            // Tuesday 2026-12-22, 14:00 UTC

    private fun minutesAgo(min: Int) = now - min * 60_000L

    @Test
    fun `when something happened, as a list says it`() {
        assertEquals("just now", DevFormat.ago(now, now))
        assertEquals("just now", DevFormat.ago(now - 30_000, now))
        assertEquals("just now", DevFormat.ago(minutesAgo(-5), now))                      // a clock skew, never negative
        assertEquals("5 min ago", DevFormat.ago(minutesAgo(5), now))
        assertEquals("59 min ago", DevFormat.ago(minutesAgo(59), now))
        assertEquals("1 h ago", DevFormat.ago(minutesAgo(60), now))
        assertEquals("5 h ago", DevFormat.ago(minutesAgo(6 * 60) + 1_000, now))
        assertEquals("07:00", DevFormat.ago(t(22, 7), now))                                // today, over six hours ago
        assertEquals("Yesterday 18:04", DevFormat.ago(t(21, 18, 4), now))
        assertEquals("Sun 09:12", DevFormat.ago(t(20, 9, 12), now))                        // two days back
        assertEquals("Thu 09:12", DevFormat.ago(t(17, 9, 12), now))                        // five days back
        assertEquals("Wed 09:12", DevFormat.ago(t(16, 9, 12), now))                        // six days back
        assertEquals("15 Dec 09:12", DevFormat.ago(t(15, 9, 12), now))                     // a week back: the date itself
        assertEquals("25 Dec 09:12", DevFormat.ago(t(25, 9, 12), now))                     // ahead of the clock
    }

    @Test
    fun `late at night, yesterday is still yesterday`() {
        val halfPastMidnight = t(22, 0, 30)
        assertEquals("45 min ago", DevFormat.ago(t(21, 23, 45), halfPastMidnight))        // 45 minutes, yesterday
        assertEquals("Yesterday 23:30", DevFormat.ago(t(21, 23, 30), halfPastMidnight))   // an hour, yesterday
        assertEquals("Yesterday 22:00", DevFormat.ago(t(21, 22, 0), halfPastMidnight))
    }

    @Test
    fun `the same, from a bridge timestamp`() {
        assertEquals("just now", DevFormat.ago("2026-12-22T13:59:40+00:00", now))
        assertEquals("5 min ago", DevFormat.ago("2026-12-22T13:55:00+00:00", now))
        assertEquals("", DevFormat.ago("nope", now))
        assertEquals("", DevFormat.ago(null, now))
    }

    @Test
    fun `how long until the next try`() {
        assertEquals("0 s", DevFormat.until(now - 5_000, now))
        assertEquals("0 s", DevFormat.until(now, now))
        assertEquals("5 s", DevFormat.until(now + 4_001, now))
        assertEquals("1 min", DevFormat.until(now + 60_000, now))
        assertEquals("2 min", DevFormat.until(now + 60_001, now))
        assertEquals("60 min", DevFormat.until(now + 3_599_000, now))
        assertEquals("over an hour", DevFormat.until(now + 3_600_000, now))
    }

    @Test
    fun `a laptop path is shortened by its shape, not by this device's home`() {
        assertEquals("~/Projects/pack", DevFormat.shortDirectory("/home/twain/Projects/pack"))
        assertEquals("~/AndroidStudioProjects/tail", DevFormat.shortDirectory("/home/twain/AndroidStudioProjects/tail"))
        assertEquals("~/x", DevFormat.shortDirectory("/Users/someone/x"))
        assertEquals("~", DevFormat.shortDirectory("/home/twain"))
        assertEquals("/opt/tool", DevFormat.shortDirectory("/opt/tool"))
        assertEquals("/homebrew/x", DevFormat.shortDirectory("/homebrew/x"))
        assertEquals("", DevFormat.shortDirectory(""))
    }

    @Test
    fun `an activity is named by its class`() {
        assertEquals("MainActivity", DevFormat.activityLabel("com.example.pack.ui.MainActivity"))
        assertEquals("MainActivity", DevFormat.activityLabel("MainActivity"))
        assertEquals("", DevFormat.activityLabel(""))
    }

    @Test
    fun `a title for a list`() {
        assertEquals("Fix the button", DevFormat.oneLine("  Fix\n\nthe   button  ", 60))
        assertEquals("Fix…", DevFormat.oneLine("Fix the button", 4))
        assertEquals("abcd", DevFormat.oneLine("abcd", 4))
        assertEquals("", DevFormat.oneLine("   ", 60))
        assertEquals("…", DevFormat.oneLine("anything", 1))            // never longer than asked
    }
}
