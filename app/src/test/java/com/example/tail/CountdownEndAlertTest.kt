package com.example.tail

import com.example.tail.data.CountdownEndAlert
import com.example.tail.ui.timer.COUNTDOWN_ALERT_CLIP_MILLIS
import com.example.tail.ui.timer.countdownMp3PlayMillis
import org.junit.Assert.assertEquals
import org.junit.Test

/** The per-habit "When it ends" choice of a Habit Timer, and the length-scaled MP3 share. */
class CountdownEndAlertTest {

    @Test
    fun `every alert decodes from its own persisted name`() {
        CountdownEndAlert.entries.forEach {
            assertEquals(it, CountdownEndAlert.fromName(it.name))
        }
    }

    @Test
    fun `a missing or unknown name falls back to the default alert`() {
        assertEquals(CountdownEndAlert.DEFAULT, CountdownEndAlert.fromName(null))
        assertEquals(CountdownEndAlert.DEFAULT, CountdownEndAlert.fromName(""))
        assertEquals(CountdownEndAlert.DEFAULT, CountdownEndAlert.fromName("SKIBIDI"))
    }

    @Test
    fun `the options are default alert, none and mp3`() {
        assertEquals(listOf("Default alert", "None", "MP3"), CountdownEndAlert.entries.map { it.label })
    }

    @Test
    fun `a one minute timer plays exactly the length of the built-in alert`() {
        assertEquals(1664L, countdownMp3PlayMillis(60))
        assertEquals(COUNTDOWN_ALERT_CLIP_MILLIS, 60.0 / 60 * COUNTDOWN_ALERT_CLIP_MILLIS, 0.0)
    }

    @Test
    fun `the share scales linearly with the timer length`() {
        assertEquals(16_641L, countdownMp3PlayMillis(600)) // 10 min → 10 ×
        assertEquals(832L, countdownMp3PlayMillis(30)) // 30 s → half
        assertEquals(0L, countdownMp3PlayMillis(0))
    }
}
