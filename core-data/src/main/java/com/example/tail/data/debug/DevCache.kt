package com.example.tail.data.debug

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the laptop last told the phone, kept so the popup is readable when
 * the laptop is off: the job history per project, the jobs opened on their
 * own (the list only carries the first lines of a reply), and the projects.
 *
 * Everything is stored as the JSON the bridge sent, read back by the same
 * parser that read it the first time — one shape, one parser. Pure: the
 * persistence is a pair of functions.
 */
class DevCache(load: () -> String, private val save: (String) -> Unit) {

    private val _projects = MutableStateFlow(DevProjectsView.OFFLINE)
    val projects: StateFlow<DevProjectsView> = _projects.asStateFlow()

    private val _jobs = MutableStateFlow<Map<String, List<DevJob>>>(emptyMap())
    val jobs: StateFlow<Map<String, List<DevJob>>> = _jobs.asStateFlow()

    private val _details = MutableStateFlow<Map<String, DevJobDetail>>(emptyMap())
    val details: StateFlow<Map<String, DevJobDetail>> = _details.asStateFlow()

    private val _fetchedAt = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** When each project's history was last read from the laptop (epoch ms). */
    val fetchedAt: StateFlow<Map<String, Long>> = _fetchedAt.asStateFlow()

    private var projectsRaw: String? = null
    private var jobsRaw = LinkedHashMap<String, String>()
    private var detailsRaw = LinkedHashMap<String, String>()
    private var detailsAt = HashMap<String, Long>()

    init {
        try {
            val root = JSONObject(load())
            projectsRaw = root.stringOrNull("projects")
            root.objectOrNull("jobs")?.let { obj -> obj.keys().forEach { jobsRaw[it] = obj.stringOrEmpty(it) } }
            root.objectOrNull("details")?.let { obj -> obj.keys().forEach { detailsRaw[it] = obj.stringOrEmpty(it) } }
            root.objectOrNull("details_at")?.let { obj -> obj.keys().forEach { detailsAt[it] = obj.optLong(it) } }
            val fetched = HashMap<String, Long>()
            root.objectOrNull("fetched")?.let { obj -> obj.keys().forEach { fetched[it] = obj.optLong(it) } }
            _fetchedAt.value = fetched
        } catch (_: Exception) {
            // unreadable: start empty rather than crash the popup
        }
        publish()
    }

    /** A project's history as last read; empty when there is none. */
    fun jobsOf(project: String): List<DevJob> = _jobs.value[project] ?: emptyList()

    /** The newest state known for a job: that of its page if the page was read since the list was. */
    fun newest(job: DevJob): DevJob = merged(job)?.job ?: job

    /**
     * What is known about a job beyond its list line: its notes, its exact
     * prompt and its whole reply. Null when no page was ever read (offline,
     * and never opened).
     *
     * A job only ever moves forward — its reply and error appear, they do not
     * change — so whichever of the page and the list is newer tells the
     * state, and the longer reply is the right one.
     */
    fun merged(job: DevJob): DevJobDetail? {
        val page = _details.value[job.id] ?: return null
        val pageIsNewer = (detailsAt[job.id] ?: 0L) >= (_fetchedAt.value[job.project] ?: 0L)
        val state = if (pageIsNewer) page.job else job
        return page.copy(
            job = state.copy(
                reply = longest(page.job.reply, job.reply),
                error = longest(page.job.error, job.error)
            )
        )
    }

    @Synchronized
    fun setProjects(view: DevProjectsView) {
        val raw = DevJobJson.encodeProjects(view)
        if (DevJobJson.parseProjects(raw) == null) return
        projectsRaw = raw
        _projects.value = view
        flush()
    }

    /** Store the list route's text for [project], read from the laptop at
     *  [at] (epoch ms); ignored when the text is not a list. */
    @Synchronized
    fun putJobs(project: String, raw: String?, at: Long) {
        val jobs = DevJobJson.parseList(raw) ?: return
        jobsRaw[project] = raw!!
        _fetchedAt.value = _fetchedAt.value + (project to at)
        _jobs.value = _jobs.value + (project to jobs)
        flush()
    }

    /** Store a job's page as `GET dev/jobs/{id}` sent it, read at [at]. The
     *  list is not rewritten; [merged] picks the newer of the two. */
    @Synchronized
    fun putDetail(raw: String?, at: Long) {
        val detail = try {
            raw?.let { DevJobJson.parseDetail(JSONObject(it)) }
        } catch (_: Exception) {
            null                                     // a 200 whose body is not a page
        } ?: return
        detailsRaw[detail.job.id] = raw!!
        detailsAt[detail.job.id] = at
        while (detailsRaw.size > DETAILS_KEPT) {
            detailsAt.remove(detailsRaw.keys.first())
            detailsRaw.remove(detailsRaw.keys.first())
        }
        _details.value = _details.value.filterKeys { it in detailsRaw } + (detail.job.id to detail)
        flush()
    }

    /**
     * Jobs deleted on the laptop are gone here too: out of their project's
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
        _projects.value = projectsRaw?.let { DevJobJson.parseProjects(it) } ?: DevProjectsView.OFFLINE
        _jobs.value = jobsRaw.mapValues { DevJobJson.parseList(it.value) ?: emptyList() }
        _details.value = detailsRaw.mapNotNull { (id, raw) ->
            try {
                DevJobJson.parseDetail(JSONObject(raw))?.let { id to it }
            } catch (_: Exception) {
                null
            }
        }.toMap()
    }

    private fun flush() {
        val root = JSONObject()
        projectsRaw?.let { root.put("projects", it) }
        root.put("jobs", JSONObject().apply { jobsRaw.forEach { (k, v) -> put(k, v) } })
        root.put("details", JSONObject().apply { detailsRaw.forEach { (k, v) -> put(k, v) } })
        root.put("details_at", JSONObject().apply { detailsAt.forEach { (k, v) -> put(k, v) } })
        root.put("fetched", JSONObject().apply { _fetchedAt.value.forEach { (k, v) -> put(k, v) } })
        save(root.toString())
    }

    private fun longest(a: String?, b: String?): String? = listOfNotNull(a, b).maxByOrNull { it.length }

    companion object {
        /** Job pages kept whole for offline reading; the rest re-fetch their page. */
        private const val DETAILS_KEPT = 40

        /** The projects in a stored cache document, without opening one —
         *  for the side key, which must not wait. Tail alone when there is none. */
        fun peekProjects(raw: String?): DevProjectsView = try {
            JSONObject(raw ?: "").stringOrNull("projects")?.let { DevJobJson.parseProjects(it) }
                ?: DevProjectsView.OFFLINE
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
