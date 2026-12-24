package com.example.tail

import com.example.tail.data.debug.DevCache
import com.example.tail.data.debug.DevConnection
import com.example.tail.data.debug.DevItem
import com.example.tail.data.debug.DevItemJson
import com.example.tail.data.debug.DevItemStatus
import com.example.tail.data.debug.DevItemStore
import com.example.tail.data.debug.DevItemType
import com.example.tail.data.debug.DevOutbox
import com.example.tail.data.debug.DevJob
import com.example.tail.data.debug.DevJobJson
import com.example.tail.data.debug.DevJobState
import com.example.tail.data.debug.DevProjectsView
import com.example.tail.data.debug.DevReply
import com.example.tail.data.debug.DevApi
import com.example.tail.data.debug.DevRepository
import com.example.tail.data.debug.DevScreen
import com.example.tail.data.debug.OWN_PACKAGE
import com.example.tail.data.debug.ScreenContextMapper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * What the phone reads back from the laptop — history, job pages, links —
 * and what the last run left behind, mended at start.
 */
class DevRepositoryLaptopTest : DevRepositoryHarness() {
    // ── the laptop's history ──────────────────────────────────────────────────

    @Test
    fun `a job page is kept, and merged with the list to the newest`() {
        open()
        val full = "Fixed. " + "and here is why. ".repeat(30)
        val brief = full.take(280)
        var done = false
        api.answer = { call ->
            when (call) {
                is Call.History -> DevReply.Ok(list(if (done) job("job-1", "done", brief) else job("job-1", "running")))
                is Call.Page -> DevReply.Ok(if (done) page(job("job-1", "done", full), "the exact prompt")
                                            else page(job("job-1", "running"), "the exact prompt"))
                else -> DevReply.Unreachable("x")
            }
        }
        assertTrue(runBlocking { repo.refresh("tail") })
        assertEquals(mapOf("tail" to clock), repo.cache.fetchedAt.value)
        val running = repo.jobs.value["tail"]!!.single()
        assertEquals(DevJobState.RUNNING, repo.newest(running).state)

        done = true
        advance(1_000)
        val read = runBlocking { repo.openJob(running) }!!
        assertEquals("the exact prompt", read.prompt)
        assertEquals(full, read.job.reply)
        assertEquals(DevJobState.DONE, repo.newest(running).state)          // the page was read since the list

        api.answer = { DevReply.Unreachable("off") }
        assertEquals("offline, the page last read", read, runBlocking { repo.openJob(running) })
        assertFalse(runBlocking { repo.refresh("tail") })
        assertEquals(read, runBlocking { repo.openJob(running) })
        assertEquals(DevConnection.Unreachable("off", clock), repo.connection.value)
    }

    @Test
    fun `offline and never opened, there is no page`() {
        open()
        val job = DevJob("job-1", "tail", "[BUG] Fix it", DevJobState.DONE)
        assertNull(runBlocking { repo.openJob(job) })
        assertEquals(job, repo.newest(job))
    }

    @Test
    fun `cancel asks the laptop and reads the list again`() {
        open()
        api.answer = { call ->
            when (call) {
                is Call.Cancel -> DevReply.Ok(job("job-1", "cancelled"))
                is Call.History -> DevReply.Ok(list(job("job-1", "cancelled")))
                else -> DevReply.Unreachable("x")
            }
        }
        val running = DevJob("job-1", "tail", "[BUG] Fix it", DevJobState.RUNNING)
        assertTrue(runBlocking { repo.cancel(running) })
        assertEquals(listOf("job-1"), repo.jobs.value["tail"]!!.map { it.id })
        assertEquals(DevJobState.CANCELLED, repo.jobs.value["tail"]!!.single().state)
        assertEquals(2, api.calls.size)

        api.answer = { DevReply.Refused(409, "already finished") }
        assertFalse(runBlocking { repo.cancel(running) })
    }

