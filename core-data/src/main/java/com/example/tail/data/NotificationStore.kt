package com.example.tail.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** DataStore holding the pending habit-ask notifications. */
private val Context.notificationsDataStore by preferencesDataStore(name = "habit_notifications")

/**
 * Single source of truth for pending "ask" notifications ([HabitNotification]).
 *
 * Every ask exists here first; the Android system notification and the in-app
 * center are both derived views of this list. Answering anywhere removes the
 * record here and cancels the matching system notification — that is what
 * makes an answer "dismiss everywhere".
 *
 * Also tracks the last date each scheduled habit ask fired ([scheduleLastFired])
 * so catch-up logic never re-asks the same habit twice in one day, even if the
 * exact alarm was missed (phone off, app killed) and the app only opens later.
 */
class NotificationStore(private val context: Context) {

    private val dataStore = context.notificationsDataStore

    companion object {
        private val KEY_NOTIFICATIONS = stringPreferencesKey("pending_notifications")
        private val KEY_SCHEDULE_LAST_FIRED = stringSetPreferencesKey("schedule_last_fired")
        private val KEY_MISSED_LAST_CHECKED = stringPreferencesKey("missed_last_checked")

        /** Encoded as "habit\u001Fyyyy-MM-dd" entries in a string set. */
        private const val FIRED_SEP = "\u001F"
    }

    /** Live list of pending asks, oldest first. */
    val notificationsFlow: Flow<List<HabitNotification>> = dataStore.data
        .map { HabitNotificationCodec.decode(it[KEY_NOTIFICATIONS]).sortedBy { n -> n.createdAtMillis } }

    /** Adds [notification]; no-op when an ask with the same id already exists. */
    suspend fun add(notification: HabitNotification) {
        dataStore.edit { prefs ->
            val current = HabitNotificationCodec.decode(prefs[KEY_NOTIFICATIONS])
            if (current.any { it.id == notification.id }) {
                return@edit
            }
            prefs[KEY_NOTIFICATIONS] = HabitNotificationCodec.encode(current + notification)
        }
    }

    /** Removes the ask with [id] (no-op when absent). */
    suspend fun remove(id: String) {
        dataStore.edit { prefs ->
            val current = HabitNotificationCodec.decode(prefs[KEY_NOTIFICATIONS])
            if (current.none { it.id == id }) return@edit
            prefs[KEY_NOTIFICATIONS] = HabitNotificationCodec.encode(current.filter { it.id != id })
        }
    }

    /** Replaces the stored ask with the same id as [notification] (no-op when absent). */
    suspend fun update(notification: HabitNotification) {
        dataStore.edit { prefs ->
            val current = HabitNotificationCodec.decode(prefs[KEY_NOTIFICATIONS])
            val target = current.indexOfFirst { it.id == notification.id }
            if (target < 0) return@edit
            val updated = current.toMutableList()
            updated[target] = notification
            prefs[KEY_NOTIFICATIONS] = HabitNotificationCodec.encode(updated)
        }
    }

    /** Marks the one-time flash as shown for [id] (no-op when absent). */
    suspend fun markFlashShown(id: String) {
        dataStore.edit { prefs ->
            val current = HabitNotificationCodec.decode(prefs[KEY_NOTIFICATIONS])
            val target = current.indexOfFirst { it.id == id }
            if (target < 0) return@edit
            val updated = current.toMutableList()
            updated[target] = updated[target].copy(flashShown = true)
            prefs[KEY_NOTIFICATIONS] = HabitNotificationCodec.encode(updated)
        }
    }

    /** Returns the pending ask with [id], or null. */
    suspend fun get(id: String): HabitNotification? {
        return notificationsFlow.first().firstOrNull { it.id == id }
    }

    /** "yyyy-MM-dd" of the last day the missed-reminder check ran. */
    suspend fun missedLastChecked(): String? = dataStore.data.first()[KEY_MISSED_LAST_CHECKED]

