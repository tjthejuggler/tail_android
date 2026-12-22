package com.example.tail.widget

import android.util.Log
import com.example.tail.data.BridgeClient
import org.json.JSONObject

/**
 * Fetches desktop Stockfish analysis for one game through the tail bridge
 * (phone → bridge:8001 → the bridge's OWN Stockfish service; no chess-coach
 * dependency).
 *
 * The bridge deduplicates by chess.com game id in its SQLite registry — an
 * already-analyzed game returns instantly, a fresh one runs live Stockfish
 * (seconds to ~a minute at depth 12), which is why this call uses a long
 * read timeout.
 *
 * FALLBACK CONTRACT: every failure path (no bridge configured, PC off,
 * service down, timeout, malformed response) returns null. The v3 engine
 * treats a null analysis as "unknown" — the blunder rule doesn't gate and
 * every other rule still works. Being away from the PC degrades v3 to v2+,
 * never blocks the audit.
 */
object ChessAnalysisFetcher {

    private const val TAG = "ChessAnalysisFetcher"

    private val client = BridgeClient()

    /**
     * Human-readable reason for the LAST fetch failure (diagnostics for
     * the retry UI and logs); null after a success. Distinguishes "no
     * bridge configured" / "connection failed" / "service error" so the
     * user knows WHAT to fix.
     */
    @Volatile
    var lastError: String? = null
        private set

    /** Live games analyze shallower than the idle backlog (speed over depth). */
    const val LIVE_DEPTH = 12

    /** Fresh Stockfish analysis can take a while on a long game. */
    const val READ_TIMEOUT_MS = 90_000

    /**
     * Bridge credentials, resolved by the caller from app settings. May
     * carry [alternates] — bridges tried IN ORDER when this one is
     * unreachable (the remote-first chain: always-on racknerd bridge
     * first, the local PC bridge as fallback, user rule 2026-10-22).
     */
    data class BridgeCredentials(
        val url: String,
        val token: String,
        val alternates: List<BridgeCredentials> = emptyList()
    )

    /** Flattens a credentials chain into an ordered, de-duplicated list. */
    private fun chainOf(c: BridgeCredentials?): List<BridgeCredentials> {
        val out = ArrayList<BridgeCredentials>()
        fun walk(x: BridgeCredentials?) {
            if (x == null || out.any { it.url == x.url }) return
            out.add(x)
            x.alternates.forEach { walk(it) }
        }
        walk(c)
        return out
    }

    /**
     * Builds the REMOTE-FIRST bridge chain from app settings: the
     * always-on remote server ([AppSettings.remoteHostUrl], port 8001)
     * first, then the local PC bridge ([AppSettings.garminProxyUrl]).
     * Chess game analysis must keep working when the local computer is
     * completely offline (user rule, 2026-10-22).
     */
    suspend fun bridgeCandidates(
        settings: com.example.tail.data.AppSettings
    ): BridgeCredentials? {
        val remote = com.example.tail.data.bridge.remoteBridgeConnectionFrom(
            settings.remoteHostUrl, settings.garminAppToken
        )
        val local = com.example.tail.data.bridge.bridgeConnectionFrom(
            settings.garminProxyUrl, settings.garminAppToken
        )
        val primary = remote ?: local ?: return null
        val alt = (local to remote).let { (a, b) ->
            listOfNotNull(a, b).filter { it.first != primary.first }
                .map { (url, token) -> BridgeCredentials(url, token) }
        }
        return BridgeCredentials(
            url = primary.first,
            token = primary.second,
            alternates = alt
        )
    }

    /** Per-side stats the analysis service returns. */
    data class SideStats(
        val acpl: Double?,
        val blunders: Int?,
        val unforcedBlunders: Int?,
        val mistakes: Int?,
        val inaccuracies: Int?,
        val moves: Int?
    )

    /** The fields the v3 engine consumes. */
    data class Analysis(
        /** Canonical chess.com game id the service deduped on. */
        val gameId: String?,
        /** True when the service answered from its cache (backlog overlap). */
        val cached: Boolean,
        val userStats: SideStats
    )

