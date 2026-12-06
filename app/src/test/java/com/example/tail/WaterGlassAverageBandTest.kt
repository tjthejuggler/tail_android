package com.example.tail

import com.example.tail.ui.common.PointTierColors
import com.example.tail.widget.WaterGlass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * Tests for the water glass's 3-day AVERAGE ring.
 *
 * The ring sits at the mean of the clamped daily glass level (1 − intake/goal,
 * clamped 0..1) over [today, yesterday, day-before]. Its tint follows the
 * app's red → white ladder: a HIGH ring (little drunk on average) is red, a
 * LOW ring (consistently hydrated) is white.
 */
class WaterGlassAverageBandTest {

    private val today = LocalDate.of(2026, 12, 6)
    private val yday = today.minusDays(1).toString()   // 2026-12-05
    private val dday = today.minusDays(2).toString()   // 2026-12-04
    private val todayStr = today.toString()

    private val habits = setOf("Water")
    private val goals = mapOf("Water" to 1000)

    /** delta for float equality — the store persists x1000, so ~1e-3. */
    private val eps = 1e-3f

    private fun db(vararg pairs: Pair<String, Int>): Map<String, Map<String, Int>> =
        mapOf("Water" to pairs.associate { it.first to it.second })

    // ── WaterGlass.avgLevelFor ────────────────────────────────────────────

    @Test
    fun `no water habits yields null`() {
        assertNull(WaterGlass.avgLevelFor(emptyMap(), emptySet(), goals, today))
    }

    @Test
    fun `habit with zero goal is skipped and yields null`() {
        assertNull(WaterGlass.avgLevelFor(
            db(), habits, mapOf("Water" to 0), today
        ))
    }

    @Test
    fun `no entries on any day means a full average (level 1)`() {
        // Nothing drunk on any of the 3 days → every day's level is 1.0.
        assertEquals(1f, WaterGlass.avgLevelFor(db(), habits, goals, today)!!, eps)
    }

    @Test
    fun `average of three distinct days`() {
        // 0 ml → 1.0 · 500 ml → 0.5 · 1000 ml → 0.0  ⇒ mean = 0.5.
        val level = WaterGlass.avgLevelFor(
            db(yday to 500, dday to 1000), habits, goals, today
        )
        assertEquals(0.5f, level!!, eps)
    }

    @Test
    fun `today so far counts equally with the two prior days`() {
        // today 250 → 0.75 · yesterday 500 → 0.5 · day-before 750 → 0.25
        // ⇒ mean = 0.5.
        val level = WaterGlass.avgLevelFor(
            db(todayStr to 250, yday to 500, dday to 750), habits, goals, today
        )
        assertEquals(0.5f, level!!, eps)
    }

    @Test
    fun `over-drinking one day cannot buy a lower ring (clamped before mean)`() {
        // Goal met every day, plus 9000 extra ml today. Each day clamps to
        // 0.0 BEFORE averaging → the average stays 0.0, never negative.
        val level = WaterGlass.avgLevelFor(
            db(todayStr to 10000, yday to 1200, dday to 1000), habits, goals, today
        )
        assertEquals(0f, level!!, eps)
    }

    @Test
    fun `a single bad day is diluted by two good days`() {
        // Nothing today (1.0), goal met yesterday and the day before (0,0)
        // ⇒ mean = 1/3 — the ring sits a third of the way up, not at the brim.
        val level = WaterGlass.avgLevelFor(
            db(yday to 1000, dday to 1000), habits, goals, today
        )
        assertEquals(1f / 3f, level!!, eps)
    }

    @Test
    fun `only the three-day window is averaged - older days are ignored`() {
        // Four days ago was a full-goal day; it must not pull the mean down.
        val older = today.minusDays(4).toString()
        val level = WaterGlass.avgLevelFor(
            db(older to 1000), habits, goals, today
        )
        assertEquals(1f, level!!, eps)
    }

