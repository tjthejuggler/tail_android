package com.example.tail.data.debug

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the laptop — and the server — last told the phone, kept so the popup
 * is readable when either is off: the job history per project, the jobs
 * opened on their own (the list only carries the first lines of a reply),
 * and the projects.
 *
 * Everything is stored as the JSON the bridge sent, read back by the same
 * parser that read it the first time — one shape, one parser. Each host's
 * answers are kept apart (a job is asked about where it is), and published
 * together: one history per project, newest first, whichever machine ran
 * the jobs. Pure: the persistence is a pair of functions.
 */
class DevCache(load: () -> String, private val save: (String) -> Unit) {

    private val _projects = MutableStateFlow(DevProjectsView.OFFLINE)
    val projects: StateFlow<DevProjectsView> = _projects.asStateFlow()

    private val _jobs = MutableStateFlow<Map<String, List<DevJob>>>(emptyMap())
    val jobs: StateFlow<Map<String, List<DevJob>>> = _jobs.asStateFlow()

    private val _details = MutableStateFlow<Map<String, DevJobDetail>>(emptyMap())
    val details: StateFlow<Map<String, DevJobDetail>> = _details.asStateFlow()

    private val _fetchedAt = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** When each project's history was last read, by whichever host read it most recently (epoch ms). */
    val fetchedAt: StateFlow<Map<String, Long>> = _fetchedAt.asStateFlow()

    /** What each host last said about its projects, as it sent it. */
    private var projectsRaw: MutableMap<DevHost, String> = HashMap()

    /** The list route's text by `(host, project)`, as that host sent it, and when. */
    private var jobsRaw = LinkedHashMap<Pair<DevHost, String>, String>()
    private var listAt = HashMap<Pair<DevHost, String>, Long>()

    private var detailsRaw = LinkedHashMap<String, String>()
    private var detailsAt = HashMap<String, Long>()
    private var detailsHost = HashMap<String, DevHost>()

    init {
        try {
            val root = JSONObject(load())
            projectsRaw = readProjects(root)
            root.objectOrNull("jobs")?.let { obj -> obj.keys().forEach { jobsRaw[entry(it)] = obj.stringOrEmpty(it) } }
            root.objectOrNull("details")?.let { obj -> obj.keys().forEach { detailsRaw[it] = obj.stringOrEmpty(it) } }
            root.objectOrNull("details_at")?.let { obj -> obj.keys().forEach { detailsAt[it] = obj.optLong(it) } }
            root.objectOrNull("details_host")?.let { obj -> obj.keys().forEach { detailsHost[it] = DevHost.of(obj.stringOrEmpty(it)) } }
            root.objectOrNull("fetched")?.let { obj -> obj.keys().forEach { listAt[entry(it)] = obj.optLong(it) } }
        } catch (_: Exception) {
            // unreadable: start empty rather than crash the popup
        }
        publish()
    }

    /** A project's history as last read, on every host that has it; empty when there is none. */
    fun jobsOf(project: String): List<DevJob> = _jobs.value[project] ?: emptyList()

    /** The newest state known for a job: that of its page if the page was read since the list was. */
    fun newest(job: DevJob): DevJob = merged(job)?.job ?: job

    /**
     * What is known about a job beyond its list line: its notes, its exact
     * prompt and its whole reply. Null when no page was ever read (offline,
     * and never opened).
     *
     * A job only ever moves forward — its reply and error appear, they do
     * not change — so whichever of the page and the list is newer tells the
     * state, and the longer reply is the right one. The list is the one of
     * the host the job is on; the other's never held it.
     */
    fun merged(job: DevJob): DevJobDetail? {
        val page = _details.value[job.id] ?: return null
        val pageIsNewer = (detailsAt[job.id] ?: 0L) >= (listAt[job.host to job.project] ?: 0L)
        val state = if (pageIsNewer) page.job else job
        return page.copy(
            job = state.copy(
                reply = longest(page.job.reply, job.reply),
                error = longest(page.job.error, job.error)
            )
        )
    }

