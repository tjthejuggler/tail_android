package com.example.tail.widget

import android.content.Context
import android.content.Intent

/**
 * Starts the per-habit "Habit STOPWATCH" bubble for [habitName] (edit-mode
 * toggle "⏱ Habit Stopwatch"). The bubble shows the habit's own icon, starts
 * the habit's stopwatch immediately, stays visible over every app, and a tap
 * on it stops & records the elapsed minutes and then opens the habit's input
 * window (or the increment is recorded as part of the stop for plain habits).
 *
 * The bubble stays up until that tap. It is recorded as "wanted"
 * (`com.example.tail.widget.bubble.BubbleStateStore`) and
 * `HabitTimerBubbleKeeper` brings it back after anything that skipped the
 * sticky restart (APK update, OEM cleanup, reboot); meanwhile the trigger-app
 * monitor never re-purposes, hides or sweeps it (FloatingBubbleService's
 * `habitTimerOwnsBubble`).
 *
 * Naming: this type was called "Habit Timer" until the countdown type took
 * that name (2026-12-21). The file name, the service action
 * ([FloatingBubbleService.ACTION_HABIT_TIMER]) and the persisted settings
 * field keep the legacy "timer" name for data compatibility; the countdown
 * type is started by `com.example.tail.ui.timer.startHabitCountdownBubble`.
 */
fun startHabitStopwatchBubble(context: Context, habitName: String) {
    val intent = Intent(context, FloatingBubbleService::class.java)
        .setAction(FloatingBubbleService.ACTION_HABIT_TIMER)
        .putExtra(FloatingBubbleService.EXTRA_HABIT_NAME, habitName)
    context.startForegroundService(intent)
}
