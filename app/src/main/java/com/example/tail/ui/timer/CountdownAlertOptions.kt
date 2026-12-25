package com.example.tail.ui.timer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import android.net.Uri
import com.example.tail.data.CountdownEndAlert

private val OPTION_ON = Color(0xFFFFAA00)
private val OPTION_OFF = Color(0xFF888888)
private val NOTE = Color(0xFF666666)

/**
 * "When it ends" — what plays when [habitName]'s "Habit Timer" countdown
 * reaches zero, shown in edit-mode under the timer's length while the type
 * is on ([HabitCountdownTimerSection]). Three choices: the built-in alert,
 * nothing, or an MP3 of which the start plays for a share proportional to the
 * timer length. Picking an alert previews it with the current length.
 *
 * @param mp3Uri The habit's custom MP3 (content URI), or null for the bundled default.
 * @param onPickMp3 Called with the chosen file's URI string, or null for the bundled default.
 */
@Composable
internal fun CountdownAlertOptions(
    habitName: String,
    lengthSeconds: Int?,
    alert: CountdownEndAlert,
    mp3Uri: String?,
    onSetAlert: (String, CountdownEndAlert) -> Unit,
    onPickMp3: (String, String?) -> Unit
) {
    val context = LocalContext.current
    val pickMp3 = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // The service plays this later, from its own process lifetime: keep the grant.
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        releaseMp3Permission(context, mp3Uri)
        onPickMp3(habitName, uri.toString())
    }
    fun choose(next: CountdownEndAlert) {
        if (next != alert) onSetAlert(habitName, next)
        // Preview as the timer would play it (1-minute-worth before a length is set).
        CountdownFinishSound.play(context, next, mp3Uri, lengthSeconds ?: 60)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(modifier = Modifier.height(6.dp))
        Text(text = "When it ends", color = OPTION_ON, fontSize = 10.sp)
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CountdownEndAlert.entries.forEach { option ->
                val selected = option == alert
                Text(
                    text = option.label,
                    color = if (selected) OPTION_ON else OPTION_OFF,
                    fontSize = 10.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.clickable { choose(option) }
                )
            }
        }
        if (alert == CountdownEndAlert.MP3) {
            val name = remember(mp3Uri) { CountdownFinishSound.mp3DisplayName(context, mp3Uri) }
            val share = formatCountdownRemaining(countdownMp3PlayMillis(lengthSeconds ?: 60))
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "MP3: $name — plays the first $share of it for a " +
                    "${formatCountdownRemaining((lengthSeconds ?: 60) * 1_000L)} timer",
                color = NOTE,
                fontSize = 9.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = "Choose MP3…",
                    color = OPTION_ON,
                    fontSize = 10.sp,
                    modifier = Modifier.clickable { pickMp3.launch(arrayOf("audio/*")) }
                )
                if (mp3Uri != null) {
                    Text(
                        text = "Use default MP3",
                        color = OPTION_OFF,
                        fontSize = 10.sp,
                        modifier = Modifier.clickable { onPickMp3(habitName, null) }
                    )
                }
            }
        }
    }
}

/** Releases the persisted read permission of a custom MP3 that is no longer used. Never throws. */
internal fun releaseMp3Permission(context: android.content.Context, uri: String?) {
    if (uri == null) return
    val parsed = Uri.parse(uri)
    for (flags in intArrayOf(Intent.FLAG_GRANT_READ_URI_PERMISSION, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) {
        runCatching { context.contentResolver.releasePersistableUriPermission(parsed, flags) }
    }
}
