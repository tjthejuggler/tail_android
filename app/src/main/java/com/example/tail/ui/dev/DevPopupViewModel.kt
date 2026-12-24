package com.example.tail.ui.dev

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.tail.data.debug.OWN_PACKAGE
import com.example.tail.data.debug.DevCandidate
import com.example.tail.data.debug.DevConnection
import com.example.tail.data.debug.DevHost
import com.example.tail.data.debug.DevApprovePreview
import com.example.tail.data.debug.DevDeletePreview
import com.example.tail.data.debug.DevFormat
import com.example.tail.data.debug.DevItem
import com.example.tail.data.debug.DevItemStatus
import com.example.tail.data.debug.DevItemType
import com.example.tail.data.debug.DevJob
import com.example.tail.data.debug.DevJobDetail
import com.example.tail.data.debug.DevJobState
import com.example.tail.data.debug.DevProject
import com.example.tail.data.debug.DevReply
import com.example.tail.data.debug.DevRepository
import com.example.tail.data.debug.DevScreen
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Why the popup opened: the app that was in front, and where in it. */
data class DevStart(
    val packageName: String,
    /** A sister app's activity that was showing. */
    val activityClass: String?,
    /** Tail's own screen, when the popup was opened inside Tail. */
    val route: String?
) {
    val isTail: Boolean get() = packageName == OWN_PACKAGE

    /** Where the user was, as a note records it. */
    val screen: DevScreen get() = if (isTail) DevScreen.forRoute(route) else DevScreen.forActivity(activityClass)
}

enum class DevTab(val label: String) { NEW("New"), SAVED("Saved"), HISTORY("History") }

/** Where the popup is: a tab, one job, or an item open in the editor. */
sealed class DevPage {
    data class Tabs(val tab: DevTab = DevTab.NEW) : DevPage()
    data class Job(val id: String) : DevPage()
    data class Editor(val id: String) : DevPage()
}

/**
 * Everything the dev popup shows and does, for one app. The screen has no
 * state of its own that outlives a recomposition: what is typed is in the
 * repository the moment it is typed.
 *
 * Which project the app builds from is the bridges' answer ([project]);
 * until there is one the popup is the "which project is this?" screen.
 *
 * Jobs run on the laptop or on the server ([DevHost]). Whatever is said
 * about a job names the machine it is on; what is said about new work
 * names whichever machines take it (DevHostText.kt).
 */
class DevPopupViewModel(val repo: DevRepository, val start: DevStart) : ViewModel() {

    private val _page = MutableStateFlow<DevPage>(DevPage.Tabs())
    val page: StateFlow<DevPage> = _page.asStateFlow()

    /** Null until a bridge says which project this app builds from. Tail needs none for that. */
    val project: StateFlow<String?> = repo.projects
        .map { it.projectFor(start.packageName)?.name }
        .stateIn(viewModelScope, SharingStarted.Eagerly, repo.projects.value.projectFor(start.packageName)?.name)

