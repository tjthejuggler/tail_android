package com.example.tail

import com.example.tail.data.debug.DevCache
import com.example.tail.data.debug.DevIgnoreList
import com.example.tail.data.debug.DevItemJson
import com.example.tail.data.debug.DevJobState
import com.example.tail.data.debug.DevProjectsView
import com.example.tail.data.debug.DevStringSet
import com.example.tail.data.debug.OWN_PACKAGE
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the laptop last said, kept for when it is off. */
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
