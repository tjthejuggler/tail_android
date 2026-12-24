package com.example.tail.ui.dev

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.data.debug.DevApproveFile
import com.example.tail.data.debug.DevApprovePreview
import com.example.tail.data.debug.DevCommit
import com.example.tail.data.debug.DevApprovalStand
import com.example.tail.data.debug.DevFormat
import com.example.tail.data.debug.DevHost
import com.example.tail.data.debug.DevItemJson
import com.example.tail.data.debug.DevJob

/**
 * Approving a job from its page: the line that says where its work stands,
 * what its host says will be committed and pushed before anything is, and
 * what git reported once an approval ran. Which is which is decided by
 * `DevApprovals` (core-data) — this file is only how it reads. The
 * machine is always the job's ([DevJob.host]): the same words for the
 * server as for the laptop, with its own name.
 */

private const val FILES_SHOWN = 12
private const val PATHS_SHOWN = 40

private fun plural(count: Int, what: String) = "$count $what${if (count == 1) "" else "s"}"
private fun String.capital() = replaceFirstChar { it.uppercase() }

private fun oneLine(text: String, max: Int = 240) = text.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() }?.take(max)

/** Why an approval that did not land did not: the first line of its error, or how it ended. */
internal fun devWhyStopped(job: DevJob): String =
    job.error?.let { oneLine(it) } ?: "it was ${devStateLabel(job.state).lowercase()}"

/** Where an approval sends the work: the branch's upstream, the remote it would go to as a new branch, or nowhere. */
internal fun devTarget(plan: DevApprovePreview): String? =
    plan.upstream ?: plan.remote?.let { remote -> plan.branch?.let { "$remote/$it" } }

/** One file of the preview as a line: git's status letter, the path, and the lines added and removed. */
internal fun devFileLine(file: DevApproveFile): String =
    "${file.status}  ${file.path}" +
        (if (file.status != "D" && (file.add > 0 || file.del > 0)) "  +${file.add} −${file.del}" else "")

/** What approving asks for, in a sentence — null when it cannot, which the reason explains instead. */
internal fun devApproveSummary(plan: DevApprovePreview, host: DevHost = DevHost.LAPTOP): String? {
    val target = devTarget(plan)
    val unpushed = plan.unpushed ?: 0
    val made = if (unpushed > 0) ", with ${plural(unpushed, "commit")} already made" else ""
    return when {
        plan.pushOnly -> when (target) {
            // committed by hand on a project without a remote: approving only records it
            null -> "Nothing new to commit — the work is only marked approved."
            else -> "Nothing new to commit. ${plural(unpushed, "commit").capital()} " +
                (if (unpushed == 1) "is" else "are") + " pushed to $target."
        }
        target == null -> "${plural(plan.pending, "file").capital()} " +
            (if (plan.pending == 1) "is" else "are") + " committed on ${plan.branch ?: "the branch"}. " +
            "The project has no remote, so the work stays on ${host.named()}."
        else -> "${plural(plan.pending, "file").capital()} " +
            (if (plan.pending == 1) "is" else "are") + " committed and pushed to $target$made."
    }
}

/** Where an approved job's work stands: the commit it is in, and whether the remote has it. */
internal fun devApprovedLine(sha: String?, commit: DevCommit?, host: DevHost = DevHost.LAPTOP): String {
    val after = when {
        commit == null -> ""                                   // its record is gone: the sha is what is known
        // a run that only pushed commits made earlier — or found nothing left — still names the commit
        commit.pushed == true -> " · " + (if (commit.newCommits == 0) "on " else "pushed to ") +
            (commit.upstream ?: "the remote")
        commit.pushed == false -> " · the remote does not have it"
        else -> " · on ${host.named()} only"
    }
    return "Approved — commit ${sha ?: "made"}$after"
}

/** Under a job's actions: where its work stands, once that is more than "not yet". */
@Composable
internal fun DevApprovalLine(stand: DevApprovalStand, commitJob: DevJob?, host: DevHost) {
    when (stand) {
        is DevApprovalStand.Approved -> {
            val pushed = commitJob?.commit?.pushed
            DevBanner(
                devApprovedLine(stand.approval.sha, commitJob?.commit, host),
                if (pushed == false) DevFailed else DevApproved
            )
        }
        is DevApprovalStand.Committing -> DevBanner(
            "Approved — committing and pushing on ${host.named()}" + (stand.job.progressLast?.let { " · $it" } ?: "…"),
            DevApproved
        )
        is DevApprovalStand.Stopped -> DevBanner("The approval did not land: ${devWhyStopped(stand.job)}", DevFailed)
        DevApprovalStand.NoSnapshot -> DevHint(
            "This job ran without a pre-job snapshot, so its changes cannot be told from your own uncommitted " +
                "work — commit them on ${host.named()}."
        )
        DevApprovalStand.Ready, DevApprovalStand.None -> Unit
    }
}

