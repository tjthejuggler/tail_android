package com.example.tail.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * The two panels that open up from under the habit grid — the edit drawer
 * (orange) and the stats / graph drawer (green).
 *
 * Both are drawn as a floating card: rounded on every corner with a small
 * margin, and the same lit-top-edge / accent-hairline bevel
 * the app's dialogs use ([tailPanel]), so they read as one family. They are
 * deliberately NOT drawn as a sheet flush with the screen edge: the grid's
 * column stops above the navigation bar, so a square-bottomed tray there
 * floats in the wrong place.
 */

/** The card's outer silhouette. */
val TailDrawerShape: Shape = RoundedCornerShape(16.dp)

/** Inside the 3dp bezel — keeps the content's own corners following the card. */
val TailDrawerInnerShape: Shape = RoundedCornerShape(13.dp)

private val BodyTop = Color(0xFF2A2A31)
private val BodyBottom = Color(0xFF141418)
private val Edge = Color(0xFF4A4A56)
private val Bezel = 3.dp

/**
 * Animated drawer. Opening: the card grows upward from the bottom edge of
 * the grid while its content slides up into place, so the grid above yields
 * smoothly instead of jumping. Closing: the reverse — it slides down and
 * folds away. [content] is composed only while the drawer is visible or
 * animating out.
 */
@Composable
fun TailBottomDrawer(
    visible: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier.padding(start = 6.dp, end = 6.dp, bottom = 4.dp),
        enter = expandVertically(
            animationSpec = tween(280, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Top
        ) + fadeIn(tween(180)) + slideInVertically(
            animationSpec = tween(280, easing = FastOutSlowInEasing)
        ) { it / 3 },
        exit = shrinkVertically(
            animationSpec = tween(220, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top
        ) + fadeOut(tween(160)) + slideOutVertically(
            animationSpec = tween(220, easing = FastOutSlowInEasing)
        ) { it / 3 }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // No drop shadow on purpose: it paints a dark patch across
                // the card's whole rectangular bounds, i.e. pointy black
                // corners outside the rounded ones.
                .tailDrawer(accent)
                .padding(Bezel),
            content = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(TailDrawerInnerShape),
                    content = content
                )
            }
        )
    }
}

/**
 * Tiny haptic tick whenever [open] flips — a slightly firmer pulse when the
 * drawer opens, a softer one when it closes. Does nothing on first
 * composition, so restoring a screen with a drawer already open is silent.
 */
@Composable
fun TailDrawerHaptic(open: Boolean) {
    val context = LocalContext.current
    var wasOpen by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        if (wasOpen != open) {
            HabitHaptics.drawerTick(context, opening = open)
            wasOpen = open
        }
    }
}

/**
 * The card: a steel gradient body (the bezel, visible around the content),
 * a thin bevel outline lit along the top edge, and — drawn OVER the content
 * so it shows even when the content paints its own background — a bright
 * top rim with a soft accent glow beneath it, a light left edge, and shaded
 * right and bottom edges. Light comes from the top-left.
 */
fun Modifier.tailDrawer(accent: Color): Modifier = composed {
    val shape = TailDrawerShape
    this
        .clip(shape)
        .background(Brush.verticalGradient(listOf(BodyTop, BodyBottom)), shape)
        .border(
            1.dp,
            Brush.verticalGradient(
                listOf(
                    accent.copy(alpha = 0.6f),
                    Edge,
                    Edge.copy(alpha = 0.7f)
                )
            ),
            shape
        )
        .drawWithContent {
            drawContent()
            val w = size.width
            val h = size.height
            val rim = 1.5.dp.toPx()
            val side = 1.dp.toPx()
            val inset = w * 0.04f
            val innerW = w - inset * 2f

            // Soft accent glow under the top edge.
            drawRect(
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.12f), accent.copy(alpha = 0f)),
                    startY = 0f,
                    endY = 22.dp.toPx()
                ),
                topLeft = Offset(inset, rim),
                size = Size(innerW, 22.dp.toPx())
            )
            // Lit top rim, fading out toward the corners.
            drawRect(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color.Transparent)
                ),
                topLeft = Offset(inset, 0f),
                size = Size(innerW, rim)
            )
            // Left edge catches the light; right and bottom edges fall away.
            drawRect(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.05f))
                ),
                topLeft = Offset(0f, h * 0.06f),
                size = Size(side, h * 0.88f)
            )
            drawRect(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.25f), Color.Black.copy(alpha = 0.6f))
                ),
                topLeft = Offset(w - side, h * 0.06f),
                size = Size(side, h * 0.88f)
            )
            drawRect(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f), Color.Transparent)
                ),
                topLeft = Offset(inset, h - rim),
                size = Size(innerW, rim)
            )
        }
}
