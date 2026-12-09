package com.example.tail.ui.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.tail.ui.common.TimeWheelPicker

/**
 * The timer-session review dialog — the single input every timer habit
 * (book read, juggle, …) uses to log a session:
 *
 *  - **Minutes**: how long the session lasted (wheel, reuses the movie
 *    length wheel's interaction model via [TimerSessionMinutesRow]).
 *  - **End time**: when the session ENDED (the three-wheel time picker used
 *    everywhere else in the app).
 *
 * It opens in two places:
 *  - **Bubble timer stop (today)**: prefilled with the timer's result
 *    (elapsed minutes + the stop time) so the user can just hit Save.
 *  - **Past-day increment** (a timer habit tapped while viewing a past
 *    day): empty minutes + noon, so a forgotten session can be logged.
 *
 * @param habitName Habit the session belongs to.
 * @param dateLabel Display label of the day the session lands on.
 * @param initialMinutes Prefilled minutes (0 = none yet; Save is disabled
 *        until the user picks a length).
 * @param initialHour24 Prefilled end-time hour.
 * @param initialMinute Prefilled end-time minute.
 * @param onSave Called with (minutes, hour24, minute) — never a non-positive
 *        minutes value (the Save button is disabled for those).
 * @param onDismiss Cancel — nothing is recorded.
 */
@Composable
fun TimerSessionDialog(
    habitName: String,
    dateLabel: String,
    initialMinutes: Int,
    initialHour24: Int,
    initialMinute: Int,
    onSave: (minutes: Int, hour24: Int, minute: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var minutes by remember { mutableIntStateOf(initialMinutes) }
    var endHour by remember { mutableIntStateOf(initialHour24) }
    var endMinute by remember { mutableIntStateOf(initialMinute) }
    var showMinutesWheel by remember { mutableStateOf(false) }
    var showTimeWheel by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .background(Color(0xFF1E1E1E), RoundedCornerShape(12.dp))
                .padding(20.dp)
        ) {
            Text(
                text = habitName,
                color = Color(0xFFFFD700),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Log session — $dateLabel",
                color = Color(0xFF888888),
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(12.dp))

            // ── Minutes row ────────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Minutes",
                    color = Color(0xFF888888),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
                TextButton(
                    onClick = { showMinutesWheel = !showMinutesWheel },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 4.dp, end = 4.dp, top = 0.dp, bottom = 0.dp
                    )
                ) {
                    Text(
                        text = if (showMinutesWheel) "Done" else (
                            if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min"
                            else "$minutes min"
                        ),
                        color = Color(0xFFFFAA00),
                        fontSize = 13.sp
                    )
                }
            }
            if (showMinutesWheel) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF111111), RoundedCornerShape(6.dp))
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Reuse the shared duration wheel (Hours · Minutes).
                    com.example.tail.ui.common.DurationWheelPicker(
                        totalMinutes = minutes,
                        onDurationChange = { minutes = it },
                        accent = Color(0xFFFFAA00)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
            } else {
                Spacer(modifier = Modifier.height(8.dp))
            }

            // ── End-time row ───────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "End time",
                    color = Color(0xFF888888),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
                TextButton(
                    onClick = { showTimeWheel = !showTimeWheel },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 4.dp, end = 4.dp, top = 0.dp, bottom = 0.dp
                    )
                ) {
                    Text(
                        text = if (showTimeWheel) "Done"
                        else String.format(java.util.Locale.US, "%02d:%02d", endHour, endMinute),
                        color = Color(0xFFFFAA00),
                        fontSize = 13.sp
                    )
                }
            }
            if (showTimeWheel) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF111111), RoundedCornerShape(6.dp))
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    TimeWheelPicker(
                        hour24 = endHour,
                        minute = endMinute,
                        onTimeChange = { h, m -> endHour = h; endMinute = m },
                        accent = Color(0xFFFFAA00)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
            } else {
                Spacer(modifier = Modifier.height(8.dp))
            }

            // ── Buttons ────────────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = Color(0xFF888888))
                }
                Spacer(modifier = Modifier.width(4.dp))
                val canSave = minutes > 0
                androidx.compose.material3.Button(
                    onClick = { onSave(minutes, endHour, endMinute) },
                    enabled = canSave,
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF5A3A00),
                        disabledContainerColor = Color(0xFF2A2A2A)
                    )
                ) {
                    Text(
                        "Save",
                        color = if (canSave) Color(0xFFFFAA00) else Color(0xFF777777)
                    )
                }
            }
        }
    }
}
