package com.example.tail.data.debug

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * How the dev popup says times, durations and paths. Pure — no Android, no
 * locale magic — so the wording is unit-tested (DevFormatTest).
 */
object DevFormat {

    private val ISO_SECONDS: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneId.of("UTC"))

    /** The form the bridge writes its own timestamps in (UTC, to the second). */
    fun isoTimestamp(epochMs: Long): String = ISO_SECONDS.format(Instant.ofEpochMilli(epochMs))

    /** A bridge timestamp ("2026-12-22T11:03:04+00:00") as epoch ms, or null when unreadable. */
    fun parseIso(iso: String?): Long? = if (iso.isNullOrBlank()) null else try {
        OffsetDateTime.parse(iso).toInstant().toEpochMilli()
    } catch (_: Exception) {
        null
    }

    /** `45s`, `4m 05s`, `1h 02m` — how long a job took or has been running. */
    fun elapsed(sec: Int): String = when {
        sec < 60 -> "${sec}s"
        sec < 3600 -> "${sec / 60}m ${"%02d".format(sec % 60)}s"
        else -> "${sec / 3600}h ${"%02d".format((sec % 3600) / 60)}m"
    }

    private fun localDate(epochMs: Long): java.time.LocalDate =
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()

    private fun sameDay(a: Long, b: Long): Boolean = localDate(a) == localDate(b)

    private fun daysAgo(epochMs: Long, now: Long): Long =
        java.time.temporal.ChronoUnit.DAYS.between(localDate(epochMs), localDate(now))

    /** `18:04` in the phone's zone. */
    fun clock(epochMs: Long): String = at(epochMs, "HH:mm")

    fun date(epochMs: Long): String = at(epochMs, "d MMM uuuu")

    private fun at(epochMs: Long, pattern: String): String =
        DateTimeFormatter.ofPattern(pattern).withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(epochMs))

    /**
     * When something happened, for a list: `just now`, `5 min ago`, `3 h ago`,
     * `10:15` (earlier today), `Yesterday 18:04`, `Sat 09:12`, `Dec 20 09:12`.
     * A small clock skew (the laptop a minute ahead) is `just now`; a time far
     * ahead of this phone's clock — the laptop's clock is off by hours — is
     * its own date, so that is visible rather than hidden as "just now".
     */
    fun ago(epochMs: Long, now: Long): String {
        if (epochMs > now + AHEAD_MS) return at(epochMs, "d MMM HH:mm")
        val minutes = ((now - epochMs).coerceAtLeast(0)) / 60_000
        val days = daysAgo(epochMs, now)
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 6 * 60 && days == 0L -> "${minutes / 60} h ago"
            days == 1L -> "Yesterday ${clock(epochMs)}"
            days in 2L until 7L -> at(epochMs, "EEE HH:mm")
            days == 0L -> clock(epochMs)                    // today, six hours ago or more
            else -> at(epochMs, "d MMM HH:mm")
        }
    }

    fun ago(iso: String?, now: Long): String =
        parseIso(iso)?.let { ago(it, now) } ?: ""

    /** `over an hour`, `20 s` — how long until the next try, for "retrying in …". */
    fun until(epochMs: Long, now: Long): String {
        val sec = ((epochMs - now).coerceAtLeast(0) + 999) / 1000
        return when {
            sec < 60 -> "$sec s"
            sec < 3600 -> "${(sec + 59) / 60} min"
            else -> "over an hour"
        }
    }

    /**
     * A directory on the laptop, as the phone shows it: the user's home
     * folder becomes `~` (`/home/twain/Projects/pack` → `~/Projects/pack`).
     * It is the laptop's home, not this device's, so the path's shape decides.
     */
    fun shortDirectory(path: String): String {
        val home = HOME_PREFIX.find(path) ?: return path
        return "~" + path.substring(home.range.last + 1)
    }

    private val HOME_PREFIX = Regex("^/(home|Users)/[^/]+")

    /** Further ahead of the clock than this is a wrong clock, not a skew. */
    private const val AHEAD_MS = 60 * 60_000L

    /** `com.example.pack.ui.MainActivity` → `MainActivity`; a bare name stays. */
    fun activityLabel(className: String): String = className.substringAfterLast('.')

    /** A title for a list: whitespace run together, cut with an ellipsis. */
    fun oneLine(text: String, max: Int): String {
        val line = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return if (line.length <= max) line else line.take((max - 1).coerceAtLeast(0)) + "…"
    }
}
