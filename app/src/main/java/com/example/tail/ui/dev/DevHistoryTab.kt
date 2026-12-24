package com.example.tail.ui.dev

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.data.debug.DevApprovalBadge
import com.example.tail.data.debug.DevApprovals
import com.example.tail.data.debug.DevConnection
import com.example.tail.data.debug.DevFormat
import com.example.tail.data.debug.DevJob
import com.example.tail.data.debug.DevJobJson
import com.example.tail.data.debug.DevJobState

/** The bridge's own title for a job: `[BUG] The watch icon`, or `↳ and the spacing` for a follow-up. */
private val TITLE_PREFIX = Regex("^(\\[[A-Za-z]+\\]\\s*|↳\\s*)")

/** A job's title without the bridge's decoration. A commit job's is "Commit and push approved work: …" around
 *  the title of the job it belongs to — that job, again, with its own chip. */
internal fun devPlainTitle(title: String): String =
    title.removePrefix(DevJobJson.APPROVAL_TITLE).replace(TITLE_PREFIX, "")

/**
 * The History tab: every job run for this project — on the laptop, on the
 * server — read while a machine is there and kept for when none is. What
 * is running comes first; the rest follows, newest first, each with its
 * follow-ups.
 */
@Composable
fun DevHistoryTab(vm: DevPopupViewModel) {
    val history by vm.history.collectAsState()
    val readAt by vm.historyReadAt.collectAsState()
    val connection by vm.connection.collectAsState()
    val known by vm.hostConnections.collectAsState()
    val busy by vm.busy.collectAsState()
    val bridgeReason by vm.bridgeReason.collectAsState()
    val projectInfo by vm.projectInfo.collectAsState()
    val now = devNow()

    val rows = remember(history) { DevHistory.rows(history).map { it.copy(job = vm.repo.newest(it.job)) } }
    val active = rows.filter { it.job.state.isActive || it.followUps.any { s -> s.state.isActive } }
    val finished = rows.filterNot { it in active }

    val offline = connection !is DevConnection.Reachable
    val readAtTime = readAt
    val header = when {
        readAtTime == null -> "Not read yet"
        // the pill's words for whichever machines are silent: "laptop offline", "laptop + server offline"
        offline -> "Last read ${DevFormat.ago(readAtTime, now)} · ${devPillLabel(connection, known).lowercase()}"
        else -> "Read ${DevFormat.ago(readAtTime, now)}"
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    header,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { vm.refresh() }, enabled = !busy) {
                    Icon(Icons.Default.Refresh, contentDescription = "Read again", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        bridgeReason?.let { reason -> item { DevBanner("Jobs cannot run right now: $reason", DevQueued) } }
        projectInfo?.takeIf { !it.available }?.let { project ->
            item { DevBanner(project.reason ?: "This project is not ready yet.", DevFailed) }
        }
        if (history.isEmpty()) {
            item {
                DevEmpty(
                    if (readAtTime == null) "Nothing read yet" else "No jobs yet",
                    if (readAtTime == null) {
                        "No machine has answered. When one does, the jobs it has run for this project show here."
                    } else {
                        "Describe a bug or feature under New and send it: the laptop fixes it, builds, and installs the result on this phone."
                    }
                )
            }
        }
        if (active.isNotEmpty()) {
            item { DevSection("Running & queued") }
            items(active, key = { it.job.id }) { row ->
                DevJobRow(row.job, now, onClick = { vm.openJob(row.job.id) })
                for (followUp in row.followUps) {
                    DevJobRow(followUp, now, nested = true, onClick = { vm.openJob(followUp.id) })
                }
            }
        }
        if (finished.isNotEmpty()) {
            item { DevSection("Finished") }
            items(finished, key = { it.job.id }) { row ->
                DevJobRow(row.job, now, onClick = { vm.openJob(row.job.id) })
                for (followUp in row.followUps) {
                    DevJobRow(followUp, now, nested = true, onClick = { vm.openJob(followUp.id) })
                }
            }
        }
    }
}

/** A job as a list shows it: its kind and state, its title, and the first lines of its reply. */
@Composable
internal fun DevJobRow(job: DevJob, now: Long, nested: Boolean = false, onClick: () -> Unit) {
    val state = job.state
    val created = DevFormat.parseIso(job.created)
    val finished = DevFormat.parseIso(job.finished)
    val whenText = when {
        state == DevJobState.RUNNING -> "running for ${DevFormat.elapsed(job.elapsedSec)}"
        finished != null -> "took ${DevFormat.elapsed(job.elapsedSec)} · ${DevFormat.ago(finished, now)}"
        else -> created?.let { DevFormat.ago(it, now) } ?: ""
    }
    val below = when (state) {
        DevJobState.RUNNING -> job.progressLast
        DevJobState.FAILED -> job.error
        else -> job.reply
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(start = if (nested) 18.dp else 2.dp, end = 2.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        if (nested) {
            Text("↳", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.size(6.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                devNoteTypeLabel(job.noteType)?.let {
                    DevChip(it, devNoteTypeColor(job.noteType))
                    Spacer(Modifier.size(6.dp))
                }
                DevChip(devStateLabel(state, job.position), devStateColor(state))
                // which machine ran it: the laptop's jobs and the server's share one history
                Spacer(Modifier.size(6.dp))
                DevChip(job.host.key, DevCancelled)
                // where its work stands, once an approval was filed: committed and pushed, or on its way
                DevApprovals.badge(job)?.let { badge ->
                    Spacer(Modifier.size(6.dp))
                    DevChip(if (badge == DevApprovalBadge.APPROVED) "Approved" else "Committing", DevApproved)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    whenText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Spacer(Modifier.size(4.dp))
            Text(
                devPlainTitle(job.title),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!below.isNullOrBlank()) {
                Spacer(Modifier.size(2.dp))
                Text(
                    below,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = if (state == DevJobState.RUNNING) FontFamily.Monospace else FontFamily.Default,
                    fontSize = if (state == DevJobState.RUNNING) 12.sp else 13.sp,
                    color = if (state == DevJobState.FAILED) DevFailed else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
}
