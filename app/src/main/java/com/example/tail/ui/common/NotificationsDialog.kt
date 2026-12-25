package com.example.tail.ui.common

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import com.example.tail.data.HabitNotification
import com.example.tail.data.tailcue.TailCue
import com.example.tail.notify.TailCueFeedback
import com.example.tail.ui.grid.MovieMinutesWheelRow
import com.example.tail.ui.theme.TailDialogTitle
import com.example.tail.ui.theme.TailFieldLabel
import com.example.tail.ui.theme.TailSurfaces
import com.example.tail.ui.theme.tailChip
import com.example.tail.ui.theme.tailPanel
import com.example.tail.ui.theme.tailWell
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter

private val ASK_TIME_FMT = DateTimeFormatter.ofPattern("MMM d · HH:mm")

/**
 * The in-app notification center — the list of pending habit asks waiting for
 * a Yes/No answer. Opened from the 🔔 icon in the top bar.
 *
 * Every ask shown here also exists as a system notification and flashed once
 * on the first app open after it was created; answering here removes it
 * everywhere.
 */
@Composable
fun NotificationsDialog(
    notifications: List<HabitNotification>,
    onAnswer: (HabitNotification, Boolean, Int?) -> Unit,
    onDismiss: () -> Unit,
    /** Opens the App Stats screen; used by the app-stats record notices. */
    onOpenAppStats: () -> Unit = {}
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .shadow(16.dp, TailSurfaces.PanelShape, clip = false, ambientColor = Color.Black.copy(alpha = 0.6f))
                .tailPanel(accent = TailSurfaces.Blue)
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                TailDialogTitle(
                    title = "🔔 Notifications",
                    accent = TailSurfaces.Blue,
                    subtitle = if (notifications.isEmpty()) "Inbox" else "${notifications.size} waiting"
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            if (notifications.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tailWell()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .tailChip(TailSurfaces.Green, RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) { Text("✓", color = TailSurfaces.Green, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "All caught up",
                        color = TailSurfaces.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Nothing needs an answer.",
                        color = TailSurfaces.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    notificationSections(notifications).forEach { section ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            TailFieldLabel(
                                text = "${section.label} · ${section.items.size}",
                                accent = section.accent
                            )
                            // Each section sits in a recessed well, so the
                            // raised cards inside read as sitting in a pocket.
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(TailSurfaces.WellShape)
                                    // Keep the cards' shadows inside the well,
                                    // so they cannot poke out past its corners.
                                    .tailWell(section.accent, edgeAlpha = 0.3f)
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                section.items.forEach { ask ->
                                    when (section.kind) {
                                        SectionKind.CUE -> CueWarningRow(ask = ask)
                                        else -> NotificationAskRow(
                                            ask = ask,
                                            onAnswer = onAnswer,
                                            onOpenAppStats = onOpenAppStats
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("Close", color = TailSurfaces.TextSecondary, fontSize = 13.sp)
            }
        }
    }
}

private enum class SectionKind { QUESTION, NOTICE, CUE }

private class NotificationSection(
    val kind: SectionKind,
    val label: String,
    val accent: Color,
    val items: List<HabitNotification>
)

/**
 * Splits the inbox into the three kinds of thing that can land here, most
 * urgent first: asks that change a habit when answered, one-tap notices
 * and warnings, and TailCue predictions that only take feedback.
 */
private fun notificationSections(notifications: List<HabitNotification>): List<NotificationSection> {
    val cue = notifications.filter { it.id.startsWith(TailCue.ASK_PREFIX) }
    val notices = notifications.filter {
        !it.id.startsWith(TailCue.ASK_PREFIX) && it.type in NOTICED_TYPES
    }
    val questions = notifications.filter {
        !it.id.startsWith(TailCue.ASK_PREFIX) && it.type !in NOTICED_TYPES
    }
    return listOf(
        NotificationSection(SectionKind.QUESTION, "Needs an answer", TailSurfaces.Amber, questions),
        NotificationSection(SectionKind.NOTICE, "Notices", TailSurfaces.Blue, notices),
        NotificationSection(SectionKind.CUE, "TailCue warnings", TailSurfaces.Purple, cue)
    ).filter { it.items.isNotEmpty() }
}

/** Types that only need acknowledging (their Yes is a no-op). */
private val NOTICED_TYPES = setOf(
    HabitNotification.TYPE_INFO,
    HabitNotification.TYPE_MISSED,
    HabitNotification.TYPE_DEADLINE
)

/**
 * A card that sits on top of a section well: steel gradient lit at the top,
 * a lit top edge and shadowed bottom edge, and a tint of the section accent.
 */
@Composable
private fun Modifier.raisedCard(accent: Color, shape: Shape = RoundedCornerShape(12.dp)): Modifier {
    val body = accent.copy(alpha = 0.06f).compositeOver(Color(0xFF232328))
    val lit = accent.copy(alpha = 0.13f).compositeOver(Color(0xFF34343C))
    return this
        .shadow(4.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.5f))
        .background(Brush.verticalGradient(listOf(lit, body)), shape)
        .border(
            1.dp,
            Brush.verticalGradient(
                listOf(accent.copy(alpha = 0.55f), Color(0xFF0A0A0C), Color(0xFF4A4A54))
            ),
            shape
        )
        .drawWithContent {
            drawRect(
                brush = Brush.horizontalGradient(
                    listOf(accent.copy(alpha = 0f), accent.copy(alpha = 0.7f), accent.copy(alpha = 0f))
                ),
                topLeft = Offset(size.width * 0.1f, 0f),
                size = Size(size.width * 0.8f, 1.5.dp.toPx())
            )
            drawContent()
        }
}

/**
 * Raised pill button. Light comes from the top, so the fill is brighter at
 * the top edge and the top border is lit; the text sits on the front face.
 */
@Composable
private fun Modifier.pillButton(accent: Color): Modifier {
    val shape = RoundedCornerShape(8.dp)
    return this
        .shadow(
            3.dp,
            shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.5f),
            spotColor = Color.Black.copy(alpha = 0.5f)
        )
        .background(
            Brush.verticalGradient(listOf(accent.copy(alpha = 0.42f), accent.copy(alpha = 0.16f))),
            shape
        )
        .border(
            1.dp,
            Brush.verticalGradient(listOf(accent.copy(alpha = 0.75f), accent.copy(alpha = 0.25f))),
            shape
        )
}

/** Icon badge on a card: a small raised tile in the type's accent. */
@Composable
private fun TypeBadge(emoji: String, accent: Color) {
    Box(
        modifier = Modifier
            .tailChip(accent, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(emoji, fontSize = 13.sp)
    }
}

/**
 * One pending ask with its Yes/No buttons (a single OK for info notices).
 * Movie asks also show the editable Length wheel — the file-derived watch
 * length by default, overridable for partially-watched movies.
 */
@Composable
private fun NotificationAskRow(
    ask: HabitNotification,
    onAnswer: (HabitNotification, Boolean, Int?) -> Unit,
    onOpenAppStats: () -> Unit = {}
) {
    // Editable watch length for movie asks (partial watches).
    var movieMinutes by remember(ask.id) {
        mutableIntStateOf(
            if (ask.type == HabitNotification.TYPE_MOVIE) {
                HabitNotification.parseMoviePayload(ask.payload).second
            } else 0
        )
    }
    val isMovie = ask.type == HabitNotification.TYPE_MOVIE
    val isNotice = ask.type in NOTICED_TYPES
    val (emoji, accent) = when (ask.type) {
        HabitNotification.TYPE_MOVIE -> "🎬" to TailSurfaces.Amber
        HabitNotification.TYPE_INFO -> "⚠️" to TailSurfaces.Blue
        HabitNotification.TYPE_MISSED -> "⏰" to TailSurfaces.Red
        HabitNotification.TYPE_DEADLINE -> "⏳" to TailSurfaces.Gold
        else -> "❓" to TailSurfaces.Green
    }
    val timeLabel = try {
        ASK_TIME_FMT.format(Instant.ofEpochMilli(ask.createdAtMillis).atZone(ZoneId.systemDefault()))
    } catch (e: Exception) {
        ""
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .raisedCard(accent)
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(emoji = emoji, accent = accent)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = ask.title,
                color = TailSurfaces.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = timeLabel,
                color = TailSurfaces.TextFaint,
                fontSize = 10.sp
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = ask.question,
            color = TailSurfaces.TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 2.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))
        // Editable length (movie asks only).
        if (isMovie) {
            MovieMinutesWheelRow(
                minutes = movieMinutes,
                onMinutesChange = { movieMinutes = it }
            )
            Spacer(modifier = Modifier.height(10.dp))
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isNotice) {
                // Informational — acknowledging removes it everywhere; the
                // answer value itself is a no-op for this type.
                Box(
                    modifier = Modifier
                        .pillButton(TailSurfaces.Blue)
                        .clickable { onAnswer(ask, true, null) }
                        .padding(horizontal = 18.dp, vertical = 7.dp)
                ) {
                    Text("✓ OK", color = TailSurfaces.Blue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Box(
                    modifier = Modifier
                        .pillButton(TailSurfaces.Green)
                        .clickable { onAnswer(ask, true, if (isMovie) movieMinutes else null) }
                        .padding(horizontal = 18.dp, vertical = 7.dp)
                ) {
                    Text("✓ Yes", color = TailSurfaces.Green, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Box(
                    modifier = Modifier
                        .pillButton(TailSurfaces.Red)
                        .clickable { onAnswer(ask, false, null) }
                        .padding(horizontal = 18.dp, vertical = 7.dp)
                ) {
                    Text("✗ No", color = TailSurfaces.Red, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(modifier = Modifier.width(4.dp))
            if (ask.id.startsWith("appstats:")) {
                // App-stats record notice — the label doubles as a link to
                // the App Stats screen (same deep link as the system
                // notification's tap action).
                Text(
                    text = "${ask.habitName} ›",
                    color = TailSurfaces.Blue,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { onOpenAppStats() }
                )
            } else {
                Text(
                    text = ask.habitName,
                    color = TailSurfaces.TextFaint,
                    fontSize = 10.sp
                )
            }
        }
    }
}


/**
 * A TailCue predictive warning: what's coming, why, and what to do about it.
 *
 * 👍 / 👎 (optionally with a note explaining WHY — that note is what steers
 * future warnings and research in TailCue) or a plain ✓ dismiss. Feedback is
 * sent to the PC via the bridge; the full history with ratings lives in the
 * TailCue webapp.
 */
@Composable
private fun CueWarningRow(ask: HabitNotification) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var noteFor by remember { mutableStateOf<Int?>(null) }   // 1 | -1 | null
    var noteText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val advice = TailCue.parseAdvice(ask.payload)
    val timeLabel = try {
        ASK_TIME_FMT.format(Instant.ofEpochMilli(ask.createdAtMillis).atZone(ZoneId.systemDefault()))
    } catch (e: Exception) {
        ""
    }

    // Pending note dialog: explain WHY you like/dislike this warning.
    noteFor?.let { rating ->
        AlertDialog(
            onDismissRequest = { noteFor = null },
            title = { androidx.compose.material3.Text(
                if (rating == 1) "👍 Why is this warning useful?" else "👎 Why is this warning off?"
            ) },
            text = {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    placeholder = { androidx.compose.material3.Text("Optional note — steers future warnings") },
                    modifier = androidx.compose.ui.Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    busy = true
                    val r = rating
                    val txt = noteText.trim()
                    scope.launch {
                        TailCueFeedback.sendAndDismiss(context, ask, r, txt.ifBlank { null })
                        busy = false
                        noteFor = null
                    }
                }) { androidx.compose.material3.Text("Send") }
            },
            dismissButton = {
                TextButton(onClick = { noteFor = null }) { androidx.compose.material3.Text("Cancel") }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .raisedCard(TailSurfaces.Purple)
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TypeBadge(emoji = "🔔", accent = TailSurfaces.Purple)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = ask.title,
                color = TailSurfaces.Purple,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text(text = timeLabel, color = TailSurfaces.TextFaint, fontSize = 10.sp)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = ask.question,
            color = TailSurfaces.TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 2.dp)
        )
        if (advice.isNotBlank() && !ask.question.contains(advice)) {
            Text(
                text = "💡 $advice",
                color = Color(0xFF9CDCB0),
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp, start = 2.dp)
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .pillButton(TailSurfaces.Green)
                    .clickable(enabled = !busy) { noteFor = 1; noteText = "" }
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            ) { Text("👍", color = Color.White, fontSize = 12.sp) }
            Box(
                modifier = Modifier
                    .pillButton(TailSurfaces.Red)
                    .clickable(enabled = !busy) { noteFor = -1; noteText = "" }
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            ) { Text("👎", color = Color.White, fontSize = 12.sp) }
            Box(
                modifier = Modifier
                    .pillButton(TailSurfaces.Purple)
                    .clickable(enabled = !busy) {
                        busy = true
                        scope.launch {
                            TailCueFeedback.sendAndDismiss(context, ask, 0, null)
                            busy = false
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            ) { Text("✓", color = TailSurfaces.Purple, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            Spacer(modifier = Modifier.width(4.dp))
            Text(text = "TailCue · feedback improves future warnings", color = Color(0xFF666666), fontSize = 9.sp)
        }
    }
}
