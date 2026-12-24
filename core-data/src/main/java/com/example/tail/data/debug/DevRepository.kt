package com.example.tail.data.debug

import com.example.tail.data.debug.DevItemStatus.DRAFT
import com.example.tail.data.debug.DevItemStatus.PENDING
import com.example.tail.data.debug.DevItemStatus.REFUSED
import com.example.tail.data.debug.DevItemStatus.SENT
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The dev popup's memory and its post office.
 *
 * Items live in [store] and are saved as they are typed. Hitting Send only
 * changes an item's status; the outbox loop then sends every waiting item
 * whenever it can, for as long as the app is alive, and gives up on none of
 * them — a laptop that is off is an item that says "waiting", not a loss.
 *
 * The bridges' answers are kept in [cache], so the history stays readable
 * when they are off. An item a host has taken is dropped once its job shows
 * up in that history.
 *
 * Two machines can run jobs ([DevHost]): the laptop, through [api], and the
 * always-on server, through [server] when the phone has one — which to ask
 * for what is [DevHosts]' to say. A job belongs to the machine that took
 * it, and everything about it — its page, a follow-up, an approval — is
 * asked for there. New work is offered to the laptop first, as it always
 * was, and to the server after it while [serverAsBackup] says so: the
 * server takes what the laptop cannot. Without a [server] this is the
 * laptop alone.
 *
 * [now] is the clock; advance it in tests instead of waiting.
 */
