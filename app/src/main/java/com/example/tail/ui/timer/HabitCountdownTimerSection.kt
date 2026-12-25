package com.example.tail.ui.timer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.data.CountdownEndAlert

/**
 * Everything the edit bar needs for the "Habit Timer" type, bundled so the
 * control bar takes ONE parameter for it instead of four — [EditModeControlBar]
 * and its host sit right under the JVM's 64 KB method limit.
 * @param seconds The remembered length per habit, in seconds.
 * @param alerts The end alert per habit: a [CountdownEndAlert] name; no entry = default alert.
 * @param mp3Uris The custom MP3 per habit (content URI); no entry = bundled default MP3.
 */
class HabitCountdownBinding(
    val enabledHabits: Set<String> = emptySet(),
    val seconds: Map<String, Int> = emptyMap(),
    val onToggle: (String) -> Unit = {},
    val onSetLength: (String, Int) -> Unit = { _, _ -> },
    val alerts: Map<String, String> = emptyMap(),
    val mp3Uris: Map<String, String> = emptyMap(),
    val onSetAlert: (String, CountdownEndAlert) -> Unit = { _, _ -> },
    val onPickMp3: (String, String?) -> Unit = { _, _ -> }
)

/**
 * Per-habit toggle for the "Habit Timer" type (a COUNTDOWN) plus, while it is
 * on, the remembered timer length as three inputs — hours, minutes, seconds
 * ([CountdownLengthFields]) — and what plays at the end
 * ([CountdownAlertOptions]: built-in alert, none, or a length-scaled MP3).
 * Built in the same style as the Habit Stopwatch section
 * (`ui/grid/HabitStopwatchToggleSection`), which it sits right below in the
 * edit-mode habit panel.
 *
 * ON: tapping the habit in the grid starts a floating bubble that counts
 * DOWN to a wall-clock end and records the FULL length at zero; stopping it
 * early records the elapsed minutes. The first tap (no length remembered
 * yet) opens the compact length dialog ([HabitTimerLengthDialog]); later
 * taps start immediately.
 *
 * The two tap-timer types are mutually exclusive per habit — turning this on
 * turns the habit's Habit Stopwatch off and vice versa (enforced in
 * [com.example.tail.ui.viewmodel.toggleHabitCountdown] /
 * [com.example.tail.ui.viewmodel.toggleHabitStopwatch]). Like the stopwatch,
 * enabling forces the minutes value ON with minutes as the primary value.
 *
 * Every valid change of the three fields is saved through [onSetCountdownLength]
 * and used by the next tap. Hidden for max-1 habits (a binary habit has no
 * duration), like the stopwatch.
 *
 * @param timerEnabled Whether the habit has the Habit Timer type on.
 * @param lengthSeconds The remembered length in seconds, or null when none was set yet.
 * @param alert The habit's end alert (already defaulted).
 * @param mp3Uri The habit's custom MP3 (content URI), or null for the bundled default.
 * @param onToggleHabitCountdown Called with the habit name when the switch flips.
 * @param onSetCountdownLength Called with (habit name, seconds) for a new length.
 * @param onSetAlert Called with (habit name, alert) for a new end alert.
 * @param onPickMp3 Called with (habit name, URI or null = bundled default) for the custom MP3.
 */
@Composable
internal fun HabitCountdownTimerSection(
    habitName: String,
    timerEnabled: Boolean,
    lengthSeconds: Int?,
    alert: CountdownEndAlert,
    mp3Uri: String?,
    onToggleHabitCountdown: (String) -> Unit,
    onSetCountdownLength: (String, Int) -> Unit,
    onSetAlert: (String, CountdownEndAlert) -> Unit,
    onPickMp3: (String, String?) -> Unit
) {
    Spacer(modifier = Modifier.height(6.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(text = "⏲ Habit Timer", color = Color(0xFFFFAA00), fontSize = 11.sp)
            Text(
                text = if (timerEnabled) {
                    "Tap starts a countdown — the full length is recorded at 0"
                } else {
                    "Tap the habit to start a countdown bubble"
                },
                color = if (timerEnabled) Color(0xFF66BB6A) else Color(0xFF888888),
                fontSize = 10.sp
            )
            Text(
                text = "Exclusive with Habit Stopwatch — one tap type per habit",
                color = Color(0xFF666666),
                fontSize = 9.sp
            )
        }
        Switch(
            checked = timerEnabled,
            onCheckedChange = { onToggleHabitCountdown(habitName) },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFFFFAA00),
                checkedTrackColor = Color(0xFF5A3A00),
                uncheckedThumbColor = Color(0xFF888888),
                uncheckedTrackColor = Color(0xFF333333)
            )
        )
    }

    if (timerEnabled) {
        // Filled once per habit from the remembered length; the fields then
        // keep what is typed (a save must not reset a half-typed value).
        val fields = remember(habitName) { lengthSeconds?.let { countdownFieldsOf(it) } }
        var hours by remember(habitName) { mutableStateOf(fields?.hours?.toString().orEmpty()) }
        var minutes by remember(habitName) { mutableStateOf(fields?.minutes?.toString().orEmpty()) }
        var seconds by remember(habitName) { mutableStateOf(fields?.seconds?.toString().orEmpty()) }
        fun apply(h: String, m: String, s: String) {
            hours = h
            minutes = m
            seconds = s
            countdownSecondsOf(h, m, s)?.let { onSetCountdownLength(habitName, it) }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = lengthSeconds?.let { "Timer length — ${formatCountdownRemaining(it * 1_000L)}" }
                ?: "Timer length — not set yet, entered on the first tap",
            color = Color(0xFFFFAA00),
            fontSize = 10.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        CountdownLengthFields(
            hours = hours,
            minutes = minutes,
            seconds = seconds,
            onHoursChange = { apply(it, minutes, seconds) },
            onMinutesChange = { apply(hours, it, seconds) },
            onSecondsChange = { apply(hours, minutes, it) }
        )
        CountdownAlertOptions(
            habitName = habitName,
            lengthSeconds = lengthSeconds,
            alert = alert,
            mp3Uri = mp3Uri,
            onSetAlert = onSetAlert,
            onPickMp3 = onPickMp3
        )
    }
}
