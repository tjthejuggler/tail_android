package com.example.tail.data

import java.time.LocalDate

/**
 * "Missed" reminders — the nagging kind of notification.
 *
 * Unlike scheduled asks (same question every day at a fixed time) a missed
 * reminder only fires once a habit — or, for pill-log habits, one specific
 * pill — has not been logged for N days, and then keeps firing EVERY day
 * until it is done again:
 *
 *   last done = L, today = T  →  daysSince = T − L
 *   due when daysSince ≥ N    (done today → daysSince 0 → never due)
 *
 * With N = 1 the reminder comes the first day after a skipped day; N = 3
 * comes three days after the last one. A habit with no history at all is
 * never due (there is no baseline to measure the gap from).
 *
 * Pure logic + persistence codecs only; the Android side lives in
 * [com.example.tail.notify.MissedReminderNotifier].
 */
object MissedReminders {

    /** Days without a habit before the reminder starts; seeded on toggle-on. */
    const val DEFAULT_DAYS = 3

    /** Default daily check time ("HH:mm"), when the day is mostly logged. */
    const val DEFAULT_CHECK_TIME = "20:00"

    const val ID_PREFIX = "missed:"

    private const val PAIR_SEP = "|||"
    private const val KV_SEP = "\u0000"
    private const val INNER_SEP = "\u0001"

    // ── Codec: habit → (pill → days) ───────────────────────────────────────

    /**
     * Serialises the per-pill thresholds. Outer format is the settings
     * map scheme ("habit\x00value|||…"); each value holds the inner map
     * as "pill\x01days|pill\x01days".
     */
    fun encodePillDays(map: Map<String, Map<String, Int>>): String =
        map.entries.joinToString(PAIR_SEP) { (habit, pills) ->
            habit + KV_SEP + pills.entries.joinToString("|") { (pill, days) ->
                pill + INNER_SEP + days
            }
        }

    /** Inverse of [encodePillDays]; malformed pairs are skipped. */
    fun decodePillDays(raw: String?): Map<String, Map<String, Int>> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(PAIR_SEP).mapNotNull { pair ->
            val idx = pair.indexOf(KV_SEP)
            if (idx <= 0) return@mapNotNull null
            val habit = pair.substring(0, idx)
            val pills = pair.substring(idx + 1).split('|').mapNotNull { item ->
                val i = item.indexOf(INNER_SEP)
                if (i <= 0) return@mapNotNull null
                val days = item.substring(i + 1).toIntOrNull() ?: return@mapNotNull null
                item.substring(0, i) to days
            }.toMap()
            if (pills.isEmpty()) null else habit to pills
        }.toMap()
    }

    // ── Notification ids ───────────────────────────────────────────────────

    /** One due target: a whole habit, or one pill of a pill-log habit. */
    data class Target(val habit: String, val pill: String? = null) {
        /** "missed:<kind>:<key>" — the part shared by every day's reminder. */
        val key: String =
            ID_PREFIX + (if (pill == null) "habit" else "pill") + ":" +
                (if (pill == null) habit else "$habit\u0000$pill").hashCode().toUInt()
    }

    /** Stable per-day id for [target]'s reminder on [date]. */
    fun id(target: Target, date: LocalDate): String = "${target.key}:${date}"

    /**
     * The target key of a missed-reminder id ("missed:…:<key>", date
     * stripped), or null when [notificationId] is not a missed reminder.
     */
    fun targetKey(notificationId: String): String? {
        if (!notificationId.startsWith(ID_PREFIX)) return null
        val idx = notificationId.lastIndexOf(':')
        return if (idx <= ID_PREFIX.length) null else notificationId.substring(0, idx)
    }

    // ── Gap evaluation (pure) ──────────────────────────────────────────────

    /** One due reminder: [days] = full days since the last time. */
    data class Due(val target: Target, val days: Int)

    /**
     * Latest day each habit was done (count > 0), from the habits database
     * (`habit → "yyyy-MM-dd" → count`). Unparseable dates are ignored.
     */
    fun lastDoneDates(db: Map<String, Map<String, Int>>): Map<String, LocalDate> {
        val out = HashMap<String, LocalDate>()
        for ((habit, days) in db) {
            var latest: LocalDate? = null
            for ((dateStr, count) in days) {
                if ((count ?: 0) <= 0) continue
                val d = parseDate(dateStr) ?: continue
                if (latest == null || d.isAfter(latest)) latest = d
            }
            latest?.let { out[habit] = it }
        }
        return out
    }

    /**
     * Latest day each pill was taken, live-parsed from the raw text log
     * (timestamp "yyyy-MM-dd HH:mm:ss" → text, possibly multi-line) against
     * the catalog — the same [PillLogParser.matchPill] the dose sidecar
     * uses, so "Omega" and "Omega-3 Sunday Natural" are one pill.
     */
    fun lastPillDates(
        textLog: Map<String, String>,
        catalog: Map<String, String>
    ): Map<String, LocalDate> {
        val out = HashMap<String, LocalDate>()
        for ((ts, value) in textLog) {
            val day = parseDate(ts.take(10)) ?: continue
            for (line in PillLogParser.splitLines(value)) {
                val pill = PillLogParser.matchPill(line, catalog) ?: continue
                val prev = out[pill]
                if (prev == null || day.isAfter(prev)) out[pill] = day
            }
        }
        return out
    }

    /** Days between [lastDone] and [today]; null when there is no history. */
    fun daysSince(lastDone: LocalDate?, today: LocalDate): Int? =
        lastDone?.let { java.time.temporal.ChronoUnit.DAYS.between(it, today).toInt() }

    private fun due(target: Target, lastDone: LocalDate?, threshold: Int, today: LocalDate): Due? {
        val since = daysSince(lastDone, today) ?: return null
        return if (since >= threshold) Due(target, since) else null
    }

    /**
     * Whole-habit reminders that are due today. Pill-log habits
     * ([pillHabits]) are skipped here even when their master toggle is on
     * — their gaps are per pill ([pillDue]).
     */
    fun habitDue(
        thresholds: Map<String, Int>,
        lastDone: Map<String, LocalDate>,
        pillHabits: Set<String>,
        today: LocalDate
    ): List<Due> = thresholds.mapNotNull { (habit, n) ->
        if (habit in pillHabits) null
        else due(Target(habit), lastDone[habit], n, today)
    }

    /** Per-pill reminders that are due today for one pill-log habit. */
    fun pillDue(
        habit: String,
        thresholds: Map<String, Int>,
        lastTaken: Map<String, LocalDate>,
        today: LocalDate
    ): List<Due> = thresholds.mapNotNull { (pill, n) ->
        due(Target(habit, pill), lastTaken[pill], n, today)
    }

    /** Days plural helper: "1 day" / "3 days". */
    fun daysWord(days: Int): String = if (days == 1) "1 day" else "$days days"

    private fun parseDate(s: String): LocalDate? = try {
        LocalDate.parse(s)
    } catch (e: Exception) {
        null
    }
}
