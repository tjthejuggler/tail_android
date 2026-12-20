package com.example.tail.ui.map

import com.example.tail.data.location.PlaceEnrichmentLlm
import com.example.tail.data.location.PlaceNameRules
import com.example.tail.data.location.SecondaryLocation
import com.example.tail.data.location.haversineMeters
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Pure computation layer for the Travel Stats screen (see [com.example.tail.ui.stats.MapStatsScreen]).
 *
 * All functions here are side-effect free and UI-independent so they can be
 * unit-tested and run on [kotlinx.coroutines.Dispatchers.Default] without
 * touching SharedPrefs or Compose.
 */

// ── Place extraction ──────────────────────────────────────────────────────────

/**
 * Extracts the city / town from a "Place, Region, Country" location label.
 * Returns null when the label has fewer than two parts (a bare country name
 * carries no city information).
 *
 * This is the DETERMINISTIC fallback used when the LLM place enrichment has
 * no answer for a label. Geocoder labels frequently start with a
 * neighbourhood / numbered quarter ("17 Eylül, Bursa, Türkiye") rather than
 * the town — so the first part is validated with [PlaceNameRules] and, when
 * it is a sub-municipal unit, the NEXT parts are scanned for the first
 * plausible settlement. The region is the usual winner ("Bursa"), which is
 * correct far more often than counting a mahalle as a city.
 *
 * This also sanitises labels stored BEFORE the rules existed: no cache wipe
 * is needed — bad first parts are simply skipped at read time.
 */
fun extractCityFromLabel(label: String): String? {
    val parts = label.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.size < 2) return null
    // Everything except the last part (the country) is a candidate.
    val candidates = parts.dropLast(1)
    return candidates.firstOrNull { PlaceNameRules.looksLikeSettlement(it) }
}

/**
 * Country-name aliases canonicalised before ANY counting, so variants like
 * "USA" and "United States" aggregate into a single entry everywhere.
 * Keys are lowercase; add more pairs here as label sources vary.
 */
private val COUNTRY_ALIASES: Map<String, String> = mapOf(
    "usa" to "United States",
    "us" to "United States",
    "u.s." to "United States",
    "u.s.a." to "United States",
    "united states of america" to "United States",
    "uk" to "United Kingdom",
    "u.k." to "United Kingdom",
    "great britain" to "United Kingdom",
    "england" to "United Kingdom",
    "scotland" to "United Kingdom",
    "wales" to "United Kingdom",
    "northern ireland" to "United Kingdom",
    "türkiye" to "Türkiye",
    "turkey" to "Türkiye",
    "czech republic" to "Czechia",
    "holland" to "Netherlands",
    "the netherlands" to "Netherlands",
    "south korea" to "South Korea",
    "korea" to "South Korea",
    "viet nam" to "Vietnam",
    "russian federation" to "Russia",
    "prc" to "China",
    "people's republic of china" to "China",
    "uae" to "United Arab Emirates",
    "u.a.e." to "United Arab Emirates"
)

/** Canonical form of a country name, e.g. "USA" → "United States". */
fun canonicalCountryName(name: String): String =
    COUNTRY_ALIASES[name.trim().lowercase()] ?: name.trim()

/**
 * Extracts the country (last part) from a "City, Region, Country" label,
 * canonicalising aliases first and returning null when the country is in
 * the user-managed [ignoredNames] exclusion list (case-insensitive,
 * checked against BOTH the raw and canonical spellings so canonicalisation
 * can never un-ignore a country).
 */
fun extractCountryFromLabel(label: String, ignoredNames: Set<String>): String? {
    val parts = label.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.isEmpty()) return null
    val raw = parts.last()
    val country = canonicalCountryName(raw)
    if (ignoredNames.any { it.equals(raw, ignoreCase = true) || it.equals(country, ignoreCase = true) }) return null
    return country
}

// ── Continent classification ──────────────────────────────────────────────────

/**
 * Country (or major dependency) → continent. The PRIMARY continent source:
 * once a label's country is known, its continent is a table lookup, which is
 * exact — unlike a bounding box, it can never answer "Other" for a real place.
 * Keys are lowercase canonical country names (after [canonicalCountryName]).
 */
