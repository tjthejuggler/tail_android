package com.example.tail

import com.example.tail.data.debug.DevConnection
import com.example.tail.data.debug.DevHost
import com.example.tail.data.debug.DevItemStatus
import com.example.tail.data.debug.DevReply
import com.example.tail.data.debug.OWN_PACKAGE
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * With the always-on server set up beside the laptop, as its backup. New
 * work is offered to the laptop first, and to the server when the laptop
 * cannot take it; a job belongs to whichever machine took it, and
 * everything about it is asked for there and nowhere else; and whatever
 * the user set up keeps working when one of the two is silent.
 */
class DevRepositoryServerTest : DevRepositoryHarness() {

    private val serverSilent = DevReply.Unreachable("the server did not answer")
    private val laptopSilent = DevReply.Unreachable("the laptop did not answer (off, asleep, or off the network)")

    private fun project(name: String, packages: List<String>, running: Int = 0) = JSONObject()
        .put("name", name).put("directory", "/srv/tail_dev/$name").put("packages", JSONArray(packages))
        .put("application_ids", JSONArray(packages)).put("available", true).put("reason", JSONObject.NULL)
        .put("active", JSONObject().put("running", running).put("queued", 0))

    /** The server's registry: tail and pack, both registered; nothing unregistered. */
    private fun serverProjects() = JSONObject()
        .put("bridge_reason", JSONObject.NULL)
        .put("projects", JSONArray().apply {
            put(project("tail", listOf(OWN_PACKAGE), running = 1))
            put(project("pack", listOf("com.example.pack")))
        })
        .put("candidates", JSONArray())
        .toString()

    // ── new work ──────────────────────────────────────────────────────────────

    @Test
    fun `new work goes to the laptop first, and the job is the laptop's`() {
        open(withServer = true)
        val notices = recordNotices()
        var listed = false
        server.answer = { serverSilent }                                    // set up, but never needed
        api.answer = { call ->
            when (call) {
                is Call.Submit -> DevReply.Ok(job("l1"))
                is Call.History -> DevReply.Ok(if (listed) list(job("l1")) else "[]")
                else -> DevReply.Unreachable("off")
            }
        }
        val item = draft()
        assertEquals(DevHost.LAPTOP, item(item.id).host)                    // nothing decided until it is sent
        assertTrue(repo.send(item.id))
        until("the laptop takes it") { repo.store[item.id]?.status == DevItemStatus.SENT }
        val taken = item(item.id)
        assertEquals(DevHost.LAPTOP, taken.host)
        assertEquals("l1", taken.jobId)
        until("the notice") { notices.isNotEmpty() }
        assertEquals("Sent — the laptop has it as \"[BUG] l1\"", notices.single())
        assertTrue(repo.jobs.value["tail"].isNullOrEmpty())                   // not listed yet: the item stays, as before
        listed = true
        assertTrue(runBlocking { repo.refresh("tail") })
        assertEquals(listOf(DevHost.LAPTOP), repo.jobs.value["tail"]!!.map { it.host })
        assertNull(repo.store[item.id])                                     // its job lists it: the item gives way
        assertEquals(1, api.calls.count { it is Call.Submit })
        assertTrue(server.calls.none { it is Call.Submit })                  // the backup is not asked while the laptop takes it
        assertEquals(DevConnection.Reachable(clock), repo.connections.value[DevHost.LAPTOP])
        assertTrue(repo.reachable(DevHost.LAPTOP))
        assertFalse(repo.reachable(DevHost.SERVER))                          // asked for the history, and silent
        assertEquals(listOf(DevHost.LAPTOP, DevHost.SERVER), runBlocking { repo.offeredTo("tail") })
    }

