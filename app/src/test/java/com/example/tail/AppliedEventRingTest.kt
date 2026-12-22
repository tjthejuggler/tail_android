package com.example.tail

import com.example.tail.data.bridge.AppliedEventRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PC-widget events are delivered at-least-once from two bridges (remote
 * replica + laptop), so the phone must count an id once no matter how often
 * or from where it is re-served.
 */
class AppliedEventRingTest {

    @Test
    fun `an applied id is remembered`() {
        val ring = AppliedEventRing()
        assertFalse(ring.contains("pc-1"))
        ring.add("pc-1")
        assertTrue(ring.contains("pc-1"))
    }

    @Test
    fun `oldest ids are evicted past the capacity`() {
        val ring = AppliedEventRing(capacity = 3)
        ring.add("pc-1"); ring.add("pc-2"); ring.add("pc-3"); ring.add("pc-4")
        assertFalse(ring.contains("pc-1"))
        assertTrue(ring.contains("pc-2"))
        assertTrue(ring.contains("pc-4"))
    }

    @Test
    fun `re-adding an id makes it the newest`() {
        val ring = AppliedEventRing(capacity = 2)
        ring.add("pc-1"); ring.add("pc-2"); ring.add("pc-1"); ring.add("pc-3")
        assertFalse(ring.contains("pc-2"))
        assertTrue(ring.contains("pc-1"))
        assertTrue(ring.contains("pc-3"))
    }

    @Test
    fun `serialize round-trips and keeps the newest on clamp`() {
        val ring = AppliedEventRing(capacity = 3)
        ring.add("pc-1"); ring.add("pc-2"); ring.add("pc-3")

        val restored = AppliedEventRing.deserialize(ring.serialize(), capacity = 2)
        assertFalse(restored.contains("pc-1"))
        assertTrue(restored.contains("pc-2"))
        assertTrue(restored.contains("pc-3"))

        val exact = AppliedEventRing.deserialize(ring.serialize(), capacity = 3)
        assertEquals(ring.serialize(), exact.serialize())
    }

    @Test
    fun `junk or missing persisted state yields an empty ring`() {
        assertTrue(AppliedEventRing.deserialize(null).serialize() == "[]")
        assertTrue(AppliedEventRing.deserialize("not json").serialize() == "[]")
        assertTrue(AppliedEventRing.deserialize("{\"a\":1}").serialize() == "[]")
    }
}