private val COUNTRY_CONTINENT: Map<String, String> = mapOf(
    // ── Europe ──
    "albania" to "Europe", "andorra" to "Europe", "austria" to "Europe", "belarus" to "Europe",
    "belgium" to "Europe", "bosnia and herzegovina" to "Europe", "bulgaria" to "Europe",
    "croatia" to "Europe", "cyprus" to "Europe", "czechia" to "Europe", "denmark" to "Europe",
    "estonia" to "Europe", "faroe islands" to "Europe", "finland" to "Europe", "france" to "Europe",
    "germany" to "Europe", "gibraltar" to "Europe", "greece" to "Europe", "guernsey" to "Europe",
    "hungary" to "Europe", "iceland" to "Europe", "ireland" to "Europe", "isle of man" to "Europe",
    "italy" to "Europe", "jersey" to "Europe", "kosovo" to "Europe", "latvia" to "Europe",
    "liechtenstein" to "Europe", "lithuania" to "Europe", "luxembourg" to "Europe", "malta" to "Europe",
    "moldova" to "Europe", "monaco" to "Europe", "montenegro" to "Europe", "netherlands" to "Europe",
    "north macedonia" to "Europe", "macedonia" to "Europe", "norway" to "Europe", "poland" to "Europe",
    "portugal" to "Europe", "romania" to "Europe", "russia" to "Europe", "san marino" to "Europe", "serbia" to "Europe",
    "slovakia" to "Europe", "slovenia" to "Europe", "spain" to "Europe", "svalbard and jan mayen" to "Europe",
    "sweden" to "Europe", "switzerland" to "Europe", "ukraine" to "Europe", "united kingdom" to "Europe",
    "vatican city" to "Europe", "holy see" to "Europe", "Åland islands" to "Europe",
    // ── Asia ──
    "afghanistan" to "Asia", "armenia" to "Asia", "azerbaijan" to "Asia", "bahrain" to "Asia",
    "bangladesh" to "Asia", "bhutan" to "Asia", "brunei" to "Asia", "cambodia" to "Asia",
    "china" to "Asia", "christmas island" to "Asia", "cocos (keeling) islands" to "Asia",
    "georgia" to "Asia", "hong kong" to "Asia", "india" to "Asia", "indonesia" to "Asia",
    "iran" to "Asia", "iraq" to "Asia", "israel" to "Asia", "japan" to "Asia", "jordan" to "Asia",
    "kazakhstan" to "Asia", "kuwait" to "Asia", "kyrgyzstan" to "Asia", "laos" to "Asia",
    "lebanon" to "Asia", "macau" to "Asia", "malaysia" to "Asia", "maldives" to "Asia",
    "mongolia" to "Asia", "myanmar" to "Asia", "nepal" to "Asia", "north korea" to "Asia",
    "oman" to "Asia", "pakistan" to "Asia", "palestine" to "Asia", "palestinian territories" to "Asia",
    "philippines" to "Asia", "qatar" to "Asia", "saudi arabia" to "Asia", "singapore" to "Asia",
    "sri lanka" to "Asia", "syria" to "Asia", "taiwan" to "Asia", "tajikistan" to "Asia",
    "thailand" to "Asia", "timor-leste" to "Asia", "east timor" to "Asia", "turkmenistan" to "Asia",
    "türkiye" to "Asia", "turkey" to "Asia",
    "united arab emirates" to "Asia", "uzbekistan" to "Asia", "vietnam" to "Asia", "yemen" to "Asia",
    // ── Africa ──
    "algeria" to "Africa", "angola" to "Africa", "benin" to "Africa", "botswana" to "Africa",
    "burkina faso" to "Africa", "burundi" to "Africa", "cameroon" to "Africa", "cape verde" to "Africa",
    "central african republic" to "Africa", "chad" to "Africa", "comoros" to "Africa",
    "congo" to "Africa", "republic of the congo" to "Africa", "democratic republic of the congo" to "Africa",
    "côte d'ivoire" to "Africa", "ivory coast" to "Africa", "djibouti" to "Africa", "egypt" to "Africa",
    "equatorial guinea" to "Africa", "eritrea" to "Africa", "eswatini" to "Africa", "swaziland" to "Africa",
    "ethiopia" to "Africa", "gabon" to "Africa", "gambia" to "Africa", "ghana" to "Africa",
    "guinea" to "Africa", "guinea-bissau" to "Africa", "kenya" to "Africa", "lesotho" to "Africa",
    "liberia" to "Africa", "libya" to "Africa", "madagascar" to "Africa", "malawi" to "Africa",
    "mali" to "Africa", "mauritania" to "Africa", "mauritius" to "Africa", "morocco" to "Africa",
    "mozambique" to "Africa", "namibia" to "Africa", "niger" to "Africa", "nigeria" to "Africa",
    "rwanda" to "Africa", "são tomé and príncipe" to "Africa", "senegal" to "Africa",
    "seychelles" to "Africa", "sierra leone" to "Africa", "somalia" to "Africa", "south africa" to "Africa",
    "south sudan" to "Africa", "sudan" to "Africa", "tanzania" to "Africa", "togo" to "Africa",
    "tunisia" to "Africa", "uganda" to "Africa", "zambia" to "Africa", "zimbabwe" to "Africa",
    "western sahara" to "Africa", "saint helena" to "Africa", "canary islands" to "Africa",
    // ── North America ──
    "antigua and barbuda" to "North America", "bahamas" to "North America", "barbados" to "North America",
    "belize" to "North America", "canada" to "North America", "costa rica" to "North America",
    "cuba" to "North America", "dominica" to "North America", "dominican republic" to "North America",
    "el salvador" to "North America", "grenada" to "North America", "guatemala" to "North America",
    "haiti" to "North America", "honduras" to "North America", "jamaica" to "North America",
    "mexico" to "North America", "nicaragua" to "North America", "panama" to "North America",
    "saint kitts and nevis" to "North America", "saint lucia" to "North America",
    "saint vincent and the grenadines" to "North America", "trinidad and tobago" to "North America",
    "united states" to "North America", "bermuda" to "North America", "greenland" to "North America",
    "puerto rico" to "North America", "cayman islands" to "North America", "turks and caicos islands" to "North America",
    "british virgin islands" to "North America", "u.s. virgin islands" to "North America",
    "anguilla" to "North America", "montserrat" to "North America", "aruba" to "North America",
    "curaçao" to "North America", "sint maarten" to "North America", "saint martin" to "North America",
    "saint barthélemy" to "North America", "guadeloupe" to "North America", "martinique" to "North America",
    // ── South America ──
    "argentina" to "South America", "bolivia" to "South America", "brazil" to "South America",
    "chile" to "South America", "colombia" to "South America", "ecuador" to "South America",
    "guyana" to "South America", "paraguay" to "South America", "peru" to "South America",
    "suriname" to "South America", "uruguay" to "South America", "venezuela" to "South America",
    "falkland islands" to "South America", "french guiana" to "South America",
    "south georgia and the south sandwich islands" to "South America",
    // ── Oceania ──
    "australia" to "Oceania", "fiji" to "Oceania", "kiribati" to "Oceania", "marshall islands" to "Oceania",
    "micronesia" to "Oceania", "nauru" to "Oceania", "new zealand" to "Oceania", "palau" to "Oceania",
    "papua new guinea" to "Oceania", "samoa" to "Oceania", "solomon islands" to "Oceania",
    "tonga" to "Oceania", "tuvalu" to "Oceania", "vanuatu" to "Oceania", "new caledonia" to "Oceania",
    "french polynesia" to "Oceania", "american samoa" to "Oceania", "cook islands" to "Oceania",
    "niue" to "Oceania", "tokelau" to "Oceania", "wallis and futuna" to "Oceania", "norfolk island" to "Oceania",
    "northern mariana islands" to "Oceania", "guam" to "Oceania",
    // ── Antarctica ──
    "antarctica" to "Antarctica", "bouvet island" to "Antarctica", "heard island and mcdonald islands" to "Antarctica",
    "french southern territories" to "Antarctica", "south georgia" to "Antarctica"
)

