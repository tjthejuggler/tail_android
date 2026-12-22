package com.example.tail.ui.dev

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.example.tail.DevPopupActivity
import com.example.tail.MediaCaptureActivity
import com.example.tail.QuickCaptureActivity
import com.example.tail.data.debug.DevEntry
import com.example.tail.data.debug.DevEntryProbe
import com.example.tail.data.debug.OWN_PACKAGE
import com.example.tail.data.meal.QcDiag

/**
 * Where a press of the side key goes: the dev popup for the app in front,
 * or Quick Capture as before.
 *
 * The side key starts [MediaCaptureActivity] — a Samsung Routine, through
 * Tasker, with no action of ours — and [redirect] is called first in its
 * onCreate. It decides from what the phone knows right now — no network,
 * nothing that waits — and answers Quick Capture at any doubt (see
 * `DevEntryRule`). Only that one entry is intercepted: every other way
 * into a capture screen is a capture.
 */
object DevSideKey {

    /** The launcher shortcut's action (the manifest's `intent-filter` for MediaCaptureActivity); used for the popup's own camera button. */
    const val ACTION_MEDIA_CAPTURE = "com.example.tail.ACTION_MEDIA_CAPTURE"

    /**
     * Set by the popup's own Quick Capture button: a capture started from
     * inside the popup must not be sent straight back to the popup.
     */
    const val EXTRA_STRAIGHT_TO_CAPTURE = "extra_straight_to_capture"

    /** Tail's own screens that are never "the app in front": the capture screens and the popup itself. */
    private val ownActivities = setOf(
        MediaCaptureActivity::class.java.name,
        QuickCaptureActivity::class.java.name,
        DevPopupActivity::class.java.name
    )

    /**
     * True when this start became the dev popup and the caller should do
     * nothing more — the capture finishes itself here.
     *
     * Not gated on the action, on purpose. The side key's intent arrives as
     * `android.intent.action.MAIN` with no extras: a Samsung Routine goes
     * through `galaxyregistry/ShortcutTrampoline` and Tasker's
     * `IntentHandlerInternal` before it starts [MediaCaptureActivity] (usage
     * trace, 2026-12-23). A gate on [ACTION_MEDIA_CAPTURE] — the launcher
     * shortcut's action — turned every real press into Quick Capture.
     * What tells a plain press apart is the extras: anything asked for from
     * inside Tail or by an automation carries one.
     */
    fun redirect(activity: Activity, intent: Intent): Boolean {
        val inAppCapture = !isPlainSideKeyPress(
            action = intent.action,
            hasHabit = intent.hasExtra(MediaCaptureActivity.EXTRA_HABIT_NAME),
            directCamera = intent.getBooleanExtra(MediaCaptureActivity.EXTRA_DIRECT_CAMERA, false),
            straightToCapture = intent.getBooleanExtra(EXTRA_STRAIGHT_TO_CAPTURE, false)
        )
        val why = StringBuilder("action=${intent.action ?: "none"} ")
        val entry = try {
            DevEntryProbe.now(activity, inAppCapture, ownActivities) { line -> why.append(line) }
        } catch (t: Throwable) {
            why.append("could not decide (").append(t.javaClass.simpleName).append(") → Quick Capture")
            DevEntry.QuickCapture
        }
        if (why.isNotEmpty()) QcDiag.log("CAPTURE", "side key: $why")
        val popup = entry as? DevEntry.Popup ?: return false
        try {
            activity.startActivity(DevPopupActivity.intent(activity, DevStart(popup.packageName, popup.activityClass, null)))
        } catch (t: Throwable) {
            QcDiag.warn("CAPTURE", "side key: popup did not open (${t.javaClass.simpleName}) — Quick Capture instead")
            return false
        }
        activity.finish()
        return true
    }

    /** Opens the popup for the app in front of Tail itself — the bubble's tap. */
    fun openForTail(context: Context, route: String?) {
        context.startActivity(DevPopupActivity.intent(context, DevStart(OWN_PACKAGE, null, route)))
    }
}

/**
 * Whether a start of the capture screen is the side key's plain press, as
 * opposed to a capture asked for from inside Tail or by an automation. The
 * [action] is deliberately ignored — the side key's press arrives as
 * `android.intent.action.MAIN` — so it is a parameter only to be tested as
 * something that must not matter.
 */
internal fun isPlainSideKeyPress(
    action: String?,
    hasHabit: Boolean,
    directCamera: Boolean,
    straightToCapture: Boolean
): Boolean = !(hasHabit || directCamera || straightToCapture)
