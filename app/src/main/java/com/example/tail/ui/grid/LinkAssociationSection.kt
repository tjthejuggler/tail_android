package com.example.tail.ui.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.tail.data.HabitLink
import com.example.tail.data.LinkKind
import com.example.tail.data.LinkPreviewStore
import com.example.tail.data.linkFallbackLabels
import com.example.tail.data.parseHabitLink
import com.example.tail.data.splitPastedLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ── Link association (edit mode) ─────────────────────────────────────────
// The sibling of the "📱 App Association" section: an ordered list of links
// per habit. A single link opens on long-press; together with other links or
// apps it is listed in the launcher popup (HabitLauncherDialog).

/**
 * Looks up the cached preview for [link] and refreshes it from the network
 * when nothing is cached. Runs on IO so the edit panel and the popup never
 * touch the disk on the main thread; the title is null until known.
 */
@Composable
internal fun rememberLinkPreview(link: HabitLink): LinkPreviewStore.Preview? {
    val context = LocalContext.current.applicationContext
    var preview by remember(link.url) { mutableStateOf<LinkPreviewStore.Preview?>(null) }
    LaunchedEffect(link) {
        preview = withContext(Dispatchers.IO) { LinkPreviewStore.preview(context, link) }
    }
    return preview
}

/** Header row + ordered list of the habit's links, plus the add-link dialog. */
@Composable
internal fun LinkAssociationSection(
    habitName: String,
    /** Normalized links associated with [habitName], in order. */
    links: List<String>,
    /** How many apps the habit has associated — shapes the summary text. */
    appCount: Int,
    /** Called with the normalized links to append (habitName, links). */
    onAdd: (String, List<String>) -> Unit,
    /** Called when a link is removed (habitName, url). */
    onRemove: (String, String) -> Unit,
    /** Called when a link is reordered (habitName, fromIndex, toIndex). */
    onMove: (String, Int, Int) -> Unit
) {
    var showAddDialog by remember(habitName) { mutableStateOf(false) }

    val summary = when {
        links.isEmpty() -> "Add a link to open on long-press"
        links.size == 1 && appCount == 0 -> when (parseHabitLink(links[0]).kind) {
            LinkKind.YOUTUBE_VIDEO -> "Long-press opens video in YouTube"
            LinkKind.YOUTUBE_OTHER -> "Long-press opens in YouTube"
            LinkKind.GENERIC -> "Long-press opens link"
        }
        else -> "Long-press shows ${links.size + appCount} items"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "🔗 Link Association", color = Color(0xFFCCCCCC), fontSize = 12.sp)
            Text(
                text = summary,
                color = if (links.isNotEmpty()) Color(0xFF66CCFF) else Color(0xFF888888),
                fontSize = 10.sp
            )
        }
        Button(
            onClick = { showAddDialog = true },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1A2A3A)),
            modifier = Modifier.height(32.dp)
        ) {
            Text("🔗", fontSize = 11.sp)
            Spacer(modifier = Modifier.width(4.dp))
            Text("Add Link", fontSize = 11.sp, color = Color(0xFF66CCFF))
        }
    }

    if (links.isNotEmpty()) {
        Spacer(modifier = Modifier.height(4.dp))
        links.forEachIndexed { idx, url ->
            AssociatedLinkRow(
                link = parseHabitLink(url),
                index = idx,
                totalCount = links.size,
                onRemove = { onRemove(habitName, url) },
                onMoveUp = { onMove(habitName, idx, idx - 1) },
                onMoveDown = { onMove(habitName, idx, idx + 1) }
            )
        }
    }

    if (showAddDialog) {
        AddLinkDialog(
            onConfirm = { newLinks ->
                onAdd(habitName, newLinks)
                showAddDialog = false
            },
            onDismiss = { showAddDialog = false }
        )
    }
}

/** One associated link in the edit panel: image, title, reorder and remove. */
@Composable
internal fun AssociatedLinkRow(
    link: HabitLink,
    index: Int,
    totalCount: Int,
    onRemove: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    val preview = rememberLinkPreview(link)
    val title = preview?.title ?: linkFallbackLabels(link).first

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LinkTile(link = link, modifier = Modifier.size(width = 40.dp, height = 24.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title.take(40),
            color = Color(0xFF88CCFF),
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        ReorderRemoveButtons(index, totalCount, onRemove, onMoveUp, onMoveDown)
    }
}

/**
 * Rounded leading image for a link: the video still for YouTube videos, a
 * link-glyph tile for anything else. [modifier] sets the size.
 */
@Composable
internal fun LinkTile(
    link: HabitLink,
    modifier: Modifier = Modifier,
    glyphSize: TextUnit = 11.sp
) {
    val thumbnail = link.thumbnailUrl
    if (thumbnail != null) {
        LinkThumbnail(thumbnailUrl = thumbnail, modifier = modifier)
    } else {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF1A2A3A)),
            contentAlignment = Alignment.Center
        ) {
            Text("🔗", fontSize = glyphSize)
        }
    }
}

