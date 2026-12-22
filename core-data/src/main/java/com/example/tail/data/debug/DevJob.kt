package com.example.tail.data.debug

import org.json.JSONArray
import org.json.JSONObject

/** A job's state on the laptop, as the bridge spells it (case-insensitively read). */
enum class DevJobState {
    QUEUED, RUNNING, DONE, FAILED, CANCELLED;

    val isActive: Boolean get() = this == QUEUED || this == RUNNING
}

/**
 * One job as `GET dev/jobs` (a list) and `GET dev/jobs/{id}` return it — see
 * `JobStore._view` in tail_bridge/dev_store.py. A list carries a brief
 * [reply] and [error]; the detail carries them whole, with [notes] and [prompt].
 */
data class DevJob(
    val id: String,
    val project: String,
    val title: String,
    val state: DevJobState,
    val kind: String = DevJobJson.KIND_JOB,
    val parentId: String? = null,
    /** `bug`, `feature`, … taken from the first note; null for an empty job. */
    val noteType: String? = null,
    /** ISO-8601 from the laptop. */
    val created: String? = null,
    val started: String? = null,
    val finished: String? = null,
    /** Seconds since it started (running) or how long it took (finished). */
    val elapsedSec: Int = 0,
    /** Jobs ahead of this one while it is queued. */
    val position: Int = 0,
    val reply: String? = null,
    val error: String? = null,
    /** What the agent is doing right now, e.g. `shell ./gradlew test`. */
    val progressLast: String? = null,
    val progressTools: Int = 0,
    /** Still `running`, but a cancel is on its way. */
    val cancelRequested: Boolean = false,
    val appVersion: String? = null,
    val appPackage: String? = null,
    val children: List<DevJobChild> = emptyList()
) {
    val isFollowUp: Boolean get() = parentId != null
}

data class DevJobChild(val id: String, val title: String, val state: String, val created: String?)

/** A job on its own page: everything the list leaves out. */
data class DevJobDetail(val job: DevJob, val notes: List<DevJobNote>, val prompt: String)

/** A project the laptop can run jobs for. */
data class DevProject(
    val name: String,
    val directory: String,
    /** Android apps whose side key leads here. */
    val packages: List<String> = emptyList(),
    /** application ids in the project's Gradle files — how a new app is recognised. */
    val applicationIds: List<String> = emptyList(),
    val available: Boolean = true,
    val reason: String? = null,
    val running: Int = 0,
    val queued: Int = 0
)

/** A Gradle project found on the laptop that no app is linked to yet. */
data class DevCandidate(
    val name: String,
    val directory: String,
    val applicationIds: List<String> = emptyList(),
    val git: Boolean = true
)

/**
 * What `GET dev/projects` says: the registered projects, the candidates for
 * an app that has none, and — when the laptop cannot run jobs at all — why.
 */
data class DevProjectsView(
    val bridgeReason: String? = null,
    val projects: List<DevProject> = emptyList(),
    val candidates: List<DevCandidate> = emptyList()
) {
    fun project(name: String?): DevProject? = projects.firstOrNull { it.name == name }

    fun projectFor(packageName: String): DevProject? =
        projects.firstOrNull { packageName in it.packages }

    /**
     * Candidates for an app not linked yet, the ones whose Gradle files
     * declare its application id first — so the right project is on top
     * even when the laptop lists forty.
     */
    fun suggestionsFor(packageName: String): List<DevCandidate> =
        candidates.sortedByDescending { packageName in it.applicationIds }

    companion object {
        /** Never fetched from the laptop: Tail alone leads to Tail. */
        val OFFLINE = DevProjectsView(
            projects = listOf(DevProject(name = "tail", directory = "", packages = listOf(OWN_PACKAGE)))
        )
    }
}

/** Tail's own package: the one app that needs no laptop to be linked to itself. */
const val OWN_PACKAGE = "com.example.tail"

/** Outcome of one call to the laptop. */
sealed class DevReply<out T> {
    data class Ok<T>(val value: T) : DevReply<T>()

    /** The bridge answered and said no: 400 the request, 401/403 the token, 404 the job. */
    data class Refused(val status: Int, val detail: String) : DevReply<Nothing>()

    /** Not configured, no answer, or a 5xx: the laptop cannot take it right now. */
    data class Unreachable(val reason: String) : DevReply<Nothing>()
}

/** The wire format of the dev-job routes — pure, so it is unit-tested without a bridge. */
object DevJobJson {

    /** How much of a reply the list route sends; the detail route sends it whole. */
    const val BRIEF_CHARS = 280
    const val KIND_JOB = "job"
    const val KIND_FOLLOWUP = "followup"

    // ── requests ─────────────────────────────────────────────────────────────

    /** `POST dev/opencode`: one item as one unattended job. */
    fun submitBody(project: String, item: DevItem, appPackage: String, appVersion: String?): JSONObject =
        JSONObject().apply {
            put("project", project)
            put("request_id", item.requestId)
            if (!appVersion.isNullOrBlank()) put("app_version", appVersion)
            put("app_package", appPackage)
            put("notes", JSONArray().put(DevItemJson.toNote(item, appPackage)))
        }

    /** `POST dev/jobs/{id}/followup`: a message about an existing job. */
    fun followupBody(item: DevItem, appPackage: String, appVersion: String?): JSONObject = JSONObject().apply {
        put("text", item.text.take(DevItemJson.MAX_TEXT))
        put("request_id", item.requestId)
        put("app_package", appPackage)
        if (!appVersion.isNullOrBlank()) put("app_version", appVersion)
    }

    /** `POST dev/projects/link`: an app leads to a project — a known one, or a candidate to register. */
    fun linkBody(packageName: String, project: String?, directory: String?): JSONObject = JSONObject().apply {
        put("package", packageName)
        if (project != null) put("project", project)
        if (directory != null) put("directory", directory)
    }

