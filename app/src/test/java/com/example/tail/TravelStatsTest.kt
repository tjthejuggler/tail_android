package com.example.tail

import com.example.tail.data.location.PlaceEnrichmentLlm
import com.example.tail.data.location.PlaceNameRules
import com.example.tail.data.location.SecondaryLocation
import com.example.tail.ui.map.computeTravelStats
import com.example.tail.ui.map.continentForCoord
import com.example.tail.ui.map.continentForCountry
import com.example.tail.ui.map.extractCityFromLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Tests for the pure Travel Stats computation layer. */
class TravelStatsTest {

    private val d0 = LocalDate.of(2024, 3, 1)
    private fun day(i: Long) = d0.plusDays(i)

    // ── Continent table ──────────────────────────────────────────────────────

    @Test
    fun `country table covers every continent`() {
        assertEquals("Europe", continentForCountry("United Kingdom"))
        // Transcontinental countries resolve deterministically to the side
        // holding most of their landmass (Türkiye → Asia, Russia → Europe).
        assertEquals("Asia", continentForCountry("Türkiye"))
        assertEquals("Asia", continentForCountry("Turkey"))
        assertEquals("Asia", continentForCountry("Japan"))
        assertEquals("Africa", continentForCountry("Egypt"))
        assertEquals("North America", continentForCountry("United States"))
        assertEquals("South America", continentForCountry("Brazil"))
        assertEquals("Oceania", continentForCountry("New Zealand"))
        assertEquals("Antarctica", continentForCountry("Antarctica"))
    }

    @Test
    fun `country table canonicalises aliases`() {
        assertEquals("North America", continentForCountry("USA"))
        assertEquals("Europe", continentForCountry("UK"))
        assertEquals("Europe", continentForCountry("Holland"))
    }

    @Test
    fun `unknown country returns null so the coord fallback applies`() {
        assertNull(continentForCountry("Atlantis"))
    }

    // ── Coordinate fallback never says Other for land ────────────────────────

    @Test
    fun `coord classifier covers former Other gaps`() {
        // Northern Norway / Svalbard — above the old 72° Europe cap.
        assertEquals("Europe", continentForCoord(78.2, 15.6))
        // Honningsvåg (71°N) used to be Europe; still is.
        assertEquals("Europe", continentForCoord(70.98, 25.97))
        // Trinidad / Panama (lat < 13 in the Caribbean) used to fall through.
        assertEquals("North America", continentForCoord(10.5, -61.3))
        assertEquals("North America", continentForCoord(8.98, -79.52))
        // Caspian-west Kazakhstan gap between Europe and Asia boxes.
        assertEquals("Asia", continentForCoord(48.0, 51.0))
        // Auckland NZ still Oceania.
        assertEquals("Oceania", continentForCoord(-36.85, 174.76))
        // Suva, Fiji (crosses the date line toward 180).
        assertEquals("Oceania", continentForCoord(-18.14, 178.44))
        // Buenos Aires still South America.
        assertEquals("South America", continentForCoord(-34.6, -58.38))
        // Reykjavik still Europe.
        assertEquals("Europe", continentForCoord(64.15, -21.94))
    }

    @Test
    fun `open ocean is the only Other`() {
        // Mid-Pacific east of Hawaii, outside every landmass box.
        assertEquals("Other", continentForCoord(5.0, -125.0))
        // Southern Pacific west of Chile, below the Oceania lat band.
        assertEquals("Other", continentForCoord(-45.0, -120.0))
        // Mid-Atlantic between Africa and South America, in the gap band.
        assertEquals("Other", continentForCoord(-5.0, -25.5))
    }

    // ── Label parsing fallback ───────────────────────────────────────────────

    @Test
    fun `naive city split needs two parts`() {
        assertEquals("Paris", extractCityFromLabel("Paris, Île-de-France, France"))
        assertNull(extractCityFromLabel("France"))
    }

    // ── Sub-municipal leak fixes ("17 Eylül", "600 Evler") ───────────────────

    @Test
    fun `numbered turkish quarters are rejected as settlements`() {
        assertFalse(PlaceNameRules.looksLikeSettlement("17 Eylül"))
        assertFalse(PlaceNameRules.looksLikeSettlement("600 Evler"))
        assertFalse(PlaceNameRules.looksLikeSettlement("4. Levent"))
        assertFalse(PlaceNameRules.looksLikeSettlement("2nd District"))
    }