    @Test
    fun `a silent laptop hands new work on to the server`() {
        open(withServer = true)
        api.answer = { laptopSilent }
        var listed = false
        server.answer = { call ->
            when (call) {
                is Call.Submit -> DevReply.Ok(job("s1"))
                is Call.History -> DevReply.Ok(if (listed) list(job("s1")) else "[]")   // the server answers there too
                else -> DevReply.Unreachable("x")
            }
        }
        val item = draft()
        repo.send(item.id)
        var taken: com.example.tail.data.debug.DevItem? = null
        until("the server takes it") { taken = repo.store[item.id]?.takeIf { it.status == DevItemStatus.SENT }; taken != null }
        assertEquals(DevHost.SERVER, taken!!.host)
        assertEquals("s1", taken!!.jobId)
        assertEquals(1, api.calls.count { it is Call.Submit })                // the first to be asked
        assertEquals(1, server.calls.count { it is Call.Submit })
        // work gets through: one of the two answered — whatever the listing that follows says
        assertEquals(DevConnection.Reachable(clock), repo.connection.value)
        assertEquals(DevConnection.Unreachable(laptopSilent.reason, clock), repo.connections.value[DevHost.LAPTOP])
        listed = true
        assertTrue(runBlocking { repo.refresh("tail") })
        assertEquals(listOf(DevHost.SERVER), repo.jobs.value["tail"]!!.map { it.host })
        assertNull(repo.store[item.id])                                     // its job lists it: the item gives way
    }

    @Test
    fun `a laptop that will not take the request hands on to the server`() {
        open(withServer = true)
        api.answer = { DevReply.Refused(404, "unknown project: tail") }
        server.answer = { call -> if (call is Call.Submit) DevReply.Ok(job("s1")) else serverSilent }
        val item = draft()
        assertEquals(DevHost.LAPTOP, item(item.id).host)                    // nothing decided yet
        repo.send(item.id)
        until("the server takes it") {
            server.calls.any { it is Call.Submit } && repo.store[item.id]?.status == DevItemStatus.SENT
        }
        assertEquals(DevHost.SERVER, item(item.id).host)
        assertEquals(DevItemStatus.SENT, item(item.id).status)               // the server's list is silent: the item stays a while
    }

    @Test
    fun `a wrong token is not handed on - the server has the same one`() {
        open(withServer = true)
        api.answer = { DevReply.Refused(401, "invalid token") }
        val item = draft()
        repo.send(item.id)
        until("the laptop refused it") { repo.store[item.id]?.status == DevItemStatus.REFUSED }
        assertEquals("invalid token", item(item.id).lastError)
        assertEquals(DevHost.LAPTOP, item(item.id).host)                    // said no: the laptop is named
        assertTrue(server.calls.isEmpty())
        assertEquals(DevConnection.NoAccess("invalid token", clock), repo.connection.value)
    }

    @Test
    fun `with every host silent the item waits with every reason, for the laptop first`() {
        open(withServer = true)
        api.answer = { laptopSilent }
        server.answer = { serverSilent }
        val item = draft()
        assertEquals(DevHost.LAPTOP, item(item.id).host)                    // nothing decided yet
        repo.send(item.id)
        until("both were asked") { repo.store[item.id]?.lastError?.contains("server did not answer") == true }
        val waiting = item(item.id)
        assertEquals(DevItemStatus.PENDING, waiting.status)
        assertEquals(DevHost.LAPTOP, waiting.host)                           // what it waits for: the first choice
        assertEquals(laptopSilent.reason + "; the server did not answer", waiting.lastError)
        assertEquals(
            DevConnection.Unreachable(laptopSilent.reason + "; the server did not answer", clock),
            repo.connection.value
        )
        assertTrue(waiting.retryAt > clock)                                  // and tried again later, not given up
    }

    @Test
    fun `a server that is not set up is never asked`() {
        open(withServer = true)
        server.configured = false
        api.answer = { call -> if (call is Call.Submit) DevReply.Ok(job("l1")) else DevReply.Unreachable("off") }
        val item = draft()
        repo.send(item.id)
        until("the laptop takes it") { api.calls.any { it is Call.Submit } }
        assertEquals(DevHost.LAPTOP, item(item.id).host)
        runBlocking { repo.refreshProjects(); repo.refresh("tail") }
        assertTrue(server.calls.isEmpty())
        assertEquals(listOf(DevHost.LAPTOP), runBlocking { repo.offeredTo("tail") })
        assertEquals(setOf(DevHost.LAPTOP), repo.connections.value.keys)
    }