    // ── responses ────────────────────────────────────────────────────────────

    /** The list route's array, or null when the text is not one (never throws on shape). */
    fun parseList(text: String?): List<DevJob>? = try {
        val array = JSONArray(text ?: "")
        (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::parseJob) }
    } catch (_: Exception) {
        null
    }

    /** A job view, or null when the JSON is not one (never throws on shape). */
    fun parseJob(json: JSONObject): DevJob? {
        return try {
            val id = json.stringOrEmpty("id")
            val state = json.stringOrEmpty("state").uppercase()
                .let { name -> DevJobState.entries.firstOrNull { it.name == name } }
            if (id.isBlank() || state == null) return null
            val progress = json.objectOrNull("progress")
            val meta = json.objectOrNull("meta")
            DevJob(
                id = id,
                project = json.stringOrEmpty("project"),
                title = json.stringOrEmpty("title"),
                state = state,
                kind = json.stringOrEmpty("kind").ifEmpty { KIND_JOB },
                parentId = json.stringOrNull("parent_id"),
                noteType = json.stringOrNull("note_type"),
                created = json.stringOrNull("created"),
                started = json.stringOrNull("started"),
                finished = json.stringOrNull("finished"),
                elapsedSec = json.optInt("elapsed_sec"),
                position = json.optInt("position"),
                reply = json.stringOrNull("reply"),
                error = json.stringOrNull("error"),
                progressLast = progress?.stringOrNull("last"),
                progressTools = progress?.optInt("tools") ?: 0,
                cancelRequested = json.optBoolean("cancel_requested"),
                appVersion = meta?.stringOrNull("app_version"),
                appPackage = meta?.stringOrNull("app_package"),
                children = json.objects("children") {
                    DevJobChild(it.stringOrEmpty("id"), it.stringOrEmpty("title"), it.stringOrEmpty("state"), it.stringOrNull("created"))
                }
            )
        } catch (_: Exception) {
            null
        }
    }

    /** `GET dev/jobs/{id}`: the job with its notes and the exact prompt. */
    fun parseDetail(json: JSONObject): DevJobDetail? = try {
        val job = parseJob(json) ?: return null
        DevJobDetail(
            job = job,
            notes = json.objects("notes", DevItemJson::fromNote),
            prompt = json.stringOrEmpty("prompt")
        )
    } catch (_: Exception) {
        null
    }

    fun parseProjects(text: String?): DevProjectsView? = try {
        parseProjects(JSONObject(text ?: ""))
    } catch (_: Exception) {
        null
    }

    fun parseProjects(json: JSONObject): DevProjectsView = try {
        DevProjectsView(
            bridgeReason = json.stringOrNull("bridge_reason"),
            projects = json.objects("projects") { p ->
                val active = p.objectOrNull("active")
                DevProject(
                    name = p.stringOrEmpty("name"),
                    directory = p.stringOrEmpty("directory"),
                    packages = p.strings("packages"),
                    applicationIds = p.strings("application_ids"),
                    available = p.optBoolean("available", true),
                    reason = p.stringOrNull("reason"),
                    running = active?.optInt("running") ?: 0,
                    queued = active?.optInt("queued") ?: 0
                )
            },
            candidates = json.objects("candidates") { c ->
                DevCandidate(
                    name = c.stringOrEmpty("name"),
                    directory = c.stringOrEmpty("directory"),
                    applicationIds = c.strings("application_ids"),
                    git = c.optBoolean("git", true)
                )
            }
        )
    } catch (_: Exception) {
        DevProjectsView()
    }

    /** The same view, written back in the bridge's shape — for the phone's
     *  cache, so one parser reads both a fresh answer and a stored one. */
    fun encodeProjects(view: DevProjectsView): String = JSONObject().apply {
        put("bridge_reason", view.bridgeReason ?: JSONObject.NULL)
        put("projects", JSONArray().apply {
            view.projects.forEach { p ->
                put(JSONObject().apply {
                    put("name", p.name)
                    put("directory", p.directory)
                    put("packages", JSONArray(p.packages))
                    put("application_ids", JSONArray(p.applicationIds))
                    put("available", p.available)
                    put("reason", p.reason ?: JSONObject.NULL)
                    put("active", JSONObject().put("running", p.running).put("queued", p.queued))
                })
            }
        })
        put("candidates", JSONArray().apply {
            view.candidates.forEach { c ->
                put(JSONObject().apply {
                    put("name", c.name)
                    put("directory", c.directory)
                    put("application_ids", JSONArray(c.applicationIds))
                    put("git", c.git)
                })
            }
        })
    }.toString()

    /**
     * What a FastAPI error body says, in a line: its `detail` string, or the
     * first message of a validation error (`query.project: Field required`),
     * or just the status when it says nothing readable.
     */
    fun detail(text: String?, status: Int): String {
        val body = try {
            JSONObject(text ?: "")
        } catch (_: Exception) {
            null
        }
        val said = when (val detail = body?.opt("detail")) {
            is String -> detail.takeIf { it.isNotBlank() }
            is JSONArray -> detail.optJSONObject(0)?.let { first ->
                val where = first.strings("loc").joinToString(".")
                val what = first.stringOrNull("msg")
                if (what == null) null else if (where.isEmpty()) what else "$where: $what"
            }
            else -> null
        }
        return said ?: "HTTP $status"
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun JSONObject.strings(key: String): List<String> =
        arrayOrNull(key)?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }
            ?: emptyList()

    private inline fun <T> JSONObject.objects(key: String, map: (JSONObject) -> T): List<T> =
        arrayOrNull(key)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(map) }
            ?: emptyList()
}
