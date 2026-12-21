package com.example.tail.ui.grid

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.data.ACTIVITY_ID_PREFIX
import com.example.tail.data.findShortcutInfo
import com.example.tail.data.isActivityEntry
import com.example.tail.data.linkFallbackLabels
import com.example.tail.data.parseHabitLink
import com.example.tail.data.parseShortcutEntry

/**
 * Popup shown when long-pressing a habit that has SEVERAL associated apps
 * and/or links (a single item launches directly). Lists apps first, then
 * links, in their configured order; tapping one opens it.
 *
 * Video links show their thumbnail, title and channel (see
 * [rememberLinkPreview]); other links show the host and path.
 */
@Composable
internal fun HabitLauncherDialog(
    habitName: String,
    /** Association entries — plain package names and/or encoded shortcut entries. */
    apps: List<String>,
    /** Normalized link URIs. */
    links: List<String>,
    onLaunchApp: (String) -> Unit,
    onLaunchLink: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val pm = context.packageManager

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF1E1E1E), RoundedCornerShape(18.dp))
                .padding(top = 18.dp, bottom = 6.dp)
        ) {
            Text(
                text = habitName,
                color = Color(0xFFFFAA00),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 18.dp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Choose what to open",
                color = Color(0xFF888888),
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 18.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier
                    .padding(horizontal = 8.dp)
                    .heightIn(max = 460.dp)
            ) {
                if (apps.isNotEmpty()) {
                    if (links.isNotEmpty()) item { SectionLabel("Apps") }
                    lazyItems(apps) { entry ->
                        AppLauncherRow(context, pm, entry) { onLaunchApp(entry) }
                    }
                }
                if (apps.isNotEmpty() && links.isNotEmpty()) item { SectionGap() }
                if (links.isNotEmpty()) {
                    if (apps.isNotEmpty()) item { SectionLabel("Links") }
                    lazyItems(links) { url ->
                        LinkLauncherRow(url) { onLaunchLink(url) }
                    }
                }
            }

            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.End)
                    .padding(horizontal = 8.dp)
            ) {
                Text("Cancel", color = Color(0xFF888888))
            }
        }
    }
}

/** Rounded, full-width tappable row shared by app and link entries. */
@Composable
private fun LauncherRow(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        color = Color(0xFF66CCFF),
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.5.sp,
        modifier = Modifier.padding(start = 10.dp, top = 6.dp, bottom = 2.dp)
    )
}

@Composable
private fun SectionGap() {
    Box(
        modifier = Modifier
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .fillMaxWidth()
            .height(1.dp)
            .background(Color(0xFF2E2E2E))
    )
}

@Composable
private fun AppLauncherRow(context: Context, pm: PackageManager, entry: String, onClick: () -> Unit) {
    val shortcut = remember(entry) { parseShortcutEntry(entry) }
    val pkg = shortcut?.first ?: entry
    val label = remember(entry) {
        try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }
    val shortcutLabel = remember(entry) {
        shortcut?.let { (p, id) ->
            findShortcutInfo(context, p, id)?.label
                ?: if (id.startsWith(ACTIVITY_ID_PREFIX)) id.substringAfterLast('.') else id
        }
    }
    val iconBitmap = remember(entry) {
        try {
            drawableToBitmapForDialog(pm.getApplicationIcon(pkg))
        } catch (e: Exception) {
            null
        }
    }

    LauncherRow(onClick) {
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap.asImageBitmap(),
                contentDescription = label,
                modifier = Modifier.size(36.dp)
            )
        } else {
            Box(modifier = Modifier.size(36.dp))
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(
                text = if (shortcut != null) "⚡ ${shortcutLabel ?: shortcut.second}" else label,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (shortcut != null)
                            "$pkg · ${if (isActivityEntry(entry)) "activity" else "shortcut"}"
                        else pkg,
                color = Color(0xFF888888),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LinkLauncherRow(url: String, onClick: () -> Unit) {
    val link = remember(url) { parseHabitLink(url) }
    val preview = rememberLinkPreview(link)
    val fallback = linkFallbackLabels(link)
    val subtitle = if (link.isYouTubeVideo) {
        listOfNotNull("YouTube", preview?.author).joinToString(" · ")
    } else {
        fallback.second
    }

    LauncherRow(onClick) {
        LinkTile(
            link = link,
            modifier = Modifier.size(width = 116.dp, height = 65.dp),
            glyphSize = 20.sp
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = preview?.title ?: fallback.first,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = Color(0xFF888888),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
