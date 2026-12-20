package com.example.tail.data.location

import android.util.Log
import com.example.tail.data.ai.LlmEndpoint
import com.example.tail.data.ai.llmCandidateEndpoints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * LLM-backed resolution of raw reverse-geocoder labels into clean, canonical
 * place parts (city/town, country, continent).
 *
 * ## Why this exists
 * Android's [android.location.Geocoder] returns labels like
 * "Angel Yard, London, England, United Kingdom" or "12th Arrondissement,
 * Paris, Île-de-France, France". The first comma-part is often a neighbourhood,
 * a borough or even a building — NOT the town the user actually stayed in.
 * Likewise, the continent of a coordinate is hard to pin down with bounding
 * boxes (transcontinental countries, islands, polar latitudes).
 *
 * The user's configured AI Assistant LLM (same OpenAI-compatible endpoint and
 * credentials as the assistant chat / water-hardness lookup) is much better at
 * answering "what TOWN is this, and what continent is it on?" — so we ask it,
 * ONCE per distinct label, and cache the answer forever in SharedPreferences.
 *
 * ## Cost model
 *  · Labels are BATCHED ([MAX_LABELS_PER_CALL] per request) so a whole
 *    travel history is a handful of calls, not one per day.
 *  · Batches run CONCURRENTLY ([MAX_CONCURRENT_CALLS] in flight) with one
 *    retry each, so the first open of Travel Stats finishes quickly.
 *  · Every result — including a NEGATIVE one (LLM could not resolve a label)
 *    — is persisted by the caller, so nothing is ever queried twice.
 *  · [resolve] reports progress after each batch via [onBatchDone] so the UI
 *    can render cached data immediately and refresh as batches land.
 */
object PlaceEnrichmentLlm {

    private const val TAG = "PlaceEnrichmentLlm"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val RETRY_DELAY_MS = 2_000L

    /** Most labels resolved per request — keeps the JSON reply short and reliable. */
    const val MAX_LABELS_PER_CALL = 60

    /** LLM requests in flight at once. Modest on purpose: rate limits are shared with the assistant chat. */
    const val MAX_CONCURRENT_CALLS = 3

    /** Clean resolution of one raw label. All fields are display-ready names. */
    data class EnrichedPlace(
        /** The city / town / village the label refers to (never a neighbourhood). */
        val city: String?,
        /** Canonical country name, e.g. "United Kingdom" (not "UK"). */
        val country: String?,
        /** One of the seven canonical continent names. */
        val continent: String?
    ) {
        /** True when the LLM gave us nothing usable for this label. */
        val isEmpty: Boolean get() = city == null && country == null && continent == null

        fun toJson(): JSONObject = JSONObject().apply {
            put("city", city ?: "")
            put("country", country ?: "")
            put("continent", continent ?: "")
        }

        companion object {
            /** Cached "we asked and got nothing" marker — prevents re-querying a label forever. */
            val EMPTY = EnrichedPlace(null, null, null)

            fun fromJson(o: JSONObject): EnrichedPlace = EnrichedPlace(
                city = o.optString("city").trim().ifEmpty { null },
                country = o.optString("country").trim().ifEmpty { null },
                continent = o.optString("continent").trim().ifEmpty { null }
            )
        }
    }

    /**
     * LLM endpoint configuration (mirrors the AI Assistant settings).
     *
     * @param fallback Emergency backup endpoint, contacted ONLY after the
     *        primary has actually failed or when the primary is not configured.
     */
    data class Config(
        val baseUrl: String,
        val apiKey: String,
        val model: String,
        val fallback: LlmEndpoint? = null
    ) {
        val isPrimaryConfigured: Boolean
            get() = baseUrl.isNotBlank() && model.isNotBlank()

        val isConfigured: Boolean
            get() = isPrimaryConfigured || (fallback?.isConfigured == true)

        /** Primary first; the emergency backup is appended strictly last. */
        fun candidateEndpoints(): List<LlmEndpoint> = llmCandidateEndpoints(
            primary = if (isPrimaryConfigured) LlmEndpoint(baseUrl, apiKey, model) else null,
            backup = fallback
        )
    }

    /** Canonical continent names the LLM must choose from. */
    val CONTINENTS = listOf(
        "Africa", "Antarctica", "Asia", "Europe", "North America", "Oceania", "South America"
    )