    @Test
    fun `a project the laptop said it does not have goes straight to the server`() {
        open(withServer = true)
        assertEquals(listOf(DevHost.LAPTOP, DevHost.SERVER), runBlocking { repo.offeredTo("pack") })   // nothing said yet: the laptop first
        val tailOnly = JSONObject().put("bridge_reason", JSONObject.NULL)
            .put("projects", JSONArray().apply { put(project("tail", listOf(OWN_PACKAGE))) })
            .put("candidates", JSONArray()).toString()
        api.answer = { call -> if (call is Call.Projects) DevReply.Ok(tailOnly) else DevReply.Unreachable("off") }
        server.answer = { call -> if (call is Call.Projects) DevReply.Ok(serverProjects()) else serverSilent }
        assertTrue(runBlocking { repo.refreshProjects() })
        assertEquals(listOf(DevHost.SERVER), runBlocking { repo.offeredTo("pack") })   // not the laptop's: not offered to it
        assertEquals(listOf(DevHost.LAPTOP, DevHost.SERVER), runBlocking { repo.offeredTo("tail") })

        server.configured = false
        assertEquals(listOf(DevHost.LAPTOP), runBlocking { repo.offeredTo("pack") })  // with no server, the laptop says why not
    }

    @Test
    fun `switched off in Settings, new work goes to the laptop - a server's job is still asked of the server`() {
        open(withServer = true)
        serverAsBackup = false
        api.answer = { call ->
            when (call) {
                is Call.Submit -> DevReply.Ok(job("l1"))
                is Call.History -> DevReply.Ok(list(job("l1")))
                else -> DevReply.Unreachable("off")
            }
        }
        server.answer = { call ->
            when (call) {
                is Call.History -> DevReply.Ok(list(job("s9", "done")))
                is Call.Followup -> DevReply.Ok(job("f1"))
                else -> DevReply.Unreachable("x")
            }
        }
        val item = draft()
        repo.send(item.id)
        until("the laptop takes it") { api.calls.any { it is Call.Submit } }
        assertEquals(DevHost.LAPTOP, item(item.id).host)
        settle()
        assertTrue(server.calls.none { it is Call.Submit })
        assertEquals(listOf(DevHost.LAPTOP), runBlocking { repo.offeredTo("tail") })

        assertTrue(runBlocking { repo.refresh("tail") })                    // the server is still read
        assertEquals(mapOf("l1" to DevHost.LAPTOP, "s9" to DevHost.SERVER), repo.jobs.value["tail"]!!.associate { it.id to it.host })
        val follow = repo.followUp(repo.jobs.value["tail"]!!.first { it.id == "s9" }, "and the spacing?", grid)!!
        assertEquals(DevHost.SERVER, follow.host)                           // bound to its job's machine from the start
        until("the server has the follow-up") { server.calls.any { it is Call.Followup } }
        settle()
        assertTrue(api.calls.none { it is Call.Followup })
        assertEquals("s9", (server.calls.first { it is Call.Followup } as Call.Followup).parentId)
    }

    // ── a job and its host ────────────────────────────────────────────────────

    @Test
    fun `everything about a job is asked of the host it is on and nowhere else`() {
        open(withServer = true)
        server.answer = { call ->
            when (call) {
                is Call.Submit -> DevReply.Ok(job("s1", "done"))
                is Call.History -> DevReply.Ok(list(job("s1", "done")))
                is Call.Page -> DevReply.Ok(page(job("s1", "done"), "THE SERVER'S PROMPT"))
                is Call.Cancel -> DevReply.Ok(job("s1", "cancelled"))
                is Call.DeletePreview -> DevReply.Ok("""{"can_delete": true, "reason": null, "can_revert": false, "files": [], "more": 0, "count": 0}""")
                is Call.Delete -> DevReply.Ok("""{"deleted": ["s1"], "reverted": null}""")
                is Call.Approve -> DevReply.Ok(job("c1", "queued"))
                else -> DevReply.Unreachable("x")
            }
        }
        api.answer = { laptopSilent }
        val item = draft()
        repo.send(item.id)
        until("listed") { repo.jobs.value["tail"]?.any { it.id == "s1" } == true }
        val job = repo.jobs.value["tail"]!!.single()
        assertEquals(DevHost.SERVER, job.host)

        assertEquals("THE SERVER'S PROMPT", runBlocking { repo.openJob(job) }!!.prompt)
        assertTrue(runBlocking { repo.cancel(job) })
        assertTrue(runBlocking { repo.deletePreview(job) } is DevReply.Ok)
        assertTrue(runBlocking { repo.delete(job, revert = false) } is DevReply.Ok)
        assertTrue(repo.jobs.value["tail"].isNullOrEmpty())                 // gone on its host: gone here

        // approving answers with the commit job — the server's, so that its page is asked for there too
        val commit = (runBlocking { repo.approve(job, "looks right", OWN_PACKAGE) } as DevReply.Ok).value
        assertEquals(DevHost.SERVER, commit.host)
        assertEquals(DevHost.SERVER, repo.details.value["c1"]!!.job.host)

        val follow = repo.followUp(job, "and the spacing?", grid)!!
        assertEquals(DevHost.SERVER, follow.host)
        until("the follow-up is asked for") { server.calls.any { it is Call.Followup } }
        settle()

        assertEquals(listOf("s1"), server.calls.filterIsInstance<Call.Page>().map { it.jobId })
        assertEquals(listOf("s1"), server.calls.filterIsInstance<Call.Cancel>().map { it.jobId })
        assertEquals(listOf("s1"), server.calls.filterIsInstance<Call.DeletePreview>().map { it.jobId })
        assertEquals(listOf("s1"), server.calls.filterIsInstance<Call.Delete>().map { it.jobId })
        assertEquals(listOf("s1"), server.calls.filterIsInstance<Call.Approve>().map { it.jobId })
        assertEquals(listOf("s1"), server.calls.filterIsInstance<Call.Followup>().map { it.parentId })
        // the laptop: offered the job once and silent, then asked for the project's history and its
        // projects — for nothing about it
        assertEquals(1, api.calls.count { it is Call.Submit })
        assertTrue(api.calls.all { it is Call.History || it is Call.Projects || it is Call.Submit })
    }

