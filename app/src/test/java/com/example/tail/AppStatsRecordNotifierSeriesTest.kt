package com.example.tail

import com.example.tail.data.AppSettings
import com.example.tail.data.dateString
import com.example.tail.data.minutesKey
import com.example.tail.notify.AppStatsRecordNotifier
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/**
 * Parity tests for [AppStatsRecordNotifier.buildSeries] — the Android-side
 * series builder feeding [com.example.tail.notify.AppStatsRecordEngine].
 *
 * Regression guard: the builder's streak aggregates must cover EXACTLY the
 * same habit set as the App Stats screen's overview ("Total streak days (all
 * habits)"), i.e. internal value-slot keys, disabled habits AND no-points
 * habits are all excluded. The notifier previously included no-points
 * habits, so its "total streak days" was computed over a wider set than the
 * number shown in-app — producing "record within reach" notifications whose
 * figures matched nothing on the stats screen.
 */
class AppStatsRecordNotifierSeriesTest {

    private val today: String = dateString(LocalDate.now())

    /** [n] consecutive days ending today (inclusive), oldest first. */
    private fun lastDays(n: Int): List<String> =
        (n - 1 downTo 0).map { dateString(LocalDate.now().minusDays(it.toLong())) }

    private fun straightStreak(n: Int): Map<String, Int> =
        lastDays(n).associateWith { 1 }

    /** The series value for today — what the engine treats as "current". */
    private fun todayStreakSum(db: Map<String, Map<String, Int>>, settings: AppSettings): Int {
        val series = AppStatsRecordNotifier.buildSeries(db, settings)
        val idx = series.dates.indexOf(today)
        return series.dailyStreakSums[idx]
    }

    private fun todayStreakCount(db: Map<String, Map<String, Int>>, settings: AppSettings): Int {
        val series = AppStatsRecordNotifier.buildSeries(db, settings)
        val idx = series.dates.indexOf(today)
        return series.dailyStreakCounts[idx]
    }

    @Test
    fun `no-points habits are excluded from the streak aggregates`() {
        // Both habits carry a 3-day streak. Only "pushups" earns points;
        // "mood" is flagged as a no-points habit and must not contribute.
        val db = mapOf(
            "pushups" to straightStreak(3),
            "mood" to straightStreak(3)
        )
        val settings = AppSettings(noPointsHabits = setOf("mood"))

        // pushups: 1 + 2 + 3 over the run → the streak *ending today* is 3.
        assertEquals(3, todayStreakSum(db, settings))
        assertEquals(1, todayStreakCount(db, settings))
    }

    @Test
    fun `disabled habits are excluded from the streak aggregates`() {
        val db = mapOf(
            "pushups" to straightStreak(3),
            "retired" to straightStreak(3)
        )
        val settings = AppSettings(disabledHabits = setOf("retired"))

        assertEquals(3, todayStreakSum(db, settings))
        assertEquals(1, todayStreakCount(db, settings))
    }

    @Test
    fun `all point habits contribute when none are excluded`() {
        // Sanity check that the filter is not over-excluding: two ordinary
        // habits with 3-day streaks sum to 6 — the figure both the stats
        // screen and the notification should agree on.
        val db = mapOf(
            "pushups" to straightStreak(3),
            "reading" to straightStreak(3)
        )
        val settings = AppSettings()

        assertEquals(6, todayStreakSum(db, settings))
        assertEquals(2, todayStreakCount(db, settings))
    }

    @Test
    fun `minutes-primary habit streak starts at the earliest alt-slot date`() {
        // "meditation" is minutes-primary. Its PRIMARY (sessions) slot only
        // has entries for the last 2 days, but the minutes slot has data for
        // the last 4. Points come from minutes, so the habit is "done" on
        // all 4 days — the streak window must open at the earliest date of
        // either slot (mirroring computeAppStats), giving a streak of 4.
        // The old builder looked only at the primary slot and started the
        // window 2 days ago, under-counting the streak as 2.
        val days = lastDays(4)
        val db = mapOf(
            "meditation" to mapOf(days[2] to 1, days[3] to 1),
            minutesKey("meditation") to days.associateWith { 10 }
        )
        val settings = AppSettings(
            widgetTimerMinutesPrimary = setOf("meditation")
        )

        val series = AppStatsRecordNotifier.buildSeries(db, settings)
        val idx = series.dates.indexOf(today)

        assertEquals(4, series.dailyStreakSums[idx])
        assertEquals(1, series.dailyStreakCounts[idx])
    }
}
