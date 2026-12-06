package com.example.tail.ui.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets as PlatformWindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsCompat

/**
 * The REAL system-bar sizes, read straight from the platform's window-insets
 * state instead of Compose's animation-gated [androidx.compose.foundation.layout.WindowInsets].
 *
 * WHY THIS EXISTS (the "grid pushed up / shifted left after the map" bug family)
 * ---------------------------------------------------------------------------
 * Compose's `WindowInsetsHolder` is fed by `InsetsListener`, which DROPS every
 * plain `onApplyWindowInsets` dispatch while a system-bar animation is running
 * and only commits the final value from `onEnd` — and ONLY when that animation
 * reports `durationMillis > 0` (verified in the resolved foundation-layout
 * 1.9.2 bytecode). On this Samsung device the bar `show()` issued by
 * `MapScreen.onDispose` runs as a genuine `WindowInsetsAnimation` even with
 * `windowAnimations = 0`. If the user leaves the map while the phone is
 * physically landscape, the rotation to portrait lands DURING that animation:
 * the rotation's insets dispatch is dropped, and if the animation is then
 * cancelled (or ends with duration 0) the holder never commits — it stays
 * frozen on the landscape, bars-hidden frame (top = 0, right = 42). That is
 * the whole grid sitting under the status bar ("shifted upwards") or the
 * body shifted left.
 *
 * The platform has no such gap: `ViewRootImpl.onInsetsStateChanged` updates
 * `View.getRootWindowInsets()` within ~2 ms of the show request, animation or
 * not (verified via logcat: the platform state read `statusBars visible=true`
 * at +46 ms while Compose was still inside its animation). Reading the decor
 * view's root insets therefore always yields the truth.
 *
 * HOW IT STAYS CORRECT WITHOUT TIMERS
 * -----------------------------------
 * An `OnPreDrawListener` re-reads the root insets before EVERY frame the window
 * is about to draw, and only writes Compose state when a bar size actually
 * CHANGED. So the very first frame after the platform commits the show (or a
 * rotation settles mid-animation) carries the right value — there is no window
 * in which a stale value can survive. When nothing changes, nothing is written
 * and nothing recomposes: zero steady-state cost. No timers, no show()/hide(),
 * no orientation writes, and it never installs or replaces a window-insets
 * listener (MainActivity owns the decor forwarder).
 */
@Immutable
data class PlatformBarInsets(
    /** Current status-bar height (0 while the bar is hidden). */
    val top: Dp = 0.dp,
    /** Current navigation-bar height when it sits at the BOTTOM (portrait). */
    val bottom: Dp = 0.dp,
    /** Current navigation-bar width when it sits on the RIGHT (landscape). */
    val right: Dp = 0.dp,
    /** Current navigation-bar width when it sits on the LEFT (landscape). */
    val left: Dp = 0.dp
) {
    companion object {
        val None = PlatformBarInsets()
    }
}

/**
 * Live snapshot of the platform's real bar geometry for the host window.
 * See [PlatformBarInsets] for why this exists and how it stays correct.
 */
@Composable
fun rememberPlatformBarInsets(): PlatformBarInsets {
    val context = LocalContext.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current

    var insets by remember { mutableStateOf(PlatformBarInsets.None) }

    // `configuration` is read on purpose: a rotation is a new Configuration,
    // which re-runs this effect and re-reads immediately.
    @Suppress("UNUSED_VARIABLE")
    val configKey = configuration

    DisposableEffect(context, density, configKey) {
        val decor = context.findActivity()?.window?.decorView
        val read: () -> Unit = {
            val latest = decor?.rootWindowInsets.toBarInsets(density)
            if (latest != insets) insets = latest
        }
        read()

        val preDraw = ViewTreeObserver.OnPreDrawListener {
            read()
            true // never block a draw
        }
        val observer = decor?.viewTreeObserver
        observer?.addOnPreDrawListener(preDraw)

        onDispose {
            observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(preDraw)
        }
    }

    return insets
}

/**
 * Translate the platform's root insets into the bar sizes this app pads with.
 * `getInsets` (not `getInsetsIgnoringVisibility`) is used on purpose: a bar
 * that the map has hidden must contribute ZERO padding, exactly as it does
 * while immersive — and once it is shown again the next frame carries it.
 */
private fun PlatformWindowInsets?.toBarInsets(density: androidx.compose.ui.unit.Density): PlatformBarInsets {
    if (this == null) return PlatformBarInsets.None
    val compat = WindowInsetsCompat.toWindowInsetsCompat(this)
    val status = compat.getInsets(WindowInsetsCompat.Type.statusBars())
    val nav = compat.getInsets(WindowInsetsCompat.Type.navigationBars())
    with(density) {
        return PlatformBarInsets(
            top = status.top.toDp(),
            bottom = nav.bottom.toDp(),
            right = nav.right.toDp(),
            left = nav.left.toDp()
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Convenience: the live status-bar height in [Dp]. */
@Composable
fun platformStatusBarHeight(): Dp = rememberPlatformBarInsets().top

/** Convenience: the live bottom navigation-bar height in [Dp]. */
@Composable
fun platformNavigationBarBottomHeight(): Dp = rememberPlatformBarInsets().bottom
