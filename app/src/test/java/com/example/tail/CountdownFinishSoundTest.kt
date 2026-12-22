package com.example.tail

import com.example.tail.data.CountdownFinishSound
import org.junit.Assert.assertEquals
import org.junit.Test

/** Persistence round trip of the "Timer end sound" menu choice. */
class CountdownFinishSoundTest {

    @Test
    fun `every sound decodes from its own persisted name`() {
        CountdownFinishSound.entries.forEach {
            assertEquals(it, CountdownFinishSound.fromName(it.name))
        }
    }

    @Test
    fun `a missing or unknown name falls back to the default`() {
        assertEquals(CountdownFinishSound.SKIBIDI, CountdownFinishSound.fromName(null))
        assertEquals(CountdownFinishSound.SKIBIDI, CountdownFinishSound.fromName(""))
        assertEquals(CountdownFinishSound.SKIBIDI, CountdownFinishSound.fromName("REMOVED"))
    }

    @Test
    fun `the menu offers Skibidi and the silent None`() {
        assertEquals(listOf("Skibidi", "None"), CountdownFinishSound.entries.map { it.label })
    }
}
