package com.example.tail.data.bridge

import com.example.tail.data.BridgeClient

/**
 * Holds ONE long-poll request (`pc_widget/events/wait`) open against the
 * first bridge that answers — remote first, see [bridgeCandidates] — until
 * the bridge has an event or the poll timeout passes. This is what makes a
 * PC-side timer stop reach the phone ~instantly instead of on the next
 * fixed poll.
 *
 * A bridge that answers 404 predates the endpoint and is remembered in
 * [unsupported] so it is skipped from then on (per bridge: one old bridge
 * must not disable long-polling against the other). An unreachable bridge
 * yields null and hands the turn to the next candidate.
 *
 * @param waitSec        how long the bridge may hold the request
 * @param readTimeoutMs  client read timeout, must exceed [waitSec]
 * @return true when a bridge answered 200 (the caller re-polls at once,
 *         whether or not events arrived); false when a bridge answered with
 *         another status or nobody answered (the caller uses its interval).
 */
suspend fun holdPcEventLongPoll(
    bridges: List<Pair<String, String>>,
    unsupported: MutableSet<String>,
    waitSec: Int,
    readTimeoutMs: Int
): Boolean {
    for ((url, token) in bridges) {
        if (url in unsupported) continue
        val result = BridgeClient().fetchWithStatus(
            url, token, "pc_widget/events/wait?timeout=$waitSec", readTimeoutMs = readTimeoutMs)
        when {
            result?.first == 404 -> unsupported.add(url)
            result != null -> return result.first == 200   // first bridge to answer wins
        }                                                     // null = unreachable → next
    }
    return false
}