    /** This project's items, most recently changed first. */
    val items: StateFlow<List<DevItem>> = combine(repo.items, project) { all, name ->
        if (name == null) emptyList() else all.filter { it.project == name }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val history: StateFlow<List<DevJob>> = combine(repo.jobs, project) { byProject, name ->
        byProject[name] ?: emptyList()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val projectInfo: StateFlow<DevProject?> = combine(repo.projects, project) { view, name ->
        name?.let { view.project(it) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Why no machine can take jobs at all, when they have said so. */
    val bridgeReason: StateFlow<String?> = repo.projects.map { it.bridgeReason }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** When this project's history was last read, from whichever host read it most recently. */
    val historyReadAt: StateFlow<Long?> = combine(repo.cache.fetchedAt, project) { at, name ->
        name?.let { at[it] }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val connection: StateFlow<DevConnection> get() = repo.connection

    /** What each host last said — the pill names the ones that are there. */
    val hostConnections: StateFlow<Map<DevHost, DevConnection>> get() = repo.connections

    // ── the composer ──────────────────────────────────────────────────────────

    private val draftId = MutableStateFlow<String?>(null)

    /** The item the New tab is writing — a draft, kept as it is typed. Null until the tab opens one. */
    val draft: StateFlow<DevItem?> = combine(repo.items, draftId) { all, id ->
        id?.let { item -> all.firstOrNull { it.id == item } }?.takeIf { it.status == DevItemStatus.DRAFT }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun openDraft() {
        if (draftId.value != null) return
        val name = project.value ?: return
        draftId.value = repo.openDraft(name, start.screen, start.packageName).id
    }

    fun editDraft(text: String, type: DevItemType) {
        draftId.value?.let { repo.edit(it, text, type) }
    }

    fun sendDraft() {
        val id = draftId.value ?: return
        if (!repo.send(id)) return                      // nothing in it
        val name = project.value ?: return
        draftId.value = null
        openDraft()                                     // a fresh one for the next thing to say
        waitingFor(name)
    }

    /** Said when something was sent and no host is there: which machines it waits for. */
    private fun waitingFor(project: String) {
        if (connection.value is DevConnection.Reachable) return
        viewModelScope.launch { message(devWaiting(repo.offeredTo(project))) }   // Settings decide: asked off the main thread
    }

    // ── the editor ────────────────────────────────────────────────────────────

    /** The item open in the editor, or null when there is none (or it is gone). */
    val editing: StateFlow<DevItem?> = combine(repo.items, _page) { all, page ->
        (page as? DevPage.Editor)?.id?.let { id -> all.firstOrNull { it.id == id } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Opens a saved or waiting item. While it is open it is not sent. */
    fun openEditor(id: String) {
        repo.hold(id, true)
        _page.value = DevPage.Editor(id)
    }

    fun editEdited(text: String, type: DevItemType) {
        (page.value as? DevPage.Editor)?.id?.let { repo.edit(it, text, type) }
    }

    fun sendEdited() {
        val id = (page.value as? DevPage.Editor)?.id ?: return
        if (repo.send(id)) closeEditor()                // send() has released it; out now with what is in it
    }

    fun unsubmitEdited() {
        (page.value as? DevPage.Editor)?.id?.let { repo.unsubmit(it) }
        closeEditor()
    }

    fun deleteEdited() {
        (page.value as? DevPage.Editor)?.id?.let { repo.delete(it) }
        closeEditor()
    }

    /** Sends a saved, waiting or refused item as it stands — from a list row. */
    fun sendItem(id: String) {
        val project = repo.store[id]?.project ?: return
        if (repo.send(id)) waitingFor(project)
    }

    /** Keeps an item as it is without sending it — from a list row. */
    fun unsubmitItem(id: String) {
        repo.unsubmit(id)
        message("Kept as saved — it goes out only when you send it")
    }

    fun deleteItem(id: String) = repo.delete(id)

    /**
     * Leaves the editor. A waiting item is sent with what was left in it —
     * closing is "done changing this" — unless it was emptied, deleted or
     * unsubmitted on the way out.
     */
    fun closeEditor(sendIfWaiting: Boolean = false) {
        val id = (page.value as? DevPage.Editor)?.id ?: return
        val item = repo.store[id]
        if (item != null) {
            if (item.isBlank && item.status == DevItemStatus.DRAFT) repo.delete(id)
            else if (sendIfWaiting && item.status == DevItemStatus.PENDING) repo.send(id)
        }
        repo.hold(id, false)
        _page.value = DevPage.Tabs(DevTab.SAVED)
    }

    // ── tabs and pages ────────────────────────────────────────────────────────

    fun show(tab: DevTab) {
        _page.value = DevPage.Tabs(tab)
    }

    fun openJob(id: String) {
        _page.value = DevPage.Job(id)
        viewModelScope.launch { jobKnown(id)?.let { repo.openJob(it) } }
    }

    /** Back from a page. False at the top level: the popup closes. */
    fun back(): Boolean = when (val page = _page.value) {
        is DevPage.Tabs -> if (page.tab != DevTab.NEW) {
            _page.value = DevPage.Tabs()
            true
        } else false
        is DevPage.Job -> {
            _page.value = DevPage.Tabs(DevTab.HISTORY)
            true
        }
        is DevPage.Editor -> {
            closeEditor(sendIfWaiting = true)
            true
        }
    }

    /** The job as the list or its page last showed it; a placeholder when only its id is known. */
    fun jobKnown(id: String): DevJob? = history.value.firstOrNull { it.id == id }
        ?: repo.details.value[id]?.job
        ?: items.value.firstOrNull { it.jobId == id }?.let {
            DevJob(id = id, project = it.project, title = DevFormat.oneLine(it.text, 80), state = DevJobState.QUEUED, host = it.host)
        }

    /** Everything known about a job beyond its list line; null if its host was never asked. */
    fun pageOf(job: DevJob): DevJobDetail? = repo.cache.merged(job)

    fun cancel(job: DevJob) = whileBusy {
        if (repo.cancel(job)) message("Asked ${job.host.named()} to cancel it") else message(devSilent(job.host, null))
    }

    /** What is typed in a job's follow-up box. */
    val followText = MutableStateFlow("")

    fun sendFollowUp(job: DevJob) {
        val text = followText.value.trim()
        if (text.isEmpty() || repo.followUp(job, text, start.screen) == null) return
        followText.value = ""
        message(
            when (job.state) {
                DevJobState.RUNNING -> "Queued — delivered when this run finishes"
                DevJobState.QUEUED -> "Added to the job before it starts"
                // a follow-up waits for its job's machine alone: the other one cannot take it
                else -> if (repo.reachable(job.host)) "" else devWaiting(listOf(job.host))
            }
        )
    }

    // ── deleting a job ────────────────────────────────────────────────────────

    /** What the job's host said deleting it would do; null until it answered. */
    val deletePreview = MutableStateFlow<Pair<String, DevDeletePreview>?>(null)

    /** Asks the job's host what deleting [job] would do, for the dialog to show before anything goes. */
    fun askDelete(job: DevJob) = whileBusy {
        deletePreview.value = null
        when (val reply = repo.deletePreview(job)) {
            is DevReply.Ok -> deletePreview.value = job.id to reply.value
            is DevReply.Refused -> message(devSaidNo(job.host, reply.detail))
            is DevReply.Unreachable -> message(devSilent(job.host, reply.reason))
        }
    }

    /** Deletes the job's record — and its changes first, when [revert] was chosen. */
    fun deleteJob(job: DevJob, revert: Boolean) = whileBusy {
        when (val reply = repo.delete(job, revert)) {
            is DevReply.Ok -> {
                deletePreview.value = null
                if (_page.value is DevPage.Job && (_page.value as DevPage.Job).id == job.id) show(DevTab.HISTORY)
                val undone = reply.value.reverted
                message(
                    if (revert && undone == 0) "Deleted — there was nothing to revert"
                    else if (undone != null) "Deleted, and $undone file${if (undone == 1) "" else "s"} put back"
                    else "Deleted"
                )
                refreshOnce()
            }
            is DevReply.Refused -> message(devSaidNo(job.host, reply.detail))
            is DevReply.Unreachable -> message(devSilent(job.host, reply.reason))
        }
    }

    /** Puts the words in the composer; the user sends, and can add what went wrong first. */
    fun tryAgain() {
        followText.value = TRY_AGAIN
    }

    // ── approving a job ───────────────────────────────────────────────────────

    /** What the job's host said approving it would do; null until it answered. */
    val approvePreview = MutableStateFlow<Pair<String, DevApprovePreview>?>(null)

    /** Asks the job's host what approving [job] would do, for the dialog to show before anything is committed. */
    fun askApprove(job: DevJob) = whileBusy {
        approvePreview.value = null
        when (val reply = repo.approvePreview(job)) {
            is DevReply.Ok -> approvePreview.value = job.id to reply.value
            is DevReply.Refused -> message(devSaidNo(job.host, reply.detail))
            is DevReply.Unreachable -> message(devSilent(job.host, reply.reason))
        }
    }

    /** Approves the job: the machine it is on commits its work and pushes it. */
    fun approveJob(job: DevJob, note: String) = whileBusy {
        when (val reply = repo.approve(job, note, start.packageName)) {
            is DevReply.Ok -> {
                approvePreview.value = null
                message("Approved — ${job.host.named()} is committing and pushing it")
                refreshOnce()                                  // the commit job shows under this one at once
            }
            is DevReply.Refused -> message(devSaidNo(job.host, reply.detail))
            is DevReply.Unreachable -> message(devSilent(job.host, reply.reason))
        }
    }

    // ── linking an app to a project ───────────────────────────────────────────

    /** Unregistered projects, wherever they are, the one that declares this app's application id first. */
    val candidates: StateFlow<List<DevCandidate>> = repo.projects.map { it.suggestionsFor(start.packageName) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Registered projects this app is not yet an app of. */
    val otherProjects: StateFlow<List<DevProject>> = repo.projects.map { view ->
        view.projects.filter { start.packageName !in it.packages }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun linkTo(candidate: DevCandidate) = link(candidate.host) { repo.link(start.packageName, null, candidate.directory) }

    /** A registered project is linked wherever it is; [host] is null: no one machine is spoken for. */
    fun linkTo(name: String) = link(null) { repo.link(start.packageName, name, null) }

    private fun link(host: DevHost?, request: suspend () -> DevReply<*>) = whileBusy {
        when (val reply = request()) {
            is DevReply.Ok -> message("Linked to ${project.value ?: "a project"}")
            is DevReply.Refused -> message(host?.let { devSaidNo(it, reply.detail) } ?: "Not linked: ${reply.detail}")
            is DevReply.Unreachable -> message(host?.let { devSilent(it, reply.reason) } ?: "Not linked: ${reply.reason}")
        }
    }

    fun notMyApp() {
        repo.ignored.add(start.packageName)
        message("The side key opens Quick Capture here from now on")
    }

    /** If every host was silent or said no last time, this gives them another chance. */
    fun refresh() = whileBusy { refreshOnce() }

    // ── the hosts ──────────────────────────────────────────────────────────────

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages

    init {
        viewModelScope.launch { repo.notices.collect { message(it) } }
        // an item left waiting the last time the popup was open: its turn is now
        repo.nudge()
        viewModelScope.launch {
            while (isActive) {
                val answered = refreshOnce()
                val watching = history.value.any { it.state.isActive } ||
                    items.value.any { it.status == DevItemStatus.SENT } || _page.value is DevPage.Job
                delay(
                    when {
                        !answered -> POLL_SILENT_MS                 // every host is off: ask again, gently
                        watching -> POLL_MS                         // a job is running: follow it
                        else -> POLL_IDLE_MS
                    }
                )
            }
        }
        // an item open in the editor that disappears from under it (deleted elsewhere)
        viewModelScope.launch {
            combine(repo.items, _page) { all, page ->
                (page as? DevPage.Editor)?.id?.let { id -> all.none { it.id == id } } ?: false
            }.collect { gone -> if (gone) closeEditor() }
        }
    }

    /** Reads what the hosts have for this app. True when one answered at all. */
    private suspend fun refreshOnce(): Boolean {
        val projects = repo.refreshProjects()
        val name = project.value ?: return projects
        val history = repo.refresh(name)
        (_page.value as? DevPage.Job)?.let { open -> jobKnown(open.id)?.let { repo.openJob(it) } }
        return history || projects
    }

    private fun whileBusy(block: suspend () -> Unit) {
        viewModelScope.launch {
            if (_busy.value) return@launch
            _busy.value = true
            try {
                block()
            } finally {
                _busy.value = false
            }
        }
    }

    /** A line for the popup's snackbar, from anywhere. */
    fun announce(text: String) = message(text)

    private fun message(text: String) {
        if (text.isNotBlank()) _messages.tryEmit(text)
    }

    companion object {
        /** While a job is queued or running: how often its state is read again. */
        const val POLL_MS = 4_000L
        const val POLL_IDLE_MS = 30_000L
        const val POLL_SILENT_MS = 15_000L

        const val TRY_AGAIN =
            "That didn't work. Please try it again, taking a different approach this time, " +
                "and say what went wrong the first time."
    }
}

class DevPopupViewModelFactory(private val repo: DevRepository, private val start: DevStart) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = DevPopupViewModel(repo, start) as T
}
