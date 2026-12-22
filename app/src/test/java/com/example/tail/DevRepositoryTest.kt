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
 * The dev popup's memory and its post office: drafts, and the outbox's
 * retries, refusals and follow-ups.
 */
class DevRepositoryTest : DevRepositoryHarness() {
    // ── drafts ────────────────────────────────────────────────────────────────

    @Test
    fun `a new popup opens an empty draft for the screen, and reuses it wherever it opens next`() {
        open()
        val first = repo.openDraft("tail", grid, OWN_PACKAGE)
        assertEquals("id1", first.id)
        assertTrue(first.isBlank)
        assertEquals(DevItemStatus.DRAFT, first.status)
        assertEquals(DevItemType.BUG, first.type)
        assertEquals("grid", first.screenRoute)
        assertEquals("Habit Grid", first.screenLabel)
        assertEquals("ui/grid/HabitGridScreen.kt", first.sourceFile)
        assertEquals(OWN_PACKAGE, first.appPackage)
        assertEquals("1.0, installed 2026-12-22 07:30", first.appVersion)      // the build the phone runs
        assertEquals(clock, first.createdAt)

        val route = ScreenContextMapper.knownRoutes.first()
        val second = repo.openDraft("tail", DevScreen.forRoute(route), OWN_PACKAGE)
        assertEquals("id1", second.id)
        assertEquals(route, second.screenRoute)
        assertEquals(ScreenContextMapper.resolve(route).label, second.screenLabel)
        assertEquals(ScreenContextMapper.resolve(route).sourceFile, second.sourceFile)
        assertEquals(1, repo.items.value.size)
        assertTrue("an empty draft is nothing to bring back", DevItemJson.decode(persisted.toString()).isEmpty())

        // a sister app: Tail knows the activity, not the source
        val other = repo.openDraft("pack", DevScreen.forActivity("com.example.pack.ui.MainActivity"), "com.example.pack")
        assertEquals("id2", other.id)
        assertEquals("pack", other.project)
        assertEquals("MainActivity", other.screenLabel)
        assertEquals("com.example.pack.ui.MainActivity", other.screenRoute)
        assertEquals("", other.sourceFile)
        assertEquals("com.example.pack", other.appPackage)
        assertEquals("", other.appVersion)
        assertEquals(listOf("id2"), repo.itemsFor("pack").map { it.id })
        assertEquals(listOf("id1"), repo.itemsFor("tail").map { it.id })
    }

    @Test
    fun `a half-written draft is picked up where it stopped, and an empty one left open is dropped`() {
        open()
        val writing = draft("The watch icon should")
        advance(10 * 60_000)
        repo.store.put(DevItem(id = "left-open", project = "tail", type = DevItemType.BUG, text = "", createdAt = clock))

        val resumed = repo.openDraft("tail", DevScreen("Settings", "settings"), OWN_PACKAGE)
        assertEquals(writing.id, resumed.id)
        assertEquals("The watch icon should", resumed.text)
        assertEquals("grid", resumed.screenRoute)                         // still the screen it was started on
        assertNull("the empty one is nothing to keep", repo.store["left-open"])

        // after a quarter of an hour it is yesterday's news: kept, listed as saved, but a new one is opened
        advance(DevRepository.RESUME_WINDOW_MS + 1)
        val fresh = repo.openDraft("tail", grid, OWN_PACKAGE)
        assertEquals("id2", fresh.id)
        assertTrue(fresh.isBlank)
        assertEquals(DevItemStatus.DRAFT, item(writing.id).status)
        assertEquals("The watch icon should", item(writing.id).text)
    }