    /**
     * Resolves every label in [labels] that is missing from [cached].
     *
     * Returns label → [EnrichedPlace] for every label it attempted: successful
     * resolutions, plus [EnrichedPlace.EMPTY] for labels the LLM could not
     * resolve on any endpoint (so the caller can cache the negative result and
     * never ask again). Labels that hit an unrecoverable failure on EVERY
     * endpoint after retries are still returned as EMPTY — a transient outage
     * costs one wasted cache slot rather than an infinite re-query loop.
     *
     * [onBatchDone] is invoked after each batch with (done, total) so callers
     * can persist incrementally and refresh the UI while later batches run.
     *
     * @param isCancelled polled between batches; when it returns true the
     *        remaining batches are skipped (the caller left the screen).
     */
    suspend fun resolve(
        config: Config,
        labels: Collection<String>,
        cached: Map<String, EnrichedPlace>,
        onBatchDone: suspend (done: Int, total: Int, batchResult: Map<String, EnrichedPlace>) -> Unit = { _, _, _ -> },
        isCancelled: () -> Boolean = { false }
    ): Map<String, EnrichedPlace> {
        if (!config.isConfigured) return emptyMap()
        val pending = labels.filter { it.isNotBlank() && it !in cached }.distinct().sorted()
        if (pending.isEmpty()) return emptyMap()
        val endpoints = config.candidateEndpoints()
        if (endpoints.isEmpty()) return emptyMap()

        val batches = pending.chunked(MAX_LABELS_PER_CALL)
        val total = batches.size
        Log.i(TAG, "Resolving ${pending.size} place labels in $total batch(es), $MAX_CONCURRENT_CALLS concurrent")

        return withContext(Dispatchers.IO) {
            val resolved = LinkedHashMap<String, EnrichedPlace>()
            val done = java.util.concurrent.atomic.AtomicInteger(0)
            val gate = Semaphore(MAX_CONCURRENT_CALLS)

            coroutineScope {
                batches.map { chunk ->
                    async {
                        if (isCancelled()) return@async
                        gate.withPermit {
                            var result: Map<String, EnrichedPlace>? = null
                            // One retry per batch; each attempt walks primary → backup.
                            for (attempt in 1..2) {
                                result = resolveChunk(endpoints, chunk)
                                if (result != null && result.values.any { !it.isEmpty }) break
                                if (attempt == 1) delay(RETRY_DELAY_MS)
                            }
                            // Unresolved labels in a served batch are cached as EMPTY
                            // so we never re-ask; a fully failed batch is NOT cached.
                            val served = result
                            val batchOut = LinkedHashMap<String, EnrichedPlace>()
                            if (served != null) {
                                for (label in chunk) batchOut[label] = served[label] ?: EnrichedPlace.EMPTY
                            } else {
                                batchOut.putAll(served ?: emptyMap())
                            }
                            synchronized(resolved) { resolved.putAll(batchOut) }
                            onBatchDone(done.incrementAndGet(), total, batchOut)
                        }
                    }
                }.awaitAll()
            }

            val useful = resolved.values.count { !it.isEmpty }
            Log.i(TAG, "Resolved $useful/${pending.size} place labels via LLM")
            resolved
        }
    }

    /** Walks primary → backup for one chunk. Null when every endpoint failed. */
    private fun resolveChunk(endpoints: List<LlmEndpoint>, chunk: List<String>): Map<String, EnrichedPlace>? {
        for ((index, endpoint) in endpoints.withIndex()) {
            if (index > 0) {
                Log.w(TAG, "Primary LLM failed — trying EMERGENCY BACKUP ${endpoint.label()}")
            }
            val batch = runCatching { query(endpoint, chunk) }
                .onFailure { Log.w(TAG, "resolve failed on ${endpoint.label()}: ${it.message}") }
                .getOrNull()
            if (batch != null) {
                if (index > 0) Log.i(TAG, "EMERGENCY BACKUP succeeded: ${endpoint.label()}")
                return batch
            }
        }
        return null
    }

    /** Single-endpoint batch request. Returns null on any failure. */
    private fun query(endpoint: LlmEndpoint, labels: List<String>): Map<String, EnrichedPlace>? {
        val body = JSONObject().apply {
            put("model", endpoint.model)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "system")
                put("content", SYSTEM_PROMPT)
            }).put(JSONObject().apply {
                put("role", "user")
                put(
                    "content",
                    "Resolve these location labels. Reply with ONLY the JSON object.\n" +
                        JSONArray(labels).toString()
                )
            }))
            put("temperature", 0)
            put("max_tokens", 6000)
        }
        val conn = URL(endpoint.chatCompletionsUrl()).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        if (endpoint.apiKey.isNotBlank()) {
            conn.setRequestProperty("Authorization", "Bearer ${endpoint.apiKey}")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                Log.w(TAG, "HTTP ${conn.responseCode} from ${endpoint.label()}")
                return null
            }
            val response = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val content = response
                .getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
            return parseBatch(content)
        } finally {
            conn.disconnect()
        }
    }

    private val SYSTEM_PROMPT =
        "You are a geocoder. The user sends a JSON array of raw location labels " +
            "(as produced by Android's Geocoder: possibly a neighbourhood, borough, " +
            "city, region and country joined by commas). For EACH label return the " +
            "real city/town/village the label is inside (the municipal " +
            "settlement — never a neighbourhood, district, borough, arrondissement, " +
            "street or building), the canonical English country name (e.g. " +
            "\"United Kingdom\", \"United States\", \"Türkiye\"), and its continent.\n" +
            "Continents must be exactly one of: " + CONTINENTS.joinToString(", ") + ".\n" +
            "Reply with ONLY a JSON object mapping each input label EXACTLY as given " +
            "to an object {\"city\": string, \"country\": string, \"continent\": string}. " +
            "Use \"\" for a field you genuinely cannot determine. No markdown, no prose."

    /**
     * Parses the LLM's JSON object reply. Tolerates a stray ```json fence and
     * ignores entries whose continent is not canonical (falls back to the
     * deterministic classifier for those).
     */
    fun parseBatch(content: String): Map<String, EnrichedPlace>? {
        val cleaned = content.trim()
            .removePrefix("```json").removePrefix("```").removeSuffix("```")
            .trim()
        if (!cleaned.startsWith("{")) return null
        val obj = runCatching { JSONObject(cleaned) }.getOrNull() ?: return null
        val out = LinkedHashMap<String, EnrichedPlace>()
        for (key in obj.keys()) {
            val value = obj.optJSONObject(key) ?: continue
            val place = EnrichedPlace.fromJson(value)
            val continent = place.continent?.let { c ->
                CONTINENTS.firstOrNull { it.equals(c, ignoreCase = true) }
            }
            // A "city" that is structurally a numbered quarter / district /
            // micro-location ("17 Eylül", "600 Evler", "X Mahallesi") is
            // discarded so the deterministic label parsing gets a chance to
            // produce the real town instead. The LLM is told to return the
            // municipal settlement; this enforces it when it doesn't.
            val city = place.city?.takeIf { PlaceNameRules.looksLikeSettlement(it) }
            out[key] = place.copy(city = city, continent = continent)
        }
        return out
    }
}
