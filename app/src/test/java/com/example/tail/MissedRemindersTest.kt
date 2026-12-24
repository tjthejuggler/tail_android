package com.example.tail

import com.example.tail.data.MissedReminders
import com.example.tail.data.PillLogParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Gap rules for the "haven't done X in N days" reminders: due exactly from
 * N days after the last one, every day after, never once done today.
 */
class MissedRemindersTest {

    private val today: LocalDate = LocalDate.of(2026, 12, 24)
    private val catalog = PillLogParser.DEFAULT_CATALOG

    private fun ago(n: Int): LocalDate = today.minusDays(n.toLong())

    @Test
    fun `due from N days after the last time and every day after`() {
        val last = mapOf("Floss" to ago(3))
        assertTrue(MissedReminders.habitDue(mapOf("Floss" to 4), last, emptySet(), today).isEmpty())
        val due = MissedReminders.habitDue(mapOf("Floss" to 3), last, emptySet(), today).single()
        assertEquals(3, due.days)
        assertEquals("Floss", due.target.habit)
    }

    @Test
    fun `done today or within the gap is not due`() {
        val thresholds = mapOf("Floss" to 1)
        assertTrue(MissedReminders.habitDue(thresholds, mapOf("Floss" to today), emptySet(), today).isEmpty())
        assertTrue(MissedReminders.habitDue(thresholds, mapOf("Floss" to ago(0)), emptySet(), today).isEmpty())
        // N = 1 → the first skipped day already nags.
        assertEquals(1, MissedReminders.habitDue(thresholds, mapOf("Floss" to ago(1)), emptySet(), today).single().days)
    }

    @Test
    fun `a habit with no history is never due`() {
        assertTrue(MissedReminders.habitDue(mapOf("New" to 1), emptyMap(), emptySet(), today).isEmpty())
        assertNull(MissedReminders.daysSince(null, today))
    }

    @Test
    fun `pill-log habits nag per pill not as a whole`() {
        val thresholds = mapOf("Took pills" to 3)
        assertTrue(MissedReminders.habitDue(thresholds, mapOf("Took pills" to ago(9)), setOf("Took pills"), today).isEmpty())
        // Not a pill-log habit any more (type switched off) → habit level applies.
        assertEquals(9, MissedReminders.habitDue(thresholds, mapOf("Took pills" to ago(9)), emptySet(), today).single().days)
    }

    @Test
    fun `each pill has its own gap and alias lines count`() {
        val log = mapOf(
            "${ago(4)}T08:00:00" to "Omega\nCreatine 3g\nB12",
            "${ago(1)}T21:00:00" to "b complex"
        )
        val last = MissedReminders.lastPillDates(log, catalog)
        assertEquals(ago(4), last["Omega-3 Sunday Natural"])
        assertEquals(ago(1), last["B Complex Nature Love"])
        val due = MissedReminders.pillDue(
            "Took pills",
            mapOf(
                "Omega-3 Sunday Natural" to 2,
                "B Complex Nature Love" to 3,
                "Creatine 3g" to 1,
                "Zinc" to 1
            ),
            last,
            today
        ).sortedBy { it.target.pill }
        // Omega (4 ≥ 2) and Creatine (4 ≥ 1) are due; B Complex is inside
        // its gap; never-logged Zinc has no gap to measure.
        assertEquals(listOf("Creatine 3g", "Omega-3 Sunday Natural"), due.map { it.target.pill })
        assertEquals(listOf(4, 4), due.map { it.days })
    }

    @Test
    fun `last done date uses the latest day with a positive count`() {
        val db = mapOf(
            "Floss" to mapOf("2026-12-20" to 1, "2026-12-22" to 2, "2026-12-23" to 0, "bad" to 5)
        )
        assertEquals(mapOf("Floss" to LocalDate.of(2026, 12, 22)), MissedReminders.lastDoneDates(db))
    }

    @Test
    fun `per-pill thresholds round-trip and ids are recognisable`() {
        val map = mapOf("Took pills" to mapOf("Omega-3 Sunday Natural" to 2, "C 1g" to 5))
        assertEquals(map, MissedReminders.decodePillDays(MissedReminders.encodePillDays(map)))
        assertTrue(MissedReminders.decodePillDays(null).isEmpty())
        assertTrue(MissedReminders.decodePillDays("junk").isEmpty())

        val habit = MissedReminders.Target("Floss")
        val pill = MissedReminders.Target("Took pills", "Zinc")
        val id = MissedReminders.id(pill, today)
        assertEquals("missed:pill", MissedReminders.targetKey(id)?.substringBeforeLast(':'))
        assertNull(MissedReminders.targetKey("schedule:Floss:2026-12-24"))
        // A different day is the same target, a different pill is not.
        assertEquals(MissedReminders.targetKey(id), MissedReminders.targetKey(MissedReminders.id(pill, today.plusDays(1))))
        assertFalse(habit.key == pill.key)
    }

    @Test
    fun `day wording is singular for one day`() {
        assertEquals("1 day", MissedReminders.daysWord(1))
        assertEquals("3 days", MissedReminders.daysWord(3))
    }
}

/** Rules for the not-done-by-this-time reminders. */
class DeadlineRemindersTest {

    @Test
    fun `a habit with no entry today is due at its time, one logged is not`() {
        val times = mapOf("Floss" to "22:00", "Read" to "21:30", "Bad" to "99:99")
        val due = com.example.tail.data.DeadlineReminders.habitDue(times, mapOf("Read" to 1, "Floss" to 0))
        assertEquals(listOf("Floss"), due.map { it.target.habit })
        assertEquals("22:00", due.single().time)
        // Malformed times never fire.
        assertTrue(com.example.tail.data.DeadlineReminders.habitDue(mapOf("Bad" to "nope"), emptyMap()).isEmpty())
    }

    @Test
    fun `each pill is due on its own unless taken today`() {
        val times = mapOf("Omega-3 Sunday Natural" to "09:00", "Zinc" to "21:00")
        val due = com.example.tail.data.DeadlineReminders.pillDue(
            "Took pills", times, takenToday = setOf("Omega-3 Sunday Natural")
        )
        assertEquals(listOf("Zinc"), due.map { it.target.pill })
        assertEquals("Took pills", due.single().target.habit)
    }

    @Test
    fun `per-pill times round-trip and ids are stable per target`() {
        val map = mapOf("Took pills" to linkedMapOf("C 1g" to "08:00", "Zinc" to "21:30"))
        assertEquals(map, com.example.tail.data.DeadlineReminders.decodePillTimes(
            com.example.tail.data.DeadlineReminders.encodePillTimes(map)))
        assertTrue(com.example.tail.data.DeadlineReminders.decodePillTimes(null).isEmpty())
        assertTrue(com.example.tail.data.DeadlineReminders.decodePillTimes("junk").isEmpty())

        val today = LocalDate.of(2026, 12, 24)
        val pill = com.example.tail.data.DeadlineReminders.Target("Took pills", "Zinc")
        val id = com.example.tail.data.DeadlineReminders.id(pill, today)
        assertTrue(id.startsWith("deadline:pill:"))
        assertEquals(pill.notificationKey, com.example.tail.data.DeadlineReminders.targetKey(id))
        // Same target tomorrow, never the same reminder.
        assertTrue(com.example.tail.data.DeadlineReminders.id(pill, today.plusDays(1)) != id)
        assertNull(com.example.tail.data.DeadlineReminders.targetKey("missed:habit:1:2026-12-24"))
    }
}
