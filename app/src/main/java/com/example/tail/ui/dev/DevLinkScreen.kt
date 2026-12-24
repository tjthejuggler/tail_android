package com.example.tail.ui.dev

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.tail.data.debug.DevCandidate
import com.example.tail.data.debug.DevConnection
import com.example.tail.data.debug.DevFormat
import com.example.tail.data.debug.DevProject
import com.example.tail.data.debug.ForegroundApps

/** How many candidates the screen lists; the rest are named by count. */
private const val SHOWN_CANDIDATES = 12

/**
 * The first long-press in an app no bridge knows: which project builds it?
 * What is offered comes from the laptop and, when it is set up, the server
 * — each candidate where it was found, each registered project wherever it
 * is. Until this is answered the popup has nothing to file notes under, so
 * it asks — once.
 */
@Composable
fun DevLinkScreen(vm: DevPopupViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val start = vm.start
    val appLabel = remember(start.packageName) { ForegroundApps(context).label(start.packageName) }
    val candidates by vm.candidates.collectAsState()
    val others by vm.otherProjects.collectAsState()
    val connection by vm.connection.collectAsState()
    val busy by vm.busy.collectAsState()

    val reachable = connection is DevConnection.Reachable

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Text("Which project is this?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            "You held the side key in $appLabel. Pick the project that builds it, " +
                "and from then on this popup opens here.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Text(start.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))

        if (!reachable) {
            DevBanner("No machine is answering. Linking needs one on — try anyway, or come back later.", DevQueued)
            Spacer(Modifier.height(12.dp))
        } else if (candidates.isEmpty() && others.isEmpty()) {
            Text(
                "No project to offer for this app — not on the laptop, not on the server. Open a Gradle " +
                    "project under ~/Projects or ~/AndroidStudioProjects on the laptop and come back.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
        }

        if (candidates.isNotEmpty()) {
            DevSection("Found — not registered yet")
            for (candidate in candidates.take(SHOWN_CANDIDATES)) {
                DevCandidateRow(candidate, start.packageName, enabled = !busy) { vm.linkTo(candidate) }
            }
            if (candidates.size > SHOWN_CANDIDATES) {
                Text(
                    "… and ${candidates.size - SHOWN_CANDIDATES} more, none of which declares this app's id.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp)
                )
            }
        }

        if (others.isNotEmpty()) {
            DevSection("Already registered")
            for (project in others) {
                DevProjectRow(project, enabled = !busy) { vm.linkTo(project.name) }
            }
        }

        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.notMyApp(); onClose() }) {
                Text("Not my app", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = onClose) { Text("Set up later") }
        }
        Text(
            "“Not my app” keeps the side key as Quick Capture here. Undo it under Settings → Overlays & Tools.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun DevCandidateRow(candidate: DevCandidate, packageName: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(candidate.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(
                // where it is: the same path may well exist on the laptop and not on the server
                "on ${candidate.host.named()} · " + DevFormat.shortDirectory(candidate.directory),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!candidate.git) {
                Text("No git yet — jobs still run, but nothing can be undone from the phone. Asking for git to be set up is a feature like any other.", style = MaterialTheme.typography.bodySmall, color = DevQueued)
            }
        }
        // the one whose Gradle files declare this app's application id is the one to pick
        if (packageName in candidate.applicationIds) DevChip("builds this app", DevFeature)
    }
}

@Composable
private fun DevProjectRow(project: DevProject, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(project.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(
                DevFormat.shortDirectory(project.directory),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            project.reason?.takeIf { !project.available }?.let { reason ->
                Text(reason, style = MaterialTheme.typography.bodySmall, color = DevFailed)
            }
            if (project.available && !project.git) {
                Text("No git yet — jobs still run, but nothing can be undone from the phone.", style = MaterialTheme.typography.bodySmall, color = DevQueued)
            }
            if (project.applicationIds.isNotEmpty()) {
                Text(
                    "builds ${project.applicationIds.joinToString()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (project.packages.isNotEmpty()) DevChip("${project.packages.size} app${if (project.packages.size == 1) "" else "s"} linked", DevNote)
    }
}
