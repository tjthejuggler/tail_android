package com.example.tail.ui.dev

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.data.debug.OWN_PACKAGE
import com.example.tail.data.debug.DevFormat
import com.example.tail.data.debug.DevItemJson
import com.example.tail.data.debug.DevJob
import com.example.tail.data.debug.DevJobNote
import com.example.tail.data.debug.DevJobState
import com.example.tail.data.debug.ForegroundApps

/**
 * One job on its own: what was asked, what the laptop did about it, the
 * whole reply, the exact prompt the agent was given — and a way to tell
 * the agent what to change.
 */
@Composable
fun DevJobPage(vm: DevPopupViewModel, id: String) {
    val context = LocalContext.current
    val history by vm.history.collectAsState()
    val details by vm.repo.details.collectAsState()
    val busy by vm.busy.collectAsState()
    val follow by vm.followText.collectAsState()
    val now = devNow()

    val job = remember(history, details, id) { vm.jobKnown(id)?.let(vm.repo::newest) }
    val page = remember(history, details, id) { vm.jobKnown(id)?.let(vm::pageOf) }
    var showPrompt by remember { mutableStateOf(false) }
    var confirmCancel by remember { mutableStateOf(false) }
    val followFocus = remember { FocusRequester() }

    // "Try again" puts its words in the composer and brings the keyboard up to add to them
    LaunchedEffect(follow) {
        if (follow == DevPopupViewModel.TRY_AGAIN) runCatching { followFocus.requestFocus() }
    }

    Column(Modifier.fillMaxSize()) {
        DevSubHeader(
            title = if (job?.isFollowUp == true) "Follow-up" else "Job",
            subtitle = job?.let(::devJobSubtitle).orEmpty(),
            onBack = { vm.back() }
        ) {
            IconButton(onClick = { vm.refresh() }, enabled = !busy) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "Read again")
                }
            }
        }
        if (job == null) {
            DevEmpty("Not read yet", "The laptop has not said anything about this job. It will show here when the laptop is on.")
            return
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(devPlainTitle(job.title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.size(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val kind = job.noteType ?: page?.notes?.firstOrNull()?.type
                devNoteTypeLabel(kind)?.let { DevChip(it, devNoteTypeColor(kind)) }
                DevChip(devStateLabel(job.state, job.position), devStateColor(job.state))
            }
            Spacer(Modifier.size(6.dp))
            Text(
                listOf(
                    "asked ${DevFormat.ago(job.created, now)}",
                    job.started?.let { "started ${DevFormat.ago(it, now)}" },
                    DevFormat.parseIso(job.finished)?.let { "finished ${DevFormat.ago(it, now)}" }
                ).filterNotNull().filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            job.appPackage?.let { pkg ->
                val forApp = if (pkg == OWN_PACKAGE) "Tail" else ForegroundApps(context).label(pkg)
                Text(
                    "for $forApp" + (job.appVersion?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // ── live ──────────────────────────────────────────────────────────
            if (job.state == DevJobState.RUNNING) {
                Spacer(Modifier.size(12.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.size(6.dp))
                Text(
                    "Running for ${DevFormat.elapsed(job.elapsedSec)}" +
                        if (job.progressTools > 0) " · ${job.progressTools} steps" else "",
                    style = MaterialTheme.typography.bodySmall
                )
                job.progressLast?.let {
                    Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
            }
            if (job.cancelRequested) DevHint("Cancelling — waiting for the agent to stop.")

            Spacer(Modifier.size(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (job.state.isActive) {
                    if (!job.cancelRequested) {
                        OutlinedButton(
                            onClick = { confirmCancel = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DevFailed)
                        ) { Text("Cancel job") }
                    }
                } else {
                    Button(onClick = { vm.tryAgain() }) { Text("Try again") }
                }
            }

            // ── what was asked ────────────────────────────────────────────────
            DevSection("What was asked")
            val notes = page?.notes
            if (notes.isNullOrEmpty()) {
                Text("The full request is on the laptop; this is what the list knows of it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                for ((n, note) in notes.withIndex()) {
                    if (n > 0) Spacer(Modifier.size(8.dp))
                    DevNoteBlock(note)
                }
            }

            // ── result ────────────────────────────────────────────────────────
            val reply = job.reply
            if (!reply.isNullOrBlank()) {
                DevSection(if (job.state == DevJobState.FAILED) "What the agent said" else "Result")
                DevMarkdownText(reply)
                if (page == null) DevHint("First lines only — read this job with the laptop on for the rest.")
            }
            job.error?.takeIf { it.isNotBlank() }?.let { error ->
                DevSection("Error")
                DevMonoBlock(error, DevFailed)
            }
            if (reply.isNullOrBlank() && job.error.isNullOrBlank() && !job.state.isActive) {
                DevHint("No reply was written.")
            }

            page?.prompt?.takeIf { it.isNotBlank() }?.let { prompt ->
                Spacer(Modifier.size(6.dp))
                TextButton(onClick = { showPrompt = !showPrompt }) {
                    Text(if (showPrompt) "Hide the exact prompt" else "Show the exact prompt")
                }
                if (showPrompt) DevMonoBlock(prompt, MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // ── follow-ups ────────────────────────────────────────────────────
            DevSection("Follow-ups")
            val followUps = history.filter { it.parentId == id }.map(vm.repo::newest)
            if (followUps.isEmpty()) {
                DevHint("None yet. Send one below.")
            }
            for (followUp in followUps) {
                DevJobRow(followUp, now, nested = true, onClick = { vm.openJob(followUp.id) })
            }
            Spacer(Modifier.size(12.dp))
        }

        // ── the follow-up composer ───────────────────────────────────────────
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            OutlinedTextField(
                value = follow,
                onValueChange = { vm.followText.value = it.take(DevItemJson.MAX_TEXT) },
                modifier = Modifier.fillMaxWidth().focusRequester(followFocus),
                placeholder = { Text("Tell the agent what to change…") },
                minLines = 1,
                maxLines = 5,
                shape = RoundedCornerShape(14.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                DevHint(
                    when (job.state) {
                        DevJobState.RUNNING -> "Delivered when this run finishes."
                        DevJobState.QUEUED -> "Added to this job before it starts."
                        else -> "Continues this conversation: the agent keeps what it learned."
                    },
                    Modifier.weight(1f)
                )
                Spacer(Modifier.size(8.dp))
                Button(onClick = { vm.sendFollowUp(job) }, enabled = follow.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Follow up")
                }
            }
        }
    }

    if (confirmCancel) {
        DevConfirmDialog(
            title = "Cancel this job?",
            body = "The agent stops what it is doing. Work it has already written to the project stays as it left it.",
            confirmLabel = "Cancel job",
            onConfirm = { job?.let(vm::cancel) },
            onDismiss = { confirmCancel = false }
        )
    }
}

private fun devJobSubtitle(job: DevJob): String = when (job.state) {
    DevJobState.RUNNING -> "Running · ${DevFormat.elapsed(job.elapsedSec)}"
    DevJobState.QUEUED -> devStateLabel(DevJobState.QUEUED, job.position)
    DevJobState.DONE -> "Done in ${DevFormat.elapsed(job.elapsedSec)}"
    DevJobState.FAILED -> "Failed after ${DevFormat.elapsed(job.elapsedSec)}"
    DevJobState.CANCELLED -> "Cancelled"
}

/** One note a job was filed with: its kind, its words, and where the user was. */
@Composable
internal fun DevNoteBlock(note: DevJobNote) {
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DevChip(note.type.lowercase().replaceFirstChar { it.uppercase() }, devNoteTypeColor(note.type))
                note.added?.let { DevFormat.parseIso(it) }?.let { added ->
                    Spacer(Modifier.size(8.dp))
                    Text("added before the job started", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.size(4.dp))
            Text(note.text, style = MaterialTheme.typography.bodyMedium)
            val where = listOf(note.screenLabel, note.sourceFile).filter { it.isNotBlank() }.joinToString(" · ")
            if (where.isNotBlank()) {
                Text(where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Text to be read exactly as written: an error, the agent's prompt. Selectable. */
@Composable
internal fun DevMonoBlock(text: String, tint: androidx.compose.ui.graphics.Color) {
    Surface(color = tint.copy(alpha = 0.10f), shape = RoundedCornerShape(8.dp)) {
        SelectionContainer {
            Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(10.dp))
        }
    }
}
