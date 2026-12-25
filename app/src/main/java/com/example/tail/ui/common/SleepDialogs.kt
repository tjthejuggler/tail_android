package com.example.tail.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.tail.data.Habit
import com.example.tail.data.health.SleepRecord
import com.example.tail.ui.theme.TailAccentButton
import com.example.tail.ui.theme.TailDialogTitle
import com.example.tail.ui.theme.TailFieldLabel
import com.example.tail.ui.theme.TailSurfaces
import com.example.tail.ui.theme.tailChip
import com.example.tail.ui.theme.tailPanel
import com.example.tail.ui.theme.tailWell
import com.example.tail.ui.viewmodel.HabitViewModel
import com.example.tail.ui.viewmodel.loadSleepConditionsHistory
import com.example.tail.ui.viewmodel.loadSleepRecord
import com.example.tail.ui.viewmodel.saveSleepTimeEntry
import com.example.tail.ui.viewmodel.saveWakeSurveyEntry
import com.example.tail.ui.viewmodel.sleepVariantOf
import java.time.LocalTime

/** Current wall-clock time as minutes since midnight — the default position
 *  for the bed/wake time wheels: opening the dialog at tap time pre-sets the
 *  wheel to "now". */
private fun nowMinutesOfDay(): Int = LocalTime.now().let { it.hour * 60 + it.minute }

/** Palette of the two sleep dialogs (indigo night, amber morning). */
private val SleepAccent = Color(0xFF9FA8FF)
private val WakeAccent = Color(0xFFFFB74D)

/** Tint of an unselected chip on the steel panel. */
private val ChipIdle = Color(0xFF5C5C6A)

/** Holder for the sleep-suite dialog state — kept out of HabitGridScreen so
 *  the grid composable stays under the JVM 64KB method-size limit. */
internal class SleepDialogStateHolder {
    var habit: Habit? by mutableStateOf(null)
    var record: SleepRecord by mutableStateOf(SleepRecord())
    var options: List<String> by mutableStateOf(emptyList())
}

/**
 * Opens the sleep dialog for [habit], pre-fetching the stored record (dialog
 * pre-fill) and the past-conditions suggestion list. Returns false when the
 * habit has no sleep variant configured (caller falls back to edit mode).
 */
internal fun openSleepDialog(
    holder: SleepDialogStateHolder,
    viewModel: HabitViewModel,
    habit: Habit,
    date: java.time.LocalDate
): Boolean {
    when (viewModel.sleepVariantOf(habit.name)) {
        com.example.tail.data.SLEEP_VARIANT_SLEEP_TIME,
        com.example.tail.data.SLEEP_VARIANT_WAKE_TIME -> {}
        else -> return false
    }
    holder.habit = habit
    holder.record = SleepRecord()
    holder.options = emptyList()
    val dateStr = com.example.tail.data.dateString(date)
    viewModel.loadSleepRecord(habit.name, dateStr) { rec ->
        if (holder.habit?.name == habit.name) holder.record = rec
    }
    viewModel.loadSleepConditionsHistory(habit.name) { opts ->
        if (holder.habit?.name == habit.name) holder.options = opts
    }
    return true
}

/**
 * Stateful renderer for the sleep-suite dialog: reads [holder] and delegates
 * to [SleepDialogHost]. One-line call from HabitGridScreen keeps that
 * composable under the JVM method-size limit.
 */
@Composable
internal fun SleepDialogRenderer(
    holder: SleepDialogStateHolder,
    viewModel: HabitViewModel,
    date: java.time.LocalDate,
    onDismiss: () -> Unit
) {
    holder.habit?.let { habit ->
        SleepDialogHost(
            habit = habit,
            record = holder.record,
            options = holder.options,
            date = date,
            viewModel = viewModel,
            onDismiss = onDismiss
        )
    }
}

/**
 * Host composable that picks the right sleep dialog for the tapped habit's
 * variant and dispatches saves through [viewModel]. Extracted from
 * HabitGridScreen so the grid composable stays under the JVM method-size
 * limit.
 */
