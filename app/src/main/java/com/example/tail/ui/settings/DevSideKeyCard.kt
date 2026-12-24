package com.example.tail.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.data.debug.DebugPreferences
import com.example.tail.data.debug.DevRepository
import com.example.tail.data.debug.ForegroundApps

/**
 * "Dev popup on side key": hold the side key in one of the user's own apps
 * and the dev popup opens for that app, instead of Quick Capture. Separate
 * from the debug bubble — either works without the other. Below the
 * switch, the apps marked "not my app", to undo.
 *
 * Under it, where new jobs go: to the laptop first, with the always-on
 * server as the backup when the laptop is not available (Remote server URL
 * in Settings) — or the laptop alone.
 */
@Composable
fun DevSideKeyCard(debugPrefs: DebugPreferences, devRepo: DevRepository) {
    val context = LocalContext.current
    val snapshot by debugPrefs.snapshot.collectAsState()
    val ignored by devRepo.ignored.apps.collectAsState()
    val enabled = snapshot.devSideKeyEnabled
    val backup = snapshot.devJobsOnServer

    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Text("🔧 Dev popup on side key", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(
            "Hold the side key in one of your own apps to open its dev popup — a bug or feature " +
                "typed there is run on the laptop, built, and installed back on this phone. " +
                "Everywhere else, and on the lock screen, the side key is Quick Capture as before.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Open the dev popup in my apps", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (enabled) "On — the first press in a new app asks which project it is" else "Off — the side key is always Quick Capture",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = enabled,
                onCheckedChange = { debugPrefs.devSideKeyEnabled = it }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Use the server as a backup", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (backup) {
                        "On — a new job goes to the laptop first; when the laptop is off or cannot " +
                            "take it, the server has it, if it is set up and has the project"
                    } else {
                        "Off — new jobs go to the laptop only"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = backup,
                onCheckedChange = { debugPrefs.devJobsOnServer = it }
            )
        }

        if (ignored.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Treated as not yours — the side key is Quick Capture here",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            for (packageName in ignored.sorted()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        ForegroundApps(context).label(packageName),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { devRepo.ignored.remove(packageName) }) { Text("Undo") }
                }
            }
        }
    }
}
