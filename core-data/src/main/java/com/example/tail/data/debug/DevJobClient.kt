package com.example.tail.data.debug

import android.content.Context
import com.example.tail.data.BridgeClient
import com.example.tail.data.SettingsRepository
import com.example.tail.data.bridge.bridgeConnectionFrom
import com.example.tail.data.bridge.remoteBridgeConnectionFrom
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.net.URLEncoder

/**
 * What the dev popup needs from one bridge — the laptop's or the server's —
 * transport only: every call answers with the bridge's body as text (or a
 * [DevReply.Refused] / [DevReply.Unreachable]), and [DevRepository] parses
 * it with [DevJobJson]. An interface, so the outbox and the history sync
 * are unit-tested against a fake laptop (and a fake server).
 */
interface DevApi {
    /**
     * Whether this host's address and token are set in Settings — so it is
     * not asked at all, and no time is lost, where it was never set up.
     */
    suspend fun configured(): Boolean = true
    /** `POST dev/opencode`: one item as one unattended job. */
    suspend fun submit(project: String, item: DevItem, appPackage: String, appVersion: String?): DevReply<String>

    /** `POST dev/jobs/{id}/followup`: a message about an existing job. */
    suspend fun followup(parentId: String, item: DevItem, appPackage: String, appVersion: String?): DevReply<String>

    /** `POST dev/jobs/{id}/cancel`. */
    suspend fun cancel(jobId: String): DevReply<String>

    /** `GET dev/jobs?project=…`: one project's history, newest first, brief replies. */
    suspend fun list(project: String): DevReply<String>

    /** `GET dev/jobs/{id}`: one job whole. */
    suspend fun detail(jobId: String): DevReply<String>

    /** `GET dev/jobs/{id}/delete`: what deleting a finished job would do. */
    suspend fun deletePreview(jobId: String): DevReply<String>

    /** `DELETE dev/jobs/{id}`, with `?revert=true` to put the working tree back first. */
    suspend fun delete(jobId: String, revert: Boolean): DevReply<String>

    /** `GET dev/jobs/{id}/approve`: what approving a finished job would commit and push — and why not, when it cannot. */
    suspend fun approvePreview(jobId: String): DevReply<String>

    /** `POST dev/jobs/{id}/approve`: the laptop commits the job's work and pushes it; the answer is the commit job. */
    suspend fun approve(jobId: String, requestId: String, note: String, appPackage: String, appVersion: String?): DevReply<String>

    /** `GET dev/projects`: the projects, their apps, and the unregistered ones. */
    suspend fun projects(): DevReply<String>

    /** `POST dev/projects/link`: an app leads to a project (by name, or a candidate by directory). */
    suspend fun link(packageName: String, project: String?, directory: String?): DevReply<String>

    /** `DELETE dev/projects/link/{package}`: the app opens Quick Capture again. */
    suspend fun unlink(packageName: String): DevReply<String>

    companion object {
        /** How many jobs of one project's history the phone asks for. */
        const val LIST_LIMIT = 60
    }
}

/**
 * One host's dev-job routes over [BridgeClient]: the laptop's (from the
 * Garmin proxy URL) or, with [DevHost.SERVER], the always-on server's (from
 * the Remote server URL). Both run the same bridge; which one a job is on
 * is decided elsewhere ([DevRepository]) — this only speaks to one of them.
 */
class DevJobClient(private val context: Context, private val host: DevHost = DevHost.LAPTOP) : DevApi {

    companion object {
        const val NOT_CONFIGURED =
            "the laptop bridge is not configured (Garmin proxy URL and app token in Settings)"
        const val NOT_CONFIGURED_SERVER =
            "the server bridge is not configured (Remote server URL and app token in Settings)"
        const val NO_ANSWER = "the laptop did not answer (off, asleep, or off the network)"
        const val NO_ANSWER_SERVER = "the server did not answer"
        const val CANNOT_RUN = "the laptop cannot run jobs right now"
        const val CANNOT_RUN_SERVER = "the server cannot run jobs right now"

        /** The approve preview asks the remote from the laptop first (a `git fetch`, capped at 12 s
         *  on the bridge) — longer than most calls, so it gets longer to answer than the rest. */
        const val PREVIEW_TIMEOUT_MS = 40_000
    }