    /** What [host] last said about its projects; null while it has not answered. */
    fun viewOf(host: DevHost): DevProjectsView? =
        projectsRaw[host]?.let { DevJobJson.parseProjectsOrNull(it, host) }

    /** Keep [view] as [host]'s answer alone: the other host's is left as it is. */
    @Synchronized
    fun setProjects(view: DevProjectsView, host: DevHost = DevHost.LAPTOP) {
        val raw = DevJobJson.encodeProjects(view.onHost(host))
        if (DevJobJson.parseProjectsOrNull(raw, host) == null) return
        projectsRaw[host] = raw
        publish()
        flush()
    }

    /** Store the list route's text for [project], as [host] sent it, read at
     *  [at] (epoch ms); ignored when the text is not a list. */
    @Synchronized
    fun putJobs(project: String, raw: String?, at: Long, host: DevHost = DevHost.LAPTOP) {
        DevJobJson.parseList(raw, host) ?: return
        val key = host to project
        jobsRaw[key] = raw!!
        listAt[key] = at
        publish()
        flush()
    }

    /** Store a job's page as `GET dev/jobs/{id}` sent it to [host], read at
     *  [at]. The list is not rewritten; [merged] picks the newer of the two. */
    @Synchronized
    fun putDetail(raw: String?, at: Long, host: DevHost = DevHost.LAPTOP) {
        val detail = try {
            raw?.let { DevJobJson.parseDetail(JSONObject(it), host) }
        } catch (_: Exception) {
            null                                     // a 200 whose body is not a page
        } ?: return
        val id = detail.job.id
        detailsRaw[id] = raw!!
        detailsAt[id] = at
        detailsHost[id] = host
        while (detailsRaw.size > DETAILS_KEPT) {
            val oldest = detailsRaw.keys.first()
            detailsAt.remove(oldest)
            detailsHost.remove(oldest)
            detailsRaw.remove(oldest)
        }
        _details.value = _details.value.filterKeys { it in detailsRaw } + (id to detail)
        flush()
    }

    /**
     * Jobs deleted on their host are gone here too: out of their project's
     * history and off the pages — and with them every follow-up filed on them.
     */
    @Synchronized
    fun forget(jobIds: Collection<String>) {
        val gone = jobIds.toSet()
        jobsRaw = LinkedHashMap(jobsRaw.mapValues { (_, raw) ->
            JSONArray().apply { kept(raw, gone).forEach { put(it) } }.toString()
        })
        detailsRaw = LinkedHashMap(detailsRaw.filterKeys { it !in gone })
        detailsAt = HashMap(detailsAt).also { at -> gone.forEach(at::remove) }
        detailsHost = HashMap(detailsHost).also { host -> gone.forEach(host::remove) }
        publish()
        flush()
    }

    /** The entries of a stored list that are not among [gone], in order. */
    private fun kept(raw: String, gone: Set<String>): List<JSONObject> {
        val array = JSONArray(raw)
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            .filterNot { it.stringOrEmpty("id") in gone }
    }

    private fun publish() {
        _projects.value = DevProjectsView.merge(viewsOf(projectsRaw))
        val byProject = LinkedHashMap<String, MutableList<DevJob>>()
        jobsRaw.forEach { (key, raw) ->
            DevJobJson.parseList(raw, key.first)?.let { byProject.getOrPut(key.second) { ArrayList() }.addAll(it) }
        }
        // newest first. Job ids are unique across hosts (time-stamped, with a random tail),
        // so the same id on both is at worst the same job read twice
        _jobs.value = byProject.mapValues { (_, all) ->
            all.distinctBy { it.id }.sortedByDescending { DevFormat.parseIso(it.created) ?: 0L }
        }
        _fetchedAt.value = listAt.entries.groupBy { it.key.second }.mapValues { (_, at) -> at.maxOf { it.value } }
        _details.value = detailsRaw.mapNotNull { (id, raw) ->
            try {
                DevJobJson.parseDetail(JSONObject(raw), detailsHost[id] ?: DevHost.LAPTOP)?.let { id to it }
            } catch (_: Exception) {
                null
            }
        }.toMap()
    }

