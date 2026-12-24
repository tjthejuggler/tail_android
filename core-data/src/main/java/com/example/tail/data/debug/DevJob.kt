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
 *
 * [host] is not in that JSON: the bridge does not know it is one of two. The
 * phone adds it as it reads — whichever machine answered is the one the job
 * is on — and every request about the job goes back there.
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
    val children: List<DevJobChild> = emptyList(),
    /** The commit job that committed this job's work, once one has. */
    val approved: DevApproval? = null,
    /** On a commit job: the jobs whose work it commits. */
    val approves: List<String> = emptyList(),
    /** On a commit job: what git said once it had run. */
    val commit: DevCommit? = null,
    /** Whether the laptop kept a snapshot of the project from before the job. Only then can
     *  its work be told from anything else uncommitted there — and approved from here. */
    val hasSnapshot: Boolean = false,
    /** The machine the job is on. */
    val host: DevHost = DevHost.LAPTOP
) {
    val isFollowUp: Boolean get() = parentId != null
    val isCommit: Boolean get() = kind == DevJobJson.KIND_COMMIT
}

data class DevJobChild(
    val id: String,
    val title: String,
    val state: String,
    val created: String?,
    /** `followup`, or `commit` for an approval filed on the job. */
    val kind: String = DevJobJson.KIND_JOB,
    val approved: DevApproval? = null
) {
    val isCommit: Boolean get() = kind == DevJobJson.KIND_COMMIT

    /** `queued` or `running`, as the bridge spells it. */
    val isActive: Boolean get() = state.equals("queued", ignoreCase = true) || state.equals("running", ignoreCase = true)
}

/** A job on its own page: everything the list leaves out. */
data class DevJobDetail(val job: DevJob, val notes: List<DevJobNote>, val prompt: String)

/** A project the laptop — or the server — can run jobs for. */
data class DevProject(
    val name: String,
    val directory: String,
    /** Android apps whose side key leads here. */
    val packages: List<String> = emptyList(),
    /** application ids in the project's Gradle files — how a new app is recognised. */
    val applicationIds: List<String> = emptyList(),
    val available: Boolean = true,
    val reason: String? = null,
    /** Whether the checkout has git. Without it jobs still run — with no snapshot, so no undo. */
    val git: Boolean = true,
    val running: Int = 0,
    val queued: Int = 0,
    /** The machines that have this project; [directory] and [reason] are the first one's. */
    val hosts: List<DevHost> = listOf(DevHost.LAPTOP)
)

/**
 * What `GET dev/jobs/{id}/delete` says before a job's record is deleted: whether
 * it can be, whether its changes can be put back, and the files that would go.
 */
data class DevDeletePreview(
    val canDelete: Boolean = false,
    val reason: String? = null,
    val canRevert: Boolean = false,
    val revertReason: String? = null,
    val files: List<String> = emptyList(),
    val more: Int = 0,
    val count: Int = 0
)

/** The answer to `DELETE dev/jobs/{id}`: what went, and how many files were put back (null when not asked). */
data class DevDeleteResult(val deleted: List<String>, val reverted: Int?)

/** The commit job that committed a job's work, and the commit it made. */
data class DevApproval(val job: String, val at: String?, val sha: String?)

/** What git said after an approval ran — read by the bridge, not reported by the agent. */
data class DevCommit(
    val sha: String? = null,
    val subject: String? = null,
    val newCommits: Int = 0,
    val branch: String? = null,
    val upstream: String? = null,
    /** True: the remote has the commit. False: it is not on the remote. Null: no remote, or not known. */
    val pushed: Boolean? = null,
    /** Paths the commits touched that were not the approved work. */
    val extra: List<String> = emptyList(),
    /** Approved files left waiting in git's index — what is left when no commit was made. */
    val staged: List<String> = emptyList()
)

/**
 * What `GET dev/jobs/{id}/approve` says before a job is approved: what would
 * be committed and pushed, and why not when it cannot be done.
 */
