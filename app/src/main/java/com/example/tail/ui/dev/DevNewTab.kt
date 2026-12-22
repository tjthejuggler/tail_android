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
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.example.tail.data.debug.DevItemJson
import com.example.tail.data.debug.DevItemType

/**
 * The New tab: one bug or feature, typed and kept as it is typed.
 *
 * There is no Save: the text is saved with every keystroke. Send hands it
 * to the outbox, which delivers it the moment the laptop can take it.
 * "Later" keeps it as it stands and closes the popup.
 */
@Composable
fun DevNewTab(vm: DevPopupViewModel, onClose: () -> Unit) {
    val draft by vm.draft.collectAsState()
    val start = vm.start
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }

    // The keyboard is up the moment the sheet is: the side key was held to type something.
    LaunchedEffect(Unit) { vm.openDraft() }
    LaunchedEffect(draft?.id) {
        if (draft != null && !focused) {
            focused = true
            runCatching { focus.requestFocus() }
        }
    }

    val type = draft?.type?.takeIf { it != DevItemType.NOTE } ?: DevItemType.BUG
    val text = draft?.text.orEmpty()
    val nearLimit = text.length > DevItemJson.MAX_TEXT - 200

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(
            "In ${if (start.isTail) "Tail" else "this app"} · ${start.screen.label}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.size(10.dp))
        DevTypePicker(selected = draft?.type?.takeIf { it != DevItemType.NOTE }, onSelect = { vm.editDraft(text, it) })
        Spacer(Modifier.size(10.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { vm.editDraft(it, type) },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            placeholder = { Text("What is wrong, or what should it do?") },
            minLines = 5,
            maxLines = 12,
            shape = RoundedCornerShape(14.dp)
        )
        Spacer(Modifier.size(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (nearLimit) "${text.length} / ${DevItemJson.MAX_TEXT}" else "Saved as you type",
                style = MaterialTheme.typography.bodySmall,
                color = if (nearLimit) DevQueued else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (text.isNotBlank()) {
                TextButton(onClick = onClose, enabled = draft != null) { Text("Later") }
                Spacer(Modifier.size(4.dp))
            }
            Button(onClick = { vm.sendDraft() }, enabled = text.isNotBlank() && draft != null) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Send")
            }
        }
    }
}

/** One line of secondary text: a hint under a composer. */
@Composable
internal fun DevHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 4.dp)
    )
}