    private fun flush() {
        val root = JSONObject()
        root.put("projects", JSONObject().apply { projectsRaw.forEach { (host, raw) -> put(host.key, raw) } })
        root.put("jobs", JSONObject().apply { jobsRaw.forEach { (key, raw) -> put(keyOf(key), raw) } })
        root.put("details", JSONObject().apply { detailsRaw.forEach { (k, v) -> put(k, v) } })
        root.put("details_at", JSONObject().apply { detailsAt.forEach { (k, v) -> put(k, v) } })
        root.put("details_host", JSONObject().apply { detailsHost.forEach { (k, v) -> put(k, v.key) } })
        root.put("fetched", JSONObject().apply { listAt.forEach { (key, at) -> put(keyOf(key), at) } })
        save(root.toString())
    }

    /**
     * A stored key: `host|project`. One from a document written before there
     * was a server has no host in it — everything was the laptop's then.
     */
    private fun entry(stored: String): Pair<DevHost, String> {
        val host = stored.substringBefore('|', "")
        val name = stored.substringAfter('|')
        return if ('|' in stored && DevHost.entries.any { it.key == host }) DevHost.of(host) to name else DevHost.LAPTOP to stored
    }

    private fun keyOf(entry: Pair<DevHost, String>): String = "${entry.first.key}|${entry.second}"

    private fun longest(a: String?, b: String?): String? = listOfNotNull(a, b).maxByOrNull { it.length }

    companion object {
        /** Job pages kept whole for offline reading; the rest re-fetch their page. */
        private const val DETAILS_KEPT = 40

        /** Each host's answer as stored: `{"laptop": "…", "server": "…"}` — or, from before the server, one bare string. */
        private fun readProjects(root: JSONObject): HashMap<DevHost, String> {
            val out = HashMap<DevHost, String>()
            when (val stored = root.opt("projects")) {
                is String -> out[DevHost.LAPTOP] = stored
                is JSONObject -> stored.keys().forEach { key ->
                    stored.stringOrEmpty(key).takeIf { it.isNotEmpty() }?.let { out[DevHost.of(key)] = it }
                }
            }
            return out
        }

        /** Each stored answer, parsed — the laptop first. */
        private fun viewsOf(raw: Map<DevHost, String>): Map<DevHost, DevProjectsView> {
            val out = LinkedHashMap<DevHost, DevProjectsView>()
            raw.forEach { (host, text) -> DevJobJson.parseProjectsOrNull(text, host)?.let { out[host] = it } }
            return out
        }

        /** The projects in a stored cache document, without opening one —
         *  for the side key, which must not wait. Tail alone when there is none. */
        fun peekProjects(raw: String?): DevProjectsView = try {
            val stored = readProjects(JSONObject(raw ?: ""))
            if (stored.isEmpty()) DevProjectsView.OFFLINE else DevProjectsView.merge(viewsOf(stored))
        } catch (_: Exception) {
            DevProjectsView.OFFLINE
        }
    }
}

/** Apps marked "not my app": the side key opens Quick Capture there, always. */
class DevIgnoreList(initial: Set<String>, private val persist: (Set<String>) -> Unit) {
    private val _apps = MutableStateFlow(initial)
    val apps: StateFlow<Set<String>> = _apps.asStateFlow()

    fun add(packageName: String) = set(_apps.value + packageName)
    fun remove(packageName: String) = set(_apps.value - packageName)

    private fun set(next: Set<String>) {
        if (next == _apps.value) return               // adding one already there changes nothing, and writes nothing
        _apps.value = next
        persist(next)
    }
}

/** Lists of strings as one JSON array, for preferences that hold a set. */
object DevStringSet {
    fun encode(values: Collection<String>): String = JSONArray(values.toList()).toString()

    fun decode(raw: String?): Set<String> = try {
        JSONArray(raw ?: "").let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }.toSet() }
    } catch (_: Exception) {
        emptySet()
    }
}