    @Test
    fun `typing is saved as it happens and never sends anything`() {
        open()
        val d = draft()
        advance(1_000)
        repo.edit(d.id, "The watch icon should be black and white", DevItemType.FEATURE)
        val saved = item(d.id)
        assertEquals(DevItemType.FEATURE, saved.type)
        assertEquals(clock, saved.updatedAt)
        assertEquals(DevItemStatus.DRAFT, saved.status)
        assertEquals(saved, DevItemJson.decode(persisted.toString()).single())
        settle()
        assertTrue("a draft is never sent", api.calls.isEmpty())

        repo.edit(d.id, "x".repeat(DevItemJson.MAX_TEXT + 100), DevItemType.BUG)        // cut at what the laptop takes
        assertEquals(DevItemJson.MAX_TEXT, item(d.id).text.length)

        assertFalse(repo.send("no-such-id"))
        repo.edit("no-such-id", "text", DevItemType.BUG)
        repo.delete("no-such-id")
        settle()
        assertTrue(api.calls.isEmpty())
        assertEquals(1, repo.items.value.size)

        repo.delete(d.id)
        assertNull(repo.store[d.id])
        assertTrue(repo.items.value.isEmpty())
        settle()

        val empty = repo.openDraft("tail", grid, OWN_PACKAGE)              // nothing else being written
        assertFalse("nothing to send", repo.send(empty.id))
        assertEquals(DevItemStatus.DRAFT, empty.status)
        settle()
        assertTrue(api.calls.isEmpty())
    }

    // ── the outbox ────────────────────────────────────────────────────────────

    @Test
    fun `send files the item once, and it gives way to its job`() {
        open()
        var historyKnows = false
        api.answer = { call ->
            when (call) {
                is Call.Submit -> DevReply.Ok(job("job-1", "queued"))
                is Call.History -> DevReply.Ok(if (historyKnows) list(job("job-1", "queued")) else "[]")
                else -> DevReply.Unreachable("unexpected $call")
            }
        }
        val d = draft()
        assertTrue(repo.send(d.id))
        assertEquals(DevItemStatus.PENDING, item(d.id).status)

        until("the laptop took it") { item(d.id).status == DevItemStatus.SENT }
        val taken = submits().single()
        assertEquals("tail", taken.project)
        assertEquals(d.id, taken.item.id)
        assertEquals("The watch icon should be black and white", taken.item.text)
        assertEquals(OWN_PACKAGE, taken.appPackage)
        assertEquals("1.0, installed 2026-12-22 07:30", taken.appVersion)
        // what the laptop files it under is on the request, and is what a retry would repeat
        assertEquals(taken.item.requestId, DevJobJson.submitBody("tail", taken.item, OWN_PACKAGE, null).getString("request_id"))
        assertEquals("job-1", item(d.id).jobId)
        assertEquals(clock, item(d.id).sentAt)
        assertEquals(DevConnection.Reachable(clock), repo.connection.value)

        // the history read that follows a send lists nothing yet: taken, and kept until its job shows
        until("the history was read") { repo.cache.fetchedAt.value["tail"] != null }
        assertEquals(DevItemStatus.SENT, item(d.id).status)

        historyKnows = true
        runBlocking { repo.refresh("tail") }
        until("the item gives way to the job") { repo.store[d.id] == null }
        assertEquals(listOf("job-1"), repo.jobs.value["tail"]?.map { it.id })
        assertFalse(DevItemJson.decode(persisted.toString()).any { it.id == d.id })
        assertEquals("sent once", 1, submits().size)
    }

    @Test
    fun `a taken item whose job is not listed yet is kept`() {
        open()
        api.answer = { call ->
            when (call) {
                is Call.Submit -> DevReply.Ok(job("job-1"))
                is Call.History -> DevReply.Ok("[]")                       // the list has not caught up
                else -> DevReply.Unreachable("x")
            }
        }
        val d = draft()
        repo.send(d.id)
        until("taken") { item(d.id).status == DevItemStatus.SENT }
        until("the history was read") { api.calls.any { it is Call.History } }
        settle()
        assertNotNull("still the phone's to show", repo.store[d.id])
        assertEquals(DevItemStatus.SENT, item(d.id).status)
    }