/** On a commit job's page: what git said once the run was over — read by the bridge, not reported by the agent. */
@Composable
internal fun DevCommitReport(job: DevJob, history: List<DevJob>) {
    DevSection("What git reported")
    val commit = job.commit
    if (commit == null) {
        DevHint(if (job.state.isActive) "Nothing yet — the run is still going." else "Nothing could be read from git afterwards.")
        return
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        when {
            commit.sha == null && commit.staged.isEmpty() -> "No commit was made."
            commit.sha == null -> "No commit was made — ${plural(commit.staged.size, "file")} left staged in the index."
            else -> "${plural(commit.newCommits, "commit")} on ${commit.branch ?: "the branch"}: ${commit.sha}" +
                (commit.subject?.let { " — $it" } ?: "")
        },
        style = MaterialTheme.typography.bodyMedium
    )
    Text(
        when (commit.pushed) {
            true -> "Pushed to ${commit.upstream ?: "the remote"}."
            false -> "Not on the remote" + (commit.upstream?.let { " — $it does not have it" } ?: "") + "."
            null -> "Not pushed from here."
        },
        style = MaterialTheme.typography.bodySmall,
        color = if (commit.pushed == false) DevFailed else muted
    )
    // the jobs it speaks for; one whose record was deleted since is simply left out
    val covered = job.approves.mapNotNull { id ->
        history.firstOrNull { it.id == id }?.let { DevFormat.oneLine(devPlainTitle(it.title), 60) }
    }
    if (covered.isNotEmpty()) Text("Commits the work of: ${covered.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, color = muted)
    if (commit.extra.isNotEmpty()) PathList("Files outside the approved work went in too — check them on ${job.host.named()}:", commit.extra)
    if (commit.sha == null && commit.staged.isNotEmpty()) PathList("Left staged, waiting for a commit:", commit.staged)
}

/** Asks before anything is committed: what will be, where it goes — and why not, when it cannot be done. */
@Composable
internal fun DevApproveDialog(vm: DevPopupViewModel, job: DevJob, preview: DevApprovePreview?, busy: Boolean, onDismiss: () -> Unit) {
    var note by remember(job.id) { mutableStateOf("") }
    val plan = preview?.takeIf { it.canApprove }
    DevConfirmDialog(
        title = "Approve this work?",
        body = when {
            preview == null -> if (busy) "Asking ${job.host.named()} what this would do…" else devSilent(job.host, null)
            plan == null -> "Not now: ${preview.reason}"
            else -> devApproveSummary(plan, job.host).orEmpty()
        },
        confirmLabel = "Approve",
        confirmColor = DevApproved,
        dismissLabel = "Not yet",
        onConfirm = { plan?.let { vm.approveJob(job, note) } },
        onDismiss = onDismiss,
        extra = plan?.let { p ->
            {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val muted = MaterialTheme.colorScheme.onSurfaceVariant
                    // an approval speaks for every job of the project not approved yet
                    val others = p.jobs.filter { it.id != job.id }
                    if (others.isNotEmpty()) {
                        Text(
                            "Together with the work of " + others.joinToString(", ") { "“${DevFormat.oneLine(devPlainTitle(it.title), 60)}”" },
                            style = MaterialTheme.typography.bodySmall,
                            color = muted
                        )
                    }
                    for (warning in p.warnings) {
                        Spacer(Modifier.size(4.dp))
                        Text(warning, style = MaterialTheme.typography.bodySmall, color = DevQueued)
                    }
                    if (p.files.isNotEmpty()) {
                        Spacer(Modifier.size(8.dp))
                        SelectionContainer {
                            Text(
                                (p.files.take(FILES_SHOWN).map(::devFileLine) +
                                    if (p.pending > FILES_SHOWN) listOf("… and ${p.pending - FILES_SHOWN} more") else emptyList())
                                    .joinToString("\n"),
                                fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp,
                                color = muted,
                                modifier = Modifier.padding(start = 12.dp)
                            )
                        }
                    }
                    Spacer(Modifier.size(8.dp))
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(DevItemJson.MAX_TEXT) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("A note for the commit message (optional)") },
                        minLines = 1,
                        maxLines = 3
                    )
                }
            }
        }
    )
}

@Composable
private fun PathList(label: String, paths: List<String>) {
    Spacer(Modifier.size(4.dp))
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(label, style = MaterialTheme.typography.bodySmall, color = muted)
    SelectionContainer {
        Text(
            (paths.take(PATHS_SHOWN) + if (paths.size > PATHS_SHOWN) listOf("… and ${paths.size - PATHS_SHOWN} more") else emptyList())
                .joinToString("\n"),
            fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp,
            color = muted,
            modifier = Modifier.padding(start = 12.dp, top = 2.dp)
        )
    }
}
