package com.example.tail.ui.grid

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import com.example.tail.ui.theme.TailAccentButton
import com.example.tail.ui.theme.TailDialogTitle
import com.example.tail.ui.theme.TailSurfaces
import com.example.tail.ui.theme.TailValueRow
import com.example.tail.ui.theme.tailPanel
import com.example.tail.ui.theme.tailWell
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

    val accent = TailSurfaces.Amber

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .tailPanel(accent)
                .padding(horizontal = 18.dp, vertical = 18.dp)
        ) {
            TailDialogTitle(
                title = habitName,
                accent = accent,
                subtitle = "Log session \u00b7 $dateLabel"
            )
            Spacer(modifier = Modifier.height(14.dp))

            // ── Minutes row ────────────────────────────────────────────────
            TailValueRow(
                label = "Minutes",
                value = if (showMinutesWheel) "Done" else (
                    if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min"
                    else "$minutes min"
                ),
                accent = accent,
                onClick = { showMinutesWheel = !showMinutesWheel }
            )
            if (showMinutesWheel) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tailWell(accent)
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // Reuse the shared duration wheel (Hours · Minutes).
                    com.example.tail.ui.common.DurationWheelPicker(
                        totalMinutes = minutes,
                        onDurationChange = { minutes = it },
                        accent = accent
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
            } else {
                Spacer(modifier = Modifier.height(12.dp))
            }

            DialogSectionDivider(accent)
            Spacer(modifier = Modifier.height(12.dp))

            // ── End-time row ───────────────────────────────────────────────
            TailValueRow(
                label = "End time",
                value = if (showTimeWheel) "Done"
                else String.format(java.util.Locale.US, "%02d:%02d", endHour, endMinute),
                accent = accent,
                onClick = { showTimeWheel = !showTimeWheel }
            )
            if (showTimeWheel) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tailWell(accent)
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    TimeWheelPicker(
                        hour24 = endHour,
                        minute = endMinute,
                        onTimeChange = { h, m -> endHour = h; endMinute = m },
                        accent = accent
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
            } else {
                Spacer(modifier = Modifier.height(12.dp))
            }

            DialogSectionDivider(accent)
            Spacer(modifier = Modifier.height(12.dp))

            // ── Buttons ────────────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = TailSurfaces.TextSecondary)
                }
                Spacer(modifier = Modifier.width(8.dp))
                TailAccentButton(
                    onClick = { onSave(minutes, endHour, endMinute) },
                    accent = accent,
                    enabled = minutes > 0
                ) {
                    Text("Save", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * Thin divider between dialog sections: a faint accent line that fades out
 * toward both edges.
 */
@Composable
internal fun DialogSectionDivider(accent: Color) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(accent.copy(alpha = 0f), accent.copy(alpha = 0.35f), accent.copy(alpha = 0f))
                )
            )
    )
}
