package com.example.tail.ui.grid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.tail.R
import com.example.tail.data.AiIconRepository
import com.example.tail.data.health.GarminType
import com.example.tail.data.Habit
import com.example.tail.data.appIconMonochromeOf
import com.example.tail.data.appLinkPackageName
import com.example.tail.data.appPackageNameOf
import com.example.tail.data.loadAppIconBitmap
import com.example.tail.data.renderTextIconBitmap
import com.example.tail.data.textIconCharOf
import com.example.tail.ui.common.ColorBlue
import com.example.tail.ui.common.ColorGlass
import com.example.tail.ui.common.ColorGreen
import com.example.tail.ui.common.ColorOrange
import com.example.tail.ui.common.ColorPink
import com.example.tail.ui.common.ColorRed
import com.example.tail.ui.common.ColorYellow
import com.example.tail.ui.common.getHabitIconRes
import com.example.tail.ui.common.getHabitStyle
import com.example.tail.ui.common.getInvertedBinaryStyle

// Shared style that strips the extra font padding Compose adds above/below text glyphs
private val tightTextStyle = TextStyle(
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

/**
 * Tiny corner badge identifying a special (integration-linked) habit.
 */
enum class HabitSpecialBadge {
    MOVIE, MEAL, GARMIN, CHESS, WEIGHTS, SLEEP, PILL, INJURY, SICK,
    WATER, BLOOD, MEDIA, ENVIRONMENT, PHONE, GITHUB
}

/**
 * A single habit cell in the 8×11 grid.
 *
 * Layout:
 *   Top-left:     all-time high day count
 *   Top-right:    long-press arrow (blue = app, green = URL) + special-habit badge
 *   Center:       icon image + habit name (truncated)
 *   Bottom-left:  current streak (positive) or antistreak (negative)
 *   Bottom-right: longest streak
 *
 * When [isSelected] is true, a highlight border is shown.
 */
@OptIn(ExperimentalFoundationApi::class)
/**
 * Process-wide cache for the per-tier brushed-metal texture tiles. Decoding
 * is cheap per tile but the OLD code decoded one per habit cell on every
 * composition, so switching screens re-decoded ~30 PNGs on the main thread
 * before the new squares (and the tab highlight in the same frame) could
 * draw. There are only 7 tiles; cache them once per process.
 */
private val metalTileCache = HashMap<Int, ImageBitmap?>()

@Composable
fun HabitButton(
    habit: Habit,
    onClick: () -> Unit,
    /** Nullable: null in edit mode so the grid's long-press-drag always wins. */
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    editMode: Boolean = false,
    /** True when this cell is the habit currently "in flight" waiting to be placed. */
    isMovePendingSource: Boolean = false,
    /** True when move-pending mode is active and this cell is a valid drop target. */
    isMovePendingTarget: Boolean = false,
    customIconOverrides: Map<String, String> = emptyMap(),
    /** Icon size scale ×100 (100 = the default 20 dp; null/100 = default). */
    iconScalePercent: Int = 100,
    graphMode: Boolean = false,
    isGraphSelected: Boolean = false,
    /** True when this habit is disabled (red ✕ overlay in top-left corner). */
    isDisabled: Boolean = false,
    /** True while an AI icon is being generated in the background for this
     *  habit — the tile shows a spinner in place of the icon until it lands. */
    isAiIconGenerating: Boolean = false,
    /** Optional AI icon repository for loading file-based AI icons. */
    aiIconRepo: AiIconRepository? = null,
    /** Map of habit name → GarminType.name for Garmin-linked habits. Used to format values (e.g. metres → km). */
    garminHabitLinks: Map<String, String> = emptyMap(),
    /** True when this habit has one or more associated apps (long-press launches them → blue arrow). */
    hasAppAssociation: Boolean = false,
    /** True when long-press opens the configured URL (green arrow; wins over the blue app arrow). */
    hasLongPressUrl: Boolean = false,
    /** Tiny corner icon identifying a special (integration-linked) habit. */
    specialBadge: HabitSpecialBadge? = null,
    /**
     * True when this cell is a "⚡ Combo input" launcher habit — a pure
     * input convenience, not a tracked habit. Such tiles hide their streak
     * numbers (meaningless for an untracked habit) and show a small ⚡
     * badge identifying the combo type.
     */
    isComboInput: Boolean = false,
    /** True while this habit should pulse (e.g. jumped to from global search). */
    isHighlighted: Boolean = false,
    /**
     * Idle-shimmer brightness (0..~0.07) for this cell, or null when the
     * grid-wide shimmer is inactive. Read only inside the draw phase, so
     * the rolling wave animates without recomposing the grid.
     */
    shimmerAlpha: (() -> Float)? = null
) {
    // Inverted-binary habits colour by RAW count (orange = clean day → +1 point, red = done today)
    val habitStyle = if (habit.invertedBinary) {
        getInvertedBinaryStyle(habit.rawTodayCount)
    } else {
        getHabitStyle(habit.todayCount)
    }
    // Animate color transitions smoothly to prevent flickering
    val bgColor by animateColorAsState(
        targetValue = habitStyle.background,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "habitBackgroundColor"
    )
    
    // Click animation state
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "habitButtonScale"
    )

    // Search-highlight pulse — a glowing gold border that breathes while highlighted
    val highlightAlpha = if (isHighlighted) {
        val transition = rememberInfiniteTransition(label = "searchHighlight")
        transition.animateFloat(
            initialValue = 0.15f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(450),
                repeatMode = RepeatMode.Reverse
            ),
            label = "searchHighlightAlpha"
        ).value
    } else 0f
    val iconRes = getHabitIconRes(habit.name, customIconOverrides)
    // Check if this habit uses an AI-generated icon (id starts with "ai_")
    val aiIconId = customIconOverrides[habit.name]?.takeIf { it.startsWith("ai_") }
    val aiIconBitmap: Bitmap? = remember(aiIconId) {
        if (aiIconId != null && aiIconRepo != null) aiIconRepo.loadBitmap(aiIconId) else null
    }
    // Check if this habit uses an installed-app icon (name starts with "app:"),
    // and whether the black/white notification-style variant was picked
    // (name ends with "#mono").
    val appIconPackageName = appPackageNameOf(customIconOverrides[habit.name])
    val appIconMono = appIconMonochromeOf(customIconOverrides[habit.name])
    val appContext = LocalContext.current
    val appIconBitmap: Bitmap? = remember(appIconPackageName, appIconMono) {
        if (appIconPackageName == null) null
        else loadAppIconBitmap(appContext, appIconPackageName, appIconMono)
    }
    // Check if this habit uses a user-typed letter/emoji icon (name starts with "text:")
    val textIconChar = textIconCharOf(customIconOverrides[habit.name])
    val textIconBitmap: Bitmap? = remember(textIconChar) {
        if (textIconChar != null) renderTextIconBitmap(textIconChar, 96) else null
    }
    // Per-habit icon size (user-set in the icon picker's size slider):
    // default 20 dp scaled by the ×100 percent, clamped to sane bounds so
    // a corrupt entry can never blow the icon past the tile.
    val iconSize = (20.dp * (iconScalePercent.coerceIn(50, 200) / 100f))
    val streakText = if (habit.currentStreak >= 0) "+${habit.currentStreak}" else "${habit.currentStreak}"
    
    // Format allTimeHighDay for Garmin distance habits (metres → km whole number)
    val highDayText = garminHabitLinks[habit.name]?.let { GarminType.fromKey(it) }?.formatDisplayValue(habit.allTimeHighDay)
        ?: habit.allTimeHighDay.toString()

    val shape = RoundedCornerShape(6.dp)

    // Color-tier border(s) — drawn BEHIND content so they never cover text/icons.
    //  Phase 3 (count 7–12):  single coloured border.
    //  Phase 4 (count 13+):   double border — outer colour | thin black separator | inner colour.
    //  We use drawWithContent (borders first, then drawContent) instead of Modifier.border()
    //  because .border() draws ON TOP of content and chained .border() calls all render at the
    //  same inset (overlapping).  Manual drawRoundRect with Stroke lets us inset each ring
    //  independently and place them behind the children.
    val tierBorderMod = when {
        habitStyle.outerBorderColor != null -> {
            val outer = habitStyle.outerBorderColor!!
            val inner = habitStyle.innerBorderColor!!
            Modifier.drawWithContent {
                val outerW = 2.dp.toPx()
                val gapW = 1.dp.toPx()
                val innerW = 2.dp.toPx()
                val cornerPx = 6.dp.toPx()

                // Outer ring (outermost edge)
                drawRoundRect(
                    color = outer,
                    topLeft = Offset(outerW / 2, outerW / 2),
                    size = Size(size.width - outerW, size.height - outerW),
                    cornerRadius = CornerRadius((cornerPx - outerW / 2).coerceAtLeast(0f)),
                    style = Stroke(width = outerW)
                )
                // Thin black separator
                drawRoundRect(
                    color = Color.Black,
                    topLeft = Offset(outerW + gapW / 2, outerW + gapW / 2),
                    size = Size(size.width - 2 * outerW - gapW, size.height - 2 * outerW - gapW),
                    cornerRadius = CornerRadius((cornerPx - outerW - gapW / 2).coerceAtLeast(0f)),
                    style = Stroke(width = gapW)
                )
                // Inner ring
                drawRoundRect(
                    color = inner,
                    topLeft = Offset(outerW + gapW + innerW / 2, outerW + gapW + innerW / 2),
                    size = Size(
                        size.width - 2 * outerW - 2 * gapW - innerW,
                        size.height - 2 * outerW - 2 * gapW - innerW
                    ),
                    cornerRadius = CornerRadius(
                        (cornerPx - outerW - gapW - innerW / 2).coerceAtLeast(0f)
                    ),
                    style = Stroke(width = innerW)
                )
                // Content drawn on top of all borders
                drawContent()
            }
        }
        habitStyle.borderColor != null -> {
            val border = habitStyle.borderColor
            Modifier.drawWithContent {
                val w = 2.dp.toPx()
                val cornerPx = 6.dp.toPx()
                drawRoundRect(
                    color = border,
                    topLeft = Offset(w / 2, w / 2),
                    size = Size(size.width - w, size.height - w),
                    cornerRadius = CornerRadius((cornerPx - w / 2).coerceAtLeast(0f)),
                    style = Stroke(width = w)
                )
                drawContent()
            }
        }
        else -> Modifier
    }

    // Hairline edge in the square's own colour — the unbordered tiers only
    // (the vivid tier borders take over from phase 3 on, and the mode
    // borders below always win). Lighter than the body, brightest at the top
    // and nearly gone at the bottom, with the gradient tilted slightly so it
    // runs a touch corner to corner rather than straight down.
    val edgeMod = if (habitStyle.borderColor == null && habitStyle.outerBorderColor == null) {
        val edgeColor = lerp(bgColor, Color.White, 0.42f)
        Modifier.drawWithContent {
            val w = 0.75.dp.toPx()
            val inset = w / 2f
            drawRoundRect(
                brush = Brush.linearGradient(
                    0f to edgeColor.copy(alpha = 0.55f),
                    1f to edgeColor.copy(alpha = 0.10f),
                    start = Offset(size.width * 0.14f, 0f),
                    end = Offset(size.width * 0.86f, size.height)
                ),
                topLeft = Offset(inset, inset),
                size = Size(size.width - w, size.height - w),
                cornerRadius = CornerRadius((6.dp.toPx() - inset).coerceAtLeast(0f)),
                style = Stroke(width = w)
            )
            drawContent()
        }
    } else Modifier

    // Mode-specific borders — these take visual priority over the tier border
    val modeBorderMod = when {
        // Search highlight pulse takes top priority so the target is always visible
        isHighlighted -> Modifier.border(3.dp, Color(0xFFFFD700).copy(alpha = highlightAlpha), shape)
        isMovePendingSource -> Modifier.border(2.dp, Color(0xFF44FFFF), shape)     // cyan border = "in flight"
        isGraphSelected -> Modifier.border(2.dp, Color(0xFF66DD66), shape)         // green border when selected for graph
        isSelected && editMode -> Modifier.border(2.dp, Color(0xFFFFAA00), shape)  // orange border when selected in edit mode
        isMovePendingTarget -> Modifier.border(1.dp, Color(0xFF44FFFF), shape)     // cyan border = valid drop target
        isSelected -> Modifier.border(2.dp, Color(0xFFFFD700), shape)              // gold border when selected
        graphMode  -> Modifier.border(1.dp, Color(0xFF1A4A1A), shape)              // dim green border in graph mode
        editMode   -> Modifier.border(1.dp, Color(0xFFFF8C00), shape)              // dim orange border in edit mode
        else       -> Modifier
    }
    // Dim the background slightly when this is a potential drop target (but not the source)
    val effectiveBgColor = when {
        isMovePendingSource -> bgColor.copy(alpha = 0.5f)
        isMovePendingTarget -> bgColor.copy(alpha = 0.7f)
        else -> bgColor
    }

    // Subtle AI-generated brushed-metal texture — one grayscale tile per tier
    // background colour, drawn in Overlay blend mode over the animated solid
    // colour. Overlay modulates luminance only, so the tier colours read
    // exactly as before while gaining a faint metallic grain + sheen. Glass
    // phases 2–4 all share the Glass tile (their borders are programmatic).
    // Drawn in the draw phase (no recomposition cost) over the background but
    // under the content, borders, and the idle shimmer, which stays intact.
    val context = LocalContext.current
    val tileRes = when (habitStyle.background) {
        ColorRed    -> R.drawable.habit_tile_red
        ColorOrange -> R.drawable.habit_tile_orange
        ColorGreen  -> R.drawable.habit_tile_green
        ColorBlue   -> R.drawable.habit_tile_blue
        ColorPink   -> R.drawable.habit_tile_pink
        ColorYellow -> R.drawable.habit_tile_yellow
        ColorGlass  -> R.drawable.habit_tile_glass
        else -> 0
    }
    val metalTile: ImageBitmap? = remember(tileRes) {
        if (tileRes == 0) null
        else synchronized(metalTileCache) {
            metalTileCache.getOrPut(tileRes) {
                BitmapFactory.decodeResource(context.resources, tileRes)?.asImageBitmap()
            }
        }
    }
    // Each habit shows its own crop of that tile: seeded by the habit name, so
    // the look is stable across recomposition and restarts. The crop is chosen
    // to keep some of the tile's light/dark detail, so a square is never a
    // solid patch of one band.
    val tileVariation = remember(habit.name, tileRes, metalTile) {
        if (metalTile == null) null
        else texturedTileVariation(habit.name, tileDetailSampler(tileRes, metalTile))
    }
    // Fine brushed grain, generated per habit: the artwork tiles are broad
    // bands, so a crop of them can read as a flat colour. This layer is what
    // guarantees every square shows texture, and it differs per habit too.
    val grainTile = remember(habit.name) { grainBitmap(habit.name) }
    val grainVariation = remember(habit.name, tileVariation) {
        tileVariation?.let { grainVariationFor(habit.name, it) }
    }
    val metallicMod = if (metalTile != null && tileVariation != null) {
        Modifier.drawWithContent {
            val w = size.width
            val h = size.height
            drawTileCrop(
                    metalTile, tileVariation, 0f, 0f, w, h,
                    alpha = tileVariation.alpha, blendMode = BlendMode.Overlay, filterQuality = FilterQuality.Medium
                )
            if (grainVariation != null) {
                drawTileCrop(
                    grainTile, grainVariation, 0f, 0f, w, h,
                    alpha = grainVariation.alpha, blendMode = BlendMode.Overlay, filterQuality = FilterQuality.None
                )
            }
            drawContent()
        }
    } else Modifier

    // Idle shimmer — a barely-visible brightness wave rolling diagonally
    // across the grid while the user is idle. Drawn over the background but
    // under the tier borders and content.
    val shimmerMod = if (shimmerAlpha != null) {
        Modifier.drawWithContent {
            drawContent()
            val a = shimmerAlpha()
            if (a > 0.005f) drawRect(Color.White.copy(alpha = a))
        }
    } else Modifier


    Box(
        modifier = modifier
            .aspectRatio(1f)
            .graphicsLayer { this.scaleX = scale; this.scaleY = scale }
            .clip(shape)
            .background(effectiveBgColor)
            .then(metallicMod)
            .then(shimmerMod)
            .then(edgeMod)
            .then(tierBorderMod)
            .then(modeBorderMod)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                interactionSource = remember { MutableInteractionSource() }.also { source ->
                    LaunchedEffect(source) {
                        source.interactions.collect { interaction ->
                            when (interaction) {
                                is PressInteraction.Press -> isPressed = true
                                is PressInteraction.Release -> isPressed = false
                                is PressInteraction.Cancel -> isPressed = false
                            }
                        }
                    }
                }
            )
    ) {
        // Top-left: all-time high day (formatted for Garmin distance habits).
        // Suppressed on combo-input tiles — the habit is untracked, so the
        // number is always a meaningless 0.
        if (!isComboInput) {
            Text(
                text = highDayText,
                color = Color.White,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                style = tightTextStyle,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 1.dp, top = 0.dp)
            )
        }

        // Top-right corner stack: disabled mark / mode indicator / long-press arrow,
        // with the special-habit badge (if any) rendered directly beneath.
        Column(
            horizontalAlignment = Alignment.End,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 1.dp, top = 0.dp)
        ) {
            when {
                // Disabled overlay: red ✕
                isDisabled -> Text(
                    text = "✕",
                    color = Color(0xFFFF2222),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = tightTextStyle
                )
                isGraphSelected -> Text(
                    text = "📊",
                    color = Color(0xFF66DD66),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = tightTextStyle
                )
                graphMode -> Text(
                    text = "○",
                    color = Color(0xFF1A4A1A),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = tightTextStyle
                )
                isMovePendingSource -> Text(
                    text = "↕",
                    color = Color(0xFF44FFFF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = tightTextStyle
                )
                editMode -> Text(
                    text = "⠿",
                    color = Color(0xFFFF8C00),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = tightTextStyle
                )
                // Green arrow indicates long-press opens the configured URL
                hasLongPressUrl -> Text(
                    text = "↗",
                    color = Color(0xFF66DD66),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = tightTextStyle
                )
                // Blue arrow indicates long-press launches an associated app
                hasAppAssociation -> Text(
                    text = "↗",
                    color = Color(0xFF66CCFF),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = tightTextStyle
                )
            }
            // Tiny icon identifying a special (integration-linked) habit
            when (specialBadge) {
                HabitSpecialBadge.MOVIE -> Text(text = "🎬", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.MEAL -> Text(text = "🍽️", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.GARMIN -> Text(text = "⌚", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.WEIGHTS -> Text(text = "🏋️", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.SLEEP -> Text(text = "😴", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.PILL -> Text(text = "💊", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.INJURY -> Text(text = "🤕", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.SICK -> Text(text = "🤒", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.CHESS -> Text(
                    text = "♞",
                    color = Color(0xFF9DC463),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    style = tightTextStyle
                )
                HabitSpecialBadge.WATER -> Text(text = "💧", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.BLOOD -> Text(text = "🩸", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.MEDIA -> Text(text = "🎧", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.ENVIRONMENT -> Text(text = "🌍", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.PHONE -> Text(text = "📱", fontSize = 9.sp, style = tightTextStyle)
                HabitSpecialBadge.GITHUB -> Text(text = "🐙", fontSize = 9.sp, style = tightTextStyle)
                null -> {}
            }
            // Combo-input launcher marker: small ⚡ beneath the badge stack
            if (isComboInput) {
                Text(
                    text = "⚡",
                    color = Color(0xFFFFE066),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    style = tightTextStyle
                )
            }
            // Inverted-binary type marker: small ⊘ beneath the badge stack
            if (habit.invertedBinary) {
                Text(
                    text = "⊘",
                    color = Color(0xFFE0E0E0),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    style = tightTextStyle
                )
            }
        }

        // Center: icon — a generating AI icon shows a spinner; otherwise app
        // icon takes priority over AI icon, then text/emoji icon, then
        // drawable resource
        if (isAiIconGenerating) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(16.dp)
                    .align(Alignment.Center),
                color = Color.White,
                strokeWidth = 2.dp
            )
        } else if (appIconBitmap != null) {
            Image(
                bitmap = appIconBitmap.asImageBitmap(),
                contentDescription = habit.name,
                modifier = Modifier
                    .size(iconSize)
                    .align(Alignment.Center)
            )
        } else if (aiIconBitmap != null) {
            Image(
                bitmap = aiIconBitmap.asImageBitmap(),
                contentDescription = habit.name,
                modifier = Modifier
                    .size(iconSize)
                    .align(Alignment.Center)
            )
        } else if (textIconBitmap != null) {
            Image(
                bitmap = textIconBitmap.asImageBitmap(),
                contentDescription = habit.name,
                modifier = Modifier
                    .size(iconSize)
                    .align(Alignment.Center)
            )
        } else if (iconRes != null) {
            Image(
                painter = painterResource(id = iconRes),
                contentDescription = habit.name,
                modifier = Modifier
                    .size(iconSize)
                    .align(Alignment.Center),
                colorFilter = ColorFilter.tint(Color.White)
            )
        }

        // Streak numbers are meaningless for a combo-input launcher (it is
        // never tracked), so they are suppressed on its tile.
        if (!isComboInput) {
            // Bottom-left: streak/antistreak
            Text(
                text = streakText,
                color = if (habit.currentStreak >= 0) Color(0xFF80FF80) else Color(0xFFFF8080),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                style = tightTextStyle,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 1.dp, bottom = 0.dp)
            )

            // Bottom-right: longest streak
            Text(
                text = habit.longestStreak.toString(),
                color = Color(0xFFADD8E6),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                style = tightTextStyle,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 1.dp, bottom = 0.dp)
            )
        }
    }
}

/**
 * Converts an Android [Drawable] to a [Bitmap].
 * If the drawable is already a [BitmapDrawable], its bitmap is returned directly.
 * Otherwise a new bitmap is created at the drawable's intrinsic size.
 */
private fun drawableToBitmap(drawable: Drawable): Bitmap {
    if (drawable is BitmapDrawable) return drawable.bitmap
    val width = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else 1
    val height = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else 1
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bitmap
}

/**
 * A grid cell that acts as an app launcher link (not an incrementable habit).
 *
 * Visually distinct from [HabitButton]: dark blue-teal background, the app's
 * own icon shown at a larger size (no tint), and a small "↗" indicator in the
 * top-right corner to signal that tapping opens an external app.
 *
 * In edit mode, an orange selection border is shown and the app label appears
 * at the bottom.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppLinkButton(
    appLinkKey: String,
    label: String,
    onClick: () -> Unit,
    /** Nullable: null in edit mode so the grid's long-press-drag always wins. */
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    editMode: Boolean = false,
    isSelected: Boolean = false,
    isMovePendingSource: Boolean = false,
    isMovePendingTarget: Boolean = false,
    /** Idle-shimmer brightness (0..~0.07) for this cell; null when inactive. */
    shimmerAlpha: (() -> Float)? = null
) {
    val context = LocalContext.current
    val packageName = appLinkPackageName(appLinkKey) ?: return

    // Load the app icon bitmap once (cached by package name)
    val iconBitmap: Bitmap? = remember(packageName) {
        try {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            drawableToBitmap(drawable)
        } catch (e: Exception) {
            null
        }
    }

    // Click animation
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "appLinkScale"
    )

    val shape = RoundedCornerShape(6.dp)

    // Mode-specific borders
    val modeBorderMod = when {
        isMovePendingSource -> Modifier.border(2.dp, Color(0xFF44FFFF), shape)
        isSelected && editMode -> Modifier.border(2.dp, Color(0xFFFFAA00), shape)
        isMovePendingTarget -> Modifier.border(1.dp, Color(0xFF44FFFF), shape)
        editMode -> Modifier.border(1.dp, Color(0xFFFF8C00), shape)
        else -> Modifier
    }

    // Distinctive background: barely-visible dark blue, close to black
    val bgColor = if (isMovePendingSource) Color(0xFF0A0E12).copy(alpha = 0.5f)
                  else if (isMovePendingTarget) Color(0xFF0A0E12).copy(alpha = 0.7f)
                  else Color(0xFF0A0E12)

    // Idle shimmer — same barely-visible brightness wave as HabitButton.
    val shimmerMod = if (shimmerAlpha != null) {
        Modifier.drawWithContent {
            drawContent()
            val a = shimmerAlpha()
            if (a > 0.005f) drawRect(Color.White.copy(alpha = a))
        }
    } else Modifier


    // Same hairline edge as the habit squares, in the app link's own tint.
    val edgeMod = Modifier.drawWithContent {
        val w = 0.75.dp.toPx()
        val inset = w / 2f
        drawRoundRect(
            brush = Brush.linearGradient(
                0f to Color(0xFF66CCFF).copy(alpha = 0.30f),
                1f to Color(0xFF66CCFF).copy(alpha = 0.06f),
                start = Offset(size.width * 0.14f, 0f),
                end = Offset(size.width * 0.86f, size.height)
            ),
            topLeft = Offset(inset, inset),
            size = Size(size.width - w, size.height - w),
            cornerRadius = CornerRadius((6.dp.toPx() - inset).coerceAtLeast(0f)),
            style = Stroke(width = w)
        )
        drawContent()
    }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .graphicsLayer { this.scaleX = scale; this.scaleY = scale }
            .clip(shape)
            .background(bgColor)
            .then(shimmerMod)
            .then(edgeMod)
            .then(modeBorderMod)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                interactionSource = remember { MutableInteractionSource() }.also { source ->
                    LaunchedEffect(source) {
                        source.interactions.collect { interaction ->
                            when (interaction) {
                                is PressInteraction.Press -> isPressed = true
                                is PressInteraction.Release -> isPressed = false
                                is PressInteraction.Cancel -> isPressed = false
                            }
                        }
                    }
                }
            )
    ) {
        // Top-right: launch indicator "↗" (signals this opens an external app)
        Text(
            text = "↗",
            color = Color(0xFF66CCFF),
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            style = tightTextStyle,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 1.dp, top = 0.dp)
        )

        // Center: app icon (larger than habit icons, no tint — show the real icon)
        if (iconBitmap != null) {
            Image(
                bitmap = iconBitmap.asImageBitmap(),
                contentDescription = label,
                modifier = Modifier
                    .size(28.dp)
                    .align(Alignment.Center)
            )
        }

        // Bottom: app label (only in edit mode to avoid clutter)
        if (editMode) {
            Text(
                text = label.take(10),
                color = Color(0xFF88CCFF),
                fontSize = 7.sp,
                fontWeight = FontWeight.Bold,
                style = tightTextStyle,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 1.dp)
            )
        }
    }
}