/** Continent for a country name (canonicalised first), or null when unknown. */
fun continentForCountry(country: String): String? =
    COUNTRY_CONTINENT[canonicalCountryName(country).lowercase().removePrefix("the ").trim()]

/**
 * Pragmatic bounding-box continent classifier for a (lat, lon) pair. The
 * FALLBACK used only when neither the LLM enrichment nor the country table
 * knows the continent. Ordered checks, first match wins:
 *  1. Antarctica  — everything below −60° latitude.
 *  2. Europe      −25..40 lon, 34..82 lat (Iceland to Svalbard / North Cape).
 *  3. Africa      −38..38 lat, −20..52 lon (after Europe so the Maghreb's
 *                  thin Mediterranean strip above 36° falls to Europe first).
 *  4. Oceania     110..180 lon AND −180..−130 lon, −50..10 lat (Australia, NZ,
 *                  PNG, Fiji, and the Pacific islands that cross the date line).
 *  5. North America −170..−50 lon, lat ≥ 7 (incl. Central America + Caribbean).
 *  6. South America −85..−32 lon, −60..13 lat.
 *  7. Asia        25..180 lon, −12..82 lat (everything left over), plus the
 *                  40..60 lon strip between Europe and the Urals.
 *  8. "Other"     — open ocean / unclassifiable islands (effectively never
 *                  reached on land now; the bounding boxes tile every landmass).
 */
fun continentForCoord(lat: Double, lon: Double): String = when {
    lat < -60.0 -> "Antarctica"
    lon in -25.0..40.0 && lat in 34.0..82.0 -> "Europe"
    lat in -38.0..38.0 && lon in -20.0..52.0 -> "Africa"
    (lon in 110.0..180.0 || lon in -180.0..-130.0) && lat in -50.0..10.0 -> "Oceania"
    lon in -170.0..-50.0 && lat >= 7.0 -> "North America"
    lon in -85.0..-32.0 && lat in -60.0..13.0 -> "South America"
    lon in 25.0..180.0 && lat in -12.0..82.0 -> "Asia"
    // Caspian / Caucasus / far-western Kazakhstan gap between the boxes above
    lon in 40.0..60.0 && lat in 12.0..56.0 -> "Asia"
    else -> "Other"
}

// ── Result models ─────────────────────────────────────────────────────────────

/** A single displacement between two consecutive tracked days. */
data class HopStat(
    val km: Double,
    val fromDate: LocalDate,
    val toDate: LocalDate,
    val toPlace: String?
)

/**
 * One entry in a bar-detail list: the place name plus everything the
 * per-place popup needs (first visit drives the chronological order).
 */
data class PlaceVisit(
    val name: String,
    val firstVisit: LocalDate,
    /** Country the place is in — null for country/continent entries. */
    val country: String? = null,
    /** Continent the place is on — null for continent entries. */
    val continent: String? = null,
    /** Representative coords for "open in maps"; null when unknown. */
    val lat: Double? = null,
    val lon: Double? = null
)

/**
 * One bucket on a period chart. Carries the full detail lists behind each
 * bar so tapping it can show exactly which places/values it aggregates.
 */