@Composable
internal fun SleepDialogHost(
    habit: Habit,
    record: SleepRecord,
    options: List<String>,
    date: java.time.LocalDate,
    viewModel: HabitViewModel,
    onDismiss: () -> Unit
) {
    when (viewModel.sleepVariantOf(habit.name)) {
        com.example.tail.data.SLEEP_VARIANT_SLEEP_TIME -> {
            SleepTimeDialog(
                habitName = habit.name,
                existing = record,
                options = options,
                onSave = { bedTimes, temp, cond ->
                    viewModel.saveSleepTimeEntry(
                        habitName = habit.name,
                        bedTimes = bedTimes,
                        tempTenths = temp,
                        conditions = cond,
                        date = date,
                        // Stamp mirrors the first bed time so the timestamp
                        // editor and the timeline graph stay aligned.
                        stampTime = bedTimes.firstOrNull()
                            ?.let { "%02d:%02d:00".format(it / 60, it % 60) } ?: "00:00:00"
                    )
                    onDismiss()
                },
                onDismiss = onDismiss
            )
        }
        com.example.tail.data.SLEEP_VARIANT_WAKE_TIME -> {
            WakeTimeDialog(
                habitName = habit.name,
                existing = record,
                onSave = { wakeTimes, aw, awake, q ->
                    viewModel.saveWakeSurveyEntry(
                        habitName = habit.name,
                        wakeTimes = wakeTimes,
                        awakenings = aw,
                        awakeMin = awake,
                        quality = q,
                        date = date,
                        stampTime = wakeTimes.lastOrNull()
                            ?.let { "%02d:%02d:00".format(it / 60, it % 60) } ?: "00:00:00"
                    )
                    onDismiss()
                },
                onDismiss = onDismiss
            )
        }
    }
}

// ── House-style building blocks ──────────────────────────────────────────────

/**
 * Shared dialog body for both sleep-suite dialogs: the app's raised steel
 * panel (bevel border, lit top edge, accent tint) with the title block, a
 * scrollable list of [SleepSection]s and Cancel / Save in the accent family.
 */
@Composable
private fun SleepDialogScaffold(
    emoji: String,
    habitName: String,
    accent: Color,
    subtitle: String,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .shadow(16.dp, TailSurfaces.PanelShape, clip = false, ambientColor = Color.Black.copy(alpha = 0.6f))
                .tailPanel(accent)
                .padding(horizontal = 16.dp, vertical = 18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                TailDialogTitle(title = "$emoji $habitName", accent = accent, subtitle = subtitle)
            }
            Spacer(modifier = Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                content()
            }
            Spacer(modifier = Modifier.height(14.dp))
            SleepSectionDivider(accent)
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = TailSurfaces.TextSecondary)
                }
                Spacer(modifier = Modifier.width(8.dp))
                TailAccentButton(onClick = onSave, accent = accent) {
                    Text("Save", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * One distinct part of the dialog: an accent-barred label over a recessed
 * well that holds the section's controls, so each block reads as its own
 * pocket in the sheet.
 */
@Composable
private fun SleepSection(
    label: String,
    accent: Color,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            TailFieldLabel(text = label, accent = accent, modifier = Modifier.weight(1f))
            trailing?.invoke()
        }
        Spacer(modifier = Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(TailSurfaces.WellShape)
                .tailWell(accent, edgeAlpha = 0.45f)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            content()
        }
    }
}

/** Thin accent line fading out toward both edges, between sections. */
@Composable
private fun SleepSectionDivider(accent: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(accent.copy(alpha = 0f), accent.copy(alpha = 0.4f), accent.copy(alpha = 0f))
                )
            )
    )
}

