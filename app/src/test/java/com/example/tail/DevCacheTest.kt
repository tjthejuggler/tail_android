package com.example.tail

import com.example.tail.data.debug.DevCache
import com.example.tail.data.debug.DevHost
import com.example.tail.data.debug.DevIgnoreList
import com.example.tail.data.debug.DevItemJson
import com.example.tail.data.debug.DevJobJson
import com.example.tail.data.debug.DevJobState
import com.example.tail.data.debug.DevProjectsView
import com.example.tail.data.debug.DevProject
import com.example.tail.data.debug.DevStringSet
import com.example.tail.data.debug.OWN_PACKAGE
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the laptop — and the server — last said, kept for when they are off. */
class DevCacheTest {

    private var saved: String? = null

    private fun cache(load: String? = saved) = DevCache({ load ?: "" }, { saved = it })

    private fun job(id: String, state: String = "queued", reply: String? = null, project: String = "tail") = JSONObject()
        .put("id", id).put("project", project).put("title", "[$id]").put("state", state)
        .put("reply", reply ?: JSONObject.NULL).toString()

    private fun list(vararg jobs: String) = JSONArray().apply { jobs.forEach { put(JSONObject(it)) } }.toString()

    private fun page(jobJson: String, prompt: String = "## Running unattended") =
        JSONObject(jobJson).put("prompt", prompt).toString()

    @Test
    fun `what was kept is read back as it was kept`() {
        val first = cache()
        assertEquals(DevProjectsView.OFFLINE, first.projects.value)
        assertTrue(first.jobs.value.isEmpty())

        first.putJobs("tail", list(job("a", "done", "Fixed."), job("b", "running")), at = 1_000)
        first.putJobs("pack", "[]", at = 2_000)
        first.putDetail(page(job("a", "done", "Fixed."), "the exact prompt"), at = 1_500)
        val view = DevProjectsView(bridgeReason = "no opencode on PATH")
        first.setProjects(view)
        assertEquals(mapOf("tail" to 1_000L, "pack" to 2_000L), first.fetchedAt.value)
        assertEquals("Fixed.", first.jobsOf("tail")[0].reply)

        val again = cache()
        assertEquals(listOf("a", "b"), again.jobsOf("tail").map { it.id })
        assertEquals("the exact prompt", again.details.value["a"]!!.prompt)
        assertEquals(view, again.projects.value)
        assertEquals(first.fetchedAt.value, again.fetchedAt.value)
        assertTrue(again.jobsOf("pack").isEmpty())
        assertTrue(again.jobsOf("nowhere").isEmpty())
    }

    @Test
    fun `a page and a list line merge to the newest, keeping the longer reply`() {
        val c = cache()
        val full = "Fixed. " + "and here is why. ".repeat(30)
        val brief = full.take(280)

        // the list read while running, then the page read once done: the page knows more
        c.putJobs("tail", list(job("a", "running")), at = 1_000)
        val listedRunning = c.jobsOf("tail").single()
        assertNull(c.merged(listedRunning))
        assertEquals(DevJobState.RUNNING, c.newest(listedRunning).state)
        c.putDetail(page(job("a", "done", full)), at = 2_000)
        val merged = c.merged(listedRunning)!!
        assertEquals(DevJobState.DONE, merged.job.state)
        assertEquals(full, merged.job.reply)
        assertEquals(DevJobState.DONE, c.newest(listedRunning).state)

        // the list read again afterwards: same state, only a brief reply — the whole one is not lost
        c.putJobs("tail", list(job("a", "done", brief)), at = 3_000)
        val listedDone = c.jobsOf("tail").single()
        assertEquals(DevJobState.DONE, c.newest(listedDone).state)
        assertEquals(full, c.merged(listedDone)!!.job.reply)

        // the other way round: a page read while running, a list that has since seen it finish
        c.putDetail(page(job("b", "running")), at = 4_000)
        c.putJobs("tail", list(job("a", "done", brief), job("b", "done", "Done.")), at = 5_000)
        val b = c.jobsOf("tail")[1]
        assertEquals(DevJobState.DONE, c.newest(b).state)
        assertEquals("Done.", c.merged(b)!!.job.reply)
        assertNull(c.merged(c.jobsOf("tail")[0].copy(id = "never-opened")))
        assertEquals("never-opened", c.newest(c.jobsOf("tail")[0].copy(id = "never-opened")).id)
    }

