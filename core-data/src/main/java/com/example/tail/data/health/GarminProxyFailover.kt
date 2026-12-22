package com.example.tail.data.health

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Failover walks over the Garmin proxy candidates — the always-on remote
 * server and the laptop, in the caller's preferred order (the lists come from
 * `data/bridge/BridgeEndpoints.kt`). Each returns the first candidate that
 * actually ANSWERS, which is deliberately stricter than "did not throw": the
 * fetch paths swallow their own errors, so a dead proxy must be told apart
 * from a healthy one by its result.
 */

/**
 * First proxy that is up and accepts the token, or null when none answers.
 *
 * Callers that must pick ONE proxy up front — the whole-archive syncs —
 * need this: `fetchEntireBacklog` serves completed months from the phone's
 * own cache and swallows per-month network failures, so against a dead proxy
 * it still returns a (silently incomplete) result.
 */
suspend fun GarminRepository.firstReachableProxy(
    candidates: List<String>,
    appToken: String
): String? = withContext(Dispatchers.IO) {
    candidates.firstOrNull { validateConnection(it, appToken) }
}

/**
 * [GarminRepository.fetchCurrentMonthData] against each candidate until one
 * serves data. Empty when none does (unreachable, or nothing published) —
 * callers surface that as a failure instead of a silent "last sync".
 */
suspend fun GarminRepository.fetchCurrentMonthFailover(
    proxyUrls: List<String>,
    appToken: String,
    dateOfBirth: String = ""
): Map<GarminType, DailyValueMap> {
    for (proxyUrl in proxyUrls) {
        val data = fetchCurrentMonthData(proxyUrl, appToken, dateOfBirth)
        if (data.isNotEmpty()) return data
    }
    return emptyMap()
}

/**
 * [GarminRepository.performHealthCheck] against each candidate — the full
 * chain including a Garmin login, so stop at the first pass. Returns the
 * proxy that passed with its result; when none does, the last one tried with
 * its failing result (for the error message).
 */
suspend fun GarminRepository.healthCheckFailover(
    candidates: List<String>,
    appToken: String
): Pair<String, GarminService.HealthCheckResult> {
    var proxyUrl = candidates.first()
    var result = performHealthCheck(proxyUrl, appToken)
    for (next in candidates.drop(1)) {
        if (result.success) break
        proxyUrl = next
        result = performHealthCheck(next, appToken)
    }
    return proxyUrl to result
}
