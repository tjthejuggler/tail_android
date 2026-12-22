package com.example.tail.data.debug

import android.content.Context
import com.example.tail.data.debug.DevEntry.QuickCapture

/** Everything the side-key rule needs to know, with nothing Android in it. */
data class DevEntryInput(
    /** The "Dev popup on side key" switch. */
    val enabled: Boolean,
    /** Launched for a habit from inside Tail, or with "straight to capture". */
    val inAppCapture: Boolean,
    val keyguardLocked: Boolean,
    val foregroundPackage: String?,
    val foregroundActivity: String?,
    /** The project this app is linked to, from the phone's copy of the laptop's registry. */
    val linkedProject: String?,
    /** Signed with the same certificate as Tail. Only looked at when not linked. */
    val sameSigner: Boolean,
    /** The user marked this app "not my app". */
    val ignored: Boolean
)

/** Where a press of the side key goes. */
sealed class DevEntry {
    /**
     * The dev popup for [packageName]. [project] is null when the app has
     * none yet: the popup opens on its "which project is this?" screen.
     */
    data class Popup(val project: String?, val packageName: String, val activityClass: String) : DevEntry()

    object QuickCapture : DevEntry()
}

/**
 * Which the side key opens: the dev popup, or Quick Capture.
 *
 * Quick Capture is what the user relies on dozens of times a day, so it is
 * the answer to every doubt — switch off, lock screen, an in-app capture,
 * nothing known in front, a store app, any app not signed with the
 * developer's key. The popup is opened only on evidence: a linked app, or
 * one provably the user's own.
 */
object DevEntryRule {
    fun decide(input: DevEntryInput): DevEntry {
        if (!input.enabled || input.inAppCapture || input.keyguardLocked) return QuickCapture
        val pkg = input.foregroundPackage ?: return QuickCapture
        if (input.ignored) return QuickCapture
        val activity = input.foregroundActivity ?: ""
        val project = input.linkedProject
        return when {
            project != null -> DevEntry.Popup(project, pkg, activity)
            input.sameSigner -> DevEntry.Popup(null, pkg, activity)
            else -> QuickCapture
        }
    }
}

/**
 * Reads the phone for [DevEntryRule]: usage events, the lock, signatures
 * and the saved registry. No network and no repository — a decision that
 * waits is a capture that hangs. The first two lines of the rule are applied
 * early so the common case (a locked phone) does no lookups at all.
 */
object DevEntryProbe {

    /**
     * The decision for a capture starting now. [why] hears, in one line, what
     * was seen and what was decided — for the capture diagnostics, so a
     * press that goes wrong on the phone can be read back.
     */
    fun now(
        context: Context,
        inAppCapture: Boolean,
        skipOwnActivities: Set<String>,
        why: (String) -> Unit = {}
    ): DevEntry {
        val prefs = DebugPreferences(context)
        if (!prefs.devSideKeyEnabled) return decided("side key is off", why)
        if (inAppCapture) return decided("asked for from inside Tail", why)
        val apps = ForegroundApps(context)
        if (apps.isKeyguardLocked()) return decided("phone is locked", why)
        val registry = DevCache.peekProjects(prefs.devCacheJson)
        val front = try {
            apps.lastResumed(skipOwnActivities)
        } catch (_: Throwable) {
            null
        }
        val linked = front?.let { registry.projectFor(it.packageName)?.name }
        val same = front != null && linked == null && apps.isSignedLikeTail(front.packageName)
        val ignored = front?.let { it.packageName in prefs.ignoredApps } ?: false
        val entry = DevEntryRule.decide(
            DevEntryInput(
                enabled = true,
                inAppCapture = false,
                keyguardLocked = false,
                foregroundPackage = front?.packageName,
                foregroundActivity = front?.activityClass,
                linkedProject = linked,
                sameSigner = same,
                ignored = ignored
            )
        )
        val seen = "front=${front?.packageName ?: "nothing"}" +
            (front?.activityClass?.let { "/$it" } ?: "") +
            " linked=$linked sameSigner=$same ignored=$ignored"
        return decided(seen, why, entry)
    }

    private fun decided(reason: String, why: (String) -> Unit, entry: DevEntry = QuickCapture): DevEntry {
        why("$reason → ${if (entry is DevEntry.Popup) "dev popup (${entry.project ?: "unlinked"})" else "Quick Capture"}")
        return entry
    }
}

/** The Tail screen showing in MainActivity — for a side-key press inside Tail itself. */
object DevRoute {
    @Volatile
    var current: String? = null
}
