package com.example.tail.ui.advice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.tail.data.AdviceItem
import com.example.tail.ui.common.FrostGlassLayer
import com.example.tail.ui.common.toMarkdownAnnotatedString
import com.example.tail.ui.grid.ShimmerDirection

/**
 * A thin banner that shows a random piece of advice.
 * Swipe right → previous advice, swipe left → next random advice.
 * The swipe/touch region is at least ~4 text lines tall regardless of how
 * short the advice text is; the visible box still hugs the text.
 * Tap → opens a note dialog to write thoughts about this advice.
 * Hidden when no advice exists.
 *
 * Shows up to 5 visible lines; longer text is silently scrollable with no
 * visible scrollbar so the UI stays clean.
 */
@Composable
internal fun AdviceBanner(
    viewModel: AdviceViewModel,
    modifier: Modifier = Modifier,
    /** The grid's shimmer sweep + direction, mirrored onto the ghost squares. */
    shimmerSweep: (() -> Float)? = null,
    shimmerDirection: (() -> ShimmerDirection)? = null
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Randomize advice every time this screen becomes the active destination.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.randomizeOnEntry()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val list = state.items
    if (list.isEmpty()) return

    val idx = state.currentIndex
    val advice = list.getOrNull(idx) ?: return

    // Track swipe direction for animation
    var swipeDirection by remember { mutableIntStateOf(0) }

    // Track which advice item to show notes dialog for
    var noteDialogAdvice by remember { mutableStateOf<AdviceItem?>(null) }

    // Track whether the "Add Advice" management dialog is open
    var showAddAdviceDialog by remember { mutableStateOf(false) }

    // 5 lines × 16sp lineHeight ≈ 80dp content + 12dp vertical padding = ~92dp max
    val maxBannerHeight = 92.dp
    // 4 lines × 16sp lineHeight — the smallest the swipe region may be.
    val minTouchHeight = 64.dp

    AnimatedContent(
        targetState = advice.id to advice.text,
        transitionSpec = {
            if (swipeDirection >= 0) {
                (slideInHorizontally { it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally { -it / 3 } + fadeOut())
            } else {
                (slideInHorizontally { -it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally { it / 3 } + fadeOut())
            }
        },
        label = "advice_banner"
    ) { (_, text) ->
        var dragTotal by remember { mutableFloatStateOf(0f) }
        var dragged by remember { mutableStateOf(false) }

        // ── Touch target ──────────────────────────────────────────────────────
        // The swipeable region is this outer box. It is never shorter than
        // about four text lines (4 × 16sp lineHeight) so short quotes stay
        // easy to swipe; the visible box (inner) still hugs its text.
        Box(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = minTouchHeight)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        // Clear the "just swiped" latch when a new gesture
                        // starts, so a tap after a swipe still opens the notes.
                        onDragStart = { dragged = false },
                        onDragEnd = {
                            if (dragTotal > 80f) {
                                // Swiped right → previous
                                swipeDirection = -1
                                viewModel.previous()
                                dragged = true
                            } else if (dragTotal < -80f) {
                                // Swiped left → next random
                                swipeDirection = 1
                                viewModel.nextRandom()
                                dragged = true
                            }
                            dragTotal = 0f
                        },
                        onDragCancel = { dragTotal = 0f }
                    ) { _, dragAmount ->
                        dragTotal += dragAmount
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // ── Visible box (hugs short text) ────────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxBannerHeight)
                    .clickable {
                        // Only open note dialog if we didn't just finish a swipe
                        if (!dragged) {
                            noteDialogAdvice = advice
                        }
                        dragged = false
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center
            ) {
                // Frosted-glass backdrop (same treatment as the screen-name
                // chips): static faint ghost-lattice copy, blurred, with a light
                // white fog — replaces the old live ghost-square highlighting.
                FrostGlassLayer(
                    blurRadius = 8.dp,
                    fogAlpha = 0.15f,
                    fogShape = RoundedCornerShape(10.dp),
                    borderWidth = 0.75.dp
                )
                Text(
                    text = "$text".toMarkdownAnnotatedString(),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Italic,
                        lineHeight = 16.sp
                    ),
                    color = Color(0xFFD0D0D0),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // ── Note dialog ─────────────────────────────────────────────────────────
    noteDialogAdvice?.let { adviceItem ->
        AdviceNoteDialog(
            adviceText = adviceItem.text,
            currentNotes = adviceItem.notes,
            onSave = { notes ->
                viewModel.saveNotes(adviceItem.id, notes)
            },
            onDismiss = { noteDialogAdvice = null },
            onAddAdvice = {
                noteDialogAdvice = null
                showAddAdviceDialog = true
            }
        )
    }

    // ── Add Advice management dialog ────────────────────────────────────────
    if (showAddAdviceDialog) {
        AdviceDialog(
            adviceList = state.items,
            onAdd = { text -> viewModel.addAdvice(text) },
            onUpdate = { item, text -> viewModel.updateAdvice(item, text) },
            onDelete = { id -> viewModel.deleteAdvice(id) },
            onDismiss = { showAddAdviceDialog = false }
        )
    }
}