data class DevApprovePreview(
    val canApprove: Boolean = false,
    val reason: String? = null,
    /** The finished jobs whose work this commits: every one of the project's not approved yet. */
    val jobs: List<DevCoveredJob> = emptyList(),
    val files: List<DevApproveFile> = emptyList(),
    val more: Int = 0,
    val pending: Int = 0,
    /** Commits already made that the remote does not have yet; they are pushed too. */
    val unpushed: Int? = null,
    val branch: String? = null,
    val upstream: String? = null,
    val remote: String? = null,
    /** Worth knowing, but no reason to stop. */
    val warnings: List<String> = emptyList()
) {
    /** Nothing left to stage: the run only pushes commits that were made some other way. */
    val pushOnly: Boolean get() = canApprove && pending == 0
}

data class DevApproveFile(val path: String, val status: String, val add: Int = 0, val del: Int = 0)

data class DevCoveredJob(val id: String, val title: String, val state: String)

/** Where a finished job's work stands on its way to the remote. */
sealed class DevApprovalStand {
    /** Still running, or a commit job itself: there is nothing to approve. */
    object None : DevApprovalStand()

    /** Nothing filed yet and there could be: Approve is offered. */
    object Ready : DevApprovalStand()

    /** It ran without a pre-job snapshot, so its changes cannot be told from the user's own uncommitted work. */
    object NoSnapshot : DevApprovalStand()

    /** Committed, and on the remote as far as git can tell — a project without a remote keeps it on the laptop. */
    data class Approved(val approval: DevApproval) : DevApprovalStand()

    /** The commit job filed on it is queued or running. */
    data class Committing(val job: DevJob) : DevApprovalStand()

    /** The last commit job ended before the work was on the remote — its page says why. Approve is offered again. */
    data class Stopped(val job: DevJob) : DevApprovalStand()
}

/** What a history row shows of a job's approval. */
enum class DevApprovalBadge { APPROVED, COMMITTING }

/**
 * Where a job's work stands, read from the job and from the commit jobs filed
 * on it — what the bridge took from git afterwards, never an agent's word.
 */
object DevApprovals {

    /** The commit job that speaks for [job]'s work: the newest filed on it, or null when none was. */
    fun lastCommit(job: DevJob, history: List<DevJob>): DevJob? =
        history.filter { it.parentId == job.id && it.isCommit }.maxByOrNull { DevFormat.parseIso(it.created) ?: 0L }

    /**
     * [history] is the project's whole history as the phone holds it — commit
     * jobs are in it like any other, newer than the job they belong to.
     */
    fun stand(job: DevJob, history: List<DevJob>): DevApprovalStand {
        if (job.state.isActive || job.isCommit) return DevApprovalStand.None
        job.approved?.let { return DevApprovalStand.Approved(it) }
        val last = lastCommit(job, history)
            ?: return if (job.hasSnapshot) DevApprovalStand.Ready else DevApprovalStand.NoSnapshot
        return if (last.state.isActive) DevApprovalStand.Committing(last) else DevApprovalStand.Stopped(last)
    }

    /** Needs only the job's own view, so a list row can show it without the history. */
    fun badge(job: DevJob): DevApprovalBadge? = when {
        job.approved != null -> DevApprovalBadge.APPROVED
        job.children.any { it.isCommit && it.isActive } -> DevApprovalBadge.COMMITTING
        else -> null
    }
}

/** A Gradle project found on a laptop — or on the server — that no app is linked to yet. */
data class DevCandidate(
    val name: String,
    val directory: String,
    val applicationIds: List<String> = emptyList(),
    val git: Boolean = true,
    /** Where it was found: a link is made there. */
    val host: DevHost = DevHost.LAPTOP
)