    @Test
    fun `multiple water habits resolve to the lowest average level`() {
        // "Water" averages 1.0 (nothing drunk); "Tea" averages 0.0 (goal met
        // every day). The ring mirrors levelFor's selection: lowest wins.
        val multi = mapOf(
            "Water" to emptyMap(),
            "Tea" to mapOf(
                todayStr to 500, yday to 500, dday to 500
            )
        )
        val level = WaterGlass.avgLevelFor(
            multi, setOf("Water", "Tea"), mapOf("Water" to 1000, "Tea" to 500), today
        )
        assertEquals(0f, level!!, eps)
    }

    @Test
    fun `average is consistent with levelFor when every day is identical`() {
        // Same intake all three days ⇒ the average equals today's live level.
        val intake = 400
        val data = db(todayStr to intake, yday to intake, dday to intake)
        val live = WaterGlass.levelFor(data, habits, goals, today)!!
        val avg = WaterGlass.avgLevelFor(data, habits, goals, today)!!
        assertEquals(live, avg, eps)
    }

    // ── PointTierColors.ladderArgbForBadness ─────────────────────────────

    private fun rgb(argb: Int): List<Int> = listOf(
        (argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF
    )

    @Test
    fun `ladder ends - worst is red, best is white`() {
        // t = 1 → the red tier's RGB (180, 30, 30); t = 0 → white (230,230,230).
        assertEquals(listOf(180, 30, 30), rgb(PointTierColors.ladderArgbForBadness(1f)))
        assertEquals(listOf(230, 230, 230), rgb(PointTierColors.ladderArgbForBadness(0f)))
    }

    @Test
    fun `ladder passes through the mid hues - green in the middle`() {
        // Six segments, seven stops; t = 4/6 lands exactly on the green stop.
        val green = rgb(PointTierColors.ladderArgbForBadness(4f / 6f))
        assertEquals(listOf(30, 180, 60), green)
    }

    @Test
    fun `ladder interpolates between stops`() {
        // Halfway between white (230,230,230) and yellow (210,190,30):
        // (220, 210, 130).
        val mid = rgb(PointTierColors.ladderArgbForBadness(0.5f / 6f))
        assertEquals(listOf(220, 210, 130), mid)
    }

    @Test
    fun `ladder clamps out-of-range input`() {
        assertEquals(
            rgb(PointTierColors.ladderArgbForBadness(1f)),
            rgb(PointTierColors.ladderArgbForBadness(7f))
        )
        assertEquals(
            rgb(PointTierColors.ladderArgbForBadness(0f)),
            rgb(PointTierColors.ladderArgbForBadness(-3f))
        )
    }

    @Test
    fun `ladder is opaque (alpha ff) at every point`() {
        for (t in 0..10) {
            val argb = PointTierColors.ladderArgbForBadness(t / 10f)
            assertEquals(0xFF, (argb ushr 24) and 0xFF)
        }
    }

    @Test
    fun `ladder hits every tier hue in best-to-worst order`() {
        // Six segments, seven stops — one sample per stop must reproduce
        // the exact TIERS colours in the ladder's own order.
        val expected = listOf(
            listOf(230, 230, 230),  // white
            listOf(210, 190, 30),   // yellow
            listOf(200, 60, 180),   // pink
            listOf(40, 100, 220),   // blue
            listOf(30, 180, 60),    // green
            listOf(210, 110, 20),   // orange
            listOf(180, 30, 30)     // red
        )
        for (i in expected.indices) {
            assertEquals(
                "stop $i", expected[i],
                rgb(PointTierColors.ladderArgbForBadness(i / 6f))
            )
        }
    }

    @Test
    fun `ladder trends toward red as badness rises (green collapses)`() {
        // The green channel is the monotonic "less healthy" signal along the
        // last stretch green→orange→red, and pure red is the reddest stop.
        val green = rgb(PointTierColors.ladderArgbForBadness(4f / 6f))
        val orange = rgb(PointTierColors.ladderArgbForBadness(5f / 6f))
        val red = rgb(PointTierColors.ladderArgbForBadness(1f))
        org.junit.Assert.assertTrue(green[1] > orange[1])
        org.junit.Assert.assertTrue(orange[1] > red[1])
        // Red is the only stop whose red channel dominates BOTH others.
        org.junit.Assert.assertTrue(red[0] > red[1] && red[0] > red[2])
    }
}