    @Test
    fun `generic admin suffixes and micro-locations are rejected`() {
        assertFalse(PlaceNameRules.looksLikeSettlement("Kadıköy Mahallesi"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Sorrento District"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Mahalle"))
        assertFalse(PlaceNameRules.looksLikeSettlement("Unit 3"))
        assertFalse(PlaceNameRules.looksLikeSettlement("12"))
    }

    @Test
    fun `real towns pass the settlement rules`() {
        assertTrue(PlaceNameRules.looksLikeSettlement("Kadıköy"))
        assertTrue(PlaceNameRules.looksLikeSettlement("Bursa"))
        assertTrue(PlaceNameRules.looksLikeSettlement("İzmir"))
        assertTrue(PlaceNameRules.looksLikeSettlement("Saint-Étienne"))
        assertTrue(PlaceNameRules.looksLikeSettlement("Frankfurt am Main"))
        assertTrue(PlaceNameRules.looksLikeSettlement("York"))
        // A bare generic word is NOT a town even though it's a real word.
        assertFalse(PlaceNameRules.looksLikeSettlement("Köy"))
    }

    @Test
    fun `label with a numbered quarter falls through to the region as city`() {
        // The exact leak from the user's data: quarter first, real city second.
        assertEquals("Bursa", extractCityFromLabel("17 Eylül, Bursa, Türkiye"))
        assertEquals("Adana", extractCityFromLabel("600 Evler, Adana, Türkiye"))
        assertEquals("Paris", extractCityFromLabel("12th Arrondissement, Paris, France"))
    }

    @Test
    fun `label whose every part is a quarter yields no city`() {
        assertNull(extractCityFromLabel("17 Eylül, 600 Evler, Mahalle"))
    }

    @Test
    fun `enrichment city that is a quarter is discarded at parse time`() {
        val json = """{"X, Y, Z": {"city": "17 Eylül", "country": "Türkiye", "continent": "Asia"}}"""
        val out = PlaceEnrichmentLlm.parseBatch(json)!!
        assertNull(out["X, Y, Z"]!!.city)
        // country + continent survive so they still improve the stats.
        assertEquals("Türkiye", out["X, Y, Z"]!!.country)
        assertEquals("Asia", out["X, Y, Z"]!!.continent)
    }

    // ── Enrichment priority inside computeTravelStats ────────────────────────

    @Test
    fun `enrichment replaces a neighbourhood with the real town`() {
        val label = "Angel Yard, London, England, United Kingdom"
        val stats = computeTravelStats(
            labelsByDate = mapOf(day(0) to label, day(1) to label),
            coordsByDate = mapOf(day(0) to (51.53 to -0.08)),
            secondariesByDate = emptyMap(),
            ignoredCountries = emptySet(),
            enrichment = mapOf(
                label to PlaceEnrichmentLlm.EnrichedPlace("London", "United Kingdom", "Europe")
            )
        )
        assertEquals(1, stats.totalCities)
        assertEquals("London", stats.topCities.single().name)
        assertEquals("United Kingdom", stats.topCities.single().country)
        assertEquals("Europe", stats.topCities.single().continent)
        assertTrue(stats.usedLlmEnrichment)
    }

    @Test
    fun `without enrichment the first comma-part is used`() {
        val label = "Angel Yard, London, England, United Kingdom"
        val stats = computeTravelStats(
            labelsByDate = mapOf(day(0) to label),
            coordsByDate = mapOf(day(0) to (51.53 to -0.08)),
            secondariesByDate = emptyMap(),
            ignoredCountries = emptySet(),
            enrichment = emptyMap()
        )
        assertEquals("Angel Yard", stats.topCities.single().name)
        assertFalse(stats.usedLlmEnrichment)
    }

