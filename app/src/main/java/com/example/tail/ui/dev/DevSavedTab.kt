package com.example.tail.ui.dev

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.tail.data.debug.DevFormat
import com.example.tail.data.debug.DevItem
import com.example.tail.data.debug.DevItemStatus

/**
 * The Saved tab: everything that is still this phone's to show — drafts kept
 * for later, items waiting for a machine to take them, items one refused,
 * and items one has just taken. An item leaves this list when its job shows
 * up under History.
 */
@Composable
fun DevSavedTab(vm: DevPopupViewModel) {
    val items by vm.items.collectAsState()
    val draft by vm.draft.collectAsState()
    val now = devNow()
    var deleting by remember { mutableStateOf<DevItem?>(null) }

    val refused = items.filter { it.status == DevItemStatus.REFUSED }
    val waiting = items.filter { it.status == DevItemStatus.PENDING }
    val filed = items.filter { it.status == DevItemStatus.SENT }
    // the one in the composer is "being written", not "kept for later"
    val saved = items.filter { it.status == DevItemStatus.DRAFT && !it.isBlank && it.id != draft?.id }

    if (refused.isEmpty() && waiting.isEmpty() && filed.isEmpty() && saved.isEmpty()) {
        DevEmpty(
            "Nothing saved",
            "Whatever you type under New is kept as you type. Send it when you like — if nothing answers, it waits here."
        )
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)
    ) {
        if (refused.isNotEmpty()) {
            item { DevSection("Needs a look") }
            items(refused, key = { it.id }) { item ->
                DevItemRow(item, now, onOpen = { vm.openEditor(item.id) }) {
                    DevRowAction("Retry") { vm.sendItem(item.id) }
                    DevRowAction("Keep as saved") { vm.unsubmitItem(item.id) }
                    DevRowAction("Delete", danger = true) { deleting = item }
                }
            }
        }
        if (waiting.isNotEmpty()) {
            item { DevSection("Waiting") }
            items(waiting, key = { it.id }) { item ->
                DevItemRow(item, now, onOpen = { vm.openEditor(item.id) }) {
                    DevRowAction("Unsubmit") { vm.unsubmitItem(item.id) }
                    DevRowAction("Delete", danger = true) { deleting = item }
                }
            }
        }
        if (filed.isNotEmpty()) {
            item { DevSection("Taken as jobs") }
            items(filed, key = { it.id }) { item ->
                val view: () -> Unit = { item.jobId?.let(vm::openJob) }
                DevItemRow(item, now, onOpen = view) { DevRowAction("View job", onClick = view) }
            }
        }
        if (saved.isNotEmpty()) {
            item { DevSection("Saved for later") }
            items(saved, key = { it.id }) { item ->
                DevItemRow(item, now, onOpen = { vm.openEditor(item.id) }) {
                    DevRowAction("Send") { vm.sendItem(item.id) }
                    DevRowAction("Delete", danger = true) { deleting = item }
                }
            }
        }
    }

    deleting?.let { item ->
        DevConfirmDialog(
            title = if (item.isFollowUp) "Delete this follow-up?" else "Delete this note?",
            body = "“${DevFormat.oneLine(item.text, 90)}” will be gone for good.",
            confirmLabel = "Delete",
            onConfirm = { vm.repo.delete(item.id) },
            onDismiss = { deleting = null }
        )
    }
}

/** An item as the Saved tab lists it: what it is, how far it got, and what can be done about it. */
@Composable
internal fun DevItemRow(item: DevItem, now: Long, onOpen: () -> Unit, actions: @Composable RowScope.() -> Unit) {
    val (stateLabel, stateColor) = when (item.status) {
        DevItemStatus.PENDING -> "Waiting" to DevQueued
        DevItemStatus.REFUSED -> "Refused" to DevFailed
        DevItemStatus.SENT -> "Filed" to DevDone
        DevItemStatus.DRAFT -> "Saved" to DevCancelled
    }
    val retryIn = if (item.status == DevItemStatus.PENDING && item.retryAt > now) {
        " · retrying in ${DevFormat.until(item.retryAt, now)}"
    } else ""

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = !item.isBlank, onClick = onOpen)
            .padding(vertical = 10.dp, horizontal = 2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.isFollowUp) DevChip("Follow-up", DevNote) else DevChip(item.type.label, devItemTypeColor(item.type))
            Spacer(Modifier.size(8.dp))
            Text(
                "$stateLabel$retryIn",
                color = stateColor,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f)
            )
            Text(
                DevFormat.ago(item.updatedAt, now),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.size(5.dp))
        Text(item.text, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        when (item.status) {
            DevItemStatus.REFUSED -> DevHint("The ${item.host.title} said: ${item.lastError ?: "no reason given"}")
            DevItemStatus.PENDING -> item.lastError?.let { DevHint(it) }
            DevItemStatus.SENT -> DevHint("Taken as a job by ${item.host.named()}. It leaves this list once that job shows under History.")
            DevItemStatus.DRAFT -> Unit
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onOpen, enabled = !item.isBlank) { Text("Open") }
            actions()
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
}

/** One small text button in a row's action line. */
@Composable
internal fun DevRowAction(label: String, danger: Boolean = false, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(label, color = if (danger) DevFailed else MaterialTheme.colorScheme.primary)
    }
}
