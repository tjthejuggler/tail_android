package com.example.tail.widget.bubble

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.example.tail.widget.FloatingBubbleService

private const val TAG = "HabitTimerBubble"

/**
 * Keeps the per-habit Habit Stopwatch / countdown ("Habit Timer") bubble on
 * screen until the user stops its clock (2026-12-21).
 *
 * Observed failure: a stopwatch bubble vanished mid-session. The phone's
 * process-exit log showed the cause — the APK had just been reinstalled
 * (`killDueToPackageUpdate`). An install-time kill does NOT restart
 * START_STICKY services and clears the app's alarms, so nothing brought the
 * bubble back, although the timer itself (a persisted start timestamp) kept
 * running. The same hole exists for reboots.
 *
 * The persisted record ([BubbleStateStore.liveHabitTimer]) is the source of
 * truth, so every path back into the process revives the bubble through
 * [HabitTimerBubbleKeeper.ensureRunning]:
 *  - [FloatingBubbleService] itself — a START_STICKY restart (any ordinary
 *    process kill), and on each habit tap;
 *  - [HabitTimerBubbleWatchdogReceiver] — MY_PACKAGE_REPLACED (the system
 *    starts the process for it right after an APK update) and BOOT_COMPLETED,
 *    two broadcasts Android temp-allowlists for foreground-service starts;
 *  - MainActivity.onResume — Tail is the HOME app, so returning to it is the
 *    first thing the user does when the bubble is missing (this is also the
 *    only path after a force-stop, which blocks everything else by design);
 *  - an exact heartbeat alarm — ONLY while the app holds the exact-alarm
 *    allowance ("Alarms & reminders"; denied by default since Android 14).
 *
 * Why the heartbeat is exact-only (verified on an Android 15 emulator and in
 * the platform source, `AlarmManagerService.setImpl`): for apps targeting
 * API 31+ only EXACT alarms are delivered with a temporary allowance to
 * start a foreground service; an inexact `setAndAllowWhileIdle` alarm is
 * delivered with FOREGROUND_SERVICE_NOT_ALLOWED, so its beat could only
 * ever log "revive deferred". Rather than a periodic wakeup that cannot do
 * its job, no beat is armed without the allowance — the three paths above
 * already cover every kill that leaves the app runnable.
 *
 * While a habit timer is wanted, [FloatingBubbleService] also refuses the
 * monitor requests that would otherwise re-purpose or stop it (see its
 * `habitTimerOwnsBubble`), and the trigger-app monitor never starts its own
 * bubble over it: the one bubble window belongs to the user's explicit
 * stopwatch until its clock stops.
 */
object HabitTimerBubbleKeeper {

    private const val ACTION_HEARTBEAT =
        "com.example.tail.widget.bubble.HABIT_TIMER_HEARTBEAT"
    private const val REQUEST_CODE = 7_312

    /**
     * Heartbeat interval (ms) of the exact-alarm backstop: a bubble lost to a
     * kill that suppressed the sticky restart (aggressive OEM management) is
     * back within 2 min at the worst. An in-memory flag check per beat while
     * the bubble is up; the alarm only exists while a habit timer is running
     * AND the exact-alarm allowance is held.
     */
    private const val HEARTBEAT_MS = 120_000L

    /** The habit whose habit-timer bubble is wanted (recorded, clock still running), or null. */
    fun wantedHabit(context: Context): String? =
        BubbleStateStore.liveHabitTimer(context)?.habit

    /**
     * Brings the wanted habit-timer bubble back when it is not showing — the
     * service is dead (or alive in another mode) — and keeps the heartbeat
     * armed. No-op when no habit timer is wanted. Returns true while one is.
     */
    fun ensureRunning(context: Context): Boolean {
        val timer = BubbleStateStore.liveHabitTimer(context) ?: return false
        // Without the overlay permission nothing can be shown; MainActivity
        // retries on every resume, so no beat is needed meanwhile.
        if (!Settings.canDrawOverlays(context)) return true
        scheduleHeartbeat(context)
        if (FloatingBubbleService.isRunning && FloatingBubbleService.habitTimerModeLive) {
            return true
        }
        try {
            context.startForegroundService(BubbleStateStore.startIntent(context, timer))
            Log.i(TAG, "Habit-timer bubble for '${timer.habit}' was not showing — revived")
        } catch (e: Exception) {
            // Background FGS start refused on this path (no allowance in effect):
            // the next app open — or the next beat when it is an exact one — retries.
            Log.w(TAG, "Habit-timer bubble revive deferred: ${e.message}")
        }
        return true
    }

    /**
     * Forgets the habit-timer bubble — its clock stopped, or the bubble was
     * re-purposed — and stands the heartbeat down. Nothing revives it after.
     */
    fun forget(context: Context) {
        BubbleStateStore.clearHabitTimer(context)
        context.getSystemService(AlarmManager::class.java)?.cancel(heartbeatIntent(context))
    }

    private fun heartbeatIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, HabitTimerBubbleWatchdogReceiver::class.java)
                .setAction(ACTION_HEARTBEAT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    /**
     * (Re-)arms the one-shot heartbeat — only with the exact-alarm allowance
     * (implicit below API 31), see the class doc. Every beat re-arms the next
     * while a habit timer is wanted. Exact, so it fires on time; RTC (no
     * wakeup): with the screen off the bubble is invisible anyway, and the
     * pending beat fires as soon as the phone is used again.
     */
    private fun scheduleHeartbeat(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (!exact) return
        try {
            am.setExactAndAllowWhileIdle(
                AlarmManager.RTC,
                System.currentTimeMillis() + HEARTBEAT_MS,
                heartbeatIntent(context)
            )
        } catch (e: Exception) {
            // SecurityException: the allowance was revoked between check and call.
            Log.w(TAG, "Heartbeat not scheduled: ${e.message}")
        }
    }
}

/**
 * Manifest receiver behind [HabitTimerBubbleKeeper]: the heartbeat alarm,
 * MY_PACKAGE_REPLACED (the process restarts right after an APK update killed
 * it) and BOOT_COMPLETED all funnel into one revive check.
 */
class HabitTimerBubbleWatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "beat: ${intent.action}")
        HabitTimerBubbleKeeper.ensureRunning(context.applicationContext)
    }
}