data class PeriodStat(
    /** Display label, e.g. "24", "Aug 24" or "14/8". */
    val label: String,
    /** Chronological sort key (epoch day / year*12+month−1 / year). */
    val sortKey: Int,
    /** Countries first visited in this period. */
    val countryFirsts: List<PlaceVisit> = emptyList(),
    /** Cities / towns first visited in this period. */
    val cityFirsts: List<PlaceVisit> = emptyList(),
    /** Continents first reached in this period. */
    val continentFirsts: List<PlaceVisit> = emptyList(),
    /** Displacements whose arrival day falls in this period, biggest first. */
    val hops: List<HopStat> = emptyList(),
    val distanceKm: Double = 0.0,
    /** Running total of distinct countries visited as of the end of this period. */
    val countriesTotal: Int = 0,
    /** Running total of distinct cities / towns visited as of the end of this period. */
    val citiesTotal: Int = 0,
    /** Running total of distinct continents reached as of the end of this period. */
    val continentsTotal: Int = 0,
    /** Distinct countries seen in this period (any visit, not only firsts). */
    val countriesVisited: Int = 0,
    /** Distinct cities / towns seen in this period (any visit, not only firsts). */
    val citiesVisited: Int = 0,
    /** Distinct continents seen in this period (any visit, not only firsts). */
    val continentsVisited: Int = 0,
    /** The distinct countries seen this period — powers the Visited bar popup. */
    val countryVisits: List<PlaceVisit> = emptyList(),
    /** The distinct cities / towns seen this period. */
    val cityVisits: List<PlaceVisit> = emptyList(),
    /** The distinct continents seen this period. */
    val continentVisits: List<PlaceVisit> = emptyList(),
    /** Every country first-visited up to and including this period. */
    val countryCumulative: List<PlaceVisit> = emptyList(),
    /** Every city / town first-visited up to and including this period. */
    val cityCumulative: List<PlaceVisit> = emptyList(),
    /** Every continent reached up to and including this period. */
    val continentCumulative: List<PlaceVisit> = emptyList()
) {
    val newCountries: Int get() = countryFirsts.size
    val newCities: Int get() = cityFirsts.size
    val newContinents: Int get() = continentFirsts.size
}

/** A named place with the number of days spent there. */
data class PlaceDays(
    val name: String,
    val days: Int,
    val firstVisit: LocalDate,
    val lastVisit: LocalDate,
    /** Country the place is in — null for country/continent leaderboards. */
    val country: String? = null,
    /** Continent the place is on — null for continent leaderboards. */
    val continent: String? = null,
    /** Representative coords for "open in maps"; null when unknown. */
    val lat: Double? = null,
    val lon: Double? = null
)

/** A lat/lon extreme (northern-/southernmost point reached). */
data class CoordsExtreme(
    val lat: Double,
    val lon: Double,
    val date: LocalDate,
    val place: String?
)

/** Full aggregate computed by [computeTravelStats]. */
data class TravelStatsData(
    val daysTracked: Int,
    val firstDate: LocalDate?,
    val lastDate: LocalDate?,
    val totalCountries: Int,
    val totalCities: Int,
    val totalContinents: Int,
    val uniquePlaces: Int,
    val totalDistanceKm: Double,
    val secondaryPings: Int,
    /** Daily buckets (sortKey = epoch day) — powers the 1M range. */
    val daily: List<PeriodStat>,
    val monthly: List<PeriodStat>,
    val yearly: List<PeriodStat>,
    val topCountries: List<PlaceDays>,
    val topCities: List<PlaceDays>,
    val continentDays: List<PlaceDays>,
    val biggestHop: HopStat?,
    val longestStayDays: Int,
    val longestStayPlace: String?,
    val northernmost: CoordsExtreme?,
    val southernmost: CoordsExtreme?,
    /** Distinct countries visited per continent, e.g. {"Europe": 12}. */
    val countriesByContinent: Map<String, Int> = emptyMap(),
    /** Tracked days whose known position was north / south of the equator. */
    val daysNorthernHemisphere: Int = 0,
    val daysSouthernHemisphere: Int = 0,
    /** Hemisphere flips between consecutive coord days (equator crossings). */
    val equatorCrossings: Int = 0,
    /**
     * true when the LLM place enrichment contributed at least one city or
     * continent for the current data — the UI shows a small note so the user
     * knows the better resolution is active.
     */
    val usedLlmEnrichment: Boolean = false
) {
    val hasData: Boolean get() = daysTracked > 0 || totalCountries > 0
}

// ── Computation ───────────────────────────────────────────────────────────────

private val MONTH_ABBR = arrayOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
)

/** Finest known label for a day: the city when the label has one, else the country. */
private fun finestPlace(city: String?, country: String?): String? = city ?: country

private fun monthKey(d: LocalDate): Int = d.year * 12 + (d.monthValue - 1)

/**
 * Computes every travel statistic shown on the Travel Stats screen in one
 * pass over the daily labels + coords snapshots.
 *
 * Resolution order for the city/town, country and continent of a day:
 *  1. [enrichment] — the user's LLM answer for the raw label (clean town,
 *     canonical country, exact continent). Preferred whenever present.
 *  2. Country → continent table ([continentForCountry]) on the label's
 *     last comma-part.
 *  3. [continentForCoord] bounding box on the day's coords.
 *  4. [extractCityFromLabel] first comma-part for the town.
 *
 * @param labelsByDate date → "City, Region, Country" label (primary location)
 * @param coordsByDate date → (lat, lon) (primary coords; drives distance and
 *        the last-resort continent classification)
 * @param secondariesByDate date-string → extra places logged that day
 * @param ignoredCountries user-managed country exclusion list
 * @param enrichment raw label → LLM-resolved place parts (see
 *        [PlaceEnrichmentLlm]); empty when no LLM is configured
 */
