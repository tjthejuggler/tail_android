package com.example.tail.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.example.tail.data.HabitNotification
import com.example.tail.data.HabitsRepository
import com.example.tail.data.MissedReminders
import com.example.tail.data.NotificationStore
import com.example.tail.data.PillLogParser
import com.example.tail.data.SettingsRepository
import com.example.tail.data.TextInputRepository
import kotlinx.coroutines.flow.first
import java.time.LocalDate

private const val TAG = "MissedReminder"

/**
 * Posts and keeps fresh the "you haven't done X in N days" reminders
 * ([MissedReminders] holds the gap rules and the codecs).
 *
 * One check per day, at the configured time ([MissedReminders.checkTime]):
 * every habit (or, for pill-log habits, every pill) whose gap has reached
 * its threshold gets a reminder — system notification + in-app bell center
 * + one flash on the next app open. Yesterday's unacknowledged reminder for
 * the same target is replaced, so a long gap stays ONE notification whose
 * count grows ("4 days", "5 days", …) instead of a pile, and reminders whose
 * target was done since are cleared. Runs from the daily alarm
 * ([HabitAlarmReceiver]), after a reboot, and from the app-open catch-up.
 */
object MissedReminderNotifier {

    /**
     * Evaluates all configured reminders and syncs the notification system.
     *
     * @param force Run even if today's check already happened (used right
     *   after the user edits a threshold or the check time).
     */
    suspend fun checkAndPost(appContext: Context, force: Boolean = false) {
        val settingsRepo = SettingsRepository(appContext)
        val settings = settingsRepo.settingsFlow.first()
        val habitDays = settings.missedReminderDays
        val pillDays = settings.pillMissedReminderDays
        if (!force) {
            val last = NotificationStore(appContext).missedLastChecked()
            if (last == LocalDate.now().toString()) return
        }
        val today = LocalDate.now()
        NotificationStore(appContext).setMissedChecked(today.toString())

        val due = mutableListOf<MissedReminders.Due>()
        try {
            // Whole habits — straight from the habits database counts.
            if (habitDays.isNotEmpty() && settings.fileUri.isNotEmpty()) {
                val db = HabitsRepository().loadDatabase(Uri.parse(settings.fileUri), appContext)
                val lastDone = MissedReminders.lastDoneDates(db)
                due += MissedReminders.habitDue(habitDays, lastDone, settings.pillLogHabits, today)
            }
            // Pills — live-parsed from each habit's raw text log.
            val catalog = PillLogParser.DEFAULT_CATALOG +
                settings.pillCatalog.filterKeys { it !in PillLogParser.LEGACY_REMOVED_CATALOG_KEYS }
            for ((habit, thresholds) in pillDays) {
                // The habit-level entry is the pill habit's master switch.
                if (thresholds.isEmpty() || habit !in habitDays) continue
                val uri = TextInputRepository.textUriOrNull(settings.textInputFileUris[habit])
                val log = try {
                    TextInputRepository().loadTextLog(uri, appContext, habit)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to load pill log for '$habit': ${e.message}")
                    continue
                }
                due += MissedReminders.pillDue(
                    habit, thresholds, MissedReminders.lastPillDates(log, catalog), today
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Missed-reminder evaluation failed: ${e.message}")
        }

        sync(appContext, due)
        Log.i(TAG, "Checked missed reminders — ${due.size} due")
    }

    /** Replaces stale reminders with today's [due] set. */
    private suspend fun sync(appContext: Context, due: List<MissedReminders.Due>) {
        val store = NotificationStore(appContext)
        val today = LocalDate.now()
        val todayIds = due.map { MissedReminders.id(it.target, today) }.toSet()
        // 1. Clear every stored reminder: a target still due is re-posted
        //    below with today's count (same id, so it is just refreshed);
        //    one that was done since simply disappears.
        for (old in store.notificationsFlow.first()) {
            if (old.type != HabitNotification.TYPE_MISSED || old.id in todayIds) continue
            store.remove(old.id)
            HabitNotifier.cancelAsk(appContext, old.id)
        }
        // 2. Post today's reminders.
        for (item in due) {
            val ask = build(item, today, System.currentTimeMillis())
            store.add(ask)
            HabitNotifier.postAsk(appContext, ask)
        }
    }

    /** The notification record for one due reminder on [today]. */
    fun build(item: MissedReminders.Due, today: LocalDate, nowMillis: Long): HabitNotification {
        val t = item.target
        val days = MissedReminders.daysWord(item.days)
        val pill = t.pill
        return if (pill == null) {
            HabitNotification(
                id = MissedReminders.id(t, today),
                habitName = t.habit,
                type = HabitNotification.TYPE_MISSED,
                title = t.habit,
                question = "No \"${t.habit}\" for $days — do it now?",
                createdAtMillis = nowMillis
            )
        } else {
            HabitNotification(
                id = MissedReminders.id(t, today),
                habitName = t.habit,
                type = HabitNotification.TYPE_MISSED,
                title = pill,
                // The pill's name travels in the payload: "Yes" logs it.
                question = "No \"$pill\" for $days — take it now?",
                createdAtMillis = nowMillis,
                payload = pill
            )
        }
    }

    /** True when any missed reminder is configured (the daily alarm is needed). */
    fun isConfigured(settings: com.example.tail.data.AppSettings): Boolean =
        settings.missedReminderDays.isNotEmpty()

    private fun firePendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, HabitAlarmReceiver::class.java).apply {
            action = HabitAlarmReceiver.ACTION_MISSED_FIRE
        }
        return PendingIntent.getBroadcast(
            context,
            "missedreminder".hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Next daily check alarm at the configured "HH:mm" (replaces the previous). */
    fun schedule(context: Context, time: String) {
        val next = com.example.tail.data.HabitSchedule.nextOccurrenceMillis(time, System.currentTimeMillis())
            ?: run {
                Log.w(TAG, "Ignoring malformed check time '$time'")
                return
            }
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, firePendingIntent(context))
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, firePendingIntent(context))
        }
    }

    /** Cancels the daily check alarm (last reminder switched off). */
    fun cancel(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        am.cancel(firePendingIntent(context))
    }
}
