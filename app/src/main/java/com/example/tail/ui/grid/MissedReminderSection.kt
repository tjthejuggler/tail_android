package com.example.tail.ui.grid

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.data.MissedReminders
import com.example.tail.ui.common.TimeWheelPicker

private val NagAccent = Color(0xFFFFB74D)
private val NagTrack = Color(0xFF5A3A10)

private fun noun(days: Int): String = if (days == 1) "day" else "days"

/**
 * Edit-mode "Missed reminder" section for the selected habit.
 *
 * Ordinary habits: one switch + an "after N days" stepper. Once the habit
 * has not been done for N days a reminder comes every day until it is.
 *
 * Pill-log habits ([isPillLog]): the switch is the master toggle and the
 * days live PER PILL, so each supplement gets its own gap ("Creatine after
 * 4 days, Omega-3 after 2"). Pills with a reminder sort to the top.
 * @param days The habit-level threshold, or null when off.
 * @param pillDays Pill name → threshold (pill-log habits only).
 * @param catalog Every known pill name, for the per-pill list.
 * @param checkTime Daily "HH:mm" all missed reminders are checked at.
 */
@Composable
internal fun MissedReminderSection(
    habitName: String,
    isPillLog: Boolean,
    days: Int?,
    pillDays: Map<String, Int>,
    catalog: List<String>,
    checkTime: String,
    onSetDays: (String, Int?) -> Unit,
    onSetPillDays: (String, String, Int?) -> Unit,
    onSetTime: (String) -> Unit
) {
    val enabled = days != null
    var showTime by remember(habitName) { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("⏰ Missed reminder", color = Color(0xFFCCCCCC), fontSize = 12.sp)
                val summary = when {
                    !enabled -> if (isPillLog) "Nag daily when a pill runs out"
                        else "Nag daily when this habit slips"
                    isPillLog && pillDays.isEmpty() -> "On — no pills chosen yet"
                    isPillLog -> "${pillDays.size} ${noun(pillDays.size)} watched · daily until taken"
                    else -> "After ${MissedReminders.daysWord(days!!)} without it · daily until done"
                }
                Text(summary, color = Color(0xFF888888), fontSize = 10.sp)
            }
            NagSwitch(
                checked = enabled,
                onToggle = {
                    // For pill-log habits this is the master switch; the
                    // gap itself is set per pill below.
                    onSetDays(
                        habitName,
                        if (enabled) null else MissedReminders.DEFAULT_DAYS
                    )
                }
            )
        }

        if (!enabled) return@Column

        if (isPillLog) {
            // The per-pill gaps live in a pop-up, not as a list to scroll
            // past in the edit panel.
            var showPills by remember(habitName) { mutableStateOf(false) }
            Spacer(modifier = Modifier.height(4.dp))
            PillPickerRow(
                label = if (pillDays.isEmpty()) "Choose pills to watch…"
                    else "Pills watched: ${pillDays.size} ▸",
                highlight = pillDays.isNotEmpty()
            ) { showPills = true }
            if (showPills) {
                PillReminderDialog(
                    title = "⏰ Missed reminder",
                    hint = "Remind me after this many days without each pill:",
                    count = pillDays.size,
                    onDismiss = { showPills = false }
                ) {
                    // Pills with a reminder first, then the rest of the catalog.
                    for (pill in remember(pillDays, catalog) {
                        val set = pillDays.keys
                        catalog.sortedBy { it.lowercase() }.sortedByDescending { it in set }
                    }) {
                        PillReminderRow(
                            pill = pill,
                            days = pillDays[pill],
                            onSetDays = { onSetPillDays(habitName, pill, it) }
                        )
                    }
                }
            }
        } else {
            val d = days ?: MissedReminders.DEFAULT_DAYS
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "  After", color = Color(0xFFAAAAAA), fontSize = 12.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DaysStepper(days = d) { onSetDays(habitName, it) }
                    Text(
                        text = noun(d),
                        color = Color(0xFFAAAAAA), fontSize = 12.sp,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
            }
        }

        // Daily check time — shared by every missed reminder.
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showTime = !showTime }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "  Remind daily at ",
                color = Color(0xFF888888), fontSize = 11.sp
            )
            Text(
                text = checkTime,
                color = Color(0xFF66CCFF), fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            Text(text = " ▸", color = Color(0xFF888888), fontSize = 11.sp)
        }
        if (showTime) {
            var hour24 by remember(habitName) {
                mutableIntStateOf(checkTime.substringBefore(':')?.toIntOrNull() ?: 20)
            }
            var minute by remember(habitName) {
                mutableIntStateOf(checkTime.substringAfter(':')?.toIntOrNull() ?: 0)
            }
            TimeWheelPicker(
                hour24 = hour24,
                minute = minute,
                onTimeChange = { h, m -> hour24 = h; minute = m },
                compact = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showTime = false }) {
                    Text("Cancel", fontSize = 12.sp)
                }
                TextButton(onClick = {
                    onSetTime(String.format("%02d:%02d", hour24, minute))
                    showTime = false
                }) {
                    Text("Save", fontSize = 12.sp)
                }
            }
        }
    }
}

/** Full-width tappable row that opens a pill pop-up. */
@Composable
internal fun PillPickerRow(label: String, highlight: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (highlight) Color(0xFF2A2A30) else Color(0xFF222226))
            .border(
                1.dp,
                if (highlight) NagAccent.copy(alpha = 0.6f) else Color(0xFF3A3A40),
                RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = if (highlight) Color(0xFFE0E0E0) else Color(0xFFAAAAAA),
            fontSize = 12.sp,
            fontWeight = if (highlight) FontWeight.Medium else FontWeight.Normal,
            modifier = Modifier.weight(1f)
        )
        Text(text = if (highlight) "Edit" else "Set", color = NagAccent, fontSize = 12.sp)
    }
}

/** One pill of a pill-log habit: switch + "after N days" stepper. */
@Composable
private fun PillReminderRow(
    pill: String,
    days: Int?,
    onSetDays: (Int?) -> Unit
) {
    val on = days != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = pill,
            color = if (on) Color(0xFFE0E0E0) else Color(0xFF999999),
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
        if (on) {
            Spacer(modifier = Modifier.width(8.dp))
            DaysStepper(days = days!!) { onSetDays(it) }
        }
        NagSwitch(
            checked = on,
            onToggle = { onSetDays(if (on) null else MissedReminders.DEFAULT_DAYS) },
            compact = true
        )
    }
}

/** − / value / + stepper for a gap in days (1..365). */
@Composable
private fun DaysStepper(days: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton("−", enabled = days > 1) { onChange((days - 1).coerceAtLeast(1)) }
        Text(
            text = "$days d",
            color = NagAccent,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .width(34.dp)
                .padding(horizontal = 2.dp)
        )
        StepButton("+", enabled = days < 365) { onChange((days + 1).coerceAtMost(365)) }
    }
}
@Composable
private fun StepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(if (enabled) NagTrack else Color(0xFF2A2A2A))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (enabled) NagAccent else Color(0xFF555555), fontSize = 15.sp)
    }
}

@Composable
private fun NagSwitch(checked: Boolean, onToggle: () -> Unit, compact: Boolean = false) {
    Switch(
        checked = checked,
        onCheckedChange = { onToggle() },
        modifier = if (compact) Modifier.padding(start = 4.dp) else Modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = NagAccent,
            checkedTrackColor = NagTrack,
            uncheckedThumbColor = Color(0xFF888888),
            uncheckedTrackColor = Color(0xFF333333)
        )
    )
}