    /**
     * Runs the analysis for [gameId]/[pgn] and returns the [isWhite] side's
     * stats, or null when no analysis could be obtained (see fallback
     * contract above). Never throws.
     */
    suspend fun fetch(
        credentials: BridgeCredentials?,
        gameId: Long,
        pgn: String,
        username: String,
        isWhite: Boolean
    ): Analysis? {
        if (credentials == null) { lastError = "No bridge configured"; return null }
        if (credentials.url.isBlank() || credentials.token.isBlank()) {
            lastError = "Bridge URL/token blank"
            return null
        }
        if (pgn.isBlank()) { lastError = "Empty PGN"; return null }
        val body = JSONObject().apply {
            put("game_id", gameId.toString())
            put("pgn", pgn)
            put("username", username)
            put("depth", LIVE_DEPTH)
        }
        // REMOTE-FIRST CHAIN: try each bridge in order (always-on remote
        // server first, local PC as fallback). The per-bridge automatic
        // retry (transient Wi-Fi/LAN blip, PC waking from suspend) only
        // runs when there is a single candidate — with a chain, the next
        // bridge IS the retry.
        val chain = chainOf(credentials)
        var resp: JSONObject? = null
        var lastException: Exception? = null
        outer@ for (cred in chain) {
            val attempts = if (chain.size == 1) 2 else 1
            for (attempt in 1..attempts) {
                try {
                    resp = client.post(
                        bridgeUrl = cred.url,
                        token = cred.token,
                        path = "chess_analysis/analyze",
                        body = body,
                        readTimeoutMs = READ_TIMEOUT_MS
                    )
                    lastException = null
                } catch (e: Exception) {
                    lastException = e
                }
                if (resp != null) break@outer
                if (attempt < attempts) {
                    Log.w(TAG, "Analysis attempt 1 on ${cred.url} failed, retrying…")
                    try { kotlinx.coroutines.delay(1_500) } catch (_: Exception) {}
                }
            }
            Log.w(TAG, "Bridge ${cred.url} unreachable — trying next in chain…")
        }
        lastException?.let {
            lastError = "Connection failed (all bridges): " +
                "${it.message ?: it.javaClass.simpleName}"
            Log.w(TAG, "Analysis fetch failed (falling back): $lastError")
            return null
        }
        if (resp == null) {
            lastError = "Bridge unreachable (HTTP error): " +
                chain.joinToString { it.url }
            Log.w(TAG, "Analysis fetch failed (falling back): $lastError")
            return null
        }
        if (resp.has("error")) {
            lastError = "Analysis service error: ${resp.optString("error")}"
            Log.w(TAG, lastError!!)
            return null
        }
        val side = resp.optJSONObject(if (isWhite) "white" else "black")
        if (side == null) {
            lastError = "Unexpected response (no side stats)"
            return null
        }
        lastError = null
        return Analysis(
            gameId = resp.optString("game_id").takeIf { it.isNotBlank() },
            cached = resp.optBoolean("cached", false),
            userStats = SideStats(
                acpl = if (side.isNull("acpl")) null else side.optDouble("acpl"),
                blunders = if (side.isNull("blunders")) null
                    else side.optInt("blunders"),
                unforcedBlunders = if (side.isNull("unforced_blunders")) null
                    else side.optInt("unforced_blunders"),
                mistakes = if (side.isNull("mistakes")) null
                    else side.optInt("mistakes"),
                inaccuracies = if (side.isNull("inaccuracies")) null
                    else side.optInt("inaccuracies"),
                moves = if (side.isNull("moves")) null
                    else side.optInt("moves")
            )
        )
    }

    /**
     * Tiny built-in game (fool's mate, 4 plies) used by the Settings
     * "Test Pipeline" button. The fixed Link header gives it the game id
     * "tail-pipeline-test", so the first run exercises a real live Stockfish
     * analysis and every later run returns from the bridge's cache in
     * milliseconds — both prove the pipeline end-to-end.
     */
    private const val TEST_PGN =
        "[Event \"Tail Pipeline Test\"]\n" +
            "[Site \"tail_bridge\"]\n" +
            "[Date \"2026.08.25\"]\n" +
            "[White \"Tail\"]\n" +
            "[Black \"Pipeline\"]\n" +
            "[Result \"0-1\"]\n" +
            "[Link \"https://www.chess.com/game/live/tail-pipeline-test\"]\n" +
            "\n" +
            "1. f3 e5 2. g4 Qh4# 0-1"

    /**
     * Settings diagnostics: verifies the full v3 pipeline — bridge reachable
     * + auth OK (status), then a real (or cached) Stockfish analysis of the
     * built-in test game. Returns a human-readable result string, never
     * throws.
     */
    suspend fun testPipeline(url: String, token: String): String {
        // 1) Status — proves bridge reachable, auth accepted, service alive.
        val status = client.fetch(url, token, "chess_analysis/status")
            ?: return "❌ Bridge unreachable — check URL/token, PC on, " +
                "and the tail-bridge service"
        if (status.has("error")) {
            return "❌ Analysis service error: ${status.optString("error")}"
        }
        val cachedCount = status.optInt("analyzed", -1)

        // 2) Live analysis of the tiny test game — proves Stockfish runs and
        //    the response contract parses.
        val started = System.currentTimeMillis()
        val resp = try {
            client.post(
                bridgeUrl = url,
                token = token,
                path = "chess_analysis/analyze",
                body = JSONObject().apply {
                    put("pgn", TEST_PGN)
                    put("depth", 12)
                },
                readTimeoutMs = READ_TIMEOUT_MS
            )
        } catch (e: Exception) {
            null
        } ?: return "❌ Analysis request failed — bridge up but the Stockfish " +
            "service errored (see bridge logs)"
        if (resp.has("error")) {
            return "❌ Analysis error: ${resp.optString("error")}"
        }
        val white = resp.optJSONObject("white")
        val black = resp.optJSONObject("black")
        if (white == null || black == null) {
            return "❌ Unexpected analysis response (no side stats)"
        }
        val engineMs = resp.optInt("engine_ms", 0)
        val cached = resp.optBoolean("cached", false)
        val totalMs = System.currentTimeMillis() - started
        return "✅ Pipeline OK — Stockfish " +
            (if (cached) "answered from cache" else "ran live (${engineMs} ms)") +
            ", round-trip ${totalMs} ms · blunders w/b " +
            "${white.optInt("blunders")}/${black.optInt("blunders")}" +
            if (cachedCount >= 0) " · bridge cache: $cachedCount games" else ""
    }
}
