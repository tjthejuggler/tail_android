package com.example.tail.widget.bubble

import android.content.Context
import android.content.Intent
import com.example.tail.ui.timer.HabitCountdownRun
import com.example.tail.widget.FloatingBubbleService
import com.example.tail.widget.WidgetTimerStore

/**
 * Persists the floating bubble's state so it survives a process kill.
 *
 *  - **Trigger-app configuration** ([save] / [load]): the trigger habits and
 *    chess-readiness flag of the last bubble the monitor started, restored by
 *    the START_STICKY restart — the widget must never stay gone.
 *  - **Live habit-timer bubble** ([saveHabitTimer] / [liveHabitTimer]): the
 *    Habit Stopwatch / countdown "Habit Timer" bubble a habit tap started —
 *    which habit's clock it shows and, for a countdown, the run it is
 *    counting down. Written when that bubble starts or is re-shown, forgotten
 *    when its clock stops or the bubble is re-purposed. While the habit's
 *    timer is still running the bubble is WANTED, and
 *    [HabitTimerBubbleKeeper] brings it back after anything that took it down
 *    without a sticky restart (APK update, OEM cleanup, reboot).
 */
internal object BubbleStateStore {
    private const val PREFS = "tail_floating_bubble"
    private const val KEY_HABITS = "last_habits"
    private const val KEY_CHESS = "last_chess_readiness"
    private const val KEY_HABIT_TIMER_HABIT = "habit_timer_habit"
    private const val KEY_COUNTDOWN_LENGTH = "habit_timer_countdown_length"
    private const val KEY_COUNTDOWN_END = "habit_timer_countdown_end"

    /** Separator that cannot appear inside a habit name. */
    private const val SEP = "\u0000"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    data class State(val habitNames: List<String>, val chessReadiness: Boolean)

    fun save(context: Context, habits: List<String>, chess: Boolean) {
        prefs(context).edit()
            .putString(KEY_HABITS, habits.joinToString(SEP))
            .putBoolean(KEY_CHESS, chess)
            .apply()
    }

    fun load(context: Context): State {
        val p = prefs(context)
        val habits = p.getString(KEY_HABITS, null)
            ?.split(SEP)
            ?.filter { it.isNotBlank() }
            .orEmpty()
        return State(habits, p.getBoolean(KEY_CHESS, false))
    }

    // ── Live habit-timer bubble ────────────────────────────────────────────

    /**
     * The habit-timer bubble on record: the habit whose clock it shows, and
     * its countdown run when it is a countdown (null = stopwatch).
     */
    data class HabitTimer(val habit: String, val countdown: HabitCountdownRun?)

    fun saveHabitTimer(context: Context, habit: String, countdown: HabitCountdownRun?) {
        val editor = prefs(context).edit().putString(KEY_HABIT_TIMER_HABIT, habit)
        if (countdown == null) {
            editor.remove(KEY_COUNTDOWN_LENGTH).remove(KEY_COUNTDOWN_END)
        } else {
            editor.putInt(KEY_COUNTDOWN_LENGTH, countdown.lengthSeconds)
                .putLong(KEY_COUNTDOWN_END, countdown.endAtMillis)
        }
        editor.apply()
    }

    /** Forgets the habit-timer bubble — its clock stopped, or the bubble was re-purposed. */
    fun clearHabitTimer(context: Context) {
        prefs(context).edit()
            .remove(KEY_HABIT_TIMER_HABIT)
            .remove(KEY_COUNTDOWN_LENGTH)
            .remove(KEY_COUNTDOWN_END)
            .apply()
    }

    /**
     * The WANTED habit-timer bubble: the recorded one, provided its clock is
     * still running. A record whose timer has stopped is stale and is dropped
     * here (the record alone never resurrects anything).
     */
    fun liveHabitTimer(context: Context): HabitTimer? {
        val p = prefs(context)
        val habit = p.getString(KEY_HABIT_TIMER_HABIT, null) ?: return null
        if (!WidgetTimerStore.isTimerRunning(context, habit)) {
            clearHabitTimer(context)
            return null
        }
        val endAt = p.getLong(KEY_COUNTDOWN_END, 0L)
        val length = p.getInt(KEY_COUNTDOWN_LENGTH, 0)
        val run = if (endAt > 0L && length > 0) HabitCountdownRun(habit, length, endAt) else null
        return HabitTimer(habit, run)
    }

    /**
     * The start intent that re-shows [timer]'s bubble exactly as it was — the
     * stopwatch's [FloatingBubbleService.ACTION_HABIT_TIMER], or the
     * countdown's [FloatingBubbleService.ACTION_HABIT_COUNTDOWN] carrying the
     * run's full length and wall-clock end.
     */
    fun startIntent(context: Context, timer: HabitTimer): Intent =
        Intent(context, FloatingBubbleService::class.java)
            .setAction(
                if (timer.countdown != null) FloatingBubbleService.ACTION_HABIT_COUNTDOWN
                else FloatingBubbleService.ACTION_HABIT_TIMER
            )
            .putExtra(FloatingBubbleService.EXTRA_HABIT_NAME, timer.habit)
            .apply {
                timer.countdown?.let {
                    putExtra(FloatingBubbleService.EXTRA_COUNTDOWN_SECONDS, it.lengthSeconds)
                    putExtra(FloatingBubbleService.EXTRA_COUNTDOWN_END_AT, it.endAtMillis)
                }
            }

    /**
     * The countdown run a revive intent carries
     * ([FloatingBubbleService.EXTRA_COUNTDOWN_END_AT]) — null for a stopwatch
     * start or a plain re-show of a running clock.
     */
    fun revivedRun(intent: Intent): HabitCountdownRun? {
        val habit = intent.getStringExtra(FloatingBubbleService.EXTRA_HABIT_NAME) ?: return null
        val endAt = intent.getLongExtra(FloatingBubbleService.EXTRA_COUNTDOWN_END_AT, 0L)
        val length = intent.getIntExtra(FloatingBubbleService.EXTRA_COUNTDOWN_SECONDS, 0)
        return if (endAt > 0L && length > 0) HabitCountdownRun(habit, length, endAt) else null
    }
}
