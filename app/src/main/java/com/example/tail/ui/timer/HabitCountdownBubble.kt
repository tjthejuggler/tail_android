package com.example.tail.ui.timer

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.tail.MainActivity
import com.example.tail.R
import com.example.tail.notify.HabitNotifier
import com.example.tail.ui.timer.formatCountdownRemaining
import com.example.tail.widget.FloatingBubbleService

/**
 * Starts the per-habit "Habit Timer" COUNTDOWN bubble for [habitName]: the
 * same floating-bubble machinery the Habit Stopwatch uses
 * ([com.example.tail.widget.startHabitStopwatchBubble]), in countdown mode —
 * the habit's icon, the REMAINING time counting down over every app, and an
 * automatic record of the FULL [seconds] (rounded to whole minutes) when zero
 * is reached. Tapping the bubble before that stops it and records the elapsed
 * minutes instead.
 *
 * The bubble needs the "Display over other apps" permission — callers check
 * `Settings.canDrawOverlays` first (see the tap dispatch in HabitGridScreen).
 * It stays until the user stops the clock, surviving process kills: the run
 * (habit, length, wall-clock end) is persisted in
 * `com.example.tail.widget.bubble.BubbleStateStore` and
 * `HabitTimerBubbleKeeper` revives the bubble after a kill, an APK update or
 * a reboot — a countdown that ended meanwhile completes the moment it is back.
 */
fun startHabitCountdownBubble(context: Context, habitName: String, seconds: Int) {
    val intent = Intent(context, FloatingBubbleService::class.java)
        .setAction(FloatingBubbleService.ACTION_HABIT_COUNTDOWN)
        .putExtra(FloatingBubbleService.EXTRA_HABIT_NAME, habitName)
        .putExtra(FloatingBubbleService.EXTRA_COUNTDOWN_SECONDS, seconds)
    context.startForegroundService(intent)
}

/** Stable system notification id of the "countdown finished" notice. */
private val COUNTDOWN_DONE_NOTIFICATION_ID = "habit_countdown_done".hashCode()

/**
 * Posts the "⏲ <habit> — timer done" notification when a countdown completes:
 * an informational notice on the app's existing notices channel
 * ([HabitNotifier.CHANNEL_ID_INFO]), styled like [HabitNotifier.postAsk]
 * (small Tail icon, tap opens the app, auto-cancel). Safe to call without
 * POST_NOTIFICATIONS — the recorded session never depends on it.
 */
internal fun notifyCountdownCompleted(context: Context, run: HabitCountdownRun) {
    try {
        HabitNotifier.ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val openApp = PendingIntent.getActivity(
            context,
            COUNTDOWN_DONE_NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // Wording stays true even in the rare case the write right after it fails
        // (that failure has its own toast in FloatingBubbleService.writeMinutesToHabit).
        val notification = Notification.Builder(context, HabitNotifier.CHANNEL_ID_INFO)
            .setSmallIcon(R.drawable.ic_stat_tail)
            .setContentTitle("⏲ ${run.habit} — timer done")
            .setContentText("The ${formatCountdownRemaining(run.lengthSeconds * 1_000L)} countdown finished")
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        nm.notify(COUNTDOWN_DONE_NOTIFICATION_ID, notification)
    } catch (e: SecurityException) {
        // POST_NOTIFICATIONS not granted — the minutes are recorded regardless.
    } catch (e: Exception) {
        // A notification failure must never interfere with the recorded session.
    }
}