    @Test
    fun `the server's history is read until it says the project is not its own`() {
        open(withServer = true)
        val noTail = JSONObject().put("bridge_reason", JSONObject.NULL)
            .put("projects", JSONArray().apply { put(project("pack", listOf("com.example.pack"))) })
            .put("candidates", JSONArray()).toString()
        server.answer = { call ->
            when (call) {
                is Call.Projects -> DevReply.Ok(noTail)
                is Call.History -> DevReply.Ok("[]")                          // asked once, before it said: nothing
                else -> DevReply.Refused(404, "unknown project")
            }
        }
        api.answer = { call -> if (call is Call.History) DevReply.Ok(list(job("l1"))) else DevReply.Unreachable("off") }
        assertEquals(listOf(DevHost.LAPTOP, DevHost.SERVER), runBlocking { repo.offeredTo("tail") })   // has not said yet: after the laptop
        assertTrue(runBlocking { repo.refresh("tail") })
        assertEquals(1, server.calls.count { it is Call.History })
        assertTrue(repo.jobs.value["tail"]!!.all { it.host == DevHost.LAPTOP })   // the only job is the laptop's

        assertTrue(runBlocking { repo.refreshProjects() })
        assertTrue(runBlocking { repo.refresh("tail") })
        assertEquals(1, server.calls.count { it is Call.History })            // said: not its project — not asked again
        assertEquals(listOf(DevHost.LAPTOP), runBlocking { repo.offeredTo("tail") })   // and new work is not offered to it
    }

    // ── projects and links ────────────────────────────────────────────────────

    @Test
    fun `what each host said about its projects is kept as its own, and shown as one`() {
        open(withServer = true)
        val laptop = projectsJson(packLinked = false)                       // tail linked; pack an unregistered candidate
        api.answer = { call -> if (call is Call.Projects) DevReply.Ok(laptop) else DevReply.Unreachable("off") }
        server.answer = { call -> if (call is Call.Projects) DevReply.Ok(serverProjects()) else serverSilent }
        assertTrue(runBlocking { repo.refreshProjects() })
        val view = repo.projects.value
        assertEquals(listOf("tail", "pack"), view.projects.map { it.name })
        assertEquals(listOf(DevHost.LAPTOP, DevHost.SERVER), view.project("tail")!!.hosts)
        assertEquals(listOf(DevHost.SERVER), view.project("pack")!!.hosts)
        assertEquals("/home/twain/AndroidStudioProjects/tail", view.project("tail")!!.directory)   // the laptop's path, as before
        assertEquals(1, view.project("tail")!!.running)                      // summed over both
        assertEquals("pack", view.projectFor("com.example.pack")!!.name)    // registered on the server: linked there
        assertEquals(DevHost.LAPTOP, view.candidates.single().host)
        assertNull(view.bridgeReason)

        server.answer = { serverSilent }                                     // the server goes silent
        assertTrue(runBlocking { repo.refreshProjects() })
        assertEquals(listOf(DevHost.LAPTOP, DevHost.SERVER), repo.projects.value.project("tail")!!.hosts)   // its last word stands
    }