    @Test
    fun `when the laptop is off the item waits, and the waits grow`() {
        open()
        val d = draft("Fix it")
        api.answer = { DevReply.Unreachable("the laptop did not answer (off, asleep, or off the network)") }
        repo.send(d.id)
        until("the first try") { item(d.id).attempts == 1 }
        val waiting = item(d.id)
        assertEquals(DevItemStatus.PENDING, waiting.status)                   // waiting, not lost
        assertEquals(clock + 5_000, waiting.retryAt)
        assertEquals("the laptop did not answer (off, asleep, or off the network)", waiting.lastError)
        assertEquals(DevConnection.Unreachable(waiting.lastError!!, clock), repo.connection.value)

        advance(4_000)
        tapKick()
        settle()
        assertEquals("not before its turn", 1, api.calls.size)

        advance(1_001)
        tapKick()
        until("the second try") { item(d.id).attempts == 2 }
        assertEquals(clock + 10_000, item(d.id).retryAt)
        assertEquals(2, submits().size)
        assertEquals("the same words", submits()[0].item.text, submits()[1].item.text)
        assertEquals("under the same id", submits()[0].item.requestId, submits()[1].item.requestId)

        api.answer = { call -> if (call is Call.Submit) DevReply.Ok(job("job-1")) else DevReply.Unreachable("x") }
        advance(10_001)
        tapKick()
        until("it goes out") { item(d.id).status == DevItemStatus.SENT }
        assertNull(item(d.id).lastError)
        assertEquals(0, item(d.id).attempts)
        assertEquals(0L, item(d.id).retryAt)
        assertEquals(3, submits().size)
    }

    @Test
    fun `a nudge tries the waiting items now`() {
        open()
        api.answer = { DevReply.Unreachable("off") }
        val d = draft()
        repo.send(d.id)
        until("one failed try") { item(d.id).attempts == 1 }
        assertEquals(clock + 5_000, item(d.id).retryAt)

        repo.nudge()                                                           // the popup opens
        until("tried again at once") { item(d.id).attempts == 2 }
        assertEquals(2, submits().size)
    }

    @Test
    fun `a refused item waits for the user, and unsubmit keeps the words`() {
        open()
        api.answer = { DevReply.Refused(400, "unknown project 'pack'; known: tail") }
        val d = draft("Fix it")
        repo.send(d.id)
        until("refused") { item(d.id).status == DevItemStatus.REFUSED }
        assertEquals("unknown project 'pack'; known: tail", item(d.id).lastError)
        val refusedAt = clock

        // final: however long passes, and whatever wakes the outbox, nothing is sent until the user acts
        advance(60 * 60_000)
        tapKick()
        repo.nudge()
        settle()
        assertEquals(1, submits().size)
        assertEquals(DevConnection.Reachable(refusedAt), repo.connection.value)  // the laptop is there; it said no

        repo.unsubmit(d.id)
        assertEquals(DevItemStatus.DRAFT, item(d.id).status)
        assertNull(item(d.id).lastError)
        assertEquals("Fix it", item(d.id).text)
        repo.unsubmit(d.id)                                                   // twice is harmless
        assertEquals(DevItemStatus.DRAFT, item(d.id).status)

        api.answer = { call -> if (call is Call.Submit) DevReply.Ok(job("job-1")) else DevReply.Unreachable("x") }
        assertTrue(repo.send(d.id))
        until("sent") { item(d.id).status == DevItemStatus.SENT }
        assertEquals("filed under the same id as before", submits()[0].item.requestId, submits()[1].item.requestId)
    }

    @Test
    fun `a wrong token is told apart from a laptop that is off`() {
        open()
        api.answer = { DevReply.Refused(401, "bad app token") }
        val d = draft()
        repo.send(d.id)
        until("refused") { item(d.id).status == DevItemStatus.REFUSED }
        assertEquals(DevConnection.NoAccess("bad app token", clock), repo.connection.value)
        api.answer = { DevReply.Refused(403, "forbidden") }
        repo.unsubmit(d.id)
        repo.send(d.id)
        until("refused again") { submits().size == 2 && item(d.id).status == DevItemStatus.REFUSED }
        assertEquals(DevConnection.NoAccess("forbidden", clock), repo.connection.value)
    }

