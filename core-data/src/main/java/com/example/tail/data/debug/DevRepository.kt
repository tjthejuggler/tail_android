package com.example.tail.data.debug

import android.content.Context
import android.content.pm.PackageManager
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Where the user was when an item was written. */
data class DevScreen(
    val label: String,
    /** A Tail navigation route, or another app's activity class. */
    val route: String = "",
    val sourceFile: String = "",
    val sourceFunctions: String = ""
) {
    companion object {
        /** A Tail screen: its name, file and the composables in it (ScreenContextMapper). */
        fun forRoute(route: String?): DevScreen {
            if (route == null) return DevScreen("Tail")
            val context = ScreenContextMapper.resolve(route)
            return DevScreen(context.label, route, context.sourceFile, context.sourceFunctions)
        }

        /** A screen of one of the sister apps: Tail knows the activity, not the source. */
        fun forActivity(className: String?): DevScreen {
            val name = className?.takeIf { it.isNotBlank() } ?: return DevScreen("Unknown screen")
            return DevScreen(DevFormat.activityLabel(name), name)
        }
    }
}

/** What the phone knows right now about its link to the laptop. */
sealed class DevConnection {
    object Unknown : DevConnection()

    data class Reachable(val at: Long) : DevConnection()

    data class Unreachable(val reason: String, val at: Long) : DevConnection()

    /** The token is wrong (401/403): nothing will go through until Settings is fixed. */
    data class NoAccess(val detail: String, val at: Long) : DevConnection()
}

