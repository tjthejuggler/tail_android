package com.example.tail.ui.timer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.tail.widget.FloatingBubbleService

/**
 * The "Habit Timer" countdown's wake-up call. The bubble service tracks the
 * countdown with a main-looper callback, but that callback sleeps whenever
 * the CPU does (screen off) — so the completion could sit unnoticed until
 * the phone woke for some other reason. An AlarmManager alarm does not: it
 * brings the service back at the wall-clock end, where
 * [FloatingBubbleService.ACTION_HABIT_COUNTDOWN_FINISH] finishes a countdown
 * that has really ended (and ignores one that was stopped early).
 *
 * Exact when the app holds the exact-alarm allowance; otherwise
 * `setAndAllowWhileIdle`, which still fires in doze, only in its maintenance
 * windows (minutes late at worst — never a different recorded length).
 */
internal object CountdownAlarm {
    private const val REQUEST_CODE = 7_311

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getForegroundService(
        context,
        REQUEST_CODE,
        Intent(context, FloatingBubbleService::class.java)
            .setAction(FloatingBubbleService.ACTION_HABIT_COUNTDOWN_FINISH),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /** Arms the wake-up for the countdown that ends at [endAtMillis] (wall clock). */
    fun schedule(context: Context, endAtMillis: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        try {
            val pi = pendingIntent(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endAtMillis, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endAtMillis, pi)
            }
        } catch (e: SecurityException) {
            // Exact-alarm allowance revoked between the check and the call: the
            // in-process callback still finishes the countdown while the phone is awake.
        }
    }

    /** Disarms the wake-up (countdown stopped, replaced or finished). */
    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent(context))
    }
}
