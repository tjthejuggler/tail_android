package com.example.tail.ui.dev

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.tail.data.debug.DevItemStatus
import com.example.tail.data.debug.ForegroundApps

/** How much of the screen the sheet takes; the app behind stays dimmed and visible above it. */
private const val SHEET_FRACTION = 0.92f

/**
 * The dev popup: a bottom sheet over whatever app is in front, drawn in a
 * transparent activity (see `DevPopupActivity`). Back steps back through
 * its pages; at the top level, or on the scrim, it closes.
 *
 * @param onQuickCapture opens the normal side-key capture in this popup's place
 */
@Composable
fun DevPopupSheet(vm: DevPopupViewModel, onClose: () -> Unit, onQuickCapture: () -> Unit) {
    val context = LocalContext.current
    val start = vm.start
    val appLabel = remember(start.packageName) { if (start.isTail) "Tail" else ForegroundApps(context).label(start.packageName) }

    BackHandler { if (!vm.back()) onClose() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                if (!vm.back()) onClose()
            }
    ) {
        val page by vm.page.collectAsState()
        val project by vm.project.collectAsState()

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(SHEET_FRACTION)
                // the nav bar, or the keyboard while it is up — never both
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(top = 10.dp, bottom = 6.dp)
                            .size(width = 36.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
                    )
                    val where = page
                    when {
                        project == null && where !is DevPage.Job && where !is DevPage.Editor -> DevLinkScreen(vm, onClose)
                        where is DevPage.Job -> DevJobPage(vm, where.id)
                        where is DevPage.Editor -> DevEditor(vm)
                        where is DevPage.Tabs -> DevTabsPage(vm, appLabel, project.orEmpty(), where.tab, onQuickCapture, onClose)
                    }
                }
                DevAnnouncement(vm.messages, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

/** The popup's front: which app and project this is, whether the machines that run jobs are there, and the three tabs. */
@Composable
private fun DevTabsPage(
    vm: DevPopupViewModel,
    appLabel: String,
    project: String,
    tab: DevTab,
    onQuickCapture: () -> Unit,
    onClose: () -> Unit
) {
    val connection by vm.connection.collectAsState()
    val known by vm.hostConnections.collectAsState()
    val items by vm.items.collectAsState()
    val attention = items.count { it.status == DevItemStatus.PENDING || it.status == DevItemStatus.REFUSED }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(appLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DevConnectionPill(connection, known = known)
                    Text(
                        "  ·  $project",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
            IconButton(onClick = onQuickCapture) {
                Icon(Icons.Default.PhotoCamera, contentDescription = "Quick Capture")
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Close")
            }
        }

        TabRow(selectedTabIndex = tab.ordinal, containerColor = Color.Transparent, divider = {}) {
            DevTab.entries.forEach { t ->
                val count = if (t == DevTab.SAVED && attention > 0) " · $attention" else ""
                Tab(selected = tab == t, onClick = { vm.show(t) }, text = { Text(t.label + count) })
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                DevTab.NEW -> DevNewTab(vm, onClose)
                DevTab.SAVED -> DevSavedTab(vm)
                DevTab.HISTORY -> DevHistoryTab(vm)
            }
        }
    }
}

/** The bar above a sub-page: back, a title, and room for one action. */
@Composable
internal fun DevSubHeader(title: String, subtitle: String = "", onBack: () -> Unit, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Spacer(Modifier.width(4.dp))
        action()
    }
}
