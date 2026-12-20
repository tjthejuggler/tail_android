package com.example.tail

import com.example.tail.data.location.PlaceEnrichmentLlm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for the LLM place-enrichment batch parser. */
class PlaceEnrichmentLlmTest {

    @Test
    fun `parses a clean json object`() {
        val content = """
            {"Angel Yard, London, England, United Kingdom":
                {"city": "London", "country": "United Kingdom", "continent": "Europe"}}
        """.trimIndent()
        val out = PlaceEnrichmentLlm.parseBatch(content)!!
        assertEquals(1, out.size)
        val place = out["Angel Yard, London, England, United Kingdom"]!!
        assertEquals("London", place.city)
        assertEquals("United Kingdom", place.country)
        assertEquals("Europe", place.continent)
    }

    @Test
    fun `tolerates a markdown json fence`() {
        val content = "```json\n{\"X, Y\": {\"city\": \"X\", \"country\": \"Y\", \"continent\": \"Asia\"}}\n```"
        val out = PlaceEnrichmentLlm.parseBatch(content)!!
        assertEquals("Asia", out["X, Y"]!!.continent)
    }

    @Test
    fun `canonicalises continent casing`() {
        val content = """{"A, B": {"city": "A", "country": "B", "continent": "south america"}}"""
        val out = PlaceEnrichmentLlm.parseBatch(content)!!
        assertEquals("South America", out["A, B"]!!.continent)
    }

    @Test
    fun `non-canonical continent is dropped to null so the fallback can decide`() {
        val content = """{"Asenovgrad, Bulgaria": {"city": "Asenovgrad", "country": "Bulgaria", "continent": "Middle Earth"}}"""
        val out = PlaceEnrichmentLlm.parseBatch(content)!!
        assertNull(out["Asenovgrad, Bulgaria"]!!.continent)
        // City/country are still usable.
        assertEquals("Asenovgrad", out["Asenovgrad, Bulgaria"]!!.city)
    }

    @Test
    fun `empty strings become null fields`() {
        val content = """{"A": {"city": "", "country": "  ", "continent": "Europe"}}"""
        val out = PlaceEnrichmentLlm.parseBatch(content)!!
        assertNull(out["A"]!!.city)
        assertNull(out["A"]!!.country)
        assertEquals("Europe", out["A"]!!.continent)
    }

    @Test
    fun `rejects prose replies`() {
        assertNull(PlaceEnrichmentLlm.parseBatch("Here are the places you asked for:"))
        assertNull(PlaceEnrichmentLlm.parseBatch("[1,2,3]"))
        assertNull(PlaceEnrichmentLlm.parseBatch(""))
    }

    @Test
    fun `negative cache marker is empty and serialises to blank fields`() {
        val e = PlaceEnrichmentLlm.EnrichedPlace.EMPTY
        assertTrue(e.isEmpty)
        val json = e.toJson()
        assertEquals("", json.getString("city"))
        // Round-trips as an empty place (so a cached miss never re-queries).
        assertTrue(PlaceEnrichmentLlm.EnrichedPlace.fromJson(json).isEmpty)
    }

    @Test
    fun `config is usable with only the backup configured`() {
        val backupOnly = PlaceEnrichmentLlm.Config(
            baseUrl = "", apiKey = "", model = "",
            fallback = com.example.tail.data.ai.LlmEndpoint("https://api.ppq.ai", "k", "m")
        )
        val nothing = PlaceEnrichmentLlm.Config(baseUrl = "", apiKey = "", model = "")
        val primary = PlaceEnrichmentLlm.Config(
            baseUrl = "https://api.z.ai/api/coding/paas/v4", apiKey = "k", model = "glm"
        )
        // WaterHardness-style rule: a keyless primary still counts as configured.
        assertEquals(1, backupOnly.candidateEndpoints().size)
        assertFalse(nothing.isConfigured)
        assertEquals(1, primary.candidateEndpoints().size)
    }
}