fun computeTravelStats(
    labelsByDate: Map<LocalDate, String>,
    coordsByDate: Map<LocalDate, Pair<Double, Double>>,
    secondariesByDate: Map<String, List<SecondaryLocation>>,
    ignoredCountries: Set<String>,
    enrichment: Map<String, PlaceEnrichmentLlm.EnrichedPlace> = emptyMap()
): TravelStatsData {
    // ── Per-day resolved place parts ──────────────────────────────────────
    // Days with no record of their own inherit the last known place — the
    // same "assumed (*)" model the map screen uses for its top-bar label.
    // The user confirms assumed days are trustworthy, so they count toward
    // days-spent, longest-stay and continent stats. Inheritance only kicks
    // in when the day has NO data for that field: a label whose country is
    // on the ignore list must not inherit some other country.
    data class DayPlace(
        val city: String?,
        val country: String?,
        val continent: String?,
        val lat: Double?,
        val lon: Double?
    )

    var usedEnrichment = false

    /** Resolves one raw label into its parts using the full fallback chain. */
    fun resolveLabel(label: String, coords: Pair<Double, Double>?): Triple<String?, String?, String?> {
        val enriched = enrichment[label]
        // Enriched city is validated too: entries cached BEFORE the settlement
        // rules existed may still hold a numbered quarter — never count it.
        val city = enriched?.city?.takeIf { it.isNotBlank() && PlaceNameRules.looksLikeSettlement(it) }
            ?: extractCityFromLabel(label)
        val country = extractCountryFromLabel(label, ignoredCountries)
            ?: enriched?.country?.takeIf { c ->
                c.isNotBlank() && ignoredCountries.none {
                    it.equals(c, ignoreCase = true)
                }
            }
        val continent = enriched?.continent?.takeIf { it.isNotBlank() }
            ?: country?.let { continentForCountry(it) }
            ?: coords?.let { continentForCoord(it.first, it.second) }
        if (enriched != null && (enriched.city != null || enriched.continent != null)) usedEnrichment = true
        return Triple(city, country, continent)
    }

    val rawDates = (labelsByDate.keys + coordsByDate.keys).sorted()
    val placeByDate = LinkedHashMap<LocalDate, DayPlace>()
    val spanStart = rawDates.firstOrNull()
    // Fill forward to today at the earliest — the map screen treats days
    // after the last record as "assumed" and they are counted here too.
    val spanEnd = rawDates.lastOrNull()?.let { maxOf(it, LocalDate.now()) }
    spanStart?.let { start ->
        spanEnd?.let { end ->
            var lastCity: String? = null
            var lastCountry: String? = null
            var lastContinent: String? = null
            var lastLat: Double? = null
            var lastLon: Double? = null
            var d = start
            while (d <= end) {
                val label = labelsByDate[d]
                val coords = coordsByDate[d]
                var ownCity: String? = null
                var ownCountry: String? = null
                var ownContinent: String? = null
                if (label != null) {
                    val (c, k, t) = resolveLabel(label, coords)
                    ownCity = c; ownCountry = k; ownContinent = t
                } else {
                    ownContinent = coords?.let { continentForCoord(it.first, it.second) }
                }
                ownCity?.let { lastCity = it }
                ownCountry?.let { lastCountry = it }
                ownContinent?.let { lastContinent = it }
                coords?.let { lastLat = it.first; lastLon = it.second }
                val city = ownCity ?: if (label == null) lastCity else null
                val country = ownCountry ?: if (label == null) lastCountry else null
                val continent = ownContinent ?: if (coords == null && label == null) lastContinent else null
                val lat = coords?.first ?: lastLat
                val lon = coords?.second ?: lastLon
                placeByDate[d] = DayPlace(city, country, continent, lat, lon)
                d = d.plusDays(1)
            }
        }
    }
    val allDates = placeByDate.keys.toList()

    // ── Hemisphere stats (days with a known latitude) ─────────────────────
    var daysNorth = 0
    var daysSouth = 0
    for (p in placeByDate.values) {
        p.lat?.let { if (it >= 0.0) daysNorth++ else daysSouth++ }
    }

    // ── First/last visits + days spent ────────────────────────────────────
    val countryFirst = HashMap<String, LocalDate>()
    val cityFirst = HashMap<String, LocalDate>()
    val continentFirst = HashMap<String, LocalDate>()
    val countryLast = HashMap<String, LocalDate>()
    val cityLast = HashMap<String, LocalDate>()
    val countryDays = HashMap<String, Int>()
    val cityDays = HashMap<String, Int>()
    val continentDays = HashMap<String, Int>()
    val cityMeta = HashMap<String, DayPlace>()   // any day's full parts, for the popup
    val countryMeta = HashMap<String, DayPlace>()
    val continentMeta = HashMap<String, DayPlace>()
    val uniquePlaces = HashSet<String>()

    for ((d, p) in placeByDate) {
        p.country?.let {
            countryFirst.putIfAbsent(it, d)
            countryLast[it] = d
            countryDays.merge(it, 1, Int::plus)
            countryMeta.putIfAbsent(it, p)
        }
        p.city?.let {
            // Keyed by "City|Country" so a city name shared by two countries
            // (e.g. "Valencia" in Spain and Venezuela) stays two places.
            val key = "$it|${p.country ?: ""}"
            cityFirst.putIfAbsent(key, d)
            cityLast[key] = d
            cityDays.merge(key, 1, Int::plus)
            cityMeta.putIfAbsent(key, p)
        }
        p.continent?.let {
            continentFirst.putIfAbsent(it, d)
            continentDays.merge(it, 1, Int::plus)
            continentMeta.putIfAbsent(it, p)
        }
        // A "place" is the finest label we have for the day (city if known,
        // else country) — used for the unique-places stat.
        finestPlace(p.city, p.country)?.let { uniquePlaces.add("$it|${p.country ?: ""}") }
    }

    // ── Distance between consecutive tracked days ─────────────────────────
    // Each hop is bucketed under its ARRIVAL day for all three granularities
    // so the tap-popup can list the biggest hops of any period.
    val coordDates = coordsByDate.keys.sorted()
    var totalKm = 0.0
    var biggestHop: HopStat? = null
    val kmByDay = HashMap<Int, Double>()
    val kmByMonth = HashMap<Int, Double>()
    val kmByYear = HashMap<Int, Double>()
    val hopsByDay = HashMap<Int, MutableList<HopStat>>()
    val hopsByMonth = HashMap<Int, MutableList<HopStat>>()
    val hopsByYear = HashMap<Int, MutableList<HopStat>>()
    for (i in 1 until coordDates.size) {
        val a = coordsByDate[coordDates[i - 1]] ?: continue
        val b = coordsByDate[coordDates[i]] ?: continue
        val km = haversineMeters(a.first, a.second, b.first, b.second) / 1000.0
        if (km <= 0.0) continue
        val to = coordDates[i]
        totalKm += km
        val hop = HopStat(km, coordDates[i - 1], to, placeByDate[to]?.let { finestPlace(it.city, it.country) })
        kmByDay.merge(to.toEpochDay().toInt(), km, Double::plus)
        kmByMonth.merge(monthKey(to), km, Double::plus)
        kmByYear.merge(to.year, km, Double::plus)
        hopsByDay.getOrPut(to.toEpochDay().toInt()) { mutableListOf() }.add(hop)
        hopsByMonth.getOrPut(monthKey(to)) { mutableListOf() }.add(hop)
        hopsByYear.getOrPut(to.year) { mutableListOf() }.add(hop)
        if (km > (biggestHop?.km ?: 0.0)) biggestHop = hop
    }

    // ── Equator crossings ─────────────────────────────────────────────────
    // Sign flips of latitude between consecutive coord days; the straight
    // line between the two days is assumed to cross when they differ.
    var equatorCrossings = 0
    var prevSouth = false
    var hemiStarted = false
    for (d in coordDates) {
        val lat = coordsByDate[d]?.first ?: continue
        val south = lat < 0.0
        if (hemiStarted && south != prevSouth) equatorCrossings++
        prevSouth = south
        hemiStarted = true
    }

    // ── Period series (zero-filled buckets, details attached) ─────────────
    val firstCandidates = buildList {
        addAll(countryFirst.values); addAll(cityFirst.values)
        addAll(continentFirst.values); addAll(coordDates)
        spanStart?.let { add(it) }
    }
    val lastCandidates = buildList {
        addAll(countryLast.values); addAll(cityLast.values)
        addAll(continentFirst.values); addAll(coordDates)
        spanEnd?.let { add(it) }
    }
    val firstDate = firstCandidates.minOrNull()
    val lastDate = lastCandidates.maxOrNull()

    /** Splits a "City|Country" key back into its display pieces. */
    fun cityPieces(key: String): Pair<String, String?> {
        val idx = key.indexOf('|')
        return if (idx < 0) key to null else key.substring(0, idx) to key.substring(idx + 1).ifEmpty { null }
    }

    fun buildSeries(
        keys: List<Int>,
        keyOfDate: (LocalDate) -> Int,
        labelOfKey: (Int) -> String,
        kmByKey: Map<Int, Double>,
        hopsByKey: Map<Int, List<HopStat>>
    ): List<PeriodStat> {
        val byKey = HashMap<Int, PeriodStat>(keys.size)
        for (k in keys) byKey[k] = PeriodStat(label = labelOfKey(k), sortKey = k)
        for ((name, first) in countryFirst) {
            val k = keyOfDate(first)
            val meta = countryMeta[name]
            byKey[k]?.let {
                byKey[k] = it.copy(
                    countryFirsts = it.countryFirsts + PlaceVisit(
                        name, first, continent = meta?.continent, lat = meta?.lat, lon = meta?.lon
                    )
                )
            }
        }
        for ((key, first) in cityFirst) {
            val k = keyOfDate(first)
            val (name, country) = cityPieces(key)
            val meta = cityMeta[key]
            byKey[k]?.let {
                byKey[k] = it.copy(
                    cityFirsts = it.cityFirsts + PlaceVisit(
                        name, first, country = country ?: meta?.country,
                        continent = meta?.continent, lat = meta?.lat, lon = meta?.lon
                    )
                )
            }
        }
        for ((name, first) in continentFirst) {
            val k = keyOfDate(first)
            val meta = continentMeta[name]
            byKey[k]?.let {
                byKey[k] = it.copy(
                    continentFirsts = it.continentFirsts + PlaceVisit(
                        name, first, lat = meta?.lat, lon = meta?.lon
                    )
                )
            }
        }
        for ((k, km) in kmByKey) {
            byKey[k]?.let { byKey[k] = it.copy(distanceKm = km) }
        }
        for ((k, hops) in hopsByKey) {
            byKey[k]?.let { byKey[k] = it.copy(hops = hops.sortedByDescending { it.km }) }
        }
        // Master first-visit records for resolving "seen" keys into full
        // popup entries (carries country / continent / coords per place).
        val countryByName = countryFirst.keys.associateWith { name ->
            val meta = countryMeta[name]
            PlaceVisit(name, countryFirst[name] ?: LocalDate.EPOCH,
                continent = meta?.continent, lat = meta?.lat, lon = meta?.lon)
        }
        val cityByKey = cityFirst.keys.associateWith { key ->
            val (name, country) = cityPieces(key)
            val meta = cityMeta[key]
            PlaceVisit(name, cityFirst[key] ?: LocalDate.EPOCH,
                country = country ?: meta?.country, continent = meta?.continent,
                lat = meta?.lat, lon = meta?.lon)
        }
        val continentByName = continentFirst.keys.associateWith { name ->
            val meta = continentMeta[name]
            PlaceVisit(name, continentFirst[name] ?: LocalDate.EPOCH,
                lat = meta?.lat, lon = meta?.lon)
        }

        // Distinct places SEEN in each period (every day in the bucket
        // counts, not only first-time arrivals) — powers the "Visited" tab
        // and its bar popup. Cities keep the "City|Country" keying. The
        // value is the FIRST day the place was seen inside this bucket:
        // placeByDate is chronological, so putIfAbsent records the earliest
        // in-period date, which is what the popup shows and sorts by (not
        // the first-ever visit, which belongs to the New/Cumulative tabs).
        val countriesSeen = HashMap<Int, HashMap<String, LocalDate>>()
        val citiesSeen = HashMap<Int, HashMap<String, LocalDate>>()
        val continentsSeen = HashMap<Int, HashMap<String, LocalDate>>()
        for ((d, p) in placeByDate) {
            val k = keyOfDate(d)
            if (k !in byKey) continue
            p.country?.let { countriesSeen.getOrPut(k) { HashMap() }.putIfAbsent(it, d) }
            p.city?.let {
                citiesSeen.getOrPut(k) { HashMap() }.putIfAbsent("$it|${p.country ?: ""}", d)
            }
            p.continent?.let { continentsSeen.getOrPut(k) { HashMap() }.putIfAbsent(it, d) }
        }

        // Running totals + cumulative place lists power the "Cumulative"
        // tab — everything first-visited up to and including each bucket.
        // The firsts already attached to each PeriodStat carry full
        // metadata, so accumulation is a straight merge keyed like above.
        val cumCountries = LinkedHashMap<String, PlaceVisit>()
        val cumCities = LinkedHashMap<String, PlaceVisit>()
        val cumContinents = LinkedHashMap<String, PlaceVisit>()
        var tCountries = 0
        var tCities = 0
        var tContinents = 0
        for (k in keys.sorted()) {
            val s = byKey[k] ?: continue
            tCountries += s.newCountries
            tCities += s.newCities
            tContinents += s.newContinents
            for (rec in s.countryFirsts) cumCountries[rec.name] = rec
            for (rec in s.cityFirsts) cumCities["${rec.name}|${rec.country ?: ""}"] = rec
            for (rec in s.continentFirsts) cumContinents[rec.name] = rec
            byKey[k] = s.copy(
                countriesTotal = tCountries, citiesTotal = tCities, continentsTotal = tContinents,
                countriesVisited = countriesSeen[k]?.size ?: 0,
                citiesVisited = citiesSeen[k]?.size ?: 0,
                continentsVisited = continentsSeen[k]?.size ?: 0,
                // Visited entries carry the in-period first date (metadata
                // from the master record; date overridden per bucket).
                countryVisits = countriesSeen[k]?.mapNotNull { (name, day) ->
                    countryByName[name]?.let { it.copy(firstVisit = day) }
                } ?: emptyList(),
                cityVisits = citiesSeen[k]?.mapNotNull { (key, day) ->
                    cityByKey[key]?.let { it.copy(firstVisit = day) }
                } ?: emptyList(),
                continentVisits = continentsSeen[k]?.mapNotNull { (name, day) ->
                    continentByName[name]?.let { it.copy(firstVisit = day) }
                } ?: emptyList(),
                countryCumulative = cumCountries.values.toList(),
                cityCumulative = cumCities.values.toList(),
                continentCumulative = cumContinents.values.toList()
            )
        }
        return byKey.values.sortedBy { it.sortKey }
    }

    val daily = if (firstDate != null && lastDate != null) {
        val keys = (firstDate.toEpochDay()..lastDate.toEpochDay()).map { it.toInt() }
        buildSeries(
            keys = keys,
            keyOfDate = { it.toEpochDay().toInt() },
            labelOfKey = { k ->
                // Day-of-month only: the 1M window is short enough that the
                // month is obvious, and bare day numbers leave room for a
                // label under every bar.
                LocalDate.ofEpochDay(k.toLong()).dayOfMonth.toString()
            },
            kmByKey = kmByDay,
            hopsByKey = hopsByDay
        )
    } else emptyList()

    val monthly = if (firstDate != null && lastDate != null) {
        val keys = (monthKey(firstDate)..monthKey(lastDate)).toList()
        buildSeries(
            keys = keys,
            keyOfDate = ::monthKey,
            labelOfKey = { k -> "${MONTH_ABBR[k % 12]} ${(k / 12).toString().takeLast(2)}" },
            kmByKey = kmByMonth,
            hopsByKey = hopsByMonth
        )
    } else emptyList()

    val yearly = if (firstDate != null && lastDate != null) {
        val keys = (firstDate.year..lastDate.year).toList()
        buildSeries(
            keys = keys,
            keyOfDate = { it.year },
            labelOfKey = { it.toString().takeLast(2) },
            kmByKey = kmByYear,
            hopsByKey = hopsByYear
        )
    } else emptyList()

    // ── Longest stay in one place (consecutive days, same finest label) ───
    var longestStayDays = 0
    var longestStayPlace: String? = null
    var runPlace: String? = null
    var runStart: LocalDate? = null
    var prevDate: LocalDate? = null
    for ((d, p) in placeByDate) {
        val place = finestPlace(p.city, p.country)
        val consecutive = prevDate != null && d.toEpochDay() - prevDate!!.toEpochDay() <= 1L
        if (place != null && place == runPlace && consecutive) {
            val len = ChronoUnit.DAYS.between(runStart!!, d).toInt() + 1
            if (len > longestStayDays) {
                longestStayDays = len
                longestStayPlace = place
            }
        } else {
            runPlace = place
            runStart = d
            if (place != null && longestStayDays == 0) {
                longestStayDays = 1
                longestStayPlace = place
            }
        }
        prevDate = d
    }

    // ── Lat extremes ──────────────────────────────────────────────────────
    var north: CoordsExtreme? = null
    var south: CoordsExtreme? = null
    for ((d, c) in coordsByDate) {
        val place = placeByDate[d]?.let { listOfNotNull(it.city, it.country).joinToString(", ").ifBlank { null } }
        if (north == null || c.first > north!!.lat) north = CoordsExtreme(c.first, c.second, d, place)
        if (south == null || c.first < south!!.lat) south = CoordsExtreme(c.first, c.second, d, place)
    }

    /** Full leaderboard, sorted by days desc then name — the UI slices/truncates. */
    fun topList(
        days: Map<String, Int>,
        firsts: Map<String, LocalDate>,
        lasts: Map<String, LocalDate>,
        metas: Map<String, DayPlace>,
        displayName: (String) -> String = { it }
    ) = days.entries
        .map { (key, cnt) ->
            val meta = metas[key]
            PlaceDays(
                name = displayName(key),
                days = cnt,
                firstVisit = firsts[key] ?: LocalDate.EPOCH,
                lastVisit = lasts[key] ?: LocalDate.EPOCH,
                country = meta?.country,
                continent = meta?.continent,
                lat = meta?.lat,
                lon = meta?.lon
            )
        }
        .sortedWith(compareByDescending<PlaceDays> { it.days }.thenBy { it.name })

    // Distinct countries visited per continent (for the countries-per-
    // continent leaderboard). Unresolvable continents land in "Other".
    val countriesByContinent = countryDays.keys
        .groupingBy { countryMeta[it]?.continent ?: "Other" }
        .eachCount()

    return TravelStatsData(
        daysTracked = allDates.size,
        firstDate = allDates.firstOrNull(),
        lastDate = allDates.lastOrNull(),
        totalCountries = countryDays.size,
        totalCities = cityDays.size,
        totalContinents = continentDays.size,
        uniquePlaces = uniquePlaces.size,
        totalDistanceKm = totalKm,
        secondaryPings = secondariesByDate.values.sumOf { it.size },
        daily = daily,
        monthly = monthly,
        yearly = yearly,
        topCountries = topList(countryDays, countryFirst, countryLast, countryMeta),
        topCities = topList(cityDays, cityFirst, cityLast, cityMeta) { cityPieces(it).first },
        continentDays = topList(continentDays, continentFirst, continentFirst, continentMeta),
        biggestHop = biggestHop,
        longestStayDays = longestStayDays,
        longestStayPlace = longestStayPlace,
        northernmost = north,
        southernmost = south,
        countriesByContinent = countriesByContinent,
        daysNorthernHemisphere = daysNorth,
        daysSouthernHemisphere = daysSouth,
        equatorCrossings = equatorCrossings,
        usedLlmEnrichment = usedEnrichment
    )
}
