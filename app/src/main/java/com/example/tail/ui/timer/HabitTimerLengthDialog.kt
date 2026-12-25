package com.example.tail.ui.timer

import android.content.Context
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.tail.ui.viewmodel.HabitViewModel
import com.example.tail.ui.viewmodel.setHabitCountdownLength
import com.example.tail.ui.theme.TailAccentButton
import com.example.tail.ui.theme.TailDialogTitle
import com.example.tail.ui.theme.TailSurfaces
import com.example.tail.ui.theme.tailChip
import com.example.tail.ui.theme.tailPanel

/**
 * First-tap length dialog of the "Habit Timer" (countdown) type — opened when
 * a Habit Timer habit is tapped while no length is remembered for it yet.
 * Compact on purpose: the three clock inputs (hours / minutes / seconds,
 * [CountdownLengthFields]) and one **Start** button. [onStart] receives the
 * chosen length in seconds; it is never called with a value
 * [countdownSecondsOf] rejects (Start stays disabled then).
 *
 * Same dark palette as the timer-session review dialog
 * (`ui/grid/TimerSessionDialog.kt`); once a length has been chosen it is
 * remembered per habit and later taps start the countdown immediately.
 *
 * @param onStart Called with the chosen length in seconds when Start is tapped.
 * @param onDismiss Cancel / tap outside — nothing is remembered or started.
 */
@Composable
fun HabitTimerLengthDialog(
    habitName: String,
    onStart: (seconds: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var hours by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("") }
    var seconds by remember { mutableStateOf("") }
    val chosen = countdownSecondsOf(hours, minutes, seconds)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .tailPanel()
                .padding(20.dp)
        ) {
            TailDialogTitle(
                title = habitName,
                accent = TailSurfaces.Gold,
                subtitle = "\u23f1 Start a timer \u00b7 how long?"
            )
            Spacer(modifier = Modifier.height(14.dp))

            CountdownLengthFields(
                hours = hours,
                minutes = minutes,
                seconds = seconds,
                onHoursChange = { hours = it },
                onMinutesChange = { minutes = it },
                onSecondsChange = { seconds = it }
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = chosen?.let { "Timer length \u00b7 ${formatCountdownRemaining(it * 1_000L)}" }
                        ?: "Enter a length (hours, minutes or seconds)",
                    color = if (chosen != null) TailSurfaces.Amber else Color(0xFF888888),
                    fontSize = 11.sp,
                    fontWeight = if (chosen != null) FontWeight.SemiBold else FontWeight.Normal,
                    letterSpacing = 0.3.sp,
                    modifier = Modifier.tailChip(TailSurfaces.Amber).padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = Color(0xFF888888))
                }
                Spacer(modifier = Modifier.width(4.dp))
                TailAccentButton(
                    onClick = { chosen?.let(onStart) },
                    enabled = chosen != null,
                    accent = Color(0xFFFFAA00)
                ) {
                    Text(
                        "Start")
                }
            }
        }
    }
}

/**
 * Grid-side host of the first-tap length dialog: [habit] is the habit name
 * while the dialog should show (null = hidden). **Start** remembers the
 * chosen length for the habit ([setHabitCountdownLength]) and launches the
 * countdown bubble — or toasts when the "Display over other apps" permission
 * is missing, exactly like the stopwatch branch does.
 */
@Composable
fun HabitTimerLengthDialogHost(
    habit: String?,
    context: Context,
    viewModel: HabitViewModel,
    onDismiss: () -> Unit
) {
    if (habit == null) return
    HabitTimerLengthDialog(
        habitName = habit,
        onStart = { seconds ->
            viewModel.setHabitCountdownLength(habit, seconds)
            if (Settings.canDrawOverlays(context)) {
                startHabitCountdownBubble(context, habit, seconds)
            } else {
                Toast.makeText(
                    context,
                    "Habit Timer needs the \"Display over other apps\" permission",
                    Toast.LENGTH_LONG
                ).show()
            }
            onDismiss()
        },
        onDismiss = onDismiss
    )
}
