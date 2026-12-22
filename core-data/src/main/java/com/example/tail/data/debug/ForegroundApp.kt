package com.example.tail.data.debug

import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** The app that was in front: its package, and the activity showing. */
data class ForegroundApp(val packageName: String, val activityClass: String)

/**
 * What the phone can tell about the app in front, for the side key's
 * decision. Every lookup fails quietly — null, false, "locked" — because
 * the one thing that must never happen is a capture that hangs or crashes.
 */
class ForegroundApps(private val context: Context) {

    private val pm = context.packageManager
    private val ownPackage = context.packageName
    private val signerCache = HashMap<String, Boolean>()
    private val launchable = HashMap<String, Boolean>()

    /**
     * The most recently resumed activity, skipping Tail's own [skipOwnActivities]
     * — the capture screens and the popup themselves, which are in front
     * only because the side key was just pressed — and anything that is not
     * an app the user could have opened: System UI's own windows, and
     * whatever the phone flashes while it runs a routine.
     *
     * Needs usage access; without it this is simply null.
     */
    fun lastResumed(skipOwnActivities: Set<String>): ForegroundApp? = try {
        @Suppress("DEPRECATION")                         // the same value as ACTIVITY_RESUMED
        val resumed = UsageEvents.Event.MOVE_TO_FOREGROUND
        val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usage.queryEvents(now - LOOKBACK_MS, now)
        val event = UsageEvents.Event()
        var last: ForegroundApp? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType != resumed) continue
            val pkg = event.packageName?.toString() ?: continue
            val cls = event.className?.toString() ?: ""
            if (pkg == ownPackage && cls in skipOwnActivities) continue
            if (!isAnApp(pkg)) continue
            last = ForegroundApp(pkg, cls)
        }
        last
    } catch (_: Throwable) {
        null
    }

    /** Whether [packageName] is an app with a launcher icon. In doubt, yes. */
    private fun isAnApp(packageName: String): Boolean = launchable.getOrPut(packageName) {
        try {
            pm.getLaunchIntentForPackage(packageName) != null
        } catch (_: Throwable) {
            true
        }
    }

    /** True when in doubt: a locked phone goes to Quick Capture, as it always has. */
    fun isKeyguardLocked(): Boolean = try {
        (context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
    } catch (_: Throwable) {
        true
    }

    /**
     * Whether [packageName] was signed with the same certificate as this
     * app — how "one of the user's own apps" is recognised without any of
     * them carrying code for it. The debug builds Android Studio installs
     * all share the developer's debug key.
     */
    fun isSignedLikeTail(packageName: String): Boolean {
        if (packageName == ownPackage) return true
        signerCache[packageName]?.let { return it }
        val same = try {
            signaturesOf(ownPackage) == signaturesOf(packageName)
        } catch (_: Throwable) {
            false
        }
        signerCache[packageName] = same
        return same
    }

    /** The app's name as the launcher shows it, or its package name. */
    fun label(packageName: String): String = try {
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (_: Throwable) {
        packageName
    }

    private fun signaturesOf(packageName: String): Set<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            info.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures.orEmpty()
                .map { it.toCharsString() }.toSet()
        }

    private companion object {
        /** Long enough to cover an app left in front with the screen on for hours. */
        const val LOOKBACK_MS = 12 * 60 * 60_000L
    }
}
