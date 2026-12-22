package com.example.tail

import com.example.tail.data.debug.DevEntry
import com.example.tail.data.debug.DevEntryInput
import com.example.tail.data.debug.DevEntryRule
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which the side key opens. Quick Capture is what the user relies on dozens
 * of times a day, so every one of these that ends in Quick Capture is a
 * promise: a press that is in any doubt never shows the dev popup.
 */
class DevEntryDecisionTest {

    private val pack = "com.example.pack"

    private fun input(
        enabled: Boolean = true,
        inAppCapture: Boolean = false,
        keyguardLocked: Boolean = false,
        foregroundPackage: String? = pack,
        foregroundActivity: String? = "$pack.ui.MainActivity",
        linkedProject: String? = null,
        sameSigner: Boolean = false,
        ignored: Boolean = false
    ) = DevEntryInput(enabled, inAppCapture, keyguardLocked, foregroundPackage, foregroundActivity, linkedProject, sameSigner, ignored)

    private fun popup(pkg: String = pack, activity: String? = "$pkg.ui.MainActivity") =
        DevEntry.Popup(project = null, packageName = pkg, activityClass = activity ?: "")

    // ── the popup ─────────────────────────────────────────────────────────────

    @Test
    fun `a linked app opens its project's popup, however it is signed`() {
        val entry = DevEntryRule.decide(input(linkedProject = "pack", sameSigner = false))
        assertEquals(DevEntry.Popup("pack", pack, "$pack.ui.MainActivity"), entry)
    }

    @Test
    fun `an app signed with the developer's key opens the popup to be linked`() {
        assertEquals(popup(), DevEntryRule.decide(input(sameSigner = true)))
    }

    @Test
    fun `a linked app wins over its signature`() {
        val entry = DevEntryRule.decide(input(linkedProject = "pack", sameSigner = true))
        assertEquals("pack", (entry as DevEntry.Popup).project)
    }

    @Test
    fun `an unknown activity is not a problem once the app is known`() {
        assertEquals(DevEntry.Popup("pack", pack, ""), DevEntryRule.decide(input(linkedProject = "pack", foregroundActivity = null)))
        assertEquals(DevEntry.Popup(null, pack, ""), DevEntryRule.decide(input(sameSigner = true, foregroundActivity = null)))
    }

    // ── Quick Capture ─────────────────────────────────────────────────────────

    @Test
    fun `the switch off is the old side key`() {
        assertEquals(DevEntry.QuickCapture, DevEntryRule.decide(input(enabled = false, linkedProject = "pack", sameSigner = true)))
    }

    @Test
    fun `a capture asked for from inside Tail is never redirected`() {
        // a habit's action, or the popup's own Quick Capture button (which would otherwise loop)
        assertEquals(DevEntry.QuickCapture, DevEntryRule.decide(input(inAppCapture = true, linkedProject = "pack", sameSigner = true)))
    }

    @Test
    fun `a locked phone opens Quick Capture, as it always has`() {
        assertEquals(DevEntry.QuickCapture, DevEntryRule.decide(input(keyguardLocked = true, linkedProject = "pack", sameSigner = true)))
    }

    @Test
    fun `with nothing known in front there is nothing to open for`() {
        assertEquals(DevEntry.QuickCapture, DevEntryRule.decide(input(foregroundPackage = null, linkedProject = "tail")))
    }

    @Test
    fun `an app marked not mine is left alone, even if it shares the key`() {
        assertEquals(DevEntry.QuickCapture, DevEntryRule.decide(input(ignored = true, sameSigner = true)))
    }

    @Test
    fun `anyone else's app opens Quick Capture`() {
        assertEquals(DevEntry.QuickCapture, DevEntryRule.decide(input(foregroundPackage = "com.instagram.android")))
    }

    @Test
    fun `nothing rescues a switched-off or locked press, and only evidence opens the popup`() {
        assertEquals(DevEntry.QuickCapture, DevEntryRule.decide(input(enabled = false, linkedProject = "pack", sameSigner = true)))
        assertEquals(DevEntry.QuickCapture, DevEntryRule.decide(input(keyguardLocked = true, linkedProject = "pack", sameSigner = true)))
        assertEquals(DevEntry.QuickCapture, DevEntryRule.decide(input(sameSigner = false, linkedProject = null)))
    }
}