    @Test
    fun `an edit made while the send is in flight is its own job`() {
        open()
        val gate = CompletableDeferred<DevReply<String>>()
        var n = 0
        api.answer = { call ->
            if (call !is Call.Submit) DevReply.Unreachable("x")
            else if (++n == 1) gate.await() else DevReply.Ok(job("job-2"))
        }
        val d = draft("Fix the button")
        repo.send(d.id)
        until("the request is out") { submits().size == 1 }

        repo.edit(d.id, "Fix the button and its spacing", DevItemType.BUG)
        assertEquals(DevItemStatus.PENDING, item(d.id).status)
        gate.complete(DevReply.Ok(job("job-1")))                              // the first words were taken meanwhile

        until("the new words are filed too") { item(d.id).jobId == "job-2" }
        assertEquals(listOf("Fix the button", "Fix the button and its spacing"), submits().map { it.item.text })
        assertNotEquals(submits()[0].item.requestId, submits()[1].item.requestId)
        assertEquals(DevItemStatus.SENT, item(d.id).status)
    }

    @Test
    fun `an emptied waiting item is a draft again`() {
        open()
        api.answer = { DevReply.Unreachable("off") }
        val d = draft()
        repo.send(d.id)
        until("one failed try") { item(d.id).attempts == 1 }
        repo.edit(d.id, "   ", DevItemType.BUG)
        assertEquals(DevItemStatus.DRAFT, item(d.id).status)
        advance(60_000)
        repo.nudge()
        settle()
        assertEquals("nothing in it, nothing sent", 1, submits().size)
    }

    @Test
    fun `an item open in the editor is not sent, and goes when the editor closes on it`() {
        open()
        api.answer = { DevReply.Unreachable("off") }
        val d = draft("Fix it")
        repo.send(d.id)
        until("one failed try") { item(d.id).attempts == 1 }

        repo.hold(d.id, true)                          // opened in the Outbox
        advance(60_000)
        repo.edit(d.id, "Fix it, and the dark mode", DevItemType.BUG)
        tapKick()
        settle()
        assertEquals("not while it is open", 1, submits().size)

        api.answer = { call -> if (call is Call.Submit) DevReply.Ok(job("job-1")) else DevReply.Unreachable("x") }
        repo.send(d.id)                                // the editor closes on a waiting item: out with what is in it
        repo.hold(d.id, false)
        until("sent") { item(d.id).status == DevItemStatus.SENT }
        assertEquals("Fix it, and the dark mode", submits()[1].item.text)
    }

    @Test
    fun `a follow-up waits like any item and is posted to its job`() {
        open()
        val parent = DevJob(
            id = "job-1", project = "tail", title = "[BUG] Fix it", state = DevJobState.RUNNING,
            appPackage = OWN_PACKAGE, appVersion = "1.0, installed 2026-12-22 07:30"
        )
        api.answer = { DevReply.Unreachable("off") }
        val follow = repo.followUp(parent, "  and the spacing  ", grid)!!
        assertEquals(DevItemStatus.PENDING, follow.status)
        assertEquals(DevItemType.NOTE, follow.type)
        assertEquals("and the spacing", follow.text)
        assertEquals("job-1", follow.replyToJobId)
        assertTrue(follow.isFollowUp)
        assertEquals("tail", follow.project)
        assertEquals(OWN_PACKAGE, follow.appPackage)
        assertEquals("1.0, installed 2026-12-22 07:30", follow.appVersion)
        assertNull(repo.followUp(parent, "   ", grid))                       // nothing to send makes nothing
        until("the first try") { item(follow.id).attempts == 1 }
        val posted = api.calls.single() as Call.Followup
        assertEquals("job-1", posted.parentId)
        assertEquals("and the spacing", posted.item.text)
        assertEquals(follow.requestId, posted.item.requestId)

        api.answer = { call -> if (call is Call.Followup) DevReply.Ok(job("job-2")) else DevReply.Unreachable("x") }
        repo.nudge()
        until("taken") { item(follow.id).status == DevItemStatus.SENT }
        assertEquals("job-2", item(follow.id).jobId)
    }

    @Test
    fun `a reply that is not a job is refused rather than taken for one`() {
        open()
        api.answer = { call -> if (call is Call.Submit) DevReply.Ok("""{"detail": "odd"}""") else DevReply.Unreachable("x") }
        val d = draft()
        repo.send(d.id)
        until("refused") { item(d.id).status == DevItemStatus.REFUSED }
        assertEquals(DevRepository.UNEXPECTED, item(d.id).lastError)
    }

}