/** Small tappable chip: accent-lit when [selected], dull steel otherwise. */
@Composable
private fun SleepChip(
    text: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = if (selected) accent else ChipIdle
    Box(
        modifier = modifier
            .tailChip(tint)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (selected) accent else TailSurfaces.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/** Text-field colours that match the panel: accent focus ring, light text. */
@Composable
private fun sleepFieldColors(accent: Color) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TailSurfaces.TextPrimary,
    unfocusedTextColor = TailSurfaces.TextPrimary,
    focusedBorderColor = accent,
    unfocusedBorderColor = Color(0xFF4A4A54),
    focusedLabelColor = accent,
    unfocusedLabelColor = TailSurfaces.TextSecondary,
    cursorColor = accent,
    focusedPlaceholderColor = TailSurfaces.TextFaint,
    unfocusedPlaceholderColor = TailSurfaces.TextFaint
)

/**
 * SLEEP-TIME variant dialog.
 *
 * - Bed times: ANY NUMBER of [TimeWheelPicker]s (start with one, pre-set to
 *   the current wall-clock time when the dialog opens); "+ Add" appends
 *   another wheel for naps / split nights, and every wheel but the last can
 *   be removed.
 * - Room temperature: numeric text field (°C, one decimal allowed) with
 *   quick chips for common values and a "clear" chip.
 * - Sleep conditions: a text field with an Add chip feeding a CHECKBOX
 *   list that combines everything added in this session with every
 *   conditions string ever used on past nights ([options], most recent
 *   first); any number of entries can be selected; the selected items are
 *   saved comma-joined (none selected clears the stored conditions).
 *
 * [existing] pre-fills the dialog from an earlier same-night entry.
 */
@Composable
fun SleepTimeDialog(
    habitName: String,
    existing: SleepRecord,
    options: List<String>,
    onSave: (bedTimes: List<Int>, tempTenths: Int?, conditions: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val accent = SleepAccent
    // The dialog is FRESH on every open: one bed wheel at the current time,
    // blank temperature and no pre-selected conditions — saved entries are
    // APPENDED to the day's stored list, and blank temp/conditions keep the
    // stored values (merge treats them as null). Re-keying on [existing]
    // (which loads asynchronously) re-seeds the fresh state exactly once.
    var bedTimes by remember(existing) { mutableStateOf(listOf(nowMinutesOfDay())) }
    var tempText by remember(existing) { mutableStateOf("") }
    // Selected conditions as a set — stored back comma-joined on save.
    var selectedConds by remember(existing) { mutableStateOf(emptySet<String>()) }
    // Condition entries added in THIS dialog session.
    var addedConds by remember(existing) { mutableStateOf(emptyList<String>()) }
    var newCond by remember { mutableStateOf("") }

    /** Checkbox list: newly added entries first, then everything ever used. */
    val allCondOptions = (addedConds + options).distinct()

    val tempTenths: Int? = tempText.trim().replace(',', '.').toDoubleOrNull()
        ?.let { (it * 10).toInt().takeIf { t -> t in -400..600 } } // −40..60 °C sanity

    SleepDialogScaffold(
        emoji = "😴",
        habitName = habitName,
        accent = accent,
        subtitle = "Sleep time · tonight's conditions",
        onSave = {
            val conditions = allCondOptions.filter { it in selectedConds }
                .joinToString(", ")
                .trim()
            onSave(bedTimes, tempTenths, conditions)
        },
        onDismiss = onDismiss
    ) {
        SleepSection(label = "Bed times", accent = accent, trailing = {
            SleepChip(text = "+ Add", selected = true, accent = accent, onClick = { bedTimes = bedTimes + nowMinutesOfDay() })
        }) {
            bedTimes.forEachIndexed { i, t ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (bedTimes.size > 1) {
                        Text(text = "#${i + 1}", color = TailSurfaces.TextSecondary, fontSize = 11.sp)
                    }
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TimeWheelPicker(
                            hour24 = t / 60,
                            minute = t % 60,
                            onTimeChange = { h, m -> bedTimes = bedTimes.toMutableList().also { it[i] = h * 60 + m } },
                            accent = accent
                        )
                    }
                    if (bedTimes.size > 1) {
                        SleepChip(
                            text = "✕", selected = false, accent = accent,
                            onClick = { bedTimes = bedTimes.filterIndexed { idx, _ -> idx != i } }
                        )
                    }
                }
            }
        }

        SleepSectionDivider(accent)

        SleepSection(
            label = "Room temperature (°C)", accent = accent,
            trailing = {
                val current = tempTenths?.let { String.format(java.util.Locale.US, "%.1f °C", it / 10.0) }
                if (current != null) {
                    SleepChip(text = current, selected = true, accent = accent, onClick = { tempText = "" })
                }
            }
        ) {
            OutlinedTextField(
                value = tempText,
                onValueChange = { v ->
                    tempText = v.filter { it.isDigit() || it == '.' || it == ',' }.take(5)
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                placeholder = { Text("e.g. 19.5", fontSize = 12.sp) },
                singleLine = true,
                colors = sleepFieldColors(accent),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("17", "18", "19", "20", "21").forEach { t ->
                    SleepChip(text = t, selected = tempText == t, accent = accent, onClick = { tempText = t })
                }
            }
        }

        SleepSectionDivider(accent)

        SleepSection(label = "Sleep conditions", accent = accent) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newCond,
                    onValueChange = { newCond = it.take(100) },
                    placeholder = {
                        Text("fan, window open, heavy blanket…", fontSize = 12.sp, color = TailSurfaces.TextFaint)
                    },
                    singleLine = true,
                    colors = sleepFieldColors(accent),
                    modifier = Modifier.weight(1f)
                )
                SleepChip(
                    text = "+ Add", selected = true, accent = accent,
                    onClick = {
                        val parts = newCond.split(',')
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                        if (parts.isNotEmpty()) {
                            addedConds = (addedConds + parts).distinct()
                            selectedConds = selectedConds + parts.toSet()
                            newCond = ""
                        }
                    }
                )
            }
            if (allCondOptions.isNotEmpty()) {
                Text("Select all that apply:", color = TailSurfaces.TextSecondary, fontSize = 11.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    allCondOptions.forEach { opt ->
                        val checked = opt in selectedConds
                        SleepChip(
                            text = (if (checked) "✓ " else "") + opt,
                            selected = checked,
                            accent = accent,
                            onClick = {
                                selectedConds = if (checked) selectedConds - opt else selectedConds + opt
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * WAKE-TIME variant dialog — ANY NUMBER of wake wheels (one per sleep
 * segment; each wake pairs with the most recent bed time before it) plus the
 * mini survey: number of awakenings, minutes spent awake, and perceived
 * overall quality on a 1–10 rating strip. All survey answers are optional;
 * the wake times alone save fine, and tapping the current rating clears it.
 */
@Composable
fun WakeTimeDialog(
    habitName: String,
    existing: SleepRecord,
    onSave: (wakeTimes: List<Int>, awakenings: Int?, awakeMin: Int?, quality: Int?) -> Unit,
    onDismiss: () -> Unit
) {
    val accent = WakeAccent
    // The dialog is FRESH on every open: one wake wheel at the current time
    // and a blank survey — saved entries are APPENDED to the day's stored
    // list, and blank survey answers keep the stored values (merge treats
    // them as null). Re-keying on [existing] re-seeds the fresh state once.
    var wakeTimes by remember(existing) { mutableStateOf(listOf(nowMinutesOfDay())) }
    var awText by remember(existing) { mutableStateOf("") }
    var awakeText by remember(existing) { mutableStateOf("") }
    var quality by remember(existing) { mutableStateOf<Int?>(null) } // null = not rated

    SleepDialogScaffold(
        emoji = "🌅",
        habitName = habitName,
        accent = accent,
        subtitle = "Wake time · night survey",
        onSave = {
            onSave(
                wakeTimes,
                awText.toIntOrNull()?.coerceIn(0, 99),
                awakeText.toIntOrNull()?.coerceIn(0, 1439),
                quality?.takeIf { it in 1..10 }
            )
        },
        onDismiss = onDismiss
    ) {
        SleepSection(label = "Wake times", accent = accent, trailing = {
            SleepChip(text = "+ Add", selected = true, accent = accent, onClick = { wakeTimes = wakeTimes + nowMinutesOfDay() })
        }) {
            wakeTimes.forEachIndexed { i, t ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (wakeTimes.size > 1) {
                        Text(text = "#${i + 1}", color = TailSurfaces.TextSecondary, fontSize = 11.sp)
                    }
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TimeWheelPicker(
                            hour24 = t / 60,
                            minute = t % 60,
                            onTimeChange = { h, m -> wakeTimes = wakeTimes.toMutableList().also { it[i] = h * 60 + m } },
                            accent = accent
                        )
                    }
                    if (wakeTimes.size > 1) {
                        SleepChip(
                            text = "✕", selected = false, accent = accent,
                            onClick = { wakeTimes = wakeTimes.filterIndexed { idx, _ -> idx != i } }
                        )
                    }
                }
            }
        }

        SleepSectionDivider(accent)

        SleepSection(label = "Night survey", accent = accent) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = awText,
                    onValueChange = { v -> awText = v.filter { it.isDigit() }.take(2) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("Awakenings", fontSize = 10.sp) },
                    placeholder = { Text("0", fontSize = 12.sp) },
                    singleLine = true,
                    colors = sleepFieldColors(accent),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = awakeText,
                    onValueChange = { v -> awakeText = v.filter { it.isDigit() }.take(4) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("Awake (min)", fontSize = 10.sp) },
                    placeholder = { Text("0", fontSize = 12.sp) },
                    singleLine = true,
                    colors = sleepFieldColors(accent),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        SleepSectionDivider(accent)

        // ── Quality: a 1–10 strip of lit cells (tap the same cell to clear) ──
        SleepSection(label = "Overall sleep quality (1–10)", accent = accent, trailing = {
            Text(
                text = quality?.let { "$it / 10" } ?: "not rated",
                color = if (quality != null) accent else TailSurfaces.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (n in 1..10) {
                    val lit = quality != null && n <= quality!!
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .tailChip(if (lit) accent else ChipIdle, RoundedCornerShape(8.dp))
                            .clickable { quality = if (quality == n) null else n },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "$n",
                            color = if (lit) accent else TailSurfaces.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
