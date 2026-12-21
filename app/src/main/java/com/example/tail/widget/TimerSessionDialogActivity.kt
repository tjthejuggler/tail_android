package com.example.tail.widget

import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.example.tail.data.SettingsRepository
import com.example.tail.ui.theme.TailTheme
import com.example.tail.ui.grid.TimerSessionDialog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Transparent trampoline activity: the timer-session review dialog
 * ([TimerSessionDialog]) shown OUTSIDE the main app — the floating bubble
 * opens it when a Habit Stopwatch bubble (or a Habit Timer countdown stopped
 * early) is tapped. The dialog opens prefilled with
 * the timer's result (elapsed minutes + the stop time), so the common case
 * is a single "Save" tap; the user can adjust either value first.
 *
 * On Save the session is written through the shared verified path
 * ([writeTimerSession]) — the same write the bubble's automatic stop
 * performed before this dialog existed. Cancel records nothing (the timer
 * was already stopped and cleared by the caller).
 */
class TimerSessionDialogActivity : ComponentActivity() {

    companion object {
        const val ACTION_SHOW = "com.example.tail.widget.SHOW_TIMER_SESSION"
        const val EXTRA_HABIT_NAME = "habit_name"
        /** Elapsed whole minutes the timer measured (prefills the wheel). */
        const val EXTRA_MINUTES = "minutes"
        /** "HH:mm" end time the timer stopped at (prefills the time wheel). */
        const val EXTRA_END_TIME = "end_time"
        /** "yyyy-MM-dd" day the session belongs to (default: today). */
        const val EXTRA_DATE = "date"

        private const val TAG = "TimerSessionDialogAct"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val habitName = intent?.getStringExtra(EXTRA_HABIT_NAME)
        if (habitName.isNullOrBlank()) {
            finish()
            return
        }
        val minutes = intent?.getIntExtra(EXTRA_MINUTES, 0) ?: 0
        val now = java.time.LocalTime.now()
        val endTime = intent?.getStringExtra(EXTRA_END_TIME)
            ?: String.format(java.util.Locale.US, "%02d:%02d", now.hour, now.minute)
        val date = intent?.getStringExtra(EXTRA_DATE)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: LocalDate.now()
        val (initHour, initMinute) = parseTimerSessionEndTime(endTime)

        setContent {
            TailTheme(darkTheme = true) {
                // null = still resolving the gate; true/false = resolved.
                var allowed by remember { mutableStateOf<Boolean?>(null) }
                LaunchedEffect(habitName) {
                    val s = SettingsRepository(applicationContext).settingsFlow.first()
                    // Gate: only the app's timer/minutes habits (stopwatch,
                    // countdown, widget timers) use the review dialog.
                    // Anything else (stale intent, renamed habit) finishes
                    // quietly — the bubble already cleared the timer.
                    allowed = habitName in s.habitTimerHabits ||
                        habitName in s.habitCountdownHabits ||
                        habitName in s.widgetTimerMinutesPrimary ||
                        habitName in s.minutesEnabledHabits
                    if (allowed == false) finish()
                }
                if (allowed == true) {
                    TimerSessionDialog(
                        habitName = habitName,
                        dateLabel = if (date == LocalDate.now()) "today"
                            else date.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")),
                        initialMinutes = minutes,
                        initialHour24 = initHour,
                        initialMinute = initMinute,
                        onSave = { mins, h, m -> persistAndFinish(habitName, date, mins, h, m) },
                        onDismiss = { finish() }
                    )
                }
            }
        }
    }

    private fun persistAndFinish(habitName: String, date: LocalDate, minutes: Int, hour: Int, minute: Int) {
        lifecycleScope.launch {
            try {
                writeTimerSession(
                    applicationContext,
                    TimerSession(
                        habitName = habitName,
                        minutes = minutes,
                        date = date,
                        endTime = timerSessionStamp(hour, minute)
                    ),
                    // One submission = one session, whatever day it lands on.
                    sessions = 1
                )
            } catch (e: Exception) {
                Log.w(TAG, "Timer session save failed: ${e.message}")
                Toast.makeText(
                    applicationContext,
                    "Failed to save session: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                finish()
            }
        }
    }
}