class DevRepository(
    val store: DevItemStore,
    val cache: DevCache,
    private val api: DevApi,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    /** `(package) -> "1.0, installed 2026-12-22 07:30"`, or null when unknown. */
    private val installedLabel: (String) -> String? = { null },
    val ignored: DevIgnoreList = DevIgnoreList(emptySet()) {},
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** The always-on server; null where there is none to talk to. */
    server: DevApi? = null,
    /** Whether the server is the laptop's backup for new work. */
    serverAsBackup: () -> Boolean = { true }
) {
    /** Bumped whenever an item starts waiting; the outbox loop wakes on a change. */
    private val kicks = MutableStateFlow(0L)

    /** Items open in the editor right now: not sent, whatever their retry clock says. */
    private val held: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Job id → the request id its last approval was sent under, while that has not been answered. */
    private val approvalIds = ConcurrentHashMap<String, String>()

    private val outbox: Job

    /** The machines that run jobs: which to ask for what, and what each last said. */
    private val hosts = DevHosts(api, server, cache, serverAsBackup, now)

    /** Whether work can get through at all: some host that takes it is answering. */
    val connection: StateFlow<DevConnection> get() = hosts.connection

    /** What each host last said, for whatever is about a job on that host. */
    val connections: StateFlow<Map<DevHost, DevConnection>> get() = hosts.connections

    /** One line at a time, for a snackbar: "Sent — queued on the laptop". */
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices

    val items: StateFlow<List<DevItem>> get() = store.items
    val projects: StateFlow<DevProjectsView> get() = cache.projects
    val jobs: StateFlow<Map<String, List<DevJob>>> get() = cache.jobs
    val details: StateFlow<Map<String, DevJobDetail>> get() = cache.details

    init {
        tidy()                      // before the outbox starts, so it never sends what this mends
        outbox = scope.launch { outboxLoop() }
    }

    /** Stops the outbox — for tests. The app's own instance runs for the life of the process. */
    fun close() = outbox.cancel()

    // ── items ────────────────────────────────────────────────────────────────

    fun itemsFor(project: String): List<DevItem> = store.forProject(project)

    /**
     * The item the New tab edits. A draft left mid-sentence a moment ago is
     * picked up again where it stopped; otherwise an untouched empty draft
     * is reused, wherever the popup opens now; anything else is a new item.
     */
    fun openDraft(project: String, screen: DevScreen, appPackage: String): DevItem {
        val drafts = store.forProject(project).filter { it.status == DRAFT }      // newest change first
        val recent = drafts.firstOrNull { !it.isBlank && now() - it.updatedAt < RESUME_WINDOW_MS }
        if (recent != null) {
            // resumed where it stopped; an empty composer left open meanwhile is nothing to keep
            drafts.filter { it.isBlank }.forEach { store.remove(it.id) }
            return recent
        }
        val blank = drafts.firstOrNull { it.isBlank }
            ?: DevItem(id = newId(), project = project, type = DevItemType.BUG, text = "", createdAt = now())
        return store.put(onScreen(blank, screen, appPackage))
    }

    /**
     * Autosave: every keystroke lands here. An edit never sends anything by
     * itself, and does not move a waiting item's turn: text half typed is
     * not a request. Sending is Send; closing the editor of a waiting item
     * sends what was left there.
     */
    fun edit(id: String, text: String, type: DevItemType) {
        val clean = text.take(DevItemJson.MAX_TEXT)
        store.update(id) { item ->
            if (item.status == SENT) item else item.copy(
                text = clean, type = type, updatedAt = now(),
                // emptied after Send: nothing left to send, so it is a draft again
                status = if (item.status == PENDING && clean.isBlank()) DRAFT else item.status
            )
        }
    }

    /** Send now if a host is there, otherwise the item waits for one. */
    fun send(id: String): Boolean {
        val item = store.update(id) { if (it.isBlank) it else DevOutbox.again(it).copy(updatedAt = now()) }
        if (item == null || item.isBlank) return false
        held.remove(id)
        kick()
        return true
    }

    /**
     * An item open in the editor is not sent, whatever its retry clock says
     * — otherwise a wait ending mid-keystroke would send half a sentence.
     * Releasing it wakes the outbox, since its turn may have passed.
     */
    fun hold(id: String, yes: Boolean) {
        if (yes) held.add(id) else if (held.remove(id)) kick()
    }

    /**
     * Try the waiting items now instead of at their next turn — when the
     * popup opens, or a host may just have come back.
     */
    fun nudge() {
        store.updateAll { item -> if (item.status == PENDING && item.retryAt > now()) item.copy(retryAt = 0L) else item }
        kick()
    }

    /** Stop waiting: the item goes back to being a draft, text intact. */
    fun unsubmit(id: String) {
        store.update(id) { item ->
            if (item.status == PENDING || item.status == REFUSED)
                item.copy(status = DRAFT, lastError = null, attempts = 0, retryAt = 0L, updatedAt = now())
            else item
        }
    }

    fun delete(id: String) = store.remove(id)

    /** A message about a job. Blank text makes nothing; otherwise it waits like any item. */
    fun followUp(parent: DevJob, text: String, screen: DevScreen): DevItem? {
        val clean = text.trim().take(DevItemJson.MAX_TEXT)
        if (clean.isEmpty()) return null
        val item = store.put(
            DevItem(
                id = newId(), project = parent.project, type = DevItemType.NOTE, text = clean,
                status = PENDING, createdAt = now(), updatedAt = now(),
                screenRoute = screen.route, screenLabel = screen.label,
                appPackage = parent.appPackage ?: "", appVersion = parent.appVersion ?: "",
                replyToJobId = parent.id, host = parent.host      // asked for where the job is, nowhere else
            )
        )
        kick()
        return item
    }

    private fun onScreen(item: DevItem, screen: DevScreen, appPackage: String): DevItem = item.copy(
        screenRoute = screen.route, screenLabel = screen.label,
        sourceFile = screen.sourceFile, sourceFunctions = screen.sourceFunctions,
        appPackage = appPackage, appVersion = installedLabel(appPackage) ?: ""
    )

    /** What the last run left behind: an empty item is never "waiting", and a taken item is not kept forever. */
    private fun tidy() {
        store.updateAll { item -> if (item.status == PENDING && item.isBlank) item.copy(status = DRAFT) else item }
        val cutoff = now() - SENT_TTL_MS
        store.retain { !(it.status == SENT && it.sentAt < cutoff) }
    }

    // ── the outbox ───────────────────────────────────────────────────────────

    private suspend fun outboxLoop() {
        while (true) {
            // Taken before the items are read: a Send landing anywhere between here and
            // the wait below changes it, and the wait ends at once instead of minutes later.
            val seen = kicks.value
            try {
                drain()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                delay(1_000)                 // a bug outside one item's send: never a hot loop
            }
            val next = DevOutbox.nextWake(store.items.value, held)
            if (next == null) {
                kicks.first { it != seen }                        // nothing waits: only a Send wakes it
            } else {
                withTimeoutOrNull((next - now()).coerceAtLeast(0L)) { kicks.first { it != seen } }
            }
        }
    }

    private suspend fun drain() {
        while (true) {
            val item = DevOutbox.due(store.items.value, now(), held).firstOrNull() ?: return
            try {
                deliver(item)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // a bug in this app's own send path. Left alone the item would still be
                // due now and the loop would spin on it; park it a moment and say why.
                mark(item, DevOutbox.tryLater(item, "could not be sent — ${e.javaClass.simpleName}", now()))
            }
        }
    }

    private suspend fun deliver(item: DevItem) {
        // Not cancellable: a request cut off after a host took it would be sent twice
        // were it not for the request id — and the answer must be recorded either way.
        withContext(NonCancellable) {
            val version = item.appPackage.takeIf { it.isNotBlank() }?.let(installedLabel)
            val parentId = item.replyToJobId
            if (parentId == null) {
                submit(item, version)
            } else {
                val host = item.host
                val reply = hosts.api(host).followup(parentId, item, item.appPackage, version)
                hosts.note(reply, host)
                settle(item, reply, host)
            }
        }
    }

    /**
     * New work, offered to the hosts of [DevHosts.submitOrder] until one
     * takes it. Only the last of them ends the matter: a laptop that is
     * silent, or that refuses the request (it does not know the project,
     * say, or cannot run jobs), hands on to the server. A refusal of the
     * token does not — the server has the same one — and when every host
     * is silent the item waits with every reason.
     */
    private suspend fun submit(sent: DevItem, version: String?) {
        val order = hosts.submitOrder(sent.project)
        // what it waits for is the first of them, written down for the editor while it waits
        val first = order.first()
        val item = if (sent.host == first) sent
        else store.update(sent.id) { if (it.status == PENDING) it.copy(host = first) else it } ?: sent
        val silence = ArrayList<String>()
        for ((index, host) in order.withIndex()) {
            val reply = hosts.api(host).submit(item.project, item, item.appPackage, version)
            hosts.note(reply, host)
            val last = index == order.lastIndex
            val token = reply is DevReply.Refused && (reply.status == 401 || reply.status == 403)
            if (reply is DevReply.Ok || last || token) {
                val whole = if (reply is DevReply.Unreachable && silence.isNotEmpty()) {
                    DevReply.Unreachable((silence + reply.reason).joinToString("; "))
                } else reply
                settle(item, whole, host)
                return
            }
            if (reply is DevReply.Unreachable) silence += reply.reason   // a refusal simply hands on
        }
    }

    private fun settle(item: DevItem, reply: DevReply<String>, host: DevHost) {
        val at = now()
        when (reply) {
            is DevReply.Ok -> {
                val job = try {
                    DevJobJson.parseJob(JSONObject(reply.value), host)
                } catch (_: Exception) {
                    null
                }
                if (job == null) {
                    mark(item, DevOutbox.refused(item, unexpected(host)))
                    return
                }
                mark(item, DevOutbox.sent(item, job.id, at, host))
                _notices.tryEmit("Sent — the ${host.key} has it as \"${DevFormat.oneLine(job.title, 60)}\"")
                scope.launch { refresh(item.project) }      // so the item gives way to its job
            }
            is DevReply.Refused -> mark(item, DevOutbox.refused(item.copy(host = host), reply.detail))
            is DevReply.Unreachable -> mark(item, DevOutbox.tryLater(item, reply.reason, at))
        }
    }

    /** The answer applies only while the item still waits with the text that was sent. */
    private fun mark(sent: DevItem, next: DevItem) {
        store.update(sent.id) { item ->
            if (item.status == PENDING && item.text == sent.text) next.copy(updatedAt = now()) else item
        }
    }

    private fun kick() {
        kicks.update { it + 1 }
    }

    // ── the hosts ────────────────────────────────────────────────────────────

    /** Reads the project's history from every host that has it. True when one answered; an item
     *  a host has taken is dropped here, once the job it became is in that history. */
    suspend fun refresh(project: String): Boolean = withContext(Dispatchers.Default) {
        val answers = coroutineScope {
            hosts.listing(project).map { host -> async { host to hosts.api(host).list(project) } }.awaitAll()
        }
        val ids = HashSet<String>()
        var answered = false
        for ((host, reply) in answers) {
            hosts.note(reply, host)
            val jobs = (reply as? DevReply.Ok)?.value?.let { DevJobJson.parseList(it, host) } ?: continue
            answered = true
            cache.putJobs(project, reply.value, now(), host)
            jobs.forEach { ids += it.id }
        }
        if (answered) store.retain { item ->
            !(item.project == project && item.status == SENT && (item.jobId in ids || item.sentAt < now() - SENT_TTL_MS))
        }
        answered
    }

    /** The hosts new work for [project] is offered to — which ones name themselves when it waits. */
    suspend fun offeredTo(project: String): List<DevHost> = hosts.submitOrder(project)

    /** Whether [host] last answered: a request only it can take waits otherwise. */
    fun reachable(host: DevHost): Boolean = hosts.reachable(host)

    /** The newest state known for a job — its page's, if that was read since the list. */
    fun newest(job: DevJob): DevJob = cache.newest(job)

    /**
     * One job whole: its notes, its exact prompt and the full reply. Asked
     * of the host it is on, and its last page meanwhile; null when there never was one.
     */
    suspend fun openJob(job: DevJob): DevJobDetail? {
        val reply = hosts.api(job.host).detail(job.id)
        hosts.note(reply, job.host)
        if (reply is DevReply.Ok) cache.putDetail(reply.value, now(), job.host)
        return cache.merged(job)
    }

    suspend fun cancel(job: DevJob): Boolean {
        val reply = hosts.api(job.host).cancel(job.id)
        hosts.note(reply, job.host)
        refresh(job.project)                               // the new state at once, either way
        return reply is DevReply.Ok
    }

    /** What deleting a finished job would do — and why not, when it cannot. */
    suspend fun deletePreview(job: DevJob): DevReply<DevDeletePreview> {
        val reply = hosts.api(job.host).deletePreview(job.id)
        hosts.note(reply, job.host)
        return when (reply) {
            is DevReply.Ok -> DevJobJson.parseDeletePreview(reply.value)?.let { DevReply.Ok(it) }
                ?: DevReply.Refused(200, unexpected(job.host))
            is DevReply.Refused -> reply
            is DevReply.Unreachable -> reply
        }
    }

    /** Deletes a finished job's record; with [revert], its host first puts its changes back. */
    suspend fun delete(job: DevJob, revert: Boolean): DevReply<DevDeleteResult> {
        val reply = hosts.api(job.host).delete(job.id, revert)
        hosts.note(reply, job.host)
        return when (reply) {
            is DevReply.Ok -> (try {
                DevJobJson.parseDeleteResult(JSONObject(reply.value))
            } catch (_: Exception) {
                null
            })?.also { cache.forget(it.deleted) }?.let { DevReply.Ok(it) } ?: DevReply.Refused(200, unexpected(job.host))
            is DevReply.Refused -> reply
            is DevReply.Unreachable -> reply
        }
    }

    /** What approving a finished job would do — and why not, when it cannot. */
    suspend fun approvePreview(job: DevJob): DevReply<DevApprovePreview> {
        val reply = hosts.api(job.host).approvePreview(job.id)
        hosts.note(reply, job.host)
        return when (reply) {
            is DevReply.Ok -> DevJobJson.parseApprovePreview(reply.value)?.let { DevReply.Ok(it) }
                ?: DevReply.Refused(200, unexpected(job.host))
            is DevReply.Refused -> reply
            is DevReply.Unreachable -> reply
        }
    }

    /**
     * Approves a finished job: its host commits its work and pushes it. The
     * answer is the commit job it queued — kept here at once, so its page
     * opens even if the host goes silent before the next history is read.
     * [note] goes to whoever writes the commit message; blank is none.
     */
    suspend fun approve(job: DevJob, note: String, appPackage: String): DevReply<DevJob> {
        val version = appPackage.takeIf { it.isNotBlank() }?.let(installedLabel)
        val reply = hosts.api(job.host).approve(job.id, approvalId(job.id), note.trim(), appPackage, version)
        hosts.note(reply, job.host)
        if (reply !is DevReply.Unreachable) approvalIds.remove(job.id)   // answered: a next approval is a new request
        return when (reply) {
            is DevReply.Ok -> (try {
                DevJobJson.parseJob(JSONObject(reply.value), job.host)
            } catch (_: Exception) {
                null
            })?.also { cache.putDetail(reply.value, now(), job.host) }?.let { DevReply.Ok(it) }
                ?: DevReply.Refused(200, unexpected(job.host))
            is DevReply.Refused -> reply
            is DevReply.Unreachable -> reply
        }
    }

    /**
     * The id of the next approval request for [jobId]. Kept for as long as
     * its host has not answered, so a tap that is not sure it landed is
     * the same request again — and the host answers with the commit job it
     * already made, rather than making a second one.
     */
    private fun approvalId(jobId: String) = approvalIds.getOrPut(jobId) { newId() }

    /** True when a host answered `dev/projects`. Each host's answer is kept as its own. */
    suspend fun refreshProjects(): Boolean {
        val answers = coroutineScope {
            hosts.withServer().map { host -> async { host to hosts.api(host).projects() } }.awaitAll()
        }
        var answered = false
        for ((host, reply) in answers) {
            hosts.note(reply, host)
            val view = (reply as? DevReply.Ok)?.value?.let { DevJobJson.parseProjectsOrNull(it, host) } ?: continue
            answered = true
            cache.setProjects(view, host)
        }
        return answered
    }

    /**
     * `POST dev/projects/link` where it applies: a candidate where it was
     * found, a project by name on every host that has it — so the app
     * opens the same project whichever machine is asked.
     */
    suspend fun link(packageName: String, project: String?, directory: String?): DevReply<DevProjectsView> {
        val targets = if (directory != null) {
            listOf(cache.projects.value.candidates.firstOrNull { it.directory == directory }?.host ?: DevHost.LAPTOP)
        } else {
            hosts.listingByName(project)
        }
        return ask(targets) { it.link(packageName, project, directory) }
    }

    /** The app opens Quick Capture again — on every host that had it linked. */
    suspend fun unlink(packageName: String): DevReply<DevProjectsView> =
        ask(hosts.linkedTo(packageName)) { it.unlink(packageName) }

    /** Asks every host in turn and keeps each one's new view: the merged view once one took
     *  it, otherwise the last refusal. */
    private suspend fun ask(to: List<DevHost>, call: suspend (DevApi) -> DevReply<String>): DevReply<DevProjectsView> {
        var failure: DevReply<String>? = null
        var taken = false
        for (host in to) {
            val reply = call(hosts.api(host))
            hosts.note(reply, host)
            val view = (reply as? DevReply.Ok)?.value?.let { DevJobJson.parseProjectsOrNull(it, host) }
            if (view != null) {
                taken = true
                cache.setProjects(view, host)
            } else {
                failure = if (reply is DevReply.Ok) DevReply.Refused(200, unexpected(host)) else reply
            }
        }
        return when {
            taken -> DevReply.Ok(cache.projects.value)
            failure is DevReply.Refused -> failure
            failure is DevReply.Unreachable -> failure
            else -> DevReply.Refused(200, UNEXPECTED)
        }
    }

    companion object {
        /** A draft being written this recently is resumed when the popup opens again. */
        const val RESUME_WINDOW_MS = 15 * 60_000L

        /** A taken item whose job never shows in the history (the laptop's was reset, say) is kept this long. */
        const val SENT_TTL_MS = 7 * 24 * 60 * 60_000L
        const val UNEXPECTED = "the laptop sent a reply this app does not understand"

        /** The same of another host — a 200 whose body is nothing this app can read. */
        fun unexpected(host: DevHost): String =
            if (host == DevHost.LAPTOP) UNEXPECTED else "the ${host.key} sent a reply this app does not understand"

        @Volatile
        private var instance: DevRepository? = null

        /**
         * The one repository per process. The popup can be opened by the
         * side key when no Tail activity is alive, so it cannot hang off
         * MainActivity; and the outbox must outlive any one popup.
         */
        fun get(context: android.content.Context): DevRepository = instance ?: synchronized(this) {
            instance ?: buildDevRepository(context.applicationContext).also { instance = it }
        }
    }
}
