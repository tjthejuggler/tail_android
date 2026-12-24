package com.example.tail.ui.dev

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.example.tail.data.debug.DevFormat
import com.example.tail.data.debug.DevItemStatus
import com.example.tail.data.debug.DevItemType

/**
 * An item open for change. While it is open it is not sent; closing it
 * sends a waiting item with whatever was left in it.
 */
@Composable
fun DevEditor(vm: DevPopupViewModel) {
    val item by vm.editing.collectAsState()
    var confirming by remember { mutableStateOf(false) }
    val current = item

    Column(Modifier.fillMaxSize()) {
        DevSubHeader(
            title = if (current?.isFollowUp == true) "Follow-up" else "Edit note",
            subtitle = "In ${vm.start.screen.label}",
            onBack = { vm.back() }
        )
        if (current == null) return@Column

        // a note saved by an older version had no kind; it becomes a bug once typed in
        val type = current.type.takeIf { it != DevItemType.NOTE } ?: DevItemType.BUG
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (!current.isFollowUp) {
                DevTypePicker(
                    selected = current.type.takeIf { it != DevItemType.NOTE },
                    onSelect = { vm.editEdited(current.text, it) }
                )
                Spacer(Modifier.size(10.dp))
            }
            OutlinedTextField(
                value = current.text,
                onValueChange = { vm.editEdited(it, type) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("What is wrong, or what should it do?") },
                minLines = 5,
                maxLines = 14,
                shape = RoundedCornerShape(14.dp)
            )
            Spacer(Modifier.size(10.dp))
            when (current.status) {
                DevItemStatus.PENDING -> DevBanner(
                    "Waiting for ${current.host.named()}" + (current.lastError?.let { " — $it" } ?: ""),
                    DevQueued
                )
                DevItemStatus.REFUSED -> DevBanner("The ${current.host.title} refused it: ${current.lastError ?: "no reason given"}", DevFailed)
                DevItemStatus.SENT, DevItemStatus.DRAFT -> Unit
            }
            Spacer(Modifier.size(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { confirming = true }) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("Delete", color = DevFailed)
                }
                Spacer(Modifier.weight(1f))
                if (current.status == DevItemStatus.PENDING || current.status == DevItemStatus.REFUSED) {
                    TextButton(onClick = { vm.unsubmitEdited() }) { Text("Keep as saved") }
                    Spacer(Modifier.size(4.dp))
                }
                Button(onClick = { vm.sendEdited() }, enabled = current.text.isNotBlank()) { Text("Send") }
            }
            if (current.status == DevItemStatus.PENDING) {
                DevHint("Closing this sends it with whatever is in it.")
            }
        }

        if (confirming) {
            DevConfirmDialog(
                title = if (current.isFollowUp) "Delete this follow-up?" else "Delete this note?",
                body = "“${DevFormat.oneLine(current.text, 90)}” will be gone for good.",
                confirmLabel = "Delete",
                onConfirm = { confirming = false; vm.deleteEdited() },
                onDismiss = { confirming = false }
            )
        }
    }
}
