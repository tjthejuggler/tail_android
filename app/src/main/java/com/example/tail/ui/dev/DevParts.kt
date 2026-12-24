package com.example.tail.ui.dev

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.tail.data.debug.DevConnection
import com.example.tail.data.debug.DevHost
import com.example.tail.data.debug.DevItemType
import com.example.tail.data.debug.DevJobState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow

// ── what the colors mean ─────────────────────────────────────────────────────

// The dev tools' own palette, as the debug bubble always had it: one colour per idea.
internal val DevBug = Color(0xFFEF5350)
internal val DevApproved = Color(0xFFBA68C8)       // work approved from the phone, and the commit job that lands it
internal val DevFeature = Color(0xFF66BB6A)
internal val DevNote = Color(0xFF4DD0E1)
internal val DevQueued = Color(0xFFFFB74D)
internal val DevRunning = Color(0xFF64B5F6)
internal val DevDone = Color(0xFF81C784)
internal val DevFailed = Color(0xFFEF5350)
internal val DevCancelled = Color(0xFF90A4AE)

fun devItemTypeColor(type: DevItemType): Color = when (type) {
    DevItemType.BUG -> DevBug
    DevItemType.FEATURE -> DevFeature
    DevItemType.NOTE -> DevNote
}

/** `bug`, `feature`, `followup`, `approval` as the bridge spells them. */
fun devNoteTypeLabel(type: String?): String? = when (type?.lowercase()) {
    "bug" -> "Bug"
    "feature" -> "Feature"
    "followup", "note" -> "Follow-up"
    "approval" -> "Approval"
    else -> null
}

fun devNoteTypeColor(type: String?): Color = when (type?.lowercase()) {
    "bug" -> DevBug
    "feature" -> DevFeature
    "approval" -> DevApproved
    else -> DevNote
}

fun devStateColor(state: DevJobState): Color = when (state) {
    DevJobState.QUEUED -> DevQueued
    DevJobState.RUNNING -> DevRunning
    DevJobState.DONE -> DevDone
    DevJobState.FAILED -> DevFailed
    DevJobState.CANCELLED -> DevCancelled
}

/** `Queued · 2 ahead`, `Queued · next`, `Running`, `Done`, `Failed`, `Cancelled`. */
fun devStateLabel(state: DevJobState, position: Int = 0): String = when (state) {
    DevJobState.QUEUED -> if (position > 0) "Queued · $position ahead" else "Queued · next"
    DevJobState.RUNNING -> "Running"
    DevJobState.DONE -> "Done"
    DevJobState.FAILED -> "Failed"
    DevJobState.CANCELLED -> "Cancelled"
}

// ── small parts ──────────────────────────────────────────────────────────────

/** A short coloured label: a note's type, a job's state. */
@Composable
fun DevChip(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    )
}

/** Bug or Feature, to pick from: the chosen one filled, the other outlined. */
@Composable
fun DevTypePicker(selected: DevItemType?, onSelect: (DevItemType) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (type in listOf(DevItemType.BUG, DevItemType.FEATURE)) {
            val on = type == selected
            val color = devItemTypeColor(type)
            Surface(
                shape = RoundedCornerShape(50),
                color = if (on) color.copy(alpha = 0.22f) else Color.Transparent,
                border = androidx.compose.foundation.BorderStroke(1.dp, if (on) color else color.copy(alpha = 0.35f)),
                modifier = Modifier.clickable { onSelect(type) }
            ) {
                Text(
                    type.label,
                    color = if (on) color else color.copy(alpha = 0.7f),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }
    }
}

/** Whether the machines that run jobs are there, in one glance: a dot and a few words. */
@Composable
fun DevConnectionPill(connection: DevConnection, modifier: Modifier = Modifier, known: Map<DevHost, DevConnection> = emptyMap()) {
    val (label, color) = when (connection) {
        DevConnection.Unknown -> "Checking…" to DevCancelled
        is DevConnection.Reachable -> devPillLabel(connection, known) to DevDone
        is DevConnection.Unreachable -> devPillLabel(connection, known) to DevQueued
        is DevConnection.NoAccess -> "No access" to DevFailed
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.size(6.dp))
        Text(label, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
    }
}

/** A section's name, as a small label above it. */
@Composable
fun DevSection(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 14.dp, bottom = 6.dp)
    )
}

/** Nothing here yet — and what to do about it. */
@Composable
fun DevEmpty(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.size(6.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

/** A one-line banner: why the laptop cannot take jobs, why an item was refused. */
@Composable
fun DevBanner(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        color = color,
        style = MaterialTheme.typography.bodySmall,
        modifier = modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    )
}

/**
 * For an action that cannot be taken back. [extra] goes under the body: a choice the dialog offers.
 * The confirm button is red and the way out says "Keep it" — unless the action is not a
 * deletion ([confirmColor], [dismissLabel]).
 */
@Composable
fun DevConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
    confirmColor: Color = DevFailed,
    dismissLabel: String = "Keep it"
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(body)
                extra?.let { Spacer(Modifier.size(12.dp)); it() }
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirmLabel, color = confirmColor) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismissLabel) } }
    )
}
/** The latest of [messages], shown at the bottom of the sheet for a few seconds. */
@Composable
fun DevAnnouncement(messages: SharedFlow<String>, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(messages) { messages.collect { shown = it } }
    val latest = shown ?: return
    LaunchedEffect(latest) {
        delay(2_800)
        if (shown == latest) shown = null
    }
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shape = RoundedCornerShape(10.dp),
        shadowElevation = 6.dp,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(latest, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
    }
}

/** "Now", refreshed every half minute, so "5 min ago" does not go stale while the popup is open. */
@Composable
fun devNow(): Long = produceState(initialValue = System.currentTimeMillis()) {
    while (true) {
        delay(30_000)
        value = System.currentTimeMillis()
    }
}.value