    private val http = BridgeClient()
    private val who = "the ${host.key}"                 // who is spoken of, in every reason

    private val notConfigured = if (host == DevHost.SERVER) NOT_CONFIGURED_SERVER else NOT_CONFIGURED
    private val noAnswer = if (host == DevHost.SERVER) NO_ANSWER_SERVER else NO_ANSWER
    private val cannotRun = if (host == DevHost.SERVER) CANNOT_RUN_SERVER else CANNOT_RUN

    override suspend fun configured(): Boolean = connection() != null

    /** `(url, token)` of this host's bridge, or null when Settings does not have it. */
    private suspend fun connection(): Pair<String, String>? {
        val settings = SettingsRepository(context).settingsFlow.first()
        return when (host) {
            DevHost.LAPTOP -> bridgeConnectionFrom(settings.garminProxyUrl, settings.garminAppToken)
            DevHost.SERVER -> remoteBridgeConnectionFrom(settings.remoteHostUrl, settings.garminAppToken)
        }
    }

    override suspend fun submit(project: String, item: DevItem, appPackage: String, appVersion: String?) =
        post("dev/opencode", DevJobJson.submitBody(project, item, appPackage, appVersion))

    override suspend fun followup(parentId: String, item: DevItem, appPackage: String, appVersion: String?) =
        post("dev/jobs/${enc(parentId)}/followup", DevJobJson.followupBody(item, appPackage, appVersion))

    override suspend fun cancel(jobId: String) = call("POST", "dev/jobs/${enc(jobId)}/cancel")

    override suspend fun list(project: String) = get("dev/jobs?project=${enc(project)}&limit=${DevApi.LIST_LIMIT}")

    override suspend fun detail(jobId: String) = get("dev/jobs/${enc(jobId)}")

    override suspend fun deletePreview(jobId: String) = get("dev/jobs/${enc(jobId)}/delete")

    override suspend fun delete(jobId: String, revert: Boolean) =
        call("DELETE", "dev/jobs/${enc(jobId)}" + if (revert) "?revert=true" else "")

    override suspend fun approvePreview(jobId: String) = call("GET", "dev/jobs/${enc(jobId)}/approve", slow = true)

    override suspend fun approve(jobId: String, requestId: String, note: String, appPackage: String, appVersion: String?) =
        post("dev/jobs/${enc(jobId)}/approve", DevJobJson.approveBody(requestId, note, appPackage, appVersion))

    override suspend fun projects() = get("dev/projects")

    override suspend fun link(packageName: String, project: String?, directory: String?) =
        post("dev/projects/link", DevJobJson.linkBody(packageName, project, directory))

    override suspend fun unlink(packageName: String) = call("DELETE", "dev/projects/link/${enc(packageName)}")

    // ── plumbing ─────────────────────────────────────────────────────────────

    private suspend fun get(path: String) = call("GET", path)

    private suspend fun post(path: String, body: JSONObject) = call("POST", path, body.toString())

    private suspend fun call(method: String, path: String, body: String? = null, slow: Boolean = false): DevReply<String> {
        val (url, token) = connection() ?: return DevReply.Unreachable(notConfigured)
        val (status, text) = (if (slow) {
            http.request(url, token, method, path, body, readTimeoutMs = PREVIEW_TIMEOUT_MS)
        } else {
            http.request(url, token, method, path, body)
        }) ?: return DevReply.Unreachable(noAnswer)
        return answered(status, text)
    }

    /**
     * A 5xx means "not now" (no OpenCode, no checkout on this host), which is
     * worth trying again; a 4xx means the request itself was refused, which no
     * retry can change. The bridge's reason is passed on when it sent one.
     */
    private fun answered(status: Int, text: String?): DevReply<String> {
        if (status in 200..299) return DevReply.Ok(text ?: "")
        val reason = DevJobJson.detail(text, status).takeIf { it != "HTTP $status" }
            ?: if (status in 500..599) cannotRun else "$who refused it (HTTP $status)"
        return if (status in 500..599) DevReply.Unreachable(reason) else DevReply.Refused(status, reason)
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