    @Test
    fun `a job deleted on the laptop leaves the history, the pages and what was saved`() {
        val c = cache()
        c.putJobs("tail", list(job("a", "done"), job("b", "done"), job("a1", "done")), 10L)
        c.putJobs("wags", list(job("w", "done", project = "wags")), 10L)
        c.putDetail(page(job("a", "done"), "PROMPT A"), 11L)
        c.putDetail(page(job("b", "done"), "PROMPT B"), 11L)

        c.forget(listOf("a", "a1"))

        assertEquals(listOf("b"), c.jobs.value["tail"]!!.map { it.id })
        assertEquals(listOf("w"), c.jobs.value["wags"]!!.map { it.id })        // other projects untouched
        assertEquals(setOf("b"), c.details.value.keys)
        assertEquals(10L, c.fetchedAt.value["tail"])
        // and it stays gone: what was saved reads back without them
        val again = cache()
        assertEquals(listOf("b"), again.jobs.value["tail"]!!.map { it.id })
        assertEquals("PROMPT B", again.details.value["b"]!!.prompt)
    }

    @Test
    fun `an approval and the commit job that made it are kept like any other job`() {
        val first = cache()
        val parent = JSONObject(job("a", "done")).put("snapshot", JSONObject().put("sha", "00"))
            .put("approved", JSONObject().put("job", "c1").put("sha", "abc1234")).toString()
        val commitJob = JSONObject(job("c1", "done")).put("kind", "commit").put("parent_id", "a").put("snapshot", JSONObject.NULL)
            .put("commit", JSONObject().put("sha", "abc1234").put("pushed", true)).toString()
        first.putJobs("tail", list(parent, commitJob), at = 1_000)
        val (a, c1) = cache().jobs.value["tail"]!!
        assertEquals("c1", a.approved!!.job)
        assertEquals("abc1234", a.approved!!.sha)
        assertTrue(a.hasSnapshot)
        assertTrue(c1.isCommit)
        assertEquals("a", c1.parentId)
        assertEquals(true, c1.commit!!.pushed)
        assertFalse(c1.hasSnapshot)
    }

    @Test
    fun `what is not a list or a page is ignored, and an unreadable store starts empty`() {
        val c = cache()
        c.putJobs("tail", """{"detail": "nope"}""", at = 1)
        c.putJobs("tail", "not json", at = 1)
        c.putJobs("tail", null, at = 1)
        c.putDetail("""{"detail": "unknown job"}""", at = 1)
        c.putDetail("garbage", at = 1)
        c.putDetail(null, at = 1)
        assertTrue(c.jobs.value.isEmpty())
        assertTrue(c.details.value.isEmpty())
        assertTrue(c.fetchedAt.value.isEmpty())
        assertEquals(DevProjectsView.OFFLINE, cache("{not json").projects.value)
        assertEquals(DevProjectsView.OFFLINE, cache(null).projects.value)
    }

    @Test
    fun `only so many pages are kept, the oldest dropped first`() {
        val c = cache()
        (1..45).forEach { c.putDetail(page(job("job-$it")), at = it.toLong()) }
        assertEquals(40, c.details.value.size)
        assertNull(c.details.value["job-1"])
        assertTrue((6..45).all { c.details.value.containsKey("job-$it") })
        assertEquals(40, cache().details.value.size)
    }

