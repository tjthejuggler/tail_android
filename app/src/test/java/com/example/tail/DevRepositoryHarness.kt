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
import kotlinx.coroutines.launch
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
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A host as a test scripts it — every call recorded, every answer chosen —
 * and the harness around a [DevRepository] whose outbox is the real one on
 * real threads: only its clock is fake, so "what must never be sent" is
 * asserted by looking after everything has settled.
 *
 * One fake is the laptop ([api]); a second ([server]) stands in for the
 * always-on server in the tests that give the phone one
 * (`open(withServer = true)`).
 */
sealed class Call {
    class Submit(val project: String, val item: DevItem, val appPackage: String, val appVersion: String?) : Call()
    class Followup(val parentId: String, val item: DevItem, val appPackage: String, val appVersion: String?) : Call()
    class Cancel(val jobId: String) : Call()
    class History(val project: String) : Call()
    class Page(val jobId: String) : Call()
    object Projects : Call()
    class Link(val packageName: String, val project: String?, val directory: String?) : Call()
    class Unlink(val packageName: String) : Call()
    class DeletePreview(val jobId: String) : Call()
    class Delete(val jobId: String, val revert: Boolean) : Call()
    class ApprovePreview(val jobId: String) : Call()
    class Approve(val jobId: String, val requestId: String, val note: String, val appPackage: String, val appVersion: String?) : Call()
}

/** A host as a test scripts it: every call is recorded, every answer chosen. */
class FakeDevApi : DevApi {
    val calls = ArrayList<Call>()
    var answer: suspend (Call) -> DevReply<String> = { DevReply.Unreachable("the laptop did not answer") }

    /** Whether Settings has this host's address and token — an unconfigured one is not asked at all. */
    var configured: Boolean = true

    override suspend fun configured(): Boolean = configured

    private suspend fun take(call: Call): DevReply<String> {
        calls += call
        return answer(call)
    }

    override suspend fun submit(project: String, item: DevItem, appPackage: String, appVersion: String?) =
        take(Call.Submit(project, item, appPackage, appVersion))

    override suspend fun followup(parentId: String, item: DevItem, appPackage: String, appVersion: String?) =
        take(Call.Followup(parentId, item, appPackage, appVersion))

    override suspend fun cancel(jobId: String) = take(Call.Cancel(jobId))
    override suspend fun list(project: String) = take(Call.History(project))
    override suspend fun detail(jobId: String) = take(Call.Page(jobId))
    override suspend fun projects() = take(Call.Projects)
    override suspend fun link(packageName: String, project: String?, directory: String?) =
        take(Call.Link(packageName, project, directory))

    override suspend fun unlink(packageName: String) = take(Call.Unlink(packageName))
    override suspend fun deletePreview(jobId: String) = take(Call.DeletePreview(jobId))
    override suspend fun delete(jobId: String, revert: Boolean) = take(Call.Delete(jobId, revert))
    override suspend fun approvePreview(jobId: String) = take(Call.ApprovePreview(jobId))
    override suspend fun approve(jobId: String, requestId: String, note: String, appPackage: String, appVersion: String?) =
        take(Call.Approve(jobId, requestId, note, appPackage, appVersion))
}

abstract class DevRepositoryHarness {
    // ── harness ───────────────────────────────────────────────────────────────

    protected var clock = 1_797_924_000_000L            // 2026-12-22T07:20:00Z

    protected fun advance(ms: Long) {
        clock += ms
    }

    protected var nextId = 0
    protected lateinit var api: FakeDevApi

    /** The always-on server; only talked to by a repository opened `withServer`. */
    protected lateinit var server: FakeDevApi

    /** Whether the server is the laptop's backup for new work (Settings → "Use the server as a backup"). */
    protected var serverAsBackup = true
    private lateinit var scope: CoroutineScope
    protected lateinit var repo: DevRepository
    protected val persisted = StringBuilder()
    private val notices = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        api = FakeDevApi()
        server = FakeDevApi()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    /** [withServer]: the phone has the server's bridge set up, as the laptop's backup for new work. */
    protected fun open(initial: List<DevItem> = emptyList(), withServer: Boolean = false) = DevRepository(
        store = DevItemStore(initial) { persisted.setLength(0); persisted.append(DevItemJson.encode(it)) },
        cache = DevCache({ "" }, {}),
        api = api,
        scope = scope,
        now = { clock },
        installedLabel = { if (it == OWN_PACKAGE) "1.0, installed 2026-12-22 07:30" else null },
        newId = { "id${++nextId}" },
        server = if (withServer) server else null,
        serverAsBackup = { serverAsBackup }
    ).also { repo = it }

    /** Every snackbar line the repository announces from now on, as it is announced. */
    protected fun recordNotices(): List<String> {
        scope.launch(Dispatchers.Unconfined) { repo.notices.collect { notices += it } }   // subscribed at once, before anything is sent
        return notices
    }

    protected fun until(what: String, timeoutMs: Long = 5_000, condition: () -> Boolean) = runBlocking {
        try {
            withTimeout(timeoutMs) { while (!condition()) delay(10) }
        } catch (e: TimeoutCancellationException) {
            fail("timed out waiting for $what; laptop: ${api.calls}; server: ${server.calls}")
        }
    }

    /** Lets what is in flight land, for asserting afterwards that nothing happened. */
    protected fun settle() = runBlocking { delay(250) }

    /** Wakes the outbox without touching any item, as a timer firing would. */
    protected fun tapKick() {
        repo.hold("no-such-item", true)
        repo.hold("no-such-item", false)
    }

    protected fun item(id: String) = repo.store[id]!!

    protected fun submits() = api.calls.filterIsInstance<Call.Submit>()

    // ── the laptop's JSON ─────────────────────────────────────────────────────

    protected fun job(id: String, state: String = "queued", reply: String? = null) = JSONObject()
        .put("id", id).put("project", "tail").put("title", "[BUG] $id").put("state", state)
        .put("reply", reply ?: JSONObject.NULL).toString()

    protected fun list(vararg jobs: String) = JSONArray().apply { jobs.forEach { put(JSONObject(it)) } }.toString()

    protected fun page(jobJson: String, prompt: String = "## Running unattended") =
        JSONObject(jobJson).put("prompt", prompt).toString()

    protected fun projectsJson(packLinked: Boolean): String {
        fun project(name: String, directory: String, packages: List<String>) = JSONObject()
            .put("name", name).put("directory", directory).put("packages", JSONArray(packages))
            .put("application_ids", JSONArray(packages)).put("available", true).put("reason", JSONObject.NULL)
            .put("active", JSONObject().put("running", 0).put("queued", 0))
        return JSONObject()
            .put("bridge_reason", JSONObject.NULL)
            .put("projects", JSONArray().apply {
                put(project("tail", "/home/twain/AndroidStudioProjects/tail", listOf(OWN_PACKAGE)))
                if (packLinked) put(project("pack", "/home/twain/Projects/pack", listOf("com.example.pack")))
            })
            .put("candidates", JSONArray().apply {
                if (!packLinked) put(JSONObject().put("name", "pack").put("directory", "/home/twain/Projects/pack")
                    .put("application_ids", JSONArray(listOf("com.example.pack"))).put("git", true))
            })
            .toString()
    }

    protected val grid = DevScreen("Habit Grid", "grid", "ui/grid/HabitGridScreen.kt", "HabitGridScreen")

    protected fun draft(text: String = "The watch icon should be black and white"): DevItem {
        val draft = repo.openDraft("tail", grid, OWN_PACKAGE)
        repo.edit(draft.id, text, DevItemType.BUG)
        return draft
    }

}
