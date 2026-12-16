package com.example.tail.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * In-app autocomplete for the AI MEAL INPUT (the "describe what you ate" box).
 *
 * The engine is PURE (no Android deps) so it is trivially unit-testable. It
 * takes the habit's past meal descriptions — the exact text the user typed or
 * dictated before "Parse with AI" — plus the current partial query, and
 * returns the most likely full descriptions, best first.
 *
 * ## Matching — "words in common", not "starts with"
 * Query and history are tokenised into lower-cased words (letters/digits,
 * apostrophes kept). A history entry matches when EVERY query token is
 * matched by SOME entry token, where a token match is either:
 *  - the entry token STARTS WITH the query token (prefix), or
 *  - the query token is CONTAINED in the entry token (substring — so
 *    "burger" matches "cheeseburger"), or
 *  - the query token is longer and CONTAINS the entry token (so typing
 *    past the end of a short word still finds it).
 * Hence typing "burger" surfaces "Burger King lunch", "double cheeseburger"
 * etc. — the match can be anywhere in the entry, in any word.
 *
 * ## Ranking — recent beats old, but frequency still matters
 * Each distinct entry text (case-insensitive identity) keeps its most recent
 * timestamp and total occurrence count. Score =
 *  - RECENCY: exponential decay from the newest occurrence (half-life
 *    [DEFAULT_HALF_LIFE_DAYS]); a meal eaten 2 days ago outranks one from
 *    3 months ago. This is the dominant term, exactly as requested — when
 *    many meals match, the recently-eaten ones float to the top.
 *  - FREQUENCY: log-scaled count, a mild tie-breaker so a regular meal beats
 *    a one-off of identical recency.
 *  - MATCH QUALITY: word-START matches score higher than substring matches,
 *    and covering more of the entry's words scores higher than fewer. An
 *    exact full-text match ranks first.
 *
 * Empty query → the recency/frequency ranking alone ("jumpstart": show the
 * user their recent meals the moment the dialog opens, before they type).
 */
object TextSuggestionEngine {

    /** Recency decay half-life, in days. */
    const val DEFAULT_HALF_LIFE_DAYS = 14.0

    /** Default maximum number of suggestions returned. */
    const val DEFAULT_LIMIT = 8

    /** Word splitter: letters, digits and apostrophes. Everything else is a boundary. */
    private val WORD_REGEX = Regex("[\\p{L}\\p{N}']+")

    /** One past entry: when it happened (epoch millis) and the text that was submitted. */
    data class HistoryEntry(val timestampMillis: Long, val text: String)

    /** One scored suggestion. [text] is the exact string to fill into the field. */
    data class Suggestion(
        val text: String,
        val score: Double,
        /** Days since the most recent occurrence, for UI hints. */
        val daysAgo: Long,
        /** How many times this exact text was logged. */
        val count: Int,
        /** The character ranges in [text] (by word) that matched the query, for highlighting. */
        val matchedRanges: List<IntRange>
    )

    private class Candidate(
        /** Canonical (most recent) casing — refreshed whenever a newer occurrence is seen. */
        var text: String,
        var lastSeenMillis: Long,
        var count: Int = 0
    )

    /**
     * Computes suggestions for [query] from [history].
     *
     * @param nowMillis  injectable "now" (epoch millis) for tests.
     * @param limit      max suggestions returned.
     * @param exclude    texts (exact, case-insensitive) to leave out.
     */
    fun suggest(
        history: List<HistoryEntry>,
        query: String,
        nowMillis: Long = System.currentTimeMillis(),
        halfLifeDays: Double = DEFAULT_HALF_LIFE_DAYS,
        limit: Int = DEFAULT_LIMIT,
        exclude: Collection<String> = emptySet()
    ): List<Suggestion> {
        val today = Instant.ofEpochMilli(nowMillis).atZone(ZoneId.systemDefault()).toLocalDate()
        val excludedLower = exclude.map { it.trim().lowercase() }.toSet()

        // ── 1. Collapse history into distinct candidates ──────────────────────
        val byKey = LinkedHashMap<String, Candidate>()
        for (h in history) {
            val trimmed = h.text.trim()
            if (trimmed.isEmpty()) continue
            val key = trimmed.lowercase()
            if (key in excludedLower) continue
            val c = byKey.getOrPut(key) { Candidate(trimmed, h.timestampMillis) }
            c.count++
            // The canonical casing is whichever variant was seen most recently.
            if (h.timestampMillis >= c.lastSeenMillis) {
                c.lastSeenMillis = h.timestampMillis
                c.text = trimmed
            }
        }

        val queryTokens = tokenize(query)
        val scored = ArrayList<Suggestion>(byKey.size)

        for (c in byKey.values) {
            var quality = 0.0
            var ranges: List<IntRange> = emptyList()
            if (queryTokens.isNotEmpty()) {
                val m = match(c.text, queryTokens)
                if (m == null) continue           // some query word unmatched → not a suggestion
                quality = m.first
                ranges = m.second
            }
            // ── 2. Score ──────────────────────────────────────────────────────
            val seenDate = c.lastSeenMillis?.let {
                Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
            }
            val daysAgo = seenDate?.let { java.time.temporal.ChronoUnit.DAYS.between(it, today) }
                ?.coerceAtLeast(0L) ?: Long.MAX_VALUE / 4
            val recency = Math.exp(-daysAgo / halfLifeDays)
            val frequency = kotlin.math.ln(1.0 + c.count)
            // Recency dominates (×10); frequency is a gentle tie-breaker;
            // match quality only orders entries of similar recency.
            val score = 10.0 * recency + frequency + quality
            scored.add(Suggestion(c.text, score, daysAgo, c.count, ranges))
        }

        return scored
            .sortedWith(compareByDescending<Suggestion> { it.score }.thenBy { it.text })
            .take(limit.coerceAtLeast(0))
    }

    /** Tokenises into lower-cased words. */
    fun tokenize(s: String): List<String> =
        WORD_REGEX.findAll(s).map { it.value.lowercase() }.filter { it.isNotEmpty() }.toList()

    /**
     * Does [text] match ALL [queryTokens]? Returns (quality, matchedRanges) or null.
     * Quality: each query token contributes 1.0 for a whole-word or word-start
     * match, 0.6 for a substring (inside-word) match, 0.5 when the query token
     * contains the entry token; plus a coverage bonus (fraction of the entry's
     * words that were hit). Exact full-text match → +2.
     */
    private fun match(text: String, queryTokens: List<String>): Pair<Double, List<IntRange>>? {
        val words = WORD_REGEX.findAll(text).toList()
        if (words.isEmpty()) return null
        val entryTokens = words.map { it.value.lowercase() }
        var quality = 0.0
        val hitWords = HashSet<Int>()
        for (q in queryTokens) {
            var best = 0.0
            var bestIdx = -1
            entryTokens.forEachIndexed { i, e ->
                val w = when {
                    e == q -> 1.0
                    e.startsWith(q) -> 1.0
                    e.contains(q) -> 0.6
                    q.contains(e) -> 0.5      // typed past a short word ("burgers" → "burger")
                    else -> 0.0
                }
                if (w > best) { best = w; bestIdx = i }
            }
            if (bestIdx < 0) return null      // this query word appears nowhere → reject
            quality += best
            hitWords.add(bestIdx)
        }
        quality += 0.4 * hitWords.size / entryTokens.size.toDouble()
        if (text.trim().lowercase() == queryTokens.joinToString(" ")) quality += 2.0
        val ranges = hitWords.map { words[it].range }
        return quality to ranges
    }
}
