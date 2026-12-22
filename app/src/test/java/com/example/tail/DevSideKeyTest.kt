package com.example.tail

import com.example.tail.ui.dev.isPlainSideKeyPress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What tells the side key's plain press apart from a capture asked for from
 * inside the app. The action must not matter: the real press arrives as
 * `android.intent.action.MAIN` (Routine → Tasker → MediaCaptureActivity), and
 * a gate on the shortcut's action made every press Quick Capture on
 * 2026-12-22 — installed, and broken until the next morning.
 */
class DevSideKeyTest {

    @Test
    fun `the real side key - MAIN action, no extras - is a plain press`() {
        assertTrue(isPlainSideKeyPress(action = "android.intent.action.MAIN", hasHabit = false, directCamera = false, straightToCapture = false))
    }

    @Test
    fun `whatever the action, a start with no extras is a plain press`() {
        for (action in listOf(null, "", "com.example.tail.ACTION_MEDIA_CAPTURE", "com.example.tail.SOMETHING_ELSE")) {
            assertTrue("action=$action", isPlainSideKeyPress(action, hasHabit = false, directCamera = false, straightToCapture = false))
        }
    }

    @Test
    fun `a capture asked for from inside the app is never the side key's press`() {
        assertFalse(isPlainSideKeyPress("android.intent.action.MAIN", hasHabit = true, directCamera = false, straightToCapture = false))
        assertFalse(isPlainSideKeyPress("android.intent.action.MAIN", hasHabit = false, directCamera = true, straightToCapture = false))
        assertFalse(isPlainSideKeyPress("com.example.tail.ACTION_MEDIA_CAPTURE", hasHabit = false, directCamera = false, straightToCapture = true))
    }
}
