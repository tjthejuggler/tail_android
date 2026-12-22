package com.example.tail

import com.example.tail.data.debug.DevItem
import com.example.tail.data.debug.DevItemStatus
import com.example.tail.data.debug.DevItemType
import com.example.tail.data.debug.DevOutbox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a waiting item is sent again, and how each answer moves it. */
class DevOutboxTest {

    private var n = 0

    private fun waiting(text: String = "Fix the button", createdAt: Long = 1_000L, retryAt: Long = 0L, id: String = "i${++n}") =
        DevItem(
            id = id, project = "tail", type = DevItemType.BUG, text = text, status = DevItemStatus.PENDING,
            createdAt = createdAt, retryAt = retryAt
        )

    private val now = 10_000L

    @Test
    fun `the waits double from 5 s to 5 min and stop there`() {
        val waits = (1..12).map { DevOutbox.waitAfter(it) }
        assertEquals(listOf(5_000L, 10_000L, 20_000L, 40_000L, 80_000L, 160_000L, 300_000L), waits.take(7))
        assertTrue(waits.drop(6).all { it == 300_000L })
        assertEquals(5_000L, DevOutbox.waitAfter(0))              // never negative, however it is called
        assertEquals(5_000L, DevOutbox.waitAfter(-3))
        assertEquals(300_000L, DevOutbox.waitAfter(Int.MAX_VALUE))
    }

    @Test
    fun `what is due - waiting, with text, not held, and its turn come - oldest first`() {
        val a = waiting("a", createdAt = 3_000)
        val b = waiting("b", createdAt = 1_000)
        val later = waiting("later", createdAt = 500, retryAt = now + 1)
        val nowish = waiting("nowish", createdAt = 2_000, retryAt = now)
        val blank = waiting("   ", createdAt = 500)
        val draft = waiting("draft").copy(status = DevItemStatus.DRAFT)
        val refused = waiting("refused").copy(status = DevItemStatus.REFUSED)
        val sent = waiting("sent").copy(status = DevItemStatus.SENT)
        val items = listOf(draft, a, later, blank, refused, b, nowish, sent)

        assertEquals(listOf(b, nowish, a), DevOutbox.due(items, now))
        assertEquals(listOf(b, a), DevOutbox.due(items, now, held = setOf(nowish.id)))
        // a held id that matches nothing changes nothing
        assertEquals(listOf(b, a), DevOutbox.due(items, 999))                        // not yet nowish's turn
        assertEquals(listOf(later, b, nowish, a), DevOutbox.due(items, now + 1))     // and then it is
    }

    @Test
    fun `when the outbox next needs to wake, or never`() {
        val b = waiting("b", retryAt = 4_000)
        val a = waiting("a", retryAt = 9_000)
        assertEquals(4_000L, DevOutbox.nextWake(listOf(a, b)))
        assertEquals(9_000L, DevOutbox.nextWake(listOf(a, b), held = setOf(b.id)))
        assertNull(DevOutbox.nextWake(emptyList()))
        assertNull(DevOutbox.nextWake(listOf(waiting(" ").copy(retryAt = 1), waiting("d").copy(status = DevItemStatus.DRAFT))))
    }

    @Test
    fun `an answer moves the item`() {
        val item = waiting()
        val taken = DevOutbox.sent(item, "job-1", now)
        assertEquals(DevItemStatus.SENT, taken.status)
        assertEquals("job-1", taken.jobId)
        assertEquals(now, taken.sentAt)
        assertNull(taken.lastError)
        assertEquals(0, taken.attempts)
        assertEquals(0L, taken.retryAt)

        val later = DevOutbox.tryLater(item.copy(attempts = 2), "the laptop did not answer", now)
        assertEquals(DevItemStatus.PENDING, later.status)               // still waiting: the laptop may come back
        assertEquals(3, later.attempts)
        assertEquals(now + 20_000, later.retryAt)
        assertEquals("the laptop did not answer", later.lastError)

        val refused = DevOutbox.refused(item, "unknown project 'pack'; known: tail")
        assertEquals(DevItemStatus.REFUSED, refused.status)
        assertEquals("unknown project 'pack'; known: tail", refused.lastError)
        assertEquals(0L, refused.retryAt)

        val again = DevOutbox.again(later.copy(status = DevItemStatus.REFUSED))
        assertEquals(DevItemStatus.PENDING, again.status)
        assertEquals(0, again.attempts)
        assertEquals(0L, again.retryAt)
        assertFalse(again.isFollowUp)
        assertEquals(item.text, again.text)                                  // a retry sends the same words
    }
}
