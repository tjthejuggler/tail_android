package com.example.tail

import com.example.tail.data.TextSuggestionEngine
import com.example.tail.data.TextSuggestionEngine.HistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * Unit tests for the AI-meal-input autocomplete engine
 * ([TextSuggestionEngine.suggest]).
 */
class TextSuggestionEngineTest {

    private val today: LocalDate = LocalDate.of(2026, 12, 16)
    private val zone: ZoneId = ZoneId.systemDefault()

    /** Entry logged [daysAgo] at 12:00 local time. */
    private fun e(daysAgo: Long, text: String): HistoryEntry =
        HistoryEntry(today.minusDays(daysAgo).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), text)

    private val nowMillis: Long = today.atTime(15, 0).atZone(zone).toInstant().toEpochMilli()

    private fun texts(history: List<HistoryEntry>, query: String, limit: Int = 8): List<String> =
        TextSuggestionEngine.suggest(history, query, nowMillis, limit = limit).map { it.text }

    // ── Matching: words in common, anywhere ───────────────────────────────────

    @Test
    fun `query matches a word in the middle of an entry`() {
        val h = listOf(e(1, "Burger King lunch"), e(2, "Chicken rice"), e(3, "Salad"))
        assertEquals(listOf("Burger King lunch"), texts(h, "burger"))
    }

    @Test
    fun `query matches inside a word (substring) not just at word start`() {
        val h = listOf(e(1, "double cheeseburger with fries"), e(2, "chicken rice"))
        assertEquals(listOf("double cheeseburger with fries"), texts(h, "burger"))
    }

    @Test
    fun `query is case-insensitive`() {
        val h = listOf(e(1, "Nasi Lemak"))
        assertEquals(listOf("Nasi Lemak"), texts(h, "NASI"))
        assertEquals(listOf("Nasi Lemak"), texts(h, "lemak"))
    }

    @Test
    fun `multi-word query requires every word to match somewhere`() {
        val h = listOf(e(1, "Beef burger with cheese"), e(2, "Chicken burger"), e(3, "Beef taco"))
        // "beef burger" → only the entry containing BOTH words
        assertEquals(listOf("Beef burger with cheese"), texts(h, "beef burger"))
    }

    @Test
    fun `multi-word query matches words in any order`() {
        val h = listOf(e(1, "Beef burger with cheese"))
        assertEquals(listOf("Beef burger with cheese"), texts(h, "cheese beef"))
    }

    @Test
    fun `typing past the end of a short word still matches`() {
        // "burgers" contains the entry token "burger"
        val h = listOf(e(1, "burger"))
        assertEquals(listOf("burger"), texts(h, "burgers"))
    }

    @Test
    fun `a query word that appears nowhere rejects the entry`() {
        val h = listOf(e(1, "Chicken rice"))
        assertTrue(texts(h, "burger").isEmpty())
    }

    @Test
    fun `partial word (prefix) matches`() {
        val h = listOf(e(1, "Margherita pizza"), e(2, "Pasta carbonara"))
        assertEquals(listOf("Margherita pizza"), texts(h, "margh"))
    }

    // ── Ranking: recency-weighted ─────────────────────────────────────────────

    @Test
    fun `recent entries rank above older entries`() {
        val h = listOf(e(60, "Old burger"), e(1, "Fresh burger"), e(30, "Mid burger"))
        assertEquals(listOf("Fresh burger", "Mid burger", "Old burger"), texts(h, "burger"))
    }

    @Test
    fun `recency uses the most recent occurrence of a repeated entry`() {
        // "Repeated" was first logged long ago but eaten again yesterday →
        // it must outrank an entry last eaten 3 days ago.
        val h = listOf(e(90, "Repeated burger"), e(1, "Repeated burger"), e(3, "Other burger"))
        assertEquals(listOf("Repeated burger", "Other burger"), texts(h, "burger"))
    }

    @Test
    fun `frequency breaks ties between equally recent entries`() {
        val h = listOf(e(5, "Once"), e(5, "Often"), e(6, "Often"), e(7, "Often"))
        // Both last seen 5 days ago; "Often" has 3 occurrences vs 1.
        assertEquals(listOf("Often", "Once"), texts(h, ""))
    }

    // ── Jumpstart: empty query ────────────────────────────────────────────────

    @Test
    fun `empty query returns recent entries most-recent-first`() {
        val h = listOf(e(10, "Pizza"), e(0, "Burger"), e(2, "Tacos"))
        assertEquals(listOf("Burger", "Tacos", "Pizza"), texts(h, ""))
    }

    @Test
    fun `blank query (whitespace only) behaves like empty`() {
        val h = listOf(e(0, "Burger"), e(2, "Tacos"))
        assertEquals(listOf("Burger", "Tacos"), texts(h, "   "))
    }

    @Test
    fun `limit caps the number of suggestions`() {
        val h = (1..20).map { e(it.toLong(), "meal $it") }
        assertEquals(5, TextSuggestionEngine.suggest(h, "", nowMillis, limit = 5).size)
    }

    // ── Dedup / hygiene ───────────────────────────────────────────────────────

    @Test
    fun `repeated entries are deduplicated case-insensitively`() {
        val h = listOf(e(3, "BURGER"), e(2, "burger"), e(1, "Burger"))
        val result = TextSuggestionEngine.suggest(h, "", nowMillis)
        assertEquals(1, result.size)
        // The canonical text is the most recent casing
        assertEquals("Burger", result[0].text)
        assertEquals(3, result[0].count)
    }

    @Test
    fun `blank texts are ignored`() {
        val h = listOf(e(1, "   "), e(2, ""))
        assertTrue(TextSuggestionEngine.suggest(h, "", nowMillis).isEmpty())
    }

    @Test
    fun `exclude removes texts case-insensitively`() {
        val h = listOf(e(0, "Burger"), e(1, "Tacos"))
        assertEquals(
            listOf("Tacos"),
            TextSuggestionEngine.suggest(h, "", nowMillis, exclude = listOf("burger")).map { it.text }
        )
    }

    @Test
    fun `empty history yields nothing`() {
        assertTrue(TextSuggestionEngine.suggest(emptyList(), "burger", nowMillis).isEmpty())
    }

    // ── Match quality ─────────────────────────────────────────────────────────

    @Test
    fun `exact full-text match ranks above partial matches of same recency`() {
        val h = listOf(
            e(1, "burger"),
            e(1, "burger with cheese and bacon"),
            e(1, "cheeseburger deluxe meal")
        )
        assertEquals(
            listOf("burger", "burger with cheese and bacon", "cheeseburger deluxe meal"),
            texts(h, "burger")
        )
    }

    @Test
    fun `matched ranges point at the matching words for highlighting`() {
        val h = listOf(e(1, "Big Burger Meal"))
        val s = TextSuggestionEngine.suggest(h, "burger", nowMillis)[0]
        val highlighted = s.matchedRanges.map { s.text.substring(it.first, it.last + 1) }
        assertEquals(listOf("Burger"), highlighted)
    }

    @Test
    fun `daysAgo reflects the most recent occurrence`() {
        val s = TextSuggestionEngine.suggest(listOf(e(3, "Tacos")), "", nowMillis)[0]
        assertEquals(3L, s.daysAgo)
    }

    // ── Tokenizer ─────────────────────────────────────────────────────────────

    @Test
    fun `tokenizer splits on punctuation and keeps apostrophes`() {
        assertEquals(
            listOf("mcdonald's", "big", "mac", "2x"),
            TextSuggestionEngine.tokenize("McDonald's Big-Mac, 2x!")
        )
    }
}