    @Test
    fun `continent comes from the country table when the llm gave none`() {
        // LLM answered city+country but no continent → table lookup on the
        // label's last part ("Japan") must yield Asia, never Other.
        val stats = computeTravelStats(
            labelsByDate = mapOf(day(0) to "Shibuya, Tokyo, Japan"),
            coordsByDate = mapOf(day(0) to (35.66 to 139.70)),
            secondariesByDate = emptyMap(),
            ignoredCountries = emptySet(),
            enrichment = mapOf(
                "Shibuya, Tokyo, Japan" to PlaceEnrichmentLlm.EnrichedPlace("Tokyo", "Japan", null)
            )
        )
        assertEquals(1, stats.totalContinents)
        assertEquals("Asia", stats.continentDays.single().name)
    }

    @Test
    fun `same city name in two countries counts as two places`() {
        val stats = computeTravelStats(
            labelsByDate = mapOf(
                day(0) to "Valencia, Valenciana, Spain",
                day(10) to "Valencia, Carabobo, Venezuela"
            ),
            coordsByDate = mapOf(
                day(0) to (39.47 to -0.38),
                day(10) to (10.16 to -68.01)
            ),
            secondariesByDate = emptyMap(),
            ignoredCountries = emptySet(),
            enrichment = mapOf(
                "Valencia, Valenciana, Spain" to PlaceEnrichmentLlm.EnrichedPlace("Valencia", "Spain", "Europe"),
                "Valencia, Carabobo, Venezuela" to PlaceEnrichmentLlm.EnrichedPlace("Valencia", "Venezuela", "South America")
            )
        )
        assertEquals(2, stats.totalCities)
        assertEquals(setOf("Spain", "Venezuela"), stats.topCities.map { it.country }.toSet())
    }

    @Test
    fun `ignored country wins over enrichment country`() {
        // If the user has excluded a name, the LLM must not resurrect it.
        val stats = computeTravelStats(
            labelsByDate = mapOf(day(0) to "Austin, Texas, United States"),
            coordsByDate = mapOf(day(0) to (30.27 to -97.74)),
            secondariesByDate = emptyMap(),
            ignoredCountries = setOf("Texas"),
            enrichment = mapOf(
                "Austin, Texas, United States" to PlaceEnrichmentLlm.EnrichedPlace("Austin", "Texas", null)
            )
        )
        // "Texas" is ignored, label country is "United States" → kept.
        assertEquals(1, stats.totalCountries)
        assertEquals("United States", stats.topCountries.single().name)
    }

    @Test
    fun `bar detail entries carry visit date country continent and coords`() {
        val label = "Kadıköy, Istanbul, Türkiye"
        val stats = computeTravelStats(
            labelsByDate = mapOf(day(0) to label),
            coordsByDate = mapOf(day(0) to (40.99 to 29.03)),
            secondariesByDate = emptyMap(),
            ignoredCountries = emptySet(),
            enrichment = mapOf(label to PlaceEnrichmentLlm.EnrichedPlace("Istanbul", "Türkiye", "Asia"))
        )
        val month = stats.monthly.single { it.cityFirsts.isNotEmpty() }
        val visit = month.cityFirsts.single()
        assertEquals("Istanbul", visit.name)
        assertEquals(day(0), visit.firstVisit)
        assertEquals("Türkiye", visit.country)
        assertEquals("Asia", visit.continent)
        assertEquals(40.99, visit.lat!!, 1e-9)
        assertEquals(29.03, visit.lon!!, 1e-9)
    }

    @Test
    fun `secondary pings are counted but do not create cities`() {
        val stats = computeTravelStats(
            labelsByDate = mapOf(day(0) to "Paris, France"),
            coordsByDate = mapOf(day(0) to (48.86 to 2.35)),
            secondariesByDate = mapOf(
                day(0).toString() to listOf(
                    SecondaryLocation(48.85, 2.35, "Café, Paris, France"),
                    SecondaryLocation(48.87, 2.34, "Museum, Paris, France")
                )
            ),
            ignoredCountries = emptySet(),
            enrichment = emptyMap()
        )
        assertEquals(2, stats.secondaryPings)
        assertEquals(1, stats.totalCities)
    }

    @Test
    fun `no data yields empty stats without crashing`() {
        val stats = computeTravelStats(emptyMap(), emptyMap(), emptyMap(), emptySet())
        assertFalse(stats.hasData)
        assertNull(stats.firstDate)
        assertNotNull(stats.daily)
        assertTrue(stats.daily.isEmpty())
    }
}