/** The ▲ ▼ ✕ controls shared by the app and link association rows. */
@Composable
internal fun ReorderRemoveButtons(
    index: Int,
    totalCount: Int,
    onRemove: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    val idle = ButtonDefaults.buttonColors(
        containerColor = Color(0xFF1A2A3A),
        disabledContainerColor = Color(0xFF1A1A1A)
    )
    Button(
        onClick = onMoveUp,
        enabled = index > 0,
        colors = idle,
        modifier = Modifier.size(24.dp),
        contentPadding = PaddingValues(0.dp)
    ) {
        Text("▲", fontSize = 8.sp, color = if (index > 0) Color(0xFF66CCFF) else Color(0xFF555555))
    }
    Spacer(modifier = Modifier.width(2.dp))
    Button(
        onClick = onMoveDown,
        enabled = index < totalCount - 1,
        colors = idle,
        modifier = Modifier.size(24.dp),
        contentPadding = PaddingValues(0.dp)
    ) {
        Text("▼", fontSize = 8.sp, color = if (index < totalCount - 1) Color(0xFF66CCFF) else Color(0xFF555555))
    }
    Spacer(modifier = Modifier.width(2.dp))
    Button(
        onClick = onRemove,
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A1A00)),
        modifier = Modifier.size(24.dp),
        contentPadding = PaddingValues(0.dp)
    ) {
        Text("✕", fontSize = 9.sp, color = Color(0xFFFF6644))
    }
}

/** Dialog for pasting one or several links; confirms with the normalized list. */
@Composable
internal fun AddLinkDialog(
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf("") }
    val parsed = remember(text) { splitPastedLinks(text) }
    val clipboard = LocalClipboardManager.current
    val first = parsed.links.firstOrNull()?.let(::parseHabitLink)

    val feedback = when {
        text.isBlank() ->
            "YouTube videos show their title and thumbnail and open in the YouTube app"
        parsed.links.isEmpty() -> "No link found — paste a URL such as https://youtu.be/…"
        else -> buildString {
            append(if (parsed.links.size == 1) "1 link ready" else "${parsed.links.size} links ready")
            when (first?.kind) {
                LinkKind.YOUTUBE_VIDEO -> append(" · YouTube video — opens in the YouTube app")
                LinkKind.YOUTUBE_OTHER -> append(" · opens in the YouTube app")
                else -> {
                    // Deep links (obsidian://, tel:) resolve into their own app
                    val scheme = first?.url?.substringBefore(':')
                    if (scheme != null && !scheme.startsWith("http")) append(" · opens via $scheme link")
                }
            }
            if (parsed.ignored.isNotEmpty()) {
                append("\nSkipped: ")
                append(parsed.ignored.joinToString(", ") { "“${it.take(24)}”" })
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .background(Color(0xFF1E1E1E), RoundedCornerShape(12.dp))
                .padding(20.dp)
        ) {
            Text(
                text = "Add Link",
                color = Color(0xFFFFAA00),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Paste a link — or several, one per line",
                color = Color(0xFF888888),
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = {
                    Text(
                        "https://youtu.be/…   or   obsidian://open?vault=…",
                        fontSize = 11.sp,
                        color = Color(0xFF666666)
                    )
                },
                minLines = 1,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color(0xFF66CCFF),
                    unfocusedTextColor = Color(0xFF66CCFF),
                    focusedBorderColor = Color(0xFF66CCFF),
                    unfocusedBorderColor = Color(0xFF225577)
                ),
                textStyle = TextStyle(fontSize = 12.sp)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = feedback,
                color = if (parsed.links.isNotEmpty()) Color(0xFF88CCFF) else Color(0xFF888888),
                fontSize = 10.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = {
                        val clip = clipboard.getText()?.text.orEmpty()
                        if (clip.isNotBlank()) text = if (text.isBlank()) clip else "$text\n$clip"
                    }
                ) {
                    Text("Paste", color = Color(0xFF66CCFF))
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = Color(0xFF888888))
                }
                Spacer(modifier = Modifier.width(4.dp))
                Button(
                    onClick = { onConfirm(parsed.links) },
                    enabled = parsed.links.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF5A3A00),
                        disabledContainerColor = Color(0xFF2A2A2A)
                    )
                ) {
                    Text(
                        "Add",
                        color = if (parsed.links.isNotEmpty()) Color(0xFFFFAA00) else Color(0xFF666666)
                    )
                }
            }
        }
    }
}
