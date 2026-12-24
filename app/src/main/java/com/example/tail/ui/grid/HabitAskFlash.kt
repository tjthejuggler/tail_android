package com.example.tail.ui.grid

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Seconds the one-time ask flash stays on screen before it hides itself. */
const val HABIT_ASK_FLASH_SECONDS = 12

/**
 * A flash shown at the bottom of the screen (same style as
 * [HabitIncrementToast]) for a pending habit-ask notification. Used for the
 * movie-bridge asks and the scheduled habit asks.
 *
 * Unlike the old movie flash there is NO auto-confirm: when the timeout
 * expires the flash simply hides and the ask keeps waiting in the
 * notification center (and as a system notification) until it is answered.
 *
 * @param title Headline (movie title or habit name)
 * @param question The yes/no question (e.g. "Watched this?")
 * @param metaLabel Optional extra info (e.g. "113 min" or "Scheduled 22:0" +
 *   the entry time)
 * @param visible Whether the flash is currently showing
 * @param editableMovieMinutes Non-null for movie asks: the file-derived watch
 *   length, shown in an editable Length wheel so a partial watch can be
 *   logged with the actually-watched minutes.
 * @param onConfirm "Yes" — applies the yes effect everywhere; carries the
 *   (possibly edited) minutes override for movie asks
 * @param onDismiss "No" — applies the no effect everywhere
 * @param modifier Optional modifier for positioning (e.g. alignment in a Box)
 */
@Composable
fun HabitAskFlash(
    title: String,
    question: String,
    metaLabel: String?,
    visible: Boolean,
    editableMovieMinutes: Int? = null,
    onConfirm: (minutesOverride: Int?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onHide: () -> Unit = {}
) {
    // Editable watch length for movie asks — seeded from the file length;
    // whatever is set here rides along with the Yes.
    var minutes by remember(title) {
        mutableIntStateOf(editableMovieMinutes ?: 0)
    }
    // Auto-hide after the timeout — the ask is NOT answered here; it keeps
    // waiting in the notification center (and as a system notification).
    LaunchedEffect(visible) {
        if (visible) {
            delay(HABIT_ASK_FLASH_SECONDS * 1000L)
            onHide()
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                // Bounded card: without a width cap a long question took the
                // whole row and squeezed the texts beside it to one letter
                // per line, growing the card to fill the screen.
                .padding(horizontal = 12.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .background(Color(0xFF2A2A2E), RoundedCornerShape(12.dp))
                .border(1.dp, Color(0xFF444444), RoundedCornerShape(12.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Headline — its own line, wraps to at most two.
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFFFD700),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                // The question — its own line so it always has the full card width.
                Text(
                    text = question,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = Color(0xFFDDDDDD),
                    modifier = Modifier.fillMaxWidth()
                )
                // Meta + hint, one quiet line beneath.
                Text(
                    text = listOfNotNull(metaLabel?.let { "· $it" }, "(waits in 🔔 if unanswered)")
                        .joinToString("  "),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Normal,
                    color = Color(0xFF888888),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                // Editable length (movie asks only) — partial watches can be
                // logged with the actually-watched minutes instead of the
                // full file length.
                if (editableMovieMinutes != null) {
                    MovieMinutesWheelRow(
                        minutes = minutes,
                        onMinutesChange = { minutes = it }
                    )
                }

                // Buttons row — always on its own line below the question
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .background(Color(0xFF1B5E20), RoundedCornerShape(6.dp))
                            .clickable { onConfirm(editableMovieMinutes?.let { minutes }) }
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "✓ Yes",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                    Box(
                        modifier = Modifier
                            .background(Color(0xFF5A1A1A), RoundedCornerShape(6.dp))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "✗ No",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFFF8888),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
