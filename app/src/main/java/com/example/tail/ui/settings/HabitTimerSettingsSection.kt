package com.example.tail.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.data.AppSettings
import com.example.tail.data.CountdownFinishSound
import com.example.tail.ui.timer.CountdownFinishSound as CountdownFinishSoundPlayer
import com.example.tail.ui.viewmodel.HabitViewModel
import com.example.tail.ui.viewmodel.setHabitCountdownFinishSound

/**
 * "⏲ Timer end sound" — which sound plays when a "Habit Timer" countdown
 * reaches zero, as a menu over [CountdownFinishSound] ("Skibidi" / "None" =
 * off). Picking a sound plays it once as a preview.
 */
@Composable
fun HabitTimerSettingsSection(viewModel: HabitViewModel, settings: AppSettings) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    val current = settings.habitCountdownFinishSound

    Column(modifier = Modifier.fillMaxWidth()) {
        Text("⏲ Timer end sound", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(
            text = "Played when a Habit Timer countdown reaches 0, on the media volume. " +
                "\"None\" keeps it silent.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Box {
            Surface(
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { menuOpen = true }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = current.label,
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        Icons.Filled.KeyboardArrowDown,
                        contentDescription = "Choose timer end sound",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                CountdownFinishSound.entries.forEach { sound ->
                    DropdownMenuItem(
                        text = { Text(sound.label, fontSize = 16.sp) },
                        trailingIcon = {
                            if (sound == current) Text("✓", fontWeight = FontWeight.Bold)
                        },
                        onClick = {
                            menuOpen = false
                            CountdownFinishSoundPlayer.play(context, sound) // preview
                            viewModel.setHabitCountdownFinishSound(sound)
                        }
                    )
                }
            }
        }
    }
}
