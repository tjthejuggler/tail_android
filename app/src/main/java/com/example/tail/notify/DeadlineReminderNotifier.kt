package com.example.tail.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.example.tail.data.AppSettings
import com.example.tail.data.DeadlineReminders
import com.example.tail.data.HabitNotification
import com.example.tail.data.HabitSchedule
import com.example.tail.data.HabitsRepository
import com.example.tail.data.MissedReminders
import com.example.tail.data.NotificationStore
import com.example.tail.data.PillLogParser
import com.example.tail.data.SettingsRepository
import com.example.tail.data.TextInputRepository
import kotlinx.coroutines.flow.first
import java.time.LocalDate

private const val TAG = "DeadlineReminder"

/**
 * Posts the "not done by this time" reminders ([DeadlineReminders] holds
 * the rules and codecs).
 *
 * Each target (a habit, or one pill of a pill-log habit) has its own daily
 * alarm. When it fires and the target has no entry today, a reminder is
 * posted — system notification + in-app bell center + one flash on the next
 * app open — at most once a day. Logged before the time → nothing that day.
 * Missed alarms (phone off, process killed) are caught up on app open.
 */
object DeadlineReminderNotifier {

    /** Every configured deadline target with its "HH:mm". */
    fun targets(settings: AppSettings): Map<DeadlineReminders.Target, String> {
        val out = LinkedHashMap<DeadlineReminders.Target, String>()
        // A pill-log habit's entry is the master switch for its per-pill
        // times; the habit as a whole has no deadline of its own then.
        settings.deadlineTimes.forEach { (habit, time) ->
            if (settings.pillDeadlineTimes[habit].isNullOrEmpty()) {
                out[DeadlineReminders.Target(habit)] = time
            }
        }
        settings.pillDeadlineTimes.forEach { (habit, pills) ->
            pills.forEach { (pill, time) -> out[DeadlineReminders.Target(habit, pill)] = time }
        }
        return out
    }

    fun isConfigured(settings: AppSettings): Boolean =
        settings.deadlineTimes.isNotEmpty() || settings.pillDeadlineTimes.any { it.value.isNotEmpty() }

    /**
     * Runs the deadline of one target: posts today's reminder when the
     * target is still configured, has not been logged today and has not
     * already reminded today. Returns the posted reminder, or null.
     */
    suspend fun fire(
        appContext: Context,
        habit: String,
        pill: String?,
        nowMillis: Long = System.currentTimeMillis()
    ): HabitNotification? {
        val settings = SettingsRepository(appContext).settingsFlow.first()
        val target = DeadlineReminders.Target(habit, pill)
        val time = targets(settings)[target] ?: return null // switched off since the alarm was set
        val store = NotificationStore(appContext)
        val today = LocalDate.now().toString()
        if (store.scheduleLastFired()[target.key] == today) return null
        store.setScheduleFired(target.key, today)

        val doneToday = try {
            isDoneToday(appContext, settings, habit, pill)
        } catch (e: Exception) {
            Log.w(TAG, "Could not check '$habit' for today — skipping its reminder: ${e.message}")
            return null
        }
        if (doneToday) {
            Log.i(TAG, "'$habit${pill?.let { " / $it" } ?: ""}' is already logged today — no reminder")
            return null
        }

        val ask = HabitNotification(
            id = DeadlineReminders.id(target, LocalDate.now()),
            habitName = habit,
            type = HabitNotification.TYPE_DEADLINE,
            title = pill ?: habit,
            question = if (pill == null) "\"$habit\" isn't logged yet today — do it now?"
                else "\"$pill\" isn't logged yet today — take it now?",
            createdAtMillis = nowMillis,
            payload = pill ?: ""
        )
        store.add(ask)
        HabitNotifier.postAsk(appContext, ask)
        Log.i(TAG, "Posted ${time} deadline reminder for '$habit${pill?.let { " / $it" } ?: ""}'")
        return ask
    }

    /** True when the habit (or that pill) has an entry dated today. */
    private suspend fun isDoneToday(
        appContext: Context,
        settings: AppSettings,
        habit: String,
        pill: String?
    ): Boolean {
        val today = LocalDate.now()
        if (pill == null) {
            if (settings.fileUri.isEmpty()) return false
            val count = HabitsRepository().loadDatabase(Uri.parse(settings.fileUri), appContext)
                .get(habit)?.get(today.toString()) ?: 0
            return count > 0
        }
        val uri = TextInputRepository.textUriOrNull(settings.textInputFileUris[habit])
        val log = TextInputRepository().loadTextLog(uri, appContext, habit)
        val catalog = PillLogParser.DEFAULT_CATALOG +
            settings.pillCatalog.filterKeys { it !in PillLogParser.LEGACY_REMOVED_CATALOG_KEYS }
        return MissedReminders.lastPillDates(log, catalog)[pill] == today
    }

    // ── Alarms ─────────────────────────────────────────────────────────────

    private fun pendingIntent(context: Context, target: DeadlineReminders.Target): PendingIntent {
        val intent = Intent(context, HabitAlarmReceiver::class.java).apply {
            action = HabitAlarmReceiver.ACTION_DEADLINE_FIRE
            putExtra(HabitAlarmReceiver.EXTRA_HABIT, target.habit)
            target.pill?.let { putExtra(HabitAlarmReceiver.EXTRA_PILL, it) }
        }
        return PendingIntent.getBroadcast(
            context,
            ("habitdeadline:" + target.key).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Schedules the next occurrence of [target]'s reminder at "HH:mm" [time]. */
    fun schedule(context: Context, target: DeadlineReminders.Target, time: String) {
        val next = HabitSchedule.nextOccurrenceMillis(time, System.currentTimeMillis()) ?: run {
            Log.w(TAG, "Ignoring malformed deadline time '$time' for '${target.habit}'")
            return
        }
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = pendingIntent(context, target)
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        } catch (e: SecurityException) {
            // No exact-alarm grant — an inexact alarm still fires.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        }
    }

    /** Cancels [target]'s reminder alarm (deadline switched off or renamed). */
    fun cancel(context: Context, target: DeadlineReminders.Target) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        am.cancel(pendingIntent(context, target))
    }

    /** Re-registers every configured deadline alarm (reboot, app open). */
    fun rescheduleAll(context: Context, settings: AppSettings) {
        targets(settings).forEach { (target, time) -> schedule(context, target, time) }
    }

    /**
     * App-open catch-up: fires every deadline whose time already passed
     * today. [fire] is once per day per target, so this is safe on every
     * ON_START; a missed alarm is thereby covered.
     */
    suspend fun catchUp(appContext: Context) {
        val settings = SettingsRepository(appContext).settingsFlow.first()
        val now = System.currentTimeMillis()
        for ((target, time) in targets(settings)) {
            if (HabitSchedule.passedToday(time, now)) {
                fire(appContext, target.habit, target.pill, now)
            }
        }
    }
}