    @Test
    fun `deleting asks the laptop first, then forgets what it says went`() {
        open()
        api.answer = { call -> DevReply.Unreachable("off") }
        val done = DevJob("job-1", "tail", "[BUG] Fix it", DevJobState.DONE)
        assertEquals(DevReply.Unreachable("off"), runBlocking { repo.deletePreview(done) })
        assertFalse(api.calls.any { it is Call.Delete })                        // nothing is deleted blind

        api.answer = { call ->
            when (call) {
                is Call.DeletePreview -> DevReply.Ok("""{"can_delete": true, "can_revert": true, "files": [], "more": 0, "count": 0}""")
                is Call.Delete -> DevReply.Ok("""{"deleted": ["job-1", "job-2"], "reverted": 0, "paths": []}""")
                is Call.History -> DevReply.Ok(list(job("job-1", "done"), job("job-2", "done")))
                else -> DevReply.Unreachable("x")
            }
        }
        assertTrue(runBlocking { repo.refresh("tail") })
        assertTrue((runBlocking { repo.deletePreview(done) } as DevReply.Ok).value.canRevert)
        val delete = api.calls.last { it is Call.DeletePreview }
        assertEquals("job-1", (delete as Call.DeletePreview).jobId)

        val reply = runBlocking { repo.delete(done, revert = true) }
        assertEquals(0, (reply as DevReply.Ok).value.reverted)
        assertEquals(listOf("job-1", "job-2"), reply.value.deleted)
        assertTrue((api.calls.single { it is Call.Delete } as Call.Delete).revert)
        assertEquals(emptyList<DevJob>(), repo.jobs.value["tail"])              // gone here at once

        api.answer = { DevReply.Refused(400, "wait until this job has finished — it is running") }
        assertEquals(DevReply.Refused(400, "wait until this job has finished — it is running"),
                     runBlocking { repo.delete(done, revert = false) })
    }

    @Test
    fun `approving asks what it would do first, and a tap repeated unanswered is the same request`() {
        open()
        val done = DevJob("job-1", "tail", "[BUG] Fix it", DevJobState.DONE, hasSnapshot = true)
        api.answer = { DevReply.Unreachable("off") }
        assertEquals(DevReply.Unreachable("off"), runBlocking { repo.approvePreview(done) })  // asked first, never blind
        assertFalse(api.calls.any { it is Call.Approve })

        val commitJob = """{"id": "c1", "project": "tail", "title": "Commit and push approved work: [BUG] Fix it", "kind": "commit",
                            "parent_id": "job-1", "state": "queued", "reply": null}"""
        api.answer = { call ->
            when (call) {
                is Call.ApprovePreview -> DevReply.Ok(
                    """{"can_approve": true, "reason": null, "jobs": [], "files": [], "more": 0, "pending": 3,
                        "unpushed": 1, "branch": "main", "upstream": "origin/main", "remote": "origin", "warnings": []}"""
                )
                is Call.Approve -> DevReply.Ok(commitJob)
                else -> DevReply.Unreachable("x")
            }
        }
        val preview = (runBlocking { repo.approvePreview(done) } as DevReply.Ok).value
        assertTrue(preview.canApprove && !preview.pushOnly)
        assertEquals("job-1", (api.calls.last() as Call.ApprovePreview).jobId)

        val filed = (runBlocking { repo.approve(done, "  ship it  ", OWN_PACKAGE) } as DevReply.Ok).value
        assertEquals("c1", filed.id)
        assertTrue(filed.isCommit)
        assertEquals(DevJobState.QUEUED, repo.details.value["c1"]!!.job.state)   // kept at once: its page opens
        val sent = api.calls.last() as Call.Approve
        assertEquals("job-1", sent.jobId)
        assertEquals("ship it", sent.note)
        assertEquals(OWN_PACKAGE, sent.appPackage)
        assertEquals("1.0, installed 2026-12-22 07:30", sent.appVersion)
        assertEquals("id1", sent.requestId)

        // a tap the laptop never answered: the same request again, so the laptop answers with the
        // commit job it already made — were the first one to have landed — and not a second one
        api.answer = { DevReply.Unreachable("off") }
        assertEquals(DevReply.Unreachable("off"), runBlocking { repo.approve(done, "", OWN_PACKAGE) })
        assertEquals("id2", (api.calls.last() as Call.Approve).requestId)
        assertEquals(DevReply.Unreachable("off"), runBlocking { repo.approve(done, "", OWN_PACKAGE) })
        assertEquals("id2", (api.calls.last() as Call.Approve).requestId)
        // answered — refused, here — so what comes next is a new request
        val reason = DevReply.Refused(400, "this work is already approved")
        api.answer = { reason }
        assertEquals(reason, runBlocking { repo.approve(done, "", OWN_PACKAGE) })
        assertEquals("id2", (api.calls.last() as Call.Approve).requestId)
        api.answer = { DevReply.Unreachable("off") }
        runBlocking { repo.approve(done, "", OWN_PACKAGE) }
        assertEquals("id3", (api.calls.last() as Call.Approve).requestId)

        // an answer that is not a job is no approval, and a preview that cannot be read is refused
        api.answer = { DevReply.Ok("""{"detail": "odd"}""") }
        assertEquals(DevReply.Refused(200, DevRepository.UNEXPECTED), runBlocking { repo.approve(done, "", OWN_PACKAGE) })
        api.answer = { DevReply.Ok("not json") }
        assertEquals(DevReply.Refused(200, DevRepository.UNEXPECTED), runBlocking { repo.approvePreview(done) })
    }

