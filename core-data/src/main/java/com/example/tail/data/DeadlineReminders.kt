package com.example.tail.data

import java.time.LocalDate

/**
 * "Not done by this time" reminders — the time-of-day counterpart of the
 * missed reminders ([MissedReminders]).
 *
 * Every day at the habit's (or one pill's) time, if it has not been logged
 * TODAY, a reminder is posted: "X isn't logged yet — do it now?". Done
 * before the time → nothing that day. One reminder per day and target.
 *
 * Pure logic + persistence codecs only; the Android side lives in
 * [com.example.tail.notify.DeadlineReminderNotifier].
 */
object DeadlineReminders {

    const val ID_PREFIX = "deadline:"

    /** Separator joining habit and pill in a composite key (never in names). */
    private const val PAIR = "\u0000"
    private const val OUTER_SEP = "|||"
    private const val KV_SEP = "\u0000"
    private const val INNER_SEP = "\u0001"

    /** One deadline target: a whole habit, or one pill of a pill-log habit. */
    data class Target(val habit: String, val pill: String? = null) {
        /** Stable composite key; also the "fired today" marker's key. */
        val key: String = if (pill == null) habit else habit + PAIR + pill

        /** "deadline:<kind>:<hash>" — shared by every day's reminder. */
        val notificationKey: String =
            ID_PREFIX + (if (pill == null) "habit" else "pill") + ":" + key.hashCode().toUInt()
    }

    /** Stable per-day notification id for [target] on [date]. */
    fun id(target: Target, date: LocalDate): String = "${target.notificationKey}:${date}"

    /** The per-target part of a deadline notification id, or null. */
    fun targetKey(notificationId: String): String? {
        if (!notificationId.startsWith(ID_PREFIX)) return null
        val idx = notificationId.lastIndexOf(':')
        return if (idx <= ID_PREFIX.length) null else notificationId.substring(0, idx)
    }

    /** Rebuilds a target key from its parts (the inverse of [Target.key]). */
    fun targetKey(habit: String, pill: String?): String = Target(habit, pill).key

    // ── Codec: habit → (pill → "HH:mm") ───────────────────────────────────

    /** Outer format is the settings map scheme; the inner map is "pill\x01time|…". */
    fun encodePillTimes(map: Map<String, Map<String, String>>): String =
        map.entries.joinToString(OUTER_SEP) { (habit, pills) ->
            habit + KV_SEP + pills.entries.joinToString("|") { (pill, time) -> pill + INNER_SEP + time }
        }

    /** Inverse of [encodePillTimes]; malformed pairs are skipped. */
    fun decodePillTimes(raw: String?): Map<String, Map<String, String>> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(OUTER_SEP).mapNotNull { pair ->
            val idx = pair.indexOf(KV_SEP)
            if (idx <= 0) return@mapNotNull null
            val habit = pair.substring(0, idx)
            val pills = pair.substring(idx + 1).split('|').mapNotNull { item ->
                val i = item.indexOf(INNER_SEP)
                if (i <= 0) null else item.substring(0, i) to item.substring(i + 1)
            }.toMap()
            if (pills.isEmpty()) null else habit to pills
        }.toMap()
    }

    // ── Evaluation (pure) ─────────────────────────────────────────────────

    /** One due reminder: the target whose time has arrived unlogged. */
    data class Due(val target: Target, val time: String)

    /**
     * Whole-habit deadlines that are due: [times] habit → "HH:mm", for
     * every habit without a positive count today ([todayCounts]).
     */
    fun habitDue(times: Map<String, String>, todayCounts: Map<String, Int>): List<Due> =
        times.mapNotNull { (habit, time) ->
            if (HabitSchedule.parseTime(time) == null) null
            else if ((todayCounts[habit] ?: 0) > 0) null
            else Due(Target(habit), time)
        }

    /** Per-pill deadlines that are due for one pill-log habit. */
    fun pillDue(
        habit: String,
        times: Map<String, String>,
        takenToday: Set<String>
    ): List<Due> = times.mapNotNull { (pill, time) ->
        if (HabitSchedule.parseTime(time) == null || pill in takenToday) null
        else Due(Target(habit, pill), time)
    }
}