    @Test
    fun `a link is made where it applies, and an app is unlinked wherever it was linked`() {
        open(withServer = true)
        val laptop = projectsJson(packLinked = false)
        api.answer = { call ->
            when (call) {
                is Call.Projects -> DevReply.Ok(laptop)
                is Call.Link -> DevReply.Ok(projectsJson(packLinked = true))
                is Call.Unlink -> DevReply.Ok(projectsJson(packLinked = false))
                else -> DevReply.Unreachable("off")
            }
        }
        val serverUnlinked = JSONObject().put("bridge_reason", JSONObject.NULL)
            .put("projects", JSONArray().apply { put(project("tail", listOf(OWN_PACKAGE))); put(project("pack", emptyList())) })
            .put("candidates", JSONArray()).toString()
        server.answer = { call ->
            when (call) {
                is Call.Unlink -> DevReply.Ok(serverUnlinked)
                is Call.Projects, is Call.Link -> DevReply.Ok(serverProjects())
                else -> serverSilent
            }
        }
        assertTrue(runBlocking { repo.refreshProjects() })

        // a candidate, where it was found: the laptop alone
        assertTrue(runBlocking { repo.link("com.example.pack", null, "/home/twain/Projects/pack") } is DevReply.Ok)
        assertEquals("/home/twain/Projects/pack", (api.calls.last { it is Call.Link } as Call.Link).directory)
        assertTrue(server.calls.none { it is Call.Link })

        // a registered project, wherever it is: both
        assertTrue(runBlocking { repo.link(OWN_PACKAGE, "tail", null) } is DevReply.Ok)
        assertEquals(listOf("tail"), server.calls.filterIsInstance<Call.Link>().map { it.project })
        assertEquals(2, api.calls.count { it is Call.Link })

        // linked on both by now (the candidate on the laptop, the registered one on the server): unlinked on both
        assertTrue(runBlocking { repo.unlink("com.example.pack") } is DevReply.Ok)
        assertEquals(listOf("com.example.pack"), server.calls.filterIsInstance<Call.Unlink>().map { it.packageName })
        assertEquals(listOf("com.example.pack"), api.calls.filterIsInstance<Call.Unlink>().map { it.packageName })
        assertNull(repo.projects.value.projectFor("com.example.pack"))           // the laptop's unlink answer is kept
    }

    @Test
    fun `an app linked on the server alone is unlinked there alone`() {
        open(withServer = true)
        // the laptop knows no pack at all — not as a project, not as a candidate
        val tailOnly = JSONObject().put("bridge_reason", JSONObject.NULL)
            .put("projects", JSONArray().apply { put(project("tail", listOf(OWN_PACKAGE))) })
            .put("candidates", JSONArray()).toString()
        api.answer = { call -> if (call is Call.Projects) DevReply.Ok(tailOnly) else DevReply.Unreachable("off") }
        server.answer = { call -> if (call is Call.Projects || call is Call.Unlink) DevReply.Ok(serverProjects()) else serverSilent }
        assertTrue(runBlocking { repo.refreshProjects() })
        assertEquals("pack", repo.projects.value.projectFor("com.example.pack")?.name)
        assertTrue(runBlocking { repo.unlink("com.example.pack") } is DevReply.Ok)
        assertEquals(listOf("com.example.pack"), server.calls.filterIsInstance<Call.Unlink>().map { it.packageName })
        assertTrue(api.calls.none { it is Call.Unlink })
    }

    @Test
    fun `one host taking a link is enough - and when none does, the last word is passed on`() {
        open(withServer = true)
        api.answer = { call -> if (call is Call.Link) DevReply.Ok(projectsJson(packLinked = true)) else DevReply.Unreachable("off") }
        server.answer = { DevReply.Refused(404, "unknown project: tail") }
        assertTrue(runBlocking { repo.link(OWN_PACKAGE, "tail", null) } is DevReply.Ok)
        assertEquals("pack", repo.projects.value.projectFor("com.example.pack")?.name)

        server.answer = { serverSilent }
        api.answer = { DevReply.Unreachable("off") }
        assertEquals(DevReply.Unreachable("off"), runBlocking { repo.link(OWN_PACKAGE, "tail", null) })
        assertEquals("pack", repo.projects.value.projectFor("com.example.pack")?.name)      // nothing changed
    }
}