    @Test
    fun `each host's answers are kept apart, and published as one history`() {
        val c = cache()
        c.putJobs("tail", list(job("l1", "done")), at = 1_000)
        c.putJobs("tail", list(job("s1", "done"), job("s2", "running")), at = 2_000, host = DevHost.SERVER)
        assertEquals(mapOf("l1" to DevHost.LAPTOP, "s1" to DevHost.SERVER, "s2" to DevHost.SERVER),
                     c.jobsOf("tail").associate { it.id to it.host })
        assertEquals(2_000L, c.fetchedAt.value["tail"])                       // whenever either read it last
        c.putDetail(page(job("s1", "done"), "THE SERVER'S PROMPT"), at = 3_000, host = DevHost.SERVER)
        assertEquals(DevHost.SERVER, c.details.value["s1"]!!.job.host)
        // the laptop's list read again later: the server's jobs are not lost with it
        c.putJobs("tail", list(job("l1", "done"), job("l2", "done")), at = 4_000)
        assertEquals(mapOf("l1" to DevHost.LAPTOP, "l2" to DevHost.LAPTOP, "s1" to DevHost.SERVER, "s2" to DevHost.SERVER),
                     c.jobsOf("tail").associate { it.id to it.host })
        assertEquals("THE SERVER'S PROMPT", c.merged(c.jobsOf("tail").first { it.id == "s1" })!!.prompt)

        val again = cache()                                                    // stored with each one's host, read back the same
        assertEquals(c.jobsOf("tail"), again.jobsOf("tail"))
        assertEquals(4_000L, again.fetchedAt.value["tail"])
        assertEquals("THE SERVER'S PROMPT", again.details.value["s1"]!!.prompt)
        assertEquals(DevHost.SERVER, again.details.value["s1"]!!.job.host)
        // deleted on its host: gone from the history and the pages, as any job
        again.forget(listOf("s1"))
        assertEquals(setOf("l1", "l2", "s2"), again.jobsOf("tail").map { it.id }.toSet())
        assertNull(again.details.value["s1"])
        assertEquals(setOf("l1", "l2", "s2"), cache().jobsOf("tail").map { it.id }.toSet())
    }

    @Test
    fun `a document from before there was a server reads as the laptop's`() {
        val tail = com.example.tail.data.debug.DevProject("tail", "/home/twain/AndroidStudioProjects/tail", packages = listOf(OWN_PACKAGE))
        val laptopView = DevProjectsView(projects = listOf(tail), candidates = listOf(com.example.tail.data.debug.DevCandidate("pack", "/p")))
        val old = JSONObject()
            .put("projects", DevJobJson.encodeProjects(laptopView))            // one bare string: there was one host
            .put("jobs", JSONObject().put("tail", list(job("l1", "done"))))
            .put("fetched", JSONObject().put("tail", 5))
            .put("details", JSONObject().put("l1", page(job("l1", "done"), "OLD PROMPT")))
            .put("details_at", JSONObject().put("l1", 6))
            .toString()
        val c = cache(old)
        assertEquals(DevHost.LAPTOP, c.jobsOf("tail").single().host)
        assertEquals(laptopView, c.projects.value)
        assertEquals(listOf(DevHost.LAPTOP), c.projects.value.project("tail")!!.hosts)
        assertEquals(5L, c.fetchedAt.value["tail"])
        assertEquals("OLD PROMPT", c.details.value["l1"]!!.prompt)
        assertEquals(laptopView, DevCache.peekProjects(old))                   // the side key reads it the same way
        // stored again it is the laptop's by name, in a document of hosts
        val again = DevCache({ old }, { saved = it })
        assertEquals(laptopView, again.projects.value)
        again.putJobs("tail", list(job("l2")), at = 7)
        assertEquals("laptop", JSONObject(saved!!).getJSONObject("projects").keys().asSequence().single())
        assertEquals(laptopView, cache().projects.value)
        assertEquals(7L, cache().fetchedAt.value["tail"])

        // a host that is not one is ignored rather than a crash
        val odd = """{"projects": {"mars": "not json"}, "jobs": {"mars|tail": "[]", "server|tail": "[]"}, "fetched": {"server|tail": 9}}"""
        assertEquals(DevProjectsView.OFFLINE, cache(odd).projects.value)
        assertTrue(cache(odd).jobsOf("tail").isEmpty())
        assertEquals(9L, cache(odd).fetchedAt.value["tail"])
    }

