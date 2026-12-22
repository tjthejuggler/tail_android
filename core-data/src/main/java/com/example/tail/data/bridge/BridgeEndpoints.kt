package com.example.tail.data.bridge

import com.example.tail.data.AppSettings
import com.example.tail.data.PC_WIDGET_BRIDGE_PORT

/**
 * Which server the phone talks to for each Tail service.
 *
 * There are two deployments of the same Tail stack:
 *
 *  * the **always-on remote server** ([AppSettings.remoteHostUrl], the
 *    RackNerd VPS over Tailscale) — Garmin proxy, Tail Bridge, TailCue;
 *  * the **laptop** ([AppSettings.garminProxyUrl] host) — Garmin proxy, Tail
 *    Bridge, and the ORIGIN of PC-local data (movie watcher, bubble widget).
 *
 * The laptop is not always on, so every read path walks these candidates and
 * takes the first server that answers: remote first, laptop as the fallback.
 * PC-local data is reachable on the remote because the laptop bridge
 * replicates it there (tail_bridge/peer_sync.py).
 *
 * Only traffic that is inherently a command FOR the laptop (PC-widget config
 * pushes, assist actions) keeps using [bridgeConnectionFrom] alone.
 */

/** Port of the Garmin proxy (the bridge's sibling service). */
private const val GARMIN_PROXY_PORT = 8000

/** `scheme://host:port` for a saved base URL, or null when unusable. */
private fun baseWithPort(url: String, port: Int): String? {
    if (url.isBlank()) return null
    return try {
        val clean = url.trim().trimEnd('/')
        val uri = java.net.URI(clean)
        val scheme = uri.scheme ?: "http"
        val host = uri.host ?: return null
        "$scheme://$host:$port"
    } catch (e: Exception) {
        null
    }
}

/**
 * Derives the (url, token) LAPTOP bridge connection from Garmin settings, or
 * null when the Garmin proxy URL / app token are not configured. Mirrors
 * HabitViewModel.deriveBridgeUrl so callers need no extra wiring.
 */
fun bridgeConnectionFrom(garminProxyUrl: String, garminAppToken: String): Pair<String, String>? {
    if (garminAppToken.isEmpty()) return null
    val base = baseWithPort(garminProxyUrl, PC_WIDGET_BRIDGE_PORT) ?: return null
    return base to garminAppToken
}

/**
 * Bridge connection on the ALWAYS-ON remote server (see
 * [AppSettings.remoteHostUrl]), or null when unset.
 */
fun remoteBridgeConnectionFrom(remoteHostUrl: String, garminAppToken: String): Pair<String, String>? {
    if (garminAppToken.isEmpty()) return null
    val base = baseWithPort(remoteHostUrl, PC_WIDGET_BRIDGE_PORT) ?: return null
    return base to garminAppToken
}

/**
 * Garmin-proxy URL on the remote server (port 8000), or "" when no remote
 * host is configured. The remote proxy serves the same cache shape the
 * laptop proxy serves, fetched on the server's own schedule.
 */
fun remoteProxyUrlFrom(remoteHostUrl: String): String =
    baseWithPort(remoteHostUrl, GARMIN_PROXY_PORT) ?: ""

/**
 * Garmin proxy candidates, best first: the always-on remote server, then
 * the laptop. Empty when no usable proxy is configured.
 */
fun garminProxyCandidates(s: AppSettings): List<String> = proxyCandidates(s, remoteFirst = true)

/**
 * Same two servers with the LAPTOP first — for the paths where the laptop
 * is the better source: the explicit whole-archive syncs (its cache holds
 * years of history where the server keeps a rolling window) and the
 * `garmin_refresh` signal, which the laptop queues right after its own
 * fetch. The remote is still the fallback when the laptop is off.
 */
fun garminProxyCandidatesLaptopFirst(s: AppSettings): List<String> =
    proxyCandidates(s, remoteFirst = false)

private fun proxyCandidates(s: AppSettings, remoteFirst: Boolean): List<String> {
    if (s.garminAppToken.isEmpty()) return emptyList()
    val remote = remoteProxyUrlFrom(s.remoteHostUrl).takeIf { it.isNotBlank() }
    // The laptop proxy URL is stored complete (scheme, host, port) and used
    // verbatim, as it always has been — a non-default port survives. It is
    // only skipped when it cannot form an absolute URL (blank, bare hostname).
    val laptop = s.garminProxyUrl.trim().trimEnd('/').takeIf {
        it.isNotEmpty() && baseWithPort(it, GARMIN_PROXY_PORT) != null
    }
    return (if (remoteFirst) listOfNotNull(remote, laptop) else listOfNotNull(laptop, remote))
        .distinct()
}

/**
 * Tail Bridge (url, token) candidates, best first: the always-on remote
 * server, then the laptop. Empty when no usable bridge is configured.
 */
fun bridgeCandidates(s: AppSettings): List<Pair<String, String>> {
    val remote = remoteBridgeConnectionFrom(s.remoteHostUrl, s.garminAppToken)
    val laptop = bridgeConnectionFrom(s.garminProxyUrl, s.garminAppToken)
    return listOfNotNull(remote, laptop).distinctBy { it.first }
}

/**
 * Which deployment a proxy / bridge URL belongs to: "remote" or "laptop".
 * Compared by host, so it works for any port of the same server. A bare
 * hostname that `URI` cannot parse (e.g. "twain") counts as the laptop.
 */
fun serverLabel(url: String, s: AppSettings): String {
    fun host(u: String): String? = try { java.net.URI(u.trim()).host } catch (e: Exception) { null }
    val remoteHost = host(s.remoteHostUrl)
    return if (!remoteHost.isNullOrBlank() && remoteHost == host(url)) "remote" else "laptop"
}

/** [serverLabel] for each URL, "remote/laptop" style — for status texts. */
fun serverLabels(urls: List<String>, s: AppSettings): String =
    urls.joinToString("/") { serverLabel(it, s) }
