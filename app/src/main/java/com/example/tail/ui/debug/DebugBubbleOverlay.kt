package com.example.tail.ui.debug

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.data.debug.DebugPreferences
import com.example.tail.data.debug.DevItemStatus
import com.example.tail.data.debug.DevRepository
import com.example.tail.ui.dev.DevSideKey
import kotlin.math.roundToInt

// Semantic colors for the debug bubble indicators
private val BubbleCyan = Color(0xFF00BCD4)
private val BubbleOrange = Color(0xFFFF9800)
private val BubbleGreen = Color(0xFF4CAF50)

/**
 * A draggable floating bubble for Tail's own dev popup.
 *
 * - Draggable around the screen, and remembers nothing: it starts where it
 *   always did
 * - Orange, pulsing, with a count while something is waiting for the
 *   laptop; a green dot when notes are merely saved; cyan when all is clear
 * - Tapping opens the dev popup (`DevPopupActivity`) on the screen showing
 * - Only visible when debug mode is enabled in settings
 */
@Composable
fun DebugBubbleOverlay(
    currentRoute: String?,
    debugPrefs: DebugPreferences,
    devRepo: DevRepository
) {
    val prefsSnapshot by debugPrefs.snapshot.collectAsState()
    if (!prefsSnapshot.debugModeEnabled) return

    val context = LocalContext.current
    val items by devRepo.items.collectAsState()
    val mine = items.filter { it.project == "tail" }
    val waiting = mine.count { it.status == DevItemStatus.PENDING || it.status == DevItemStatus.REFUSED }
    val saved = mine.count { it.status == DevItemStatus.DRAFT && !it.isBlank }
    val onThisScreen = mine.any { it.screenRoute == currentRoute && currentRoute != null }

    // Drag state
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val screenWidthPx = with(density) { config.screenWidthDp.dp.toPx() }
    val screenHeightPx = with(density) { config.screenHeightDp.dp.toPx() }
    val bubbleSize = 48.dp
    val bubbleSizePx = with(density) { bubbleSize.toPx() }

    var offsetX by remember { mutableFloatStateOf(16f) }
    var offsetY by remember { mutableFloatStateOf(screenHeightPx * 0.4f) }

    // Pulsing animation while something needs the laptop
    val infiniteTransition = rememberInfiniteTransition(label = "badgePulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(600),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        // The bubble — draggable + clickable
        Box(
            modifier = Modifier
                .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                .size(bubbleSize)
                .shadow(8.dp, CircleShape)
                .clip(CircleShape)
                .background(
                    when {
                        waiting > 0 -> BubbleOrange.copy(alpha = pulseAlpha)
                        saved > 0 -> BubbleGreen.copy(alpha = pulseAlpha)
                        else -> BubbleCyan.copy(alpha = 0.85f)
                    }
                )
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        offsetX = (offsetX + dragAmount.x)
                            .coerceIn(0f, screenWidthPx - bubbleSizePx)
                        offsetY = (offsetY + dragAmount.y)
                            .coerceIn(0f, screenHeightPx - bubbleSizePx)
                    }
                }
                .clickable { DevSideKey.openForTail(context, currentRoute) },
            contentAlignment = Alignment.Center
        ) {
            Text(
                "🐛",
                fontSize = 22.sp,
                modifier = Modifier.align(Alignment.Center)
            )

            // Badge = notes waiting for the laptop (for Tail as a whole)
            if (waiting > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 2.dp, y = (-6).dp)
                        .size(20.dp)
                        .shadow(4.dp, CircleShape)
                        .clip(CircleShape)
                        .background(Color.Yellow),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = waiting.toString(),
                        color = Color.Black,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else if (saved > 0) {
                // Green dot = notes saved on this screen
                if (onThisScreen) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 2.dp, y = (-6).dp)
                            .size(14.dp)
                            .shadow(3.dp, CircleShape)
                            .clip(CircleShape)
                            .background(BubbleGreen)
                    )
                }
            }
        }
    }
}
