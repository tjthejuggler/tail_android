package com.example.tail.ui.dev

import com.example.tail.data.debug.DevConnection
import com.example.tail.data.debug.DevHost
import com.example.tail.data.debug.DevJobClient

/**
 * How the popup speaks of the machines that run jobs. The laptop and the
 * server run the same bridge in two places, and a job is on one of them:
 * these give the words for whichever is meant, so that a job on the server
 * is never said to be on the laptop — and the laptop is named alone only
 * when it is alone.
 */

internal const val LAPTOP_SILENT = "The laptop did not answer — is it on?"
internal const val SERVER_SILENT = "The server did not answer"

/** `the laptop`, `the server` — as a person reads it in a sentence. */
internal fun DevHost.named(): String = "the $key"

/** "The laptop said no: …" — of whichever host refused. */
internal fun devSaidNo(host: DevHost, detail: String): String = "The ${host.key} said no: $detail"

/** The hosts by name as a person writes them in a sentence: the first capitalised, the rest not. */
internal fun List<DevHost>.named(): String =
    mapIndexed { i, host -> if (i == 0) host.title else host.key }.joinToString(" + ")

/**
 * For a host that said nothing. The laptop is asked whether it is on; the
 * server is only reported silent — and when the bridge said why (it is not
 * set up in Settings, it cannot run jobs), that is the message.
 */
internal fun devSilent(host: DevHost, reason: String?): String {
    val noAnswer = if (host == DevHost.SERVER) DevJobClient.NO_ANSWER_SERVER else DevJobClient.NO_ANSWER
    if (reason.isNullOrBlank() || reason == noAnswer) {
        return if (host == DevHost.SERVER) SERVER_SILENT else LAPTOP_SILENT
    }
    return reason.replaceFirstChar { it.uppercase() }
}

/**
 * Said when something is sent and nothing answered: which machines it
 * waits for, first choice first — one, or the laptop and then the server.
 */
internal fun devWaiting(hosts: List<DevHost>): String {
    val who = hosts.firstOrNull()?.named() ?: DevHost.LAPTOP.named()
    val both = hosts.size > 1
    return "Waiting for " + (if (both) "${hosts[0].named()} or ${hosts[1].named()}" else who) +
        " — it goes out as soon as " + (if (both) "one answers" else "it answers")
}

/**
 * The words of the connection pill: which machines are there by name, or
 * which are silent — from what each last said ([known]). One name while
 * the laptop is alone, as it always was; both once the server is in play.
 */
internal fun devPillLabel(connection: DevConnection, known: Map<DevHost, DevConnection>): String {
    fun named(hosts: Set<DevHost>) = hosts.sortedBy { it.ordinal }.named()
    return when (connection) {
        DevConnection.Unknown -> "Checking…"
        is DevConnection.NoAccess -> "No access"
        is DevConnection.Reachable ->
            named(known.filterValues { it is DevConnection.Reachable }.keys).let { if (it.isEmpty()) "Ready" else "$it ready" }
        is DevConnection.Unreachable -> {
            val silent = known.filterValues { it is DevConnection.Unreachable }.keys.ifEmpty { known.keys }
            named(silent).let { if (it.isEmpty()) "Offline" else "$it offline" }
        }
    }
}
