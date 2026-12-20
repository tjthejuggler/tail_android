package com.example.tail.data.location

/**
 * Structural rules that decide whether a string is a plausible CITY / TOWN
 * (municipal settlement) name rather than a sub-municipal unit.
 *
 * Android's Geocoder exposes neighbourhoods, quarters (mahalle), districts,
 * boroughs and even streets in the same `subLocality` / `featureName` fields
 * it uses for towns, with NO flag telling them apart. LLMs, asked for "the
 * city", also sometimes answer with the quarter the user was standing in.
 *
 * These heuristics are deliberately STRUCTURAL (shape of the string) rather
 * than language-specific, so they work for every locale:
 *
 *  · "17 Eylül"      → leading number + word  → numbered quarter, not a town
 *  · "600 Evler"     → leading number + word  → numbered quarter ("600 Houses")
 *  · "12th Arrondissement" / "Bezirk 4" → district designators
 *  · "Mahalle", "Mah.", "Köy", "Bucak"    → generic Turkish admin suffixes
 *    (only when they are the WHOLE name or a trailing generic)
 *  · "Unit 3", "Flat 2", "Room 5", bare numbers → micro-locations
 *
 * The rule is applied in three places so bad data can never reach the stats:
 *  1. [LocationRepository] when the Geocoder label is BUILT (root cause).
 *  2. [PlaceEnrichmentLlm] when the LLM answer is PARSED (defence in depth).
 *  3. [com.example.tail.ui.map.computeTravelStats] on whatever city name is
 *     finally about to be counted (covers labels cached before this rule
 *     existed — no need to wipe the enrichment cache).
 */
object PlaceNameRules {

    /** Numbered-unit / micro-location prefixes (English; the dominant leak). */
    private val MICRO_PREFIXES = listOf(
        "unit ", "flat ", "suite ", "apt ", "apartment ", "room ", "floor ", "building ", "block "
    )

    /** Trailing generic sub-municipal designators (lowercase, multi-lingual). */
    private val GENERIC_SUFFIXES = listOf(
        "mahallesi", "mahalle", "mah.", "mehelle",
        "köy", "koy", "koyu", "köyü",
        "bucak", "bucagi", "bucğı",
        "semti", "semt", "mahallesi mah",
        "arrondissement", "bezirk", "stadtteil", "ortsteil", "viertel",
        "quarter", "district", "neighbourhood", "neighborhood", "borough", "ward",
        "parish", "precinct", "sector", "zone", "colonia", "colônia", "barrio", "frazione",
        "comunidad", "locality", "sublocality", "village district"
    )

    /** Generic words that are the whole name ("Mahalle") — never a town. */
    private val GENERIC_WHOLE = setOf(
        "mahalle", "mahallesi", "mah", "köy", "koy", "semt", "semti", "bucak",
        "district", "neighbourhood", "neighborhood", "quarter", "borough", "ward", "arrondissement"
    )

    /**
     * True when [name] looks like a real settlement (city / town / village)
     * rather than a numbered quarter, district or micro-location.
     *
     * Kept intentionally PERMISSIVE: a false negative (rejecting a real town)
     * is worse than a false positive, because real town names practically never
     * start with a bare number and never end in a bare admin generic.
     */
    fun looksLikeSettlement(name: String): Boolean {
        val s = name.trim()
        if (s.length <= 2) return false
        if (s.all { it.isDigit() || it.isWhitespace() || it == '.' || it == '-' }) return false

        val lower = s.lowercase()

        // Micro-location prefixes ("unit 3", "flat 2" …)
        if (MICRO_PREFIXES.any { lower.startsWith(it) }) return false

        // Leading number followed by a word: "17 Eylül", "600 Evler", "4. Levent",
        // "2nd District". Real settlements essentially never look like this.
        // (Allow "Zone 4" style trailing numbers only when the name has a
        //  leading WORD — that's handled by the suffix check below.)
        if (LEADING_NUMBER.containsMatchIn(s)) return false

        // Trailing generic admin designator: "X Mahallesi", "X Arrondissement",
        // "X District", "X Köyü". A real town is "Kadıköy", not "Kadıköy Mahallesi".
        if (GENERIC_SUFFIXES.any { suf -> lower.endsWith(suf) && lower.length > suf.length + 1 }) {
            // "X" part must itself be a word; "Kadıköy" does NOT end in "köy"
            // as a separate generic because there's no space — handled by the
            // word-boundary requirement below.
            if (lower.endsWithGenericWord()) return false
        }

        // Whole-name generics: just "Mahalle", "District", "Köy" …
        if (lower in GENERIC_WHOLE) return false

        return true
    }

    /** Leading integer (optionally with "." or "st/nd/rd/th") followed by whitespace + letters. */
    private val LEADING_NUMBER = Regex("""^\d+(\.°?|st|nd|rd|th)?\s+\S""")

    /** True when the string ends with " <generic>" as a SEPARATE word (space before it). */
    private fun String.endsWithGenericWord(): Boolean {
        val idx = lastIndexOf(' ')
        if (idx <= 0) return false
        val last = substring(idx + 1).trim().lowercase().trimEnd('.', ',', ';')
        return last in GENERIC_WHOLE || last in GENERIC_SUFFIXES
    }
}