    @Test
    fun `projects and links come from the laptop and are kept`() {
        open()
        assertEquals(DevProjectsView.OFFLINE, repo.projects.value)
        assertFalse(runBlocking { repo.refreshProjects() })                   // off: Tail alone is known
        assertEquals(DevProjectsView.OFFLINE, repo.projects.value)

        api.answer = { call -> if (call is Call.Projects) DevReply.Ok(projectsJson(packLinked = false)) else DevReply.Unreachable("off") }
        assertTrue(runBlocking { repo.refreshProjects() })
        val view = repo.projects.value
        assertEquals("tail", view.projectFor(OWN_PACKAGE)?.name)
        assertNull(view.projectFor("com.example.pack"))
        assertEquals("pack", view.suggestionsFor("com.example.pack").first().name)

        // the first long-press in a new app: link it to the candidate that declares its application id
        val link = runBlocking { repo.link("com.example.pack", null, "/home/twain/Projects/pack") }
        assertTrue(link is DevReply.Unreachable)                              // off again: said so, changed nothing
        assertNull(repo.projects.value.projectFor("com.example.pack"))
        api.answer = { call -> if (call is Call.Link) DevReply.Ok(projectsJson(packLinked = true)) else DevReply.Unreachable("off") }
        val linked = runBlocking { repo.link("com.example.pack", null, "/home/twain/Projects/pack") } as DevReply.Ok
        assertEquals("pack", linked.value.projectFor("com.example.pack")?.name)
        assertEquals("pack", repo.projects.value.projectFor("com.example.pack")?.name)   // kept for the side key
        assertTrue(repo.projects.value.candidates.isEmpty())
        assertEquals("/home/twain/Projects/pack", (api.calls.last() as Call.Link).directory)

        api.answer = { call -> if (call is Call.Unlink) DevReply.Ok(projectsJson(packLinked = false)) else DevReply.Unreachable("off") }
        assertTrue(runBlocking { repo.unlink("com.example.pack") } is DevReply.Ok)
        assertNull(repo.projects.value.projectFor("com.example.pack"))
    }

    // ── start-up ──────────────────────────────────────────────────────────────

    @Test
    fun `what the last run left behind is mended at start, and what waited goes out`() {
        api.answer = { call -> if (call is Call.Submit) DevReply.Ok(job("job-9")) else DevReply.Unreachable("x") }
        fun old(id: String, status: DevItemStatus, text: String, sentAt: Long = 0, retryAt: Long = 0) = DevItem(
            id = id, project = "tail", type = DevItemType.BUG, text = text, status = status,
            createdAt = 5, sentAt = sentAt, retryAt = retryAt, jobId = "gone"
        )
        open(
            listOf(
                old("taken-weeks-ago", DevItemStatus.SENT, "Filed long ago", sentAt = clock - 30L * 24 * 3600_000),
                old("taken-today", DevItemStatus.SENT, "Filed this morning", sentAt = clock - 3_600_000),
                old("waiting", DevItemStatus.PENDING, "Waiting when the app died", retryAt = clock - 1),
                DevItem(id = "emptied", project = "tail", type = DevItemType.BUG, text = " ", status = DevItemStatus.PENDING, createdAt = 9)
            )
        )
        assertNull("its job never showed, and it is a month gone", repo.store["taken-weeks-ago"])
        assertNotNull(repo.store["taken-today"])
        assertEquals(DevItemStatus.DRAFT, item("emptied").status)

        until("what waited goes out") { item("waiting").status == DevItemStatus.SENT }
        assertEquals("Waiting when the app died", submits().single().item.text)
    }

    @Test
    fun `a send that throws is parked, not spun on`() {
        open()
        var failures = 0
        api.answer = { call ->
            if (call is Call.Submit && failures++ < 3) throw IllegalStateException("boom") else DevReply.Ok(job("job-1"))
        }
        val d = draft()
        repo.send(d.id)
        repeat(3) { tryNumber ->
            until("try ${tryNumber + 1} parked") { item(d.id).attempts == tryNumber + 1 }
            assertEquals(DevItemStatus.PENDING, item(d.id).status)           // still waiting, not lost
            assertTrue(item(d.id).lastError!!.startsWith("could not be sent"))
            advance(DevOutbox.waitAfter(tryNumber + 1))
            tapKick()
        }
        until("sent on the fourth try") { item(d.id).status == DevItemStatus.SENT }
        assertEquals(4, submits().size)
    }
}
