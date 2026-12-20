package com.example.tail

import com.example.tail.data.location.PlaceNameRules
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the structural settlement-name rules that keep numbered quarters
 * ("17 Eylül", "600 Evler"), districts and micro-locations out of the
 * cities & towns stats.
 */
class PlaceNameRulesTest {

    // ── The exact leaks from the user's data ─────────────────────────────────

    @Test
    fun `rejects the turkish numbered quarters from the bug report`() {
        assertFalse(PlaceNameRules.looksLikeSettlement("17 Eylül"))
        assertFalse(PlaceNameRules.looksLikeSettlement("600 Evler"))
    }

    // ── Numbered-prefix shapes ───────────────────────────────────────────────

    @Test
    fun `rejects other numbered quarter shapes`() {
        assertFalse(PlaceNameRules.looksLikeSettlement("4. Levent"))
        assertFalse(PlaceNameRules.looksLikeSettlement("2nd District"))
        assertFalse(PlaceNameRules.looksLikeSettlement("1 Mayıs"))
        assertFalse(PlaceNameRules.looksLikeSettlement("10 Kasım"))
    }

    @Test
    fun `accepts names that merely contain a digit`() {
        // The rule is LEADING number + space, not "any digit".
        assertTrue(PlaceNameRules.looksLikeSettlement("District 9"))
        assertTrue(PlaceNameRules.looksLikeSettlement("Exit 5"))
        assertTrue(PlaceNameRules.looksLikeSettlement("A1A"))
    }

    // ── Generic admin suffixes ───────────────────────────────────────────────

    @Test
    fun `rejects trailing generic admin designators`() {
        assertFalse(PlaceNameRules.looksLikeSettlement("Kadıköy Mahallesi"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Kadıköy Mahalle"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Sorrento District"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Le Marais Arrondissement"))
        assertFalse(PlaceNameRules.looksLikeSettlement("X Bezirk"))
    }

    @Test
    fun `rejects whole-name generics`() {
        assertFalse(PlaceNameRules.looksLikeSettlement("Mahalle"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Köy"))
        assertFalse(PlaceNameRules.looksLikeSettlement("District"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Quarter"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Bucak"))
    }

    // ── Micro-locations ──────────────────────────────────────────────────────

    @Test
    fun `rejects micro-location prefixes and bare numbers`() {
        assertFalse(PlaceNameRules.looksLikeSettlement("Unit 3"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Flat 2"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Room 5"))
        assertFalse(PlaceNameRules.looksLikeSettlement("12"))
        assertFalse(PlaceNameRules.looksLikeSettlement("  "))
        assertFalse(PlaceNameRules.looksLikeSettlement("ab"))
    }

    // ── Real towns must always pass (false negatives are the costly error) ──

    @Test
    fun `accepts real settlement names across locales`() {
        val towns = listOf(
            "Kadıköy", "Bursa", "İzmir", "Adana", "Ankara", "Istanbul",
            "Paris", "Lyon", "Saint-Étienne", "Aix-en-Provence",
            "London", "York", "King's Lynn", "St Ives",
            "Frankfurt am Main", "Bad Homburg", "München",
            "New York", "Los Angeles", "San Francisco",
            "São Paulo", "Ouagadougou", "Nukuʻalofa", "Ürümqi",
            "Cape Town", "Port-au-Prince", "Dar es Salaam"
        )
        for (t in towns) {
            assertTrue("Expected settlement: $t", PlaceNameRules.looksLikeSettlement(t))
        }
    }

    @Test
    fun `accepts names that end in a generic word without a space boundary`() {
        // "Kadıköy" ends with "köy" but NOT as a separate word — must pass.
        assertTrue(PlaceNameRules.looksLikeSettlement("Kadıköy"))
        assertTrue(PlaceNameRules.looksLikeSettlement("Beykoz"))
    }
}
