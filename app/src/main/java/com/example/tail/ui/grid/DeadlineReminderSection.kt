package com.example.tail.ui.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.example.tail.data.DeadlineReminders
import com.example.tail.ui.common.TimeWheelPicker

private const val DEFAULT_DEADLINE = "20:00"

/** Values of the "which wheel is open" state that no pill can be named like. */
private const val NONE = "\u0000none"
private const val HABIT_ROW = "\u0000habit"
private val DueAccent = Color(0xFF80CBC4)
private val DueTrack = Color(0xFF14443F)

/**
 * Edit-mode "Remind by a time" section for the selected habit — the
 * time-of-day counterpart of the missed reminder: at the chosen time each
 * day, a reminder comes if the habit has not been logged yet today.
 *
 * Ordinary habits: a switch and one time. Pill-log habits: the switch is
 * the master toggle and the time is set PER PILL, so a morning and an
 * evening supplement can each be checked at their own hour.
 *
 * @param time The habit's "HH:mm", or null when off.
 * @param pillTimes Pill name → "HH:mm" (pill-log habits only).
 * @param catalog Every known pill name, for the per-pill list.
 */
@Composable
internal fun DeadlineReminderSection(
    habitName: String,
    isPillLog: Boolean,
    time: String?,
    pillTimes: Map<String, String>,
    catalog: List<String>,
    onSetTime: (String, String?) -> Unit,
    onSetPillTime: (String, String, String?) -> Unit
) {
    val enabled = time != null
    // Which row's time wheel is open: NONE, the habit's own row, or a pill's name.
    var editing by remember(habitName) { mutableStateOf(NONE) }
    fun close() { editing = NONE }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("⏳ Remind by a time", color = Color(0xFFCCCCCC), fontSize = 12.sp)
                val summary = when {
                    !enabled -> "Nudge me if it isn't logged by a set time"
                    isPillLog && pillTimes.isEmpty() -> "On — pick a time for each pill below"
                    isPillLog -> "${pillTimes.size} ${if (pillTimes.size == 1) "pill" else "pills"} with a time"
                    else -> "If not logged by $time — daily"
                }
                Text(summary, color = Color(0xFF888888), fontSize = 10.sp)
            }
            DueSwitch(
                checked = enabled,
                onToggle = {
                    // For pill-log habits this is the master switch; the
                    // time itself is set per pill below.
                    onSetTime(habitName, if (enabled) null else DEFAULT_DEADLINE)
                }
            )
        }

        if (!enabled) return@Column

        if (isPillLog) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "  Remind me at this time if a pill isn't logged yet:",
                color = Color(0xFFAAAAAA), fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            val ordered = remember(pillTimes, catalog) {
                val set = pillTimes.keys
                catalog.sortedBy { it.lowercase() }.sortedByDescending { it in set }
            }
            Column(
                modifier = Modifier
                    .heightIn(max = 250.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                for (pill in ordered) {
                    val pillTime = pillTimes[pill]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 1.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = pill,
                            color = if (pillTime != null) Color(0xFFCCCCCC) else Color(0xFF888888),
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (pillTime != null) {
                            TimeChip(pillTime) { editing = if (editing == pill) NONE else pill }
                            Spacer(modifier = Modifier.padding(2.dp))
                        }
                        DueSwitch(
                            checked = pillTime != null,
                            onToggle = {
                                onSetPillTime(habitName, pill, if (pillTime != null) null else DEFAULT_DEADLINE)
                            },
                            compact = true
                        )
                    }
                    if (pillTime != null && editing == pill) {
                        TimeWheel(
                            initial = pillTime,
                            onCancel = { close() },
                            onSave = { t -> onSetPillTime(habitName, pill, t); close() }
                        )
                    }
                }
            }
        } else {
            val t = time ?: DEFAULT_DEADLINE
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "  If not logged by", color = Color(0xFFAAAAAA), fontSize = 12.sp)
                TimeChip(t) { editing = if (editing == HABIT_ROW) NONE else HABIT_ROW }
            }
            if (editing == HABIT_ROW) {
                TimeWheel(initial = t, onCancel = { close() }, onSave = { nt -> onSetTime(habitName, nt); close() })
            }
        }
    }
}

/** The time as a tappable chip ("20:00 ▸") that opens / closes the wheel. */
@Composable
private fun TimeChip(time: String, onClick: () -> Unit) {
    Text(
        text = "$time ▸",
        color = DueAccent,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .background(DueTrack, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** Compact hour/minute wheel with Cancel / Save, seeded from [initial]. */
@Composable
private fun TimeWheel(initial: String, onCancel: () -> Unit, onSave: (String) -> Unit) {
    var hour24 by remember { mutableIntStateOf(initial.substringBefore(':')?.toIntOrNull() ?: 20) }
    var minute by remember { mutableIntStateOf(initial.substringAfter(':')?.toIntOrNull() ?: 0) }
    TimeWheelPicker(
        hour24 = hour24,
        minute = minute,
        onTimeChange = { h, m -> hour24 = h; minute = m },
        compact = true
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onCancel) { Text("Cancel", fontSize = 12.sp) }
        TextButton(onClick = { onSave(String.format("%02d:%02d", hour24, minute)) }) {
            Text("Save", fontSize = 12.sp)
        }
    }
}

@Composable
private fun DueSwitch(checked: Boolean, onToggle: () -> Unit, compact: Boolean = false) {
    Switch(
        checked = checked,
        onCheckedChange = { onToggle() },
        modifier = if (compact) Modifier.padding(start = 4.dp) else Modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = DueAccent,
            checkedTrackColor = DueTrack,
            uncheckedThumbColor = Color(0xFF888888),
            uncheckedTrackColor = Color(0xFF333333)
        )
    )
}