/**
 * The dev popup's memory and its post office.
 *
 * Items live in [store] and are saved as they are typed. Hitting Send only
 * changes an item's status; the outbox loop then sends every waiting item
 * whenever it can, for as long as the app is alive, and gives up on none of
 * them — a laptop that is off is an item that says "waiting", not a loss.
 *
 * The laptop's answers are kept in [cache], so the history stays readable
 * when the laptop is off. An item the laptop has taken is dropped once its
 * job shows up in that history.
 *
 * [now] is the clock; [advance] it in tests instead of waiting.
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
    private val newId: () -> String = { UUID.randomUUID().toString() }
) {
    /** Bumped whenever an item starts waiting; the outbox loop wakes on a change. */
    private val kicks = MutableStateFlow(0L)

    /** Items open in the editor right now: not sent, whatever their retry clock says. */
    private val held: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Job id → the request id its last approval was sent under, while that has not been answered. */
    private val approvalIds = ConcurrentHashMap<String, String>()

    private val outbox: Job

    private val _connection = MutableStateFlow<DevConnection>(DevConnection.Unknown)
    val connection: StateFlow<DevConnection> = _connection.asStateFlow()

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

    /** Send now if the laptop is there, otherwise the item waits for it. */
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
     * popup opens, or the laptop may just have come back.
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
                replyToJobId = parent.id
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
        // Not cancellable: a request cut off after the laptop took it would be sent twice
        // were it not for the request id — and the answer must be recorded either way.
        withContext(NonCancellable) {
            val version = item.appPackage.takeIf { it.isNotBlank() }?.let(installedLabel)
            val parentId = item.replyToJobId
            val reply = if (parentId != null) {
                api.followup(parentId, item, item.appPackage, version)
            } else {
                api.submit(item.project, item, item.appPackage, version)
            }
            settle(item, reply)
        }
    }

    private fun settle(item: DevItem, reply: DevReply<String>) {
        val at = now()
        noteConnection(reply)
        when (reply) {
            is DevReply.Ok -> {
                val job = try {
                    DevJobJson.parseJob(JSONObject(reply.value))
                } catch (_: Exception) {
                    null
                }
                if (job == null) {
                    mark(item, DevOutbox.refused(item, UNEXPECTED))
                    return
                }
                mark(item, DevOutbox.sent(item, job.id, at))
                _notices.tryEmit("Sent — the laptop has it as \"${DevFormat.oneLine(job.title, 60)}\"")
                scope.launch { refresh(item.project) }      // so the item gives way to its job
            }
            is DevReply.Refused -> mark(item, DevOutbox.refused(item, reply.detail))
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

    private fun noteConnection(reply: DevReply<String>) {
        val at = now()
        _connection.value = when (reply) {
            is DevReply.Ok -> DevConnection.Reachable(at)
            is DevReply.Unreachable -> DevConnection.Unreachable(reply.reason, at)
            is DevReply.Refused ->
                if (reply.status == 401 || reply.status == 403) DevConnection.NoAccess(reply.detail, at)
                else DevConnection.Reachable(at)
        }
    }

    // ── the laptop ───────────────────────────────────────────────────────────

    /** Reads the project's history. True when the laptop answered; an item the laptop
     *  has taken is dropped here, once the job it became is in that history. */
    suspend fun refresh(project: String): Boolean = withContext(Dispatchers.Default) {
        val reply = api.list(project)
        noteConnection(reply)
        val jobs = (reply as? DevReply.Ok)?.value?.let(DevJobJson::parseList)
        if (jobs == null) return@withContext false
        cache.putJobs(project, reply.value, now())
        val ids = jobs.map { it.id }.toSet()
        store.retain { item ->
            !(item.project == project && item.status == SENT && (item.jobId in ids || item.sentAt < now() - SENT_TTL_MS))
        }
        true
    }

    /** The newest state known for a job — its page's, if that was read since the list. */
    fun newest(job: DevJob): DevJob = cache.newest(job)

    /**
     * One job whole: its notes, its exact prompt and the full reply. Asked
     * of the laptop, and its last page meanwhile; null when there never was one.
     */
    suspend fun openJob(job: DevJob): DevJobDetail? {
        val reply = api.detail(job.id)
        noteConnection(reply)
        if (reply is DevReply.Ok) cache.putDetail(reply.value, now())
        return cache.merged(job)
    }

    suspend fun cancel(job: DevJob): Boolean {
        val reply = api.cancel(job.id)
        noteConnection(reply)
        refresh(job.project)                               // the new state at once, either way
        return reply is DevReply.Ok
    }

    /** What deleting a finished job would do — and why not, when it cannot. */
    suspend fun deletePreview(job: DevJob): DevReply<DevDeletePreview> {
        val reply = api.deletePreview(job.id)
        noteConnection(reply)
        return when (reply) {
            is DevReply.Ok -> DevJobJson.parseDeletePreview(reply.value)?.let { DevReply.Ok(it) }
                ?: DevReply.Refused(200, UNEXPECTED)
            is DevReply.Refused -> reply
            is DevReply.Unreachable -> reply
        }
    }

    /** Deletes a finished job's record; with [revert], the laptop first puts its changes back. */
    suspend fun delete(job: DevJob, revert: Boolean): DevReply<DevDeleteResult> {
        val reply = api.delete(job.id, revert)
        noteConnection(reply)
        return when (reply) {
            is DevReply.Ok -> (try {
                DevJobJson.parseDeleteResult(JSONObject(reply.value))
            } catch (_: Exception) {
                null
            })?.also { cache.forget(it.deleted) }?.let { DevReply.Ok(it) } ?: DevReply.Refused(200, UNEXPECTED)
            is DevReply.Refused -> reply
            is DevReply.Unreachable -> reply
        }
    }

    /** What approving a finished job would do — and why not, when it cannot. */
    suspend fun approvePreview(job: DevJob): DevReply<DevApprovePreview> {
        val reply = api.approvePreview(job.id)
        noteConnection(reply)
        return when (reply) {
            is DevReply.Ok -> DevJobJson.parseApprovePreview(reply.value)?.let { DevReply.Ok(it) }
                ?: DevReply.Refused(200, UNEXPECTED)
            is DevReply.Refused -> reply
            is DevReply.Unreachable -> reply
        }
    }

    /**
     * Approves a finished job: the laptop commits its work and pushes it. The
     * answer is the commit job it queued — kept here at once, so its page
     * opens even if the laptop goes silent before the next history is read.
     * [note] goes to whoever writes the commit message; blank is none.
     */
    suspend fun approve(job: DevJob, note: String, appPackage: String): DevReply<DevJob> {
        val version = appPackage.takeIf { it.isNotBlank() }?.let(installedLabel)
        val reply = api.approve(job.id, approvalId(job.id), note.trim(), appPackage, version)
        noteConnection(reply)
        if (reply !is DevReply.Unreachable) approvalIds.remove(job.id)   // answered: a next approval is a new request
        return when (reply) {
            is DevReply.Ok -> (try {
                DevJobJson.parseJob(JSONObject(reply.value))
            } catch (_: Exception) {
                null
            })?.also { cache.putDetail(reply.value, now()) }?.let { DevReply.Ok(it) } ?: DevReply.Refused(200, UNEXPECTED)
            is DevReply.Refused -> reply
            is DevReply.Unreachable -> reply
        }
    }

    /**
     * The id of the next approval request for [jobId]. Kept for as long as
     * the laptop has not answered, so a tap that is not sure it landed is
     * the same request again — and the laptop answers with the commit job it
     * already made, rather than making a second one.
     */
    private fun approvalId(jobId: String) = approvalIds.getOrPut(jobId) { newId() }

    /** True when the laptop answered `dev/projects`. */
    suspend fun refreshProjects(): Boolean {
        val reply = api.projects()
        noteConnection(reply)
        val view = (reply as? DevReply.Ok)?.value?.let(DevJobJson::parseProjects) ?: return false
        cache.setProjects(view)
        return true
    }

    suspend fun link(packageName: String, project: String?, directory: String?): DevReply<DevProjectsView> {
        val reply = api.link(packageName, project, directory)
        noteConnection(reply)
        return viewed(reply)
    }

    suspend fun unlink(packageName: String): DevReply<DevProjectsView> {
        val reply = api.unlink(packageName)
        noteConnection(reply)
        return viewed(reply)
    }

    private fun viewed(reply: DevReply<String>): DevReply<DevProjectsView> = when (reply) {
        is DevReply.Ok -> {
            val view = DevJobJson.parseProjects(reply.value)
            if (view == null) DevReply.Refused(200, UNEXPECTED) else DevReply.Ok(view).also { cache.setProjects(view) }
        }
        is DevReply.Refused -> reply
        is DevReply.Unreachable -> reply
    }

    companion object {
        /** A draft being written this recently is resumed when the popup opens again. */
        const val RESUME_WINDOW_MS = 15 * 60_000L

        /** A taken item whose job never shows in the history (the laptop's was reset, say) is kept this long. */
        const val SENT_TTL_MS = 7 * 24 * 60 * 60_000L
        const val UNEXPECTED = "the laptop sent a reply this app does not understand"

        @Volatile
        private var instance: DevRepository? = null

        /**
         * The one repository per process. The popup can be opened by the
         * side key when no Tail activity is alive, so it cannot hang off
         * MainActivity; and the outbox must outlive any one popup.
         */
        fun get(context: Context): DevRepository = instance ?: synchronized(this) {
            instance ?: build(context.applicationContext).also { instance = it }
        }

        private fun build(context: Context): DevRepository {
            val prefs = DebugPreferences(context)
            prefs.cleanLegacyOnce(context)
            return DevRepository(
                store = DevItemStore(prefs.loadDevItems()) { prefs.saveDevItems(it) },
                cache = DevCache({ prefs.devCacheJson }, { prefs.devCacheJson = it }),
                api = DevJobClient(context),
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
                installedLabel = { packageName -> installedLabel(context, packageName) },
                ignored = DevIgnoreList(prefs.ignoredApps) { prefs.ignoredApps = it }
            )
        }

        /** `1.0, installed 2026-12-22 07:30` — tells the agent which build the phone runs. */
        private fun installedLabel(context: Context, packageName: String): String? = try {
            val info = context.packageManager.getPackageInfo(packageName, 0)
            val installed = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(info.lastUpdateTime))
            "${info.versionName}, installed $installed"
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: Exception) {
            null
        }
    }
}