    @Test
    fun `what each host said about its projects is kept as its own, and shown as one`() {
        val c = cache()
        val laptop = DevProjectsView(
            projects = listOf(DevProject("tail", "/home/twain/AndroidStudioProjects/tail", packages = listOf(OWN_PACKAGE), running = 1)),
            candidates = listOf(com.example.tail.data.debug.DevCandidate("pack", "/home/twain/Projects/pack", listOf("com.example.pack")))
        )
        val server = DevProjectsView(
            projects = listOf(
                DevProject("tail", "/srv/tail_dev/tail", packages = listOf(OWN_PACKAGE), running = 2, hosts = listOf(DevHost.SERVER)),
                DevProject("pack", "/srv/tail_dev/pack", packages = listOf("com.example.pack"), hosts = listOf(DevHost.SERVER))
            )
        )
        c.setProjects(laptop)
        c.setProjects(server, DevHost.SERVER)
        val view = c.projects.value
        assertEquals(listOf("tail", "pack"), view.projects.map { it.name })
        assertEquals(listOf(DevHost.LAPTOP, DevHost.SERVER), view.project("tail")!!.hosts)
        assertEquals("/home/twain/AndroidStudioProjects/tail", view.project("tail")!!.directory)     // the laptop's paths, as before
        assertEquals(3, view.project("tail")!!.running)
        assertEquals(listOf(DevHost.SERVER), view.project("pack")!!.hosts)
        assertEquals("pack", view.projectFor("com.example.pack")!!.name)
        assertEquals(DevHost.LAPTOP, view.candidates.single().host)             // a candidate is linked where it was found
        // each answer stays the host's own
        assertEquals(laptop, c.viewOf(DevHost.LAPTOP))
        assertEquals(server, c.viewOf(DevHost.SERVER))
        assertNull(c.viewOf(DevHost.LAPTOP)!!.project("pack"))
        assertTrue(c.viewOf(DevHost.SERVER)!!.candidates.isEmpty())
        // a host that cannot run jobs is passed on only when none can
        c.setProjects(DevProjectsView(bridgeReason = "opencode: command not found"), DevHost.SERVER)
        assertNull(c.projects.value.bridgeReason)
        assertEquals(1, c.projects.value.project("tail")!!.running)
        c.setProjects(DevProjectsView(bridgeReason = "no adb on PATH"))
        assertEquals("no adb on PATH", c.projects.value.bridgeReason)
        assertEquals("no adb on PATH", cache().projects.value.bridgeReason)      // and it is kept
        assertEquals(c.projects.value, cache().projects.value)
    }

    @Test
    fun `the side key reads the projects out of the stored document without opening a cache`() {
        val c = cache()
        c.setProjects(
            DevProjectsView(
                projects = listOf(
                    com.example.tail.data.debug.DevProject("tail", "/x", packages = listOf(OWN_PACKAGE)),
                    com.example.tail.data.debug.DevProject("pack", "/y", packages = listOf("com.example.pack"))
                )
            )
        )
        assertEquals("pack", DevCache.peekProjects(saved).projectFor("com.example.pack")?.name)
        assertEquals("tail", DevCache.peekProjects(saved).projectFor(OWN_PACKAGE)?.name)
        // nothing stored yet, or damaged: Tail alone, never a crash
        assertEquals(DevProjectsView.OFFLINE, DevCache.peekProjects(null))
        assertEquals(DevProjectsView.OFFLINE, DevCache.peekProjects(""))
        assertEquals(DevProjectsView.OFFLINE, DevCache.peekProjects("{oops"))
        assertEquals(DevProjectsView.OFFLINE, DevCache.peekProjects("""{"jobs": {}}"""))
    }

    @Test
    fun `the not-my-app list and string sets`() {
        val kept = ArrayList<Set<String>>()
        val ignore = DevIgnoreList(setOf("a"), kept::add)
        assertEquals(setOf("a"), ignore.apps.value)
        ignore.add("b")
        ignore.add("b")
        assertEquals(setOf("a", "b"), ignore.apps.value)
        ignore.remove("a")
        assertEquals(setOf("b"), ignore.apps.value)
        assertEquals(listOf(setOf("a", "b"), setOf("b")), kept)

        assertEquals("""["a","b"]""", DevStringSet.encode(listOf("a", "b")))
        assertEquals("""[]""", DevStringSet.encode(emptyList()))
        assertEquals(setOf("a", "b"), DevStringSet.decode("""["a","b","a"]"""))
        assertEquals(emptySet<String>(), DevStringSet.decode(null))
        assertEquals(emptySet<String>(), DevStringSet.decode("nope"))
        assertEquals(emptySet<String>(), DevStringSet.decode("""[" "]"""))
    }
}