/**
 * What `GET dev/projects` says: the registered projects, the candidates for
 * an app that has none, and — when the bridge cannot run jobs at all — why.
 *
 * One host answers for itself; [merge] puts what the laptop and the server
 * each said into the one view the popup shows.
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

    /**
     * This view with only [host]'s projects and candidates, each named as
     * that host's alone — the shape of what one bridge answers, and so of
     * what is kept for it.
     */
    fun onHost(host: DevHost): DevProjectsView = copy(
        projects = projects.filter { host in it.hosts }.map { it.copy(hosts = listOf(host)) },
        candidates = candidates.filter { it.host == host }
    )

    companion object {
        /** Never fetched from the laptop: Tail alone leads to Tail. */
        val OFFLINE = DevProjectsView(
            projects = listOf(DevProject(name = "tail", directory = "", packages = listOf(OWN_PACKAGE)))
        )

        /**
         * What each host said ([views], one view per host), as one view.
         *
         * A project is one project wherever it is: its apps and its
         * application ids are joined, its running and queued jobs are
         * summed, and [DevProject.hosts] names the machines that have it.
         * Candidates stay per host, since each is linked where it was found.
         * A host that cannot run jobs says so in `bridge_reason`; that is
         * passed on only when no host can.
         */
        fun merge(views: Map<DevHost, DevProjectsView>): DevProjectsView {
            if (views.isEmpty()) return OFFLINE
            val perHost = views.entries.sortedBy { it.key.ordinal }      // the laptop first: its paths, its order
            val names = perHost.flatMap { it.value.projects.map { p -> p.name } }.distinct()
            fun parts(name: String) = perHost.mapNotNull { (host, view) ->
                view.project(name)?.let { host to it }
            }
            return DevProjectsView(
                bridgeReason = if (perHost.any { it.value.bridgeReason == null }) null
                else perHost.firstNotNullOfOrNull { it.value.bridgeReason },
                projects = names.map { name ->
                    val where = parts(name)
                    where.map { it.second }.reduce { a, b ->
                        a.copy(
                            packages = (a.packages + b.packages).distinct(),
                            applicationIds = (a.applicationIds + b.applicationIds).distinct(),
                            available = a.available || b.available,
                            reason = if (a.available || b.available) null else a.reason ?: b.reason,
                            git = a.git && b.git,
                            running = a.running + b.running,
                            queued = a.queued + b.queued
                        )
                    }.copy(hosts = where.map { it.first })
                },
                candidates = perHost.flatMap { (host, view) ->
                    view.candidates.filter { it.host == host }.map { it.copy(host = host) }
                }.distinctBy { it.host to it.directory }
            )
        }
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
    const val KIND_COMMIT = "commit"

    /** How the bridge titles the job that commits an approved job's work (approve_title, dev_job_prompt.py). */
    const val APPROVAL_TITLE = "Commit and push approved work: "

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

    /** `POST dev/jobs/{id}/approve`: the phone's id for the request, and an optional note for the commit message. */
    fun approveBody(requestId: String, note: String, appPackage: String, appVersion: String?): JSONObject = JSONObject().apply {
        put("request_id", requestId)
        if (note.isNotBlank()) put("note", note.trim().take(DevItemJson.MAX_TEXT))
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

    /** The list route's array, or null when the text is not one (never throws on shape).
     *  [host] is the machine that sent it: the jobs are recorded as its. */
    fun parseList(text: String?, host: DevHost = DevHost.LAPTOP): List<DevJob>? = try {
        val array = JSONArray(text ?: "")
        (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let { parseJob(it, host) } }
    } catch (_: Exception) {
        null
    }

    /** A job view, or null when the JSON is not one (never throws on shape). */
    fun parseJob(json: JSONObject, host: DevHost = DevHost.LAPTOP): DevJob? {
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
                    DevJobChild(
                        it.stringOrEmpty("id"), it.stringOrEmpty("title"), it.stringOrEmpty("state"), it.stringOrNull("created"),
                        kind = it.stringOrEmpty("kind").ifEmpty { KIND_JOB },
                        approved = it.objectOrNull("approved")?.let(::parseApproval)
                    )
                },
                approved = json.objectOrNull("approved")?.let(::parseApproval),
                approves = json.strings("approves"),
                commit = json.objectOrNull("commit")?.let(::parseCommit),
                hasSnapshot = json.objectOrNull("snapshot")?.stringOrNull("sha")?.isNotBlank() == true,
                host = host
            )
        } catch (_: Exception) {
            null
        }
    }

    /** `GET dev/jobs/{id}`: the job with its notes and the exact prompt. */
    fun parseDetail(json: JSONObject, host: DevHost = DevHost.LAPTOP): DevJobDetail? = try {
        val job = parseJob(json, host) ?: return null
        DevJobDetail(
            job = job,
            notes = json.objects("notes", DevItemJson::fromNote),
            prompt = json.stringOrEmpty("prompt")
        )
    } catch (_: Exception) {
        null
    }

    fun parseProjects(text: String?): DevProjectsView? = parseProjectsOrNull(text, DevHost.LAPTOP)

    /** The same for what [host] sent; null when the text is not JSON. */
    fun parseProjectsOrNull(text: String?, host: DevHost): DevProjectsView? = try {
        parseProjects(JSONObject(text ?: ""), host)
    } catch (_: Exception) {
        null
    }

    /** [host]: the machine that sent it — every project and candidate in it is its. */
    fun parseProjects(json: JSONObject, host: DevHost = DevHost.LAPTOP): DevProjectsView = try {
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
                    git = p.optBoolean("git", true),
                    running = active?.optInt("running") ?: 0,
                    queued = active?.optInt("queued") ?: 0,
                    hosts = listOf(host)
                )
            },
            candidates = json.objects("candidates") { c ->
                DevCandidate(
                    name = c.stringOrEmpty("name"),
                    directory = c.stringOrEmpty("directory"),
                    applicationIds = c.strings("application_ids"),
                    git = c.optBoolean("git", true),
                    host = host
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
                    put("git", p.git)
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

    /** `DELETE dev/jobs/{id}`: never throws on shape. */
    fun parseDeleteResult(json: JSONObject): DevDeleteResult? = try {
        if (json.arrayOrNull("deleted") == null) null
        else DevDeleteResult(json.strings("deleted"), if (json.isNull("reverted")) null else json.optInt("reverted"))
    } catch (_: Exception) {
        null
    }

    /** `GET dev/jobs/{id}/approve`: never throws on shape. */
    fun parseApprovePreview(text: String?): DevApprovePreview? = try {
        val json = JSONObject(text ?: "")
        if (!json.has("can_approve")) null
        else DevApprovePreview(
            canApprove = json.optBoolean("can_approve"),
            reason = json.stringOrNull("reason"),
            jobs = json.objects("jobs") {
                DevCoveredJob(it.stringOrEmpty("id"), it.stringOrEmpty("title"), it.stringOrEmpty("state"))
            },
            files = json.objects("files") {
                DevApproveFile(it.stringOrEmpty("path"), it.stringOrEmpty("status"), it.optInt("add"), it.optInt("del"))
            },
            more = json.optInt("more"),
            pending = json.optInt("pending"),
            unpushed = if (json.isNull("unpushed")) null else json.optInt("unpushed"),
            branch = json.stringOrNull("branch"),
            upstream = json.stringOrNull("upstream"),
            remote = json.stringOrNull("remote"),
            warnings = json.strings("warnings")
        )
    } catch (_: Exception) {
        null
    }

    /** `{"job": "<the commit job>", "at": "…", "sha": "abc1234"}` — on a job and on its children alike. */
    private fun parseApproval(json: JSONObject) =
        DevApproval(job = json.stringOrEmpty("job"), at = json.stringOrNull("at"), sha = json.stringOrNull("sha"))

    private fun parseCommit(json: JSONObject) = DevCommit(
        sha = json.stringOrNull("sha"),
        subject = json.stringOrNull("subject"),
        newCommits = json.optInt("new_commits"),
        branch = json.stringOrNull("branch"),
        upstream = json.stringOrNull("upstream"),
        pushed = if (json.isNull("pushed")) null else json.optBoolean("pushed"),
        extra = json.strings("extra"),
        staged = json.strings("staged")
    )

    /** `GET dev/jobs/{id}/delete`: never throws on shape. */
    fun parseDeletePreview(text: String?): DevDeletePreview? = try {
        val json = JSONObject(text ?: "")
        DevDeletePreview(
            canDelete = json.optBoolean("can_delete"),
            reason = json.stringOrNull("reason"),
            canRevert = json.optBoolean("can_revert"),
            revertReason = json.stringOrNull("revert_reason"),
            files = json.strings("files"),
            more = json.optInt("more"),
            count = json.optInt("count")
        )
    } catch (_: Exception) {
        null
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private fun JSONObject.strings(key: String): List<String> =
        arrayOrNull(key)?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }
            ?: emptyList()

    private inline fun <T> JSONObject.objects(key: String, map: (JSONObject) -> T): List<T> =
        arrayOrNull(key)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(map) }
            ?: emptyList()
}