    /** Records that the missed-reminder check ran on [date] ("yyyy-MM-dd"). */
    suspend fun setMissedChecked(date: String) {
        dataStore.edit { prefs -> prefs[KEY_MISSED_LAST_CHECKED] = date }
    }

    /** habit → "yyyy-MM-dd" of the last day its scheduled ask fired. */
    suspend fun scheduleLastFired(): Map<String, String> {
        val raw = dataStore.data.first()[KEY_SCHEDULE_LAST_FIRED] ?: emptySet()
        return raw.mapNotNull { entry ->
            val idx = entry.indexOf(FIRED_SEP)
            if (idx <= 0) null else entry.substring(0, idx) to entry.substring(idx + 1)
        }.toMap()
    }

    /**
     * Moves every pending ask of [oldName] to [newName] — the habit label,
     * and the id where the habit name is baked in (scheduled asks, missed
     * reminders, not-done-by-this-time reminders). Returns the ids whose
     * SYSTEM notification must move too, as (old id, new id) pairs, so the
     * caller can cancel and re-post them. A "schedule:<habit>:<day>" answered
     * after the rename must still count for its day, so the date is kept.
     */
    suspend fun renameHabit(oldName: String, newName: String): List<Pair<String, String>> {
        var moved: List<Pair<String, String>> = emptyList()
        dataStore.edit { prefs ->
            val current = HabitNotificationCodec.decode(prefs[KEY_NOTIFICATIONS])
            val pairs = mutableListOf<Pair<String, String>>()
            val day = { id: String -> id.substringAfterLast(':') }
            val updated = current.map { n ->
                if (n.habitName != oldName) n else {
                    val pill = n.payload.takeIf { it.isNotBlank() }
                    val newId = when {
                        n.type == HabitNotification.TYPE_SCHEDULE -> "schedule:$newName:${day(n.id)}"
                        n.type == HabitNotification.TYPE_MISSED ->
                            "${MissedReminders.Target(newName, pill).key}:${day(n.id)}"
                        n.type == HabitNotification.TYPE_DEADLINE ->
                            DeadlineReminders.id(DeadlineReminders.Target(newName, pill), runCatching {
                                java.time.LocalDate.parse(day(n.id))
                            }.getOrDefault(java.time.LocalDate.now()))
                        else -> n.id
                    }
                    // A reminder's headline can be the habit name itself.
                    val title = if (n.title == oldName) newName else n.title
                    if (newId != n.id) pairs.add(n.id to newId)
                    n.copy(id = newId, habitName = newName, title = title)
                }
            }
            prefs[KEY_NOTIFICATIONS] = HabitNotificationCodec.encode(updated)
            // Fired-today markers: plain habit keys, and the composite
            // "habit\u0000pill" keys of the per-pill deadline reminders.
            val fired = (prefs[KEY_SCHEDULE_LAST_FIRED] ?: emptySet()).map { entry ->
                val key = entry.substringBefore(FIRED_SEP)
                val date = entry.substringAfter(FIRED_SEP)
                val newKey = when {
                    key == oldName -> newName
                    key.startsWith(oldName + "\u0000") -> newName + key.substring(oldName.length)
                    else -> key
                }
                newKey + FIRED_SEP + date
            }.toSet()
            prefs[KEY_SCHEDULE_LAST_FIRED] = fired
            moved = pairs
        }
        return moved
    }

    /** Records that [habit]'s scheduled ask fired on [date] ("yyyy-MM-dd"). */
    suspend fun setScheduleFired(habit: String, date: String) {
        dataStore.edit { prefs ->
            val raw = (prefs[KEY_SCHEDULE_LAST_FIRED] ?: emptySet())
                .filterNot { it.startsWith(habit + FIRED_SEP) }
                .toMutableSet()
            raw.add(habit + FIRED_SEP + date)
            prefs[KEY_SCHEDULE_LAST_FIRED] = raw.toSet()
        }
    }
}
