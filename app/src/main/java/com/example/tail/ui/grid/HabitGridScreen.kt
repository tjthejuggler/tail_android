package com.example.tail.ui.grid

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.example.tail.R
import com.example.tail.data.ACTIVITY_ID_PREFIX
import com.example.tail.data.AiIcon
import com.example.tail.data.AiIconRepository
import com.example.tail.data.AppIconInfo
import com.example.tail.data.AppIconRepository
import com.example.tail.data.movie.BridgeMovie
import com.example.tail.data.chess.ChessComType
import com.example.tail.data.GRAPH_METRIC_POINTS
import com.example.tail.data.GRAPH_METRIC_VALUE2
import com.example.tail.data.GRAPH_METRIC_VALUE3
import com.example.tail.data.health.GarminType
import com.example.tail.data.GitHubMetric
import com.example.tail.data.Habit
import com.example.tail.data.HabitNotification
import com.example.tail.data.HabitScreen
import com.example.tail.data.RollingHigh
import com.example.tail.data.appIconMonochromeOf
import com.example.tail.data.appIconNameOf
import com.example.tail.data.appLinkPackageName
import com.example.tail.data.backup.HabitRestorePreview
import com.example.tail.data.defaultLabelForValueKey
import com.example.tail.ui.viewmodel.deleteHabit
import com.example.tail.data.displayLabelForValue
import com.example.tail.data.effectiveConditionalLinkValueKey
import com.example.tail.data.encodeShortcutEntry
import com.example.tail.data.findShortcutInfo
import com.example.tail.ui.viewmodel.beginSuggestionSession
import com.example.tail.ui.viewmodel.buildHabitSuggestions
import com.example.tail.ui.viewmodel.habitForSuggestion
import com.example.tail.ui.viewmodel.markSuggestionAccepted
import com.example.tail.ui.viewmodel.settleSuggestionSession
import com.example.tail.ui.viewmodel.setSuggestionExcluded
import com.example.tail.ui.viewmodel.incrementHabit
import com.example.tail.ui.viewmodel.incrementCustomAmount
import com.example.tail.ui.viewmodel.loadBloodTestDialogData
import com.example.tail.ui.viewmodel.readBloodTestDocuments
import com.example.tail.ui.viewmodel.parseBloodTestWithAi
import com.example.tail.ui.viewmodel.saveBloodTestEntry
import com.example.tail.data.isActivityEntry
import com.example.tail.data.isAppIconName
import com.example.tail.data.isAppLink
import com.example.tail.data.isTextIconName
import com.example.tail.data.launchShortcutEntry
import com.example.tail.data.meal.VisionQueueRepository
import com.example.tail.data.parseShortcutEntry
import com.example.tail.data.queryAppShortcuts
import com.example.tail.data.renderTextIconBitmap
import com.example.tail.data.textIconCharOf
import com.example.tail.data.textIconNameOf
import com.example.tail.ui.advice.AdviceBanner
import com.example.tail.ui.advice.AdviceViewModel
import com.example.tail.ui.common.FrostGlassLayer
import com.example.tail.ui.common.GhostSceneState
import com.example.tail.ui.common.NotificationsDialog
import com.example.tail.ui.common.QuickCaptureHistoryScreen
import com.example.tail.ui.common.QuickTimestampEditorDialog
import com.example.tail.ui.common.PlatformBarInsets
import com.example.tail.ui.common.rememberPlatformBarInsets
import com.example.tail.ui.common.RepeatIconButton
import com.example.tail.ui.common.ScheduleBlock
import com.example.tail.ui.common.ScheduleBlockDetailsDialog
import com.example.tail.ui.common.ScheduleTimelineScreen
import com.example.tail.ui.common.SleepDialogRenderer
import com.example.tail.ui.common.SleepDialogStateHolder
import com.example.tail.ui.common.TimestampEditorDialog
import com.example.tail.ui.common.ghostGlassSquares
import com.example.tail.ui.common.openSleepDialog
import com.example.tail.ui.loading.HabitLoadingSpinner
import com.example.tail.ui.map.LocationEditDialog
import com.example.tail.ui.stats.GraphsPanel
import com.example.tail.ui.viewmodel.HabitViewModel
import com.example.tail.ui.viewmodel.addAppLink
import com.example.tail.ui.viewmodel.addHabit
import com.example.tail.ui.viewmodel.addHabitAppAssociation
import com.example.tail.ui.viewmodel.addScreen
import com.example.tail.ui.viewmodel.applyHabitRestore
import com.example.tail.ui.viewmodel.applyMaxOneToHistory
import com.example.tail.ui.viewmodel.beginHabitDrag
import com.example.tail.ui.viewmodel.cancelHabitRestore
import com.example.tail.ui.viewmodel.clearHabitRestoreStatus
import com.example.tail.ui.viewmodel.commitCrossScreenDrag
import com.example.tail.ui.viewmodel.commitHabitMove
import com.example.tail.ui.viewmodel.createTextInputFileInDir
import com.example.tail.ui.viewmodel.deleteHabitData
import com.example.tail.ui.viewmodel.getAiIconRepo
import com.example.tail.ui.viewmodel.getDailyTotals
import com.example.tail.ui.viewmodel.getDeleteDataDayCount
import com.example.tail.ui.viewmodel.getEarliestLocationDate
import com.example.tail.ui.viewmodel.getMinutesTodayCount
import com.example.tail.ui.viewmodel.getTrueValueToday
import com.example.tail.ui.viewmodel.isMinutesPrimaryHabit
import com.example.tail.ui.viewmodel.setComboHabitEndMode
import com.example.tail.ui.viewmodel.submitComboHabit
import com.example.tail.ui.viewmodel.confirmPendingSubtypeFeed
import com.example.tail.ui.viewmodel.isMovieBridgeHabit
import com.example.tail.ui.viewmodel.loadSubtypeBreakdown
import com.example.tail.ui.viewmodel.loadEpisodes
import com.example.tail.ui.viewmodel.isSorenessHabit
import com.example.tail.ui.viewmodel.loadSorenessDay
import com.example.tail.ui.viewmodel.isIllnessEpisodeHabit
import com.example.tail.ui.viewmodel.loadSubtypeTimestampLabels
import com.example.tail.ui.viewmodel.loadWeightsTimestampLabels
import com.example.tail.ui.viewmodel.updateWeightsSet
import com.example.tail.ui.viewmodel.saveSubtypeIncrement
import com.example.tail.ui.viewmodel.addPillToCatalog
import com.example.tail.ui.viewmodel.updatePillInCatalog
import com.example.tail.ui.viewmodel.generateOptionDescriptionFromCamera
import com.example.tail.ui.viewmodel.loadPillDay
import com.example.tail.ui.viewmodel.loadPillOptions
import com.example.tail.ui.viewmodel.loadPillSuggestions
import com.example.tail.ui.viewmodel.savePillLines
import com.example.tail.ui.viewmodel.saveTextEntries
import com.example.tail.ui.viewmodel.saveTimerSession
import com.example.tail.ui.viewmodel.skipPendingSubtypeFeed
import com.example.tail.ui.viewmodel.moveHabitDayInstances
import com.example.tail.ui.viewmodel.moveMovieEntryTime
import com.example.tail.ui.viewmodel.navigateDay
import com.example.tail.ui.viewmodel.navigateToDate
import com.example.tail.ui.viewmodel.performConditionalBackfill
import com.example.tail.ui.viewmodel.prepareMoviePrompt
import com.example.tail.ui.viewmodel.previewHabitRestore
import com.example.tail.ui.viewmodel.previewMaxOneAffectedDays
import com.example.tail.ui.viewmodel.previewMaxOneRestorableDays
import com.example.tail.ui.viewmodel.recordRecentIncrementAmount
import com.example.tail.ui.viewmodel.checkRecordNotificationTotal
import com.example.tail.ui.viewmodel.fetchLocationCandidates
import com.example.tail.ui.viewmodel.getAllStoredLocations
import com.example.tail.ui.viewmodel.getAssumedLocationForDate
import com.example.tail.ui.viewmodel.removeLocationForDate
import com.example.tail.ui.viewmodel.savePreferredAutoCandidateIndex
import com.example.tail.ui.viewmodel.setLocationForDate
import com.example.tail.ui.viewmodel.refreshTodayLocation
import com.example.tail.ui.viewmodel.renameScreen
import com.example.tail.ui.viewmodel.reorderScreen
import com.example.tail.ui.viewmodel.restoreMaxOneFromTimestamps
import com.example.tail.ui.viewmodel.scheduleInstancePoints
import com.example.tail.ui.viewmodel.selectEditHabit
import com.example.tail.ui.viewmodel.setHabitCount
import com.example.tail.ui.viewmodel.setHabitIcon
import com.example.tail.ui.viewmodel.setHabitIconScale
import com.example.tail.ui.viewmodel.setHabitLongPressUrlApp
import com.example.tail.ui.viewmodel.setHabitMinutesCount
import com.example.tail.ui.viewmodel.setMediaApp
import com.example.tail.ui.viewmodel.setTextInputFileUri
import com.example.tail.ui.viewmodel.setWidgetTriggerApp
import com.example.tail.ui.viewmodel.switchScreen
import com.example.tail.ui.viewmodel.toggleEditMode
import com.example.tail.ui.viewmodel.toggleGraphHabitSelection
import com.example.tail.ui.viewmodel.toggleGraphMode
import com.example.tail.ui.viewmodel.toggleMaxOne
import com.example.tail.ui.viewmodel.toggleScheduleMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.text.toIntOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// TextInputDialogState and RollForwardDialogState moved to
// HabitGridTextDialogHost.kt (promoted to internal) so the extracted
// text-input dialog host can reference them.
// Grid is 8 columns × 11 rows = 88 cells (2026-12-21: was 8×10 = 80; every
// derived constant below — GRID_ROWS, the shimmer spans, the lizard perch
// solver — follows TOTAL_CELLS, and ui/grid/HabitCellList.kt is the single
// place that bounds a screen's cell list to it)
internal const val GRID_COLUMNS = 8
internal const val TOTAL_CELLS = 88

// ── Tile-derived top-bar accents ──────────────────────────────────────────────
// Two shades per habit colour tile image (wallpaper_gen/raw_habit_tiles —
// averages computed by wallpaper_gen/tile_avg_colors.py, ignoring near-grey /
// near-black pixels):
//  • TileAccent* — the EXACT chromatic average shade (used for the active
//    button containers).
//  • TileVivid*  — the tile's genuine average HUE with the saturation pushed
//    up (×1.6, capped) and brightness at 0.80, so each tint stays true to its
//    tile colour while reading clearly against the dark bar.
private val TileAccentRed = Color(0xFF4F1F18)
private val TileAccentOrange = Color(0xFF5B3922)
private val TileAccentGreen = Color(0xFF274D3C)
private val TileAccentBlue = Color(0xFF253042)
private val TileAccentYellow = Color(0xFF715C12)
private val TileAccentPink = Color(0xFF621947)
private val TileAccentGlass = Color(0xFF282E36)

private val TileVividRed = Color(0xFFCC1A00)
private val TileVividOrange = Color(0xFFCC5200)
private val TileVividGreen = Color(0xFF2BCC84)
private val TileVividBlue = Color(0xFF3D73CC)
private val TileVividYellow = Color(0xFFCC9F00)
private val TileVividPink = Color(0xFFCC0081)
private val TileVividGlass = Color(0xFF779CCC)

// How long the finger must hover a screen tab (while dragging a habit in
// edit mode) before the drag switches over to that screen.
internal const val TAB_DRAG_SWITCH_DWELL_MS = 550L

// ── Idle shimmer tuning ───────────────────────────────────────────────────────
// After a random quiet gap (5–15 s) without any interaction, a barely-visible
// brightness wave rolls across the habit squares in a randomly chosen
// direction — from any corner, across from any side, outward from the
// center, or inward from the edges. The opposite direction immediately
// follows with no gap, so the pair reads as one long "there and back"
// shimmer; then a new random direction is chosen after another random gap.
internal const val IDLE_SHIMMER_GAP_MIN_MS = 5_000L   // min quiet time before a wave starts
internal const val IDLE_SHIMMER_GAP_MAX_MS = 15_000L  // max quiet time before a wave starts
internal const val IDLE_SHIMMER_SWEEP_MS = 1_300      // duration of one leg (forward or return) of a pair
internal const val IDLE_SHIMMER_BAND = 0.07f          // wave width (fraction of the sweep span) — thin enough that essentially ONE row/column lights at a time
internal const val IDLE_SHIMMER_MAX_ALPHA = 0.07f     // peak brightness — deliberately very slight

internal const val GRID_ROWS = TOTAL_CELLS / GRID_COLUMNS

/** Grid diagonal span in cells: (rows − 1) + (columns − 1). */
internal const val GRID_DIAGONAL_SPAN = (GRID_ROWS - 1) + (GRID_COLUMNS - 1)

/**
 * Virtual lattice rows of ghost squares extending past the real grid on each
 * side (the chrome panels' background lattice). The shimmer sweep coordinate
 * u() is normalized over a span that includes this margin on BOTH ends, so
 * off-grid ghost rows keep DISTINCT per-row coordinates. Without it, virtual
 * rows above/below the grid produce u > 1 / u < 0 that clamp into a single
 * block — which made the vertical (and radial) waves light the top and bottom
 * ghost bands as one frozen slab instead of sweeping row by row.
 */
internal const val SHIMMER_VIRTUAL_MARGIN = 6f

/**
 * Depth factor of the deepest lattice tiles (the horizon wall) — must match
 * `minDepth` in SteelPanel.kt's ghost-lattice projection.
 */
internal const val GHOST_MIN_DEPTH = 0.18f

/**
 * Virtual-lattice COLUMN margin. Columns need far more reach than rows:
 * the deep wall tiles are compressed toward the centre by GHOST_MIN_DEPTH,
 * so the screen's half-width inverse-projects to ~(grid half-width +
 * halfScreen / (minDepth × cell)) columns — well past the grid's edge.
 * Normalizing the horizontal sweep over this full extent is what lets the
 * wave travel all the way to the wall's outer edges (and the lizard's
 * head/tail) instead of stopping at the grid's columns.
 */
internal val SHIMMER_VIRTUAL_COL_MARGIN =
    (kotlin.math.ceil((GRID_COLUMNS / 2f + 2f) / GHOST_MIN_DEPTH)).toInt().toFloat()

/** Vertical sweep span in rows, including the ghost margin on both ends. */
internal val SHIMMER_VERTICAL_SPAN = (GRID_ROWS - 1) + 2 * SHIMMER_VIRTUAL_MARGIN

/** Diagonal sweep span in cells, including the ghost margin on both ends. */
internal val SHIMMER_DIAGONAL_SPAN = GRID_DIAGONAL_SPAN + 2 * SHIMMER_VIRTUAL_MARGIN

/** Distance from the grid center to the farthest corner, in cells. */
internal val GRID_CENTER_MAX_DISTANCE = run {
    val dr = (GRID_ROWS - 1) / 2f
    val dc = (GRID_COLUMNS - 1) / 2f
    kotlin.math.sqrt(dr * dr + dc * dc)
}

/** Radial sweep radius extended by the ghost margin, for the same reason. */
internal val SHIMMER_RADIAL_SPAN = GRID_CENTER_MAX_DISTANCE + SHIMMER_VIRTUAL_MARGIN

/**
 * Directions the idle shimmer can travel. Each direction maps a cell's
 * (row, col) to a normalized sweep coordinate [u] in 0..1, where u = 1 marks
 * where the wave front enters (lit first) and u = 0 where it exits
 * (lit last). [opposite] is the return leg that always immediately follows
 * a sweep, retracing it back to where it came from.
 */
internal enum class ShimmerDirection {
    BOTTOM_RIGHT_TO_TOP_LEFT,
    TOP_LEFT_TO_BOTTOM_RIGHT,
    BOTTOM_LEFT_TO_TOP_RIGHT,
    TOP_RIGHT_TO_BOTTOM_LEFT,
    LEFT_TO_RIGHT,
    RIGHT_TO_LEFT,
    TOP_TO_BOTTOM,
    BOTTOM_TO_TOP,
    CENTER_OUT,
    EDGES_IN,
    // EXPERIMENT (temporary): outside → the lizard's random spawn point.
    // Same radial family as EDGES_IN, but distance is measured from the
    // shared LizardShimmerTarget published by SteelPanel when the perch is
    // rolled, instead of the screen center.
    LIZARD_IN,
    // EXPERIMENT (temporary): the departure — the same radial wave
    // re-expanding FROM the lizard's spot back out to the edges. The
    // lizard drains following it (his light is carried away with the
    // expanding wavefront).
    LIZARD_OUT;

    /** The direction whose wave retraces this one in reverse. */
    val opposite: ShimmerDirection
        get() = when (this) {
            BOTTOM_RIGHT_TO_TOP_LEFT -> TOP_LEFT_TO_BOTTOM_RIGHT
            TOP_LEFT_TO_BOTTOM_RIGHT -> BOTTOM_RIGHT_TO_TOP_LEFT
            BOTTOM_LEFT_TO_TOP_RIGHT -> TOP_RIGHT_TO_BOTTOM_LEFT
            TOP_RIGHT_TO_BOTTOM_LEFT -> BOTTOM_LEFT_TO_TOP_RIGHT
            LEFT_TO_RIGHT -> RIGHT_TO_LEFT
            RIGHT_TO_LEFT -> LEFT_TO_RIGHT
            TOP_TO_BOTTOM -> BOTTOM_TO_TOP
            BOTTOM_TO_TOP -> TOP_TO_BOTTOM
            CENTER_OUT -> EDGES_IN
            EDGES_IN -> CENTER_OUT
            LIZARD_IN -> LIZARD_OUT
            LIZARD_OUT -> LIZARD_IN
        }

    /** Normalized sweep coordinate of a cell: 1 = lit first, 0 = lit last.
     *  The COLUMN axis is normalized over a span that includes
     *  [SHIMMER_VIRTUAL_COL_MARGIN] ghost columns on each side, so the
     *  wave keeps sweeping cell by cell through the background lattice's
     *  VIRTUAL columns too — including the far sides of the deep back
     *  wall (whose compressed tiles map to columns well outside the real
     *  grid). Without the column margin, off-grid wall columns extrapolate
     *  to u far outside the swept 0..1 range and simply never light. */
    fun u(row: Int, col: Int): Float = u(row, col, yN = null)

    /**
     * Full variant — the single source of truth for the sweep coordinate.
     *
     * [yN] (when non-null) is the cell's NORMALIZED SCREEN Y
     * (global y px / window height, 0 = top edge, 1 = bottom edge) and
     * replaces the logical row axis. This is what keeps ONE continuous
     * shimmer across the close grid AND the deep back wall: the wall's
     * stall gap (hundreds of px of screen with no lattice rows) gets a
     * proportional slice of the sweep, subdivided wall-square by
     * wall-square — instead of one logical-row-sized u-slice that lit the
     * whole wall in a single flash.
     */
    fun u(row: Int, col: Int, yN: Float? = null, colF: Float? = null): Float {
        val rN = yN ?: ((row + SHIMMER_VIRTUAL_MARGIN) / SHIMMER_VERTICAL_SPAN)
        val colN = (col + SHIMMER_VIRTUAL_COL_MARGIN) /
            ((GRID_COLUMNS - 1) + 2 * SHIMMER_VIRTUAL_COL_MARGIN)
        val colMirrorN = ((GRID_COLUMNS - 1 - col) + SHIMMER_VIRTUAL_COL_MARGIN) /
            ((GRID_COLUMNS - 1) + 2 * SHIMMER_VIRTUAL_COL_MARGIN)
        return when (this) {
            BOTTOM_RIGHT_TO_TOP_LEFT -> (rN + colN) / 2f
            TOP_LEFT_TO_BOTTOM_RIGHT -> 1f - (rN + colN) / 2f
            BOTTOM_LEFT_TO_TOP_RIGHT -> (rN + colMirrorN) / 2f
            TOP_RIGHT_TO_BOTTOM_LEFT -> 1f - (rN + colMirrorN) / 2f
            // Horizontal sweeps carry a slight ROW tilt: with a pure
            // column-only u, one sweep lit an ENTIRE column of wall tiles
            // simultaneously — on the deep wall those ~24px squares stack
            // into what reads as a continuous tall column. Mixing in a
            // little row component staggers neighbouring rows by a
            // fraction of the sweep, so at any instant only a couple of
            // rows of the column are at peak brightness and the wall
            // resolves into individual squares even mid-sweep (the surface
            // grid just gets a subtle diagonal drift, still reading
            // left-to-right).
            LEFT_TO_RIGHT -> 1f - (0.82f * colN + 0.18f * rN)
            RIGHT_TO_LEFT -> 0.82f * colN + 0.18f * rN
            TOP_TO_BOTTOM -> 1f - rN
            BOTTOM_TO_TOP -> rN
            CENTER_OUT -> 1f - centerDistance(rN, col)
            EDGES_IN -> centerDistance(rN, col)
            LIZARD_IN -> targetDistance(rN, col, yN, colF)
            LIZARD_OUT -> 1f - targetDistance(rN, col, yN, colF)
        }
    }

    /** Normalized distance from the screen center: 0 = center, 1 = the FAR
     *  CORNERS of the screen (the vertical axis uses the same normalized
     *  screen-y as [u], so radial waves expand uniformly in SCREEN space —
     *  through the wall's stall gap included). Dividing the hypotenuse by
     *  √2 makes the extreme corners reach exactly 1 — CENTER_OUT expands
     *  all the way out to the wall's edges before ending, and EDGES_IN
     *  starts fully outside. */
    internal fun centerDistance(rN: Float, col: Int): Float {
        val drN = (rN - 0.5f) * 2f * 0.95f
        val dcN = (col - (GRID_COLUMNS - 1) / 2f) /
            ((GRID_COLUMNS - 1) / 2f + SHIMMER_VIRTUAL_COL_MARGIN)
        return kotlin.math.sqrt(drN * drN + dcN * dcN) / kotlin.math.sqrt(2f)
    }

    /**
     * EXPERIMENT (temporary): distance from the lizard's random spawn point,
     * published by SteelPanel's draw phase into [LizardShimmerTarget] each
     * time a perch is rolled.
     *
     * [colF] (when non-null, passed by the perspective wall/ghost tiles) is
     * the FLAT-LATTICE COLUMN EQUIVALENT of the tile's DRAWN centre x — i.e.
     * which flat-lattice column would sit at that screen x. The deep wall is
     * compressed toward the vanishing point (depth 0.18), so a wall tile's
     * lattice column no longer matches where it is drawn; aiming by the raw
     * lattice column made the collapse ring land well inboard of the lizard,
     * worse the further he sat from the centre. At depth 1 colF equals the
     * true column, so the wave stays seamless with the flat grid; deep in,
     * it keeps the ring at the tile's true screen position.
     */
    internal fun targetDistance(rN: Float, col: Int, yN: Float?, colF: Float?): Float {
        // Vertical: use whichever frame matches the caller (grid cells →
        // grid-row frame via rowN, screen-frame callers → yN).
        val tY = yN?.let { LizardShimmerTarget.yN } ?: LizardShimmerTarget.rowN
        val drN = (rN - tY) * 2f * 0.95f
        val dcN = ((colF ?: col.toFloat()) - LizardShimmerTarget.col) /
            ((GRID_COLUMNS - 1) / 2f + SHIMMER_VIRTUAL_COL_MARGIN)
        return kotlin.math.sqrt(drN * drN + dcN * dcN) / kotlin.math.sqrt(2f)
    }
}

/**
 * EXPERIMENT (temporary): shared spawn point of the LIZARD_IN shimmer.
 * SteelPanel publishes the lizard's actual perch (or horizon fallback)
 * here in normalized screen-y + lattice-column coordinates.
 */
internal object LizardShimmerTarget {
    var yN: Float = 0.5f
    /** Same spawn point in the GRID-ROW frame (for u() calls without yN). */
    var rowN: Float = 0.5f
    var col: Int = (GRID_COLUMNS - 1) / 2

    /**
     * EXPERIMENT (temporary): wall-clock deadline (System.currentTimeMillis)
     * until which the lizard is held FULLY lit. While "now < holdEndMs" the
     * draw gate is open and illumination is forced to 1; at/after the
     * deadline the lizard is dark regardless of the sweep value. Read
     * directly by every SteelPanel draw phase — no parameter plumbing.
     */
    @Volatile
    var holdEndMs: Long = 0L

    /**
     * The driver-side hold ticker (0→1 across the 2 s hold), published so
     * SteelPanel's draw phase can READ its value — a snapshot read that
     * invalidates the draw every frame. During the hold shimmerSweep is
     * parked at 1f, so without this read no frame would ever be produced
     * while the lizard sits frozen, and the last LIZARD_IN sliver-mosaic
     * frame (whose per-cell seams read as a grid ON the lizard) would just
     * stay on screen for the whole hold.
     */
    var holdTicker: androidx.compose.animation.core.Animatable<
        Float, androidx.compose.animation.core.AnimationVector1D
        >? = null
}

/**
 * Per-cell shimmer alpha for sweep progress [t] (0..1) at normalized sweep
 * position [u] (1 = wave enters here, 0 = wave exits here).
 */


internal fun idleShimmerAlpha(t: Float, u: Float): Float {
    val front = (1f + IDLE_SHIMMER_BAND) - t * (1f + 2f * IDLE_SHIMMER_BAND)
    val proximity = 1f - kotlin.math.abs(u - front) / IDLE_SHIMMER_BAND
    return proximity.coerceIn(0f, 1f) * IDLE_SHIMMER_MAX_ALPHA
}


internal val DISPLAY_DATE_FMT = DateTimeFormatter.ofPattern("EEE MMM d")

/**
 * Bundles secondary-value-related settings to reduce [EditModeControlBar] parameter count
 * (avoids JVM MethodTooLargeException).
 */


data class SecondaryValueSettings(
    val habits: Set<String> = emptySet(),
    val fallbackHabits: Set<String> = emptySet(),
    val onToggleSecondaryValue: (String) -> Unit = {},
    val onToggleSecondaryValueFallback: (String) -> Unit = {}
)

/**
 * Main screen: 8×11 habit grid with top bar actions and day navigation.
 */


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HabitGridScreen(
    viewModel: HabitViewModel,
    adviceViewModel: AdviceViewModel,
    onNavigateToSettings: () -> Unit,
    onNavigateToMap: () -> Unit = {},
    onNavigateToAppStats: () -> Unit = {}
) {
    val habits by viewModel.habits.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val loadingMetrics by viewModel.loadingMetrics.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val selectedDate by viewModel.selectedDate.collectAsState()
    val editMode by viewModel.editMode.collectAsState()
    // Per-day exercise-name records (habit → date → slot key → name), used by
    // the edit-mode weights summary + day editor and the weights popup's PB row.
    val weightsExerciseNames by viewModel.weightsExerciseNames.collectAsState()
    val weightsExerciseNamesForDay = weightsExerciseNames.mapValues { (_, byDate) ->
        byDate[com.example.tail.data.dateString(selectedDate)] ?: emptyMap()
    }
    val graphMode by viewModel.graphMode.collectAsState()
    val scheduleMode by viewModel.scheduleMode.collectAsState()
    val graphSelectedHabits by viewModel.graphSelectedHabits.collectAsState()
    val selectedEditIndex by viewModel.selectedEditIndex.collectAsState()
    val movePendingSourceIndex by viewModel.movePendingSourceIndex.collectAsState()
    val habitScreens by viewModel.habitScreens.collectAsState()
    val activeScreenIndex by viewModel.activeScreenIndex.collectAsState()

    // Screen-switch feedback: a brief haptic tick so the tab press feels
    // acknowledged. The habit squares themselves swap instantly (all screens'
    // lists are pre-warmed in the ViewModel's screenHabitCache).
    val hapticFeedback = LocalHapticFeedback.current
    var screenSwitchInitialized by remember { mutableStateOf(false) }
    LaunchedEffect(activeScreenIndex) {
        if (!screenSwitchInitialized) {
            screenSwitchInitialized = true
        } else {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    // ── Edit-mode drag-to-reorder ──────────────────────────────────────────────
    // Long-pressing a habit cell in edit mode lifts it into a drag: the grid
    // live-previews the destination (displaced habits shift right to make
    // room and snap back when the finger moves away), hovering a screen tab
    // for a beat switches screens mid-drag, and only an actual drop commits
    // the move. A cancelled or missed drop reverts everything. All gesture
    // bookkeeping lives in HabitDragState / Modifier.habitDragGesture below
    // so this (already huge) composable stays lean.
    val dragState = remember { HabitDragState() }
    val gridDragState = rememberLazyGridState()
    val dragScope = rememberCoroutineScope()
    val tabRowScrollState = rememberScrollState()
    // The gesture callbacks read these holders so they always see the
    // CURRENT values even when the screen switches mid-drag.
    val currentHabits = rememberUpdatedState(habits)
    val currentActiveScreen = rememberUpdatedState(activeScreenIndex)
    val currentScreenCount = rememberUpdatedState(habitScreens.size)

    // Leaving edit mode must never strand a drag (a removed pointerInput
    // cancels its coroutine without firing onDragCancel).
    LaunchedEffect(editMode) {
        if (!editMode) dragState.reset()
    }

    // Reveal-on-tap: the edit drawer and the graph panel sit below the grid
    // and shrink its viewport when they appear/grow, which can push the
    // tapped habit out from under the finger. Every qualifying tap bumps
    // revealNonce; the effect then slides the grid just enough to bring
    // that cell back into view — bottom-aligned when partially cut off,
    // scrolled into view when fully outside the shrunken viewport.
    var revealCellIndex by remember { mutableIntStateOf(-1) }
    var revealNonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(revealNonce) {
        if (revealNonce == 0 || revealCellIndex < 0) return@LaunchedEffect
        // Let the drawer's/panel's first layout pass land before measuring.
        withFrameNanos { }
        withFrameNanos { }
        val info = gridDragState.layoutInfo
        if (revealCellIndex >= info.totalItemsCount) return@LaunchedEffect
        if (info.visibleItemsInfo.none { it.index == revealCellIndex }) {
            // Fully outside the viewport (the drawer/panel pushed it out) —
            // slide it into view first.
            gridDragState.animateScrollToItem(revealCellIndex)
        }
        // Fine-tune: nudge up only if the cell is still cut off at the bottom.
        val cell = gridDragState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == revealCellIndex } ?: return@LaunchedEffect
        val overflow = cell.offset.y + cell.size.height -
            gridDragState.layoutInfo.viewportEndOffset
        if (overflow > 0) gridDragState.animateScrollBy(overflow.toFloat())
    }

    // Display list for the grid: the real habits, or the live drag preview.
    val displayHabits = computeDragDisplayHabits(habits, dragState, activeScreenIndex)


    val garminMonthlyData by viewModel.garminMonthlyData.collectAsState()
    val githubSyncStatus by viewModel.githubSyncStatus.collectAsState()
    val highlightedHabit by viewModel.highlightedHabit.collectAsState()
    val notifications by viewModel.notifications.collectAsState()
    val pendingNotifications = notifications.size
    val context = LocalContext.current

    // Background AI icon generation: habits with a generation in flight show a
    // spinner on their tile, and one-shot messages (started/applied/failed)
    // surface as toasts — so the user can leave the icon picker anytime.
    val aiIconPendingHabits by viewModel.aiIconPendingHabits.collectAsState()
    LaunchedEffect(viewModel.aiIconMessages) {
        viewModel.aiIconMessages.collect { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    // ── Idle shimmer ─────────────────────────────────────────────────────────
    // After a random 5–15 s gap without any pointer activity anywhere on the
    // screen, a barely-visible brightness wave rolls across the habit
    // squares in a randomly chosen direction (from any corner, across from
    // any side, outward from the center, or inward from the edges). The
    // opposite direction immediately follows with no gap, so the pair reads
    // as one long "there and back" shimmer; a new random direction is then
    // chosen after another random gap. Any interaction stops the wave
    // immediately and restarts the idle timer. The interaction counter is
    // only read inside snapshotFlow and the sweep/direction values only
    // inside draw lambdas, so neither the pointer traffic nor the animation
    // recomposes the grid.
    val shimmerInteractionGen = remember { mutableIntStateOf(0) }
    val shimmerSweep = remember { Animatable(0f) }
    // EXPERIMENT (LIZARD_IN): ticks 0→1 over the 2 s fully-lit hold. Its
    // only job is to make the draw phase re-run every vsync during the hold
    // (a bare delay() produces no frames at all); the ACTUAL gate is the
    // wall-clock deadline in LizardShimmerTarget.holdEndMs.
    val lizardHoldTicker = remember { Animatable(0f) }
    // Publish the ticker so every SteelPanel draw phase can read its value
    // (see LizardShimmerTarget.holdTicker) — that snapshot read is what keeps
    // frames flowing during the 2 s frozen hold, when shimmerSweep sits still
    // at 1f and would otherwise invalidate nothing.
    LizardShimmerTarget.holdTicker = lizardHoldTicker
    // EXPERIMENT: bumped when a habit square is clicked to be incremented —
    // the ONLY trigger for the lizard shimmer cycle.
    val lizardShimmerGen = remember { mutableIntStateOf(0) }
    val shimmerDirection = remember { mutableStateOf(ShimmerDirection.BOTTOM_RIGHT_TO_TOP_LEFT) }
    LaunchedEffect(Unit) {
        snapshotFlow { shimmerInteractionGen.intValue }.collectLatest {
            try {
                shimmerSweep.snapTo(0f)
                delay(kotlin.random.Random.nextLong(IDLE_SHIMMER_GAP_MIN_MS, IDLE_SHIMMER_GAP_MAX_MS + 1))
                // Original random idle shimmer — RESTORED. A random direction
                // sweeps forward, its opposite retraces immediately with no
                // gap, then a new random direction after another random gap.
                // The two lizard directions are EXCLUDED, and SteelPanel's
                // lizard gate is closed for them — these waves are pure
                // light with NO lizard, exactly like the original shimmers.
                val idleDirections = ShimmerDirection.entries.filter {
                    it != ShimmerDirection.LIZARD_IN &&
                        it != ShimmerDirection.LIZARD_OUT
                }
                while (true) {
                    val forward = idleDirections.random()
                    shimmerDirection.value = forward
                    shimmerSweep.snapTo(0f)
                    shimmerSweep.animateTo(1f, tween(IDLE_SHIMMER_SWEEP_MS, easing = LinearEasing))
                    // Return leg — the opposite wave retraces immediately.
                    shimmerDirection.value = forward.opposite
                    shimmerSweep.snapTo(0f)
                    shimmerSweep.animateTo(1f, tween(IDLE_SHIMMER_SWEEP_MS, easing = LinearEasing))
                    // Quiet period before the next random direction.
                    delay(kotlin.random.Random.nextLong(IDLE_SHIMMER_GAP_MIN_MS, IDLE_SHIMMER_GAP_MAX_MS + 1))
                }
            } finally {
                // Cancellation (a new interaction restarts the cycle via
                // collectLatest) must NEVER freeze the wave mid-screen.
                // EXPERIMENT fix: snap to 0, NOT 1 — the ratcheted lizard is
                // lit by every front position (it only ever fills up), so the
                // only way to extinguish it is the sweep > 0 draw gate; at
                // sweep 0 the band front (1 + band) also sits above every
                // tile's u, so the lattice is dark too. The old snapTo(1f)
                // parked the sweep at its END after any touch, which left the
                // lizard FULLY LIT for the whole 5–15 s idle gap — the
                // "stays visible far too long" bug.
                shimmerSweep.snapTo(0f)
            }
        }
    }

    // EXPERIMENT: the lizard shimmer cycle — triggered ONLY by tapping a
    // habit square to increment it (lizardShimmerGen is bumped at the
    // increment sites). The tap itself also bumps shimmerInteractionGen,
    // which cancels any in-flight idle wave (collectLatest) before this
    // starts, so the two never overlap.
    //  1. LIZARD_IN: wave from the outside in, converging on the lizard's
    //     spawn; he fills up (ratchet) as the front passes.
    //  2. Hold: EXACTLY 2 real seconds fully lit (the ticking Animatable
    //     re-runs the draw phase every vsync; the gate is the wall-clock
    //     holdEndMs deadline).
    //  3. LIZARD_OUT: the same wave re-expanding FROM the lizard's spot —
    //     the perch is NOT re-rolled, so the same lizard drains away.
    LaunchedEffect(lizardShimmerGen.intValue) {
        if (lizardShimmerGen.intValue == 0) return@LaunchedEffect
        try {
            shimmerDirection.value = ShimmerDirection.LIZARD_IN
            shimmerSweep.snapTo(0f)
            LizardShimmerTarget.holdEndMs = 0L
            shimmerSweep.animateTo(1f, tween(IDLE_SHIMMER_SWEEP_MS, easing = LinearEasing))
            LizardShimmerTarget.holdEndMs = System.currentTimeMillis() + 2_000L
            lizardHoldTicker.snapTo(0f)
            lizardHoldTicker.animateTo(1f, tween(2_000, easing = LinearEasing))
            LizardShimmerTarget.holdEndMs = 0L
            shimmerDirection.value = ShimmerDirection.LIZARD_OUT
            shimmerSweep.snapTo(0f)
            shimmerSweep.animateTo(1f, tween(IDLE_SHIMMER_SWEEP_MS, easing = LinearEasing))
            // Dark: the departing front is fully off the lattice.
            shimmerSweep.snapTo(0f)
        } finally {
            // A second quick tap restarts this effect (cancelling this
            // coroutine mid-cycle). Sweep 0 closes the lizard draw gate
            // (sweep > 0 false, hold deadline 0) so a cancelled cycle can
            // never freeze a half-lit lizard on screen.
            LizardShimmerTarget.holdEndMs = 0L
            shimmerSweep.snapTo(0f)
        }
    }

    val today = LocalDate.now()
    val isToday = selectedDate == today

    // ── Location permission ───────────────────────────────────────────────────
    val locationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.refreshTodayLocation()
    }
    // Request permission once on first composition if not yet granted
    LaunchedEffect(Unit) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            locationPermLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    // Detect landscape orientation
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Programmatic orientation control: allow landscape when graph mode is
    // active with at least one habit selected, and on the schedule screen
    // (the wide timeline benefits from the extra width); otherwise lock to
    // portrait.
    //
    // SINGLE WRITER (2026-12-05): this effect only speaks when the grid's OWN
    // preference actually CHANGES (entering/leaving graph or schedule mode).
    // It must NOT re-assert PORTRAIT on every grid entry: returning from the
    // map already restores the previous orientation in MapScreen.onDispose,
    // and a second requestedOrientation write in the same frame caused an
    // extra config pass that raced the bar show — one of the three writers
    // behind the "grid shifted left / pushed up" bug. Orientation is now
    // owned by whoever changed it last: the map while it is on screen, this
    // effect only when the user toggles graph/schedule mode.
    val allowLandscape = scheduleMode || (graphMode && graphSelectedHabits.isNotEmpty())
    val activity = context as? Activity
    // Skip the initial composition: the orientation is already whatever the
    // previous owner (manifest default, or MapScreen's restore) set it to.
    var orientationOwned by remember { mutableStateOf(false) }
    LaunchedEffect(allowLandscape) {
        if (!orientationOwned && !allowLandscape) return@LaunchedEffect
        orientationOwned = true
        activity?.requestedOrientation = if (allowLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }
    // System bars: NOT this screen's job any more. MapScreen hides them on
    // entry and shows them again on dispose — synchronously and without a
    // WindowInsetsAnimation (windowAnimations = 0 for the map's lifetime), so
    // there is nothing left for a delayed re-show here to "fix". The old
    // 400 ms show() was the SECOND of three racing bar-animation starters
    // and is removed on purpose (see MapScreen's ownership note).

    // Schedule timeline refresh counter — bumped when the timestamp editor
    // (opened from a schedule event) closes, so the timeline reloads.
    var scheduleRefresh by remember { mutableIntStateOf(0) }


    // In-app notification center dialog state
    var showNotificationsDialog by remember { mutableStateOf(false) }

    // Location label strip — shown in the thin gap between the top bar and
    // the screen tabs/grid. Tapping it opens the same LocationEditDialog
    // that the map screen's location label opens.
    var showLocationEditDialog by remember { mutableStateOf(false) }
    val selectedDateLocation by viewModel.selectedDateLocation.collectAsState()

    // Deep links from the tier-bar widget: open the habit grid straight
    // into the notifications popup, and/or switch to a touch-zone's tab.
    // The hand-off object is Compose state, so this reacts both on cold
    // launch and while the activity is already alive; the screen switch is
    // deferred until the screens are loaded so the ViewModel's async
    // settings sync can't overwrite it.
    val deepLink = com.example.tail.MainActivity.NotificationsDeepLink
    androidx.compose.runtime.LaunchedEffect(deepLink.open) {
        if (deepLink.open) {
            deepLink.open = false
            showNotificationsDialog = true
        }
    }
    androidx.compose.runtime.LaunchedEffect(deepLink.screenIndex, habitScreens) {
        val idx = deepLink.screenIndex
        if (idx in habitScreens.indices) {
            deepLink.screenIndex = -1
            viewModel.switchScreen(idx)
        }
    }


    val snackbarHostState = remember { SnackbarHostState() }
    var dialogHabit by remember { mutableStateOf<Habit?>(null) }
    // Timer-session review dialog: the habit name while the "minutes + end
    // time" popup should show. Opened for a PAST-day tap on a Habit Stopwatch
    // or Habit Timer habit (today's tap goes to the bubble — see handleHabitTap).
    var timerSessionDialogHabit by remember { mutableStateOf<String?>(null) }
    // First-tap length dialog of the "Habit Timer" countdown type: the habit
    // name while the compact length picker should show (ui/timer).
    var countdownLengthDialogHabit by remember { mutableStateOf<String?>(null) }
    // Combo-input popup: the combo habit name while the popup should show.
    var comboDialogHabit by remember { mutableStateOf<String?>(null) }
    // Subtype increment dialog state
    var subtypeDialogHabit by remember { mutableStateOf<Habit?>(null) }
    // Injury (episode) dialog: habit + loaded episodes (open episode → update mode)
    var episodeDialogHabit by remember { mutableStateOf<Habit?>(null) }
    var episodeDialogEpisodes by remember { mutableStateOf<List<com.example.tail.data.InjuryEpisode>>(emptyList()) }

    // Soreness nightly dialog: today's existing row (null = not logged yet)
    var sorenessDialogDay by remember { mutableStateOf<com.example.tail.data.SorenessDay?>(null) }
    var sorenessDialogOpen by remember { mutableStateOf(false) }
    var subtypeDialogBreakdown by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    // Pill-log dialog state (count-coded dosing habits, e.g. "Took pills")
    // Blood-test dialog state (habit + loaded dialog data)
    var bloodTestDialogHabit by remember { mutableStateOf<Habit?>(null) }
    var bloodTestDialogData by remember {
        mutableStateOf<com.example.tail.ui.viewmodel.BloodTestDialogData?>(null)
    }
    var pillDialogHabit by remember { mutableStateOf<Habit?>(null) }
    var pillDialogToday by remember { mutableStateOf(com.example.tail.data.PillDayDoses()) }
    var pillDialogCatalogPills by remember { mutableStateOf<List<String>>(emptyList()) }
    var pillDialogCatalog by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pillDialogSuggestions by remember {
        mutableStateOf<List<com.example.tail.ui.viewmodel.PillSuggestion>>(emptyList())
    }
    // Weights input dialog state (weights-type habits)
    var weightsDialogHabit by remember { mutableStateOf<Habit?>(null) }
    // Increment-suggestion flash state (SuggestionFlash.kt): built once per
    // app session from time-of-day history; each card is fully pre-filled.
    var suggestions by remember { mutableStateOf<List<HabitSuggestion>>(emptyList()) }
    var suggestionFlashVisible by remember { mutableStateOf(false) }
    var suggestionsRequested by remember { mutableStateOf(false) }
    // True between a suggestion-card ✓ tap and the resulting habits-list
    // update — tells the auto-hide effect to keep the flash open so another
    // suggestion can be tapped right away.
    var suggestionConfirming by remember { mutableStateOf(false) }
    // Suggestion card whose "don't suggest anymore" popup is open (null = none)
    var excludePopupSuggestion by remember { mutableStateOf<HabitSuggestion?>(null) }
    // Screen index at which an outside-tap dismissed the flash. When the
    // screen-switch rebuild effect lands on this same screen, the dismissal —
    // not a fresh per-screen flash — wins (tap a screen tab: popup closes AND
    // the tab's screen opens, without the popup popping back up).
    var suggestionOutsideTapScreen by remember { mutableStateOf(-1) }
    // Screen index the USER just navigated to (tab tap / swipe). Only a
    // user-initiated switch triggers the per-screen suggestion flash; the
    // automatic switches (cold-start restore of the saved screen, smart-open,
    // widget deep links) must leave the app-wide app-open flash alone.
    var suggestionUserNavTarget by remember { mutableStateOf(-1) }
    // Bumped whenever a suggestion REBUILD delivers a new card set (app
    // open / per-screen switch). Re-keys the feedback session effect so it
    // opens a session for exactly the new cards — without re-opening when a
    // card is merely consumed by a ✓ tap (which only shrinks the list).
    var suggestionRebuildGen by remember { mutableStateOf(0) }
    val userSwitchScreen: (Int) -> Unit = { idx ->
        if (idx != activeScreenIndex) suggestionUserNavTarget = idx
        viewModel.switchScreen(idx)
    }
    // Window-space bounds of the suggestion flash popup and the screen root's
    // origin — used by the root pointer observer (Initial pass) to detect taps
    // OUTSIDE the flash without any overlay, so taps pass through untouched.
    var suggestionFlashBounds by remember { mutableStateOf<Rect?>(null) }
    var suggestionRootOrigin by remember {
        mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
    }
    // Sleep-suite dialog state (SleepDialogs.kt keeps this composable small)
    val sleepDialogState = remember { SleepDialogStateHolder() }
    var showCalendarPicker by remember { mutableStateOf(false) }
    var showAddScreenDialog by remember { mutableStateOf(false) }
    // Index of screen being renamed (-1 = none)
    var renamingScreenIndex by remember { mutableStateOf(-1) }
    // Grid cell index where "Add Habit" was triggered (-1 = none)
    var addHabitAtIndex by remember { mutableStateOf(-1) }
    // Grid cell index where "Add App Link" was triggered (-1 = none)
    var addAppLinkAtIndex by remember { mutableStateOf(-1) }
    // Habit name for which the app-association picker is open (null = none)
    var appAssociationPickerHabit by remember { mutableStateOf<String?>(null) }
    // Habit name for which the widget-trigger app picker is open (null = none)
    var widgetTriggerPickerHabit by remember { mutableStateOf<String?>(null) }
    // Habit name for which the media app picker is open (null = none)
    var mediaAppPickerHabit by remember { mutableStateOf<String?>(null) }
    // Habit name for which the long-press URL app picker is open (null = none)
    var longPressUrlAppPickerHabit by remember { mutableStateOf<String?>(null) }
    // Habit name for which the multi-app launcher dialog is open (null = none)
    var appLauncherHabit by remember { mutableStateOf<String?>(null) }
    // Habit name pending delete confirmation (null = none)
    var deleteConfirmHabitName by remember { mutableStateOf<String?>(null) }
    // Habit name for which icon picker is open (null = none)
    var iconPickerHabitName by remember { mutableStateOf<String?>(null) }
    // Habit name for which the conditional links picker is open (null = none)
    var conditionalLinksPickerHabit by remember { mutableStateOf<String?>(null) }
    // Habit name for which the conditional backfill confirm dialog is open (null = none)
    var conditionalBackfillHabit by remember { mutableStateOf<String?>(null) }
    // Habit name for which the "1 max" recalc dialog is open (null = none)
    var maxOneRecalcHabit by remember { mutableStateOf<String?>(null) }
    // Habit name for which the "1 max" restore dialog is open (null = none)
    var maxOneRestoreHabit by remember { mutableStateOf<String?>(null) }

    // Roll forward confirmation dialog state
    // (RollForwardDialogState itself lives in HabitGridTextDialogHost.kt)
    var rollForwardDialogState by remember { mutableStateOf<RollForwardDialogState?>(null) }

    // Text-input dialog state: non-null when the dialog should be shown
    var textInputDialogState by remember { mutableStateOf<TextInputDialogState?>(null) }

    // Meal detail dialog state: non-null habit name when the meal panel is open
    var mealDialogHabit by remember { mutableStateOf<String?>(null) }
    // Non-null meal log id when the panel should auto-open that meal's editor
    // (set by the timestamp editor's pencil action for meal habits).
    var mealDialogFocusLogId by remember { mutableStateOf<String?>(null) }

    // Timestamp editor dialog state
    var timestampEditorHabitName by remember { mutableStateOf<String?>(null) }
    var timestampEditorList by remember { mutableStateOf<List<String>>(emptyList()) }
    // Per-timestamp minutes (`"HH:mm:ss" -> minutes`) for the open editor —
    // loaded only for minutes-primary habits (see TimestampEditorDialog).
    var timestampEditorMinutes by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    // Subtype label per time-of-day ("HH:mm:ss" → "chinups ×5") for subtyped
    // habits — shown as a badge on each timestamp card (see TimestampEditorDialog).
    var timestampEditorSubtypes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // Weights-set labels for the timestamp editor ("HH:mm:ss" → set label) and
    // the time whose set is open in the weights edit popup.
    var timestampEditorWeights by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var weightsSetEditTime by remember { mutableStateOf<String?>(null) }
    // Text entries for the currently selected edit-mode habit (for view/edit in edit bar)
    var editModeTextEntries by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    // Schedule block details popup: the tapped block + its instance texts
    var scheduleDetailsBlock by remember { mutableStateOf<ScheduleBlock?>(null) }
    var scheduleDetailsTexts by remember { mutableStateOf<List<String>>(emptyList()) }
    // Derive the selected edit habit name at top level for LaunchedEffect
    val editHabitName = if (selectedEditIndex >= 0 && selectedEditIndex < habits.size)
        habits[selectedEditIndex].name?.takeIf { it.isNotEmpty() } else null
    // Load text entries when the selected edit habit changes and is a text-input habit
    LaunchedEffect(editHabitName, selectedDate) {
        Log.d("HabitGridScreen", "LaunchedEffect: editHabitName=$editHabitName selectedDate=$selectedDate isTextInput=${editHabitName in settings.textInputHabits}")
        if (editHabitName != null && editHabitName in settings.textInputHabits) {
            viewModel.loadTextEntriesWithTimestamps(editHabitName, selectedDate) { entries ->
                Log.d("HabitGridScreen", "LaunchedEffect callback: entries count=${entries.size}")
                editModeTextEntries = entries
            }
        } else {
            editModeTextEntries = emptyList()
        }
    }
    // Timestamp count for the currently selected edit-mode habit (for showing the button)
    var selectedHabitTimestampCount by remember { mutableIntStateOf(0) }
    val timestampScope = rememberCoroutineScope()

    // ── Quick Capture review banner ─────────────────────────────────────────
    // Unrecognised quick captures (NEEDS_REVIEW vision-queue items) surface
    // as a top banner; tapping opens the Quick Capture History where the
    // intended habit can be assigned and the capture retried.
    var quickCaptureReviewCount by remember { mutableIntStateOf(0) }
    var showQuickCaptureHistory by remember { mutableStateOf(false) }
    val quickCaptureScope = rememberCoroutineScope()
    fun refreshQuickCaptureReviewCount() {
        quickCaptureScope.launch {
            val n = withContext(Dispatchers.IO) {
                VisionQueueRepository(context).reviewItemCount()
            }
            quickCaptureReviewCount = n
        }
    }
    LaunchedEffect(Unit) { refreshQuickCaptureReviewCount() }
    // Per-day exercise-name records for weights habits (PB display, graph
    // filter, edit-screen name readout) — loaded once on screen entry.
    LaunchedEffect(Unit) {
        viewModel.loadWeightsExerciseNames()
        viewModel.loadWeightsSets()
    }

    // All-time PR flash state — shows when a weights log breaks an
    // exercise's all-time weight/reps record. Auto-dismisses after a
    // delay; a newer flash resets the timer via the version counter.
    val weightsPrCheck by viewModel.weightsPrFlash.collectAsState()
    // "New record" flash state — shows when a subtyped / custom-input habit
    // with the "New record" notification enabled logs an all-time-best amount.
    val recordEvent by viewModel.recordFlash.collectAsState()
    var recordFlashVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(recordEvent) {
        if (recordEvent != null) {
            recordFlashVersion++
            val currentVersion = recordFlashVersion
            delay(RECORD_FLASH_SECONDS * 1000L)
            if (recordFlashVersion == currentVersion) {
                viewModel.dismissRecordFlash()
            }
        }
    }
    val weightsPrMeta by viewModel.weightsPrFlashMeta.collectAsState()
    var weightsPrFlashVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(weightsPrCheck) {
        if (weightsPrCheck != null) {
            weightsPrFlashVersion++
            val currentVersion = weightsPrFlashVersion
            delay(WEIGHTS_PR_FLASH_SECONDS * 1000L)
            if (weightsPrFlashVersion == currentVersion) {
                viewModel.dismissWeightsPrFlash()
            }
        }
    }

    // Increment toast state — shows briefly after tapping a habit
    var incrementToastHabit by remember { mutableStateOf<String?>(null) }
    var incrementToastOriginalTime by remember { mutableStateOf("") }
    var incrementToastIsTimeless by remember { mutableStateOf(false) }
    // Version counter to prevent stale auto-dismiss from clearing a newer toast.
    // The raw state object is kept so [scheduleIncrementToast] (shared by the
    // popup confirm paths) can read/bump it across recompositions.
    val incrementToastVersionState = remember { mutableIntStateOf(0) }
    var incrementToastVersion by incrementToastVersionState
    // Quick timestamp editor dialog state
    var quickEditHabitName by remember { mutableStateOf<String?>(null) }
    var quickEditOriginalTime by remember { mutableStateOf("") }
    var quickEditWasTimeless by remember { mutableStateOf(false) }
    val toastScope = rememberCoroutineScope()

    // ── Habit square tap dispatch ────────────────────────────────────────
    // THE single source of truth for what a tap on a grid square does
    // (type-specific input dialogs, app links, plain increments). Extracted
    // from the HabitGrid call site (kept that composable under the JVM
    // 64KB method limit too) so the water-glass deep link below can replay
    // the EXACT same behaviour as a physical tap on the square.
    val handleHabitTap: (Habit, Int) -> Unit = { habit, index ->
        when {
            // Combo-input TYPE habit: the tap opens the combo batch-input
            // popup instead of an increment — the habit itself is untracked.
            !editMode && habit.name in settings.comboInputHabits -> {
                comboDialogHabit = habit.name
            }
            isAppLink(habit.name) -> {
                if (editMode) {
                    viewModel.selectEditHabit(index)
                    revealCellIndex = index
                    revealNonce++
                } else {
                    // Launch the linked app
                    appLinkPackageName(habit.name)?.let { pkg ->
                        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
                        if (launchIntent != null) {
                            context.startActivity(launchIntent)
                        }
                    }
                }
            }
            graphMode -> {
                viewModel.toggleGraphHabitSelection(habit.name)
                // The graph panel grows when the first habit is selected —
                // reveal the tapped cell if it gets pushed out of the
                // shrunken grid.
                revealCellIndex = index
                revealNonce++
            }
            editMode -> {
                viewModel.selectEditHabit(index)
                revealCellIndex = index
                revealNonce++
            }
            // Habit Timer (COUNTDOWN) type: the tap starts the floating bubble
            // in countdown mode INSTEAD of the normal behaviour — the full
            // length is recorded when it reaches 0. The first tap with no
            // remembered length opens the compact length dialog; later taps
            // start immediately. On a PAST day the tap opens the timer-session
            // review dialog instead (like the stopwatch) — no live countdown.
            habit.name in settings.habitCountdownHabits -> {
                val countdownSeconds = settings.habitCountdownSeconds[habit.name]
                when {
                    !isToday -> timerSessionDialogHabit = habit.name
                    !android.provider.Settings.canDrawOverlays(context) -> {
                        android.widget.Toast.makeText(
                            context,
                            "Habit Timer needs the \"Display over other apps\" permission",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    countdownSeconds == null -> countdownLengthDialogHabit = habit.name
                    else -> com.example.tail.ui.timer.startHabitCountdownBubble(
                        context, habit.name, countdownSeconds
                    )
                }
            }
            // Habit Stopwatch type (formerly "Habit Timer"): the tap starts the
            // floating stopwatch bubble (with the habit's icon) INSTEAD of the
            // normal behaviour — the increment/input happens when the bubble
            // is tapped to end the session. On a PAST day the same tap opens
            // the timer-session review dialog ("how many minutes / what end
            // time?") instead — logging a forgotten session without starting a
            // live stopwatch.
            habit.name in settings.habitTimerHabits -> {
                if (isToday) {
                    if (android.provider.Settings.canDrawOverlays(context)) {
                        com.example.tail.widget.startHabitStopwatchBubble(context, habit.name)
                    } else {
                        android.widget.Toast.makeText(
                            context,
                            "Habit Stopwatch needs the \"Display over other apps\" permission",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                } else {
                    timerSessionDialogHabit = habit.name
                }
            }
            habit.name in settings.mealHabits -> {
                // Meal tap just opens the input screen — no card and no
                // increment yet. The meal is created (and the habit
                // incremented) only when content is actually committed:
                // parsed text, quick log, or quick capture (photo/voice).
                mealDialogHabit = habit.name
            }
            habit.name in settings.sleepHabits -> {
                if (!openSleepDialog(sleepDialogState, viewModel, habit, selectedDate)) {
                    viewModel.selectEditHabit(index)
                    revealCellIndex = index
                    revealNonce++
                }
            }
            habit.name in settings.subtypedHabits -> {
                viewModel.loadSubtypeBreakdown(habit.name) { breakdown ->
                    subtypeDialogBreakdown = breakdown
                    subtypeDialogHabit = habit
                }
            }
            // Soreness nightly type (convention: habit named "Soreness"):
            // tapping opens the 0–3 per-region rating dialog ("Nothing
            // sore" = explicit zero row).
            isSorenessHabit(habit.name) -> {
                viewModel.loadSorenessDay(selectedDate) { row ->
                    sorenessDialogDay = row
                    sorenessDialogOpen = true
                }
            }
            // Injury (episode) type: tapping opens the episode dialog — NEW
            // episode when none is open, "Update episode" (severity/note/
            // resolve) while one is. "Sick" is always an episode habit
            // (convention).
            habit.name in settings.episodeHabits ||
                habit.name.equals("Sick", ignoreCase = true) -> {
                viewModel.loadEpisodes(habit.name) { episodes ->
                    episodeDialogEpisodes = episodes
                    episodeDialogHabit = habit
                }
            }
            // Pill-log type (count-coded dosing): tapping opens the pill
            // dialog — one line = one serving.
            habit.name in settings.pillLogHabits -> {
                viewModel.loadPillDay(habit.name, selectedDate) { pillDialogToday = it }
                viewModel.loadPillOptions(habit.name) { pills, catalog ->
                    pillDialogCatalogPills = pills
                    pillDialogCatalog = catalog
                }
                viewModel.loadPillSuggestions(habit.name) { pillDialogSuggestions = it }
                pillDialogHabit = habit
            }
            // Blood-test type: tapping opens the lab-item dialog (manual
            // form + AI text parsing).
            habit.name in settings.bloodTestHabits -> {
                bloodTestDialogData = null
                viewModel.loadBloodTestDialogData(habit.name, selectedDate) {
                    bloodTestDialogData = it
                }
                bloodTestDialogHabit = habit
            }
            habit.name in settings.weightsHabits -> weightsDialogHabit = habit
            habit.name in settings.textInputHabits -> {
                openTextInputDialog(
                    setState = { textInputDialogState = it },
                    getState = { textInputDialogState },
                    viewModel = viewModel,
                    habit = habit,
                    selectedDate = selectedDate,
                    showOpts = habit.name in settings.textInputOptionsHabits,
                    isMovieLinked = habit.name in settings.bridgeMovieHabits &&
                        settings.bridgeEnabled
                )
            }
            habit.useCustomInput -> dialogHabit = habit
            else -> handlePlainIncrementTap(
                viewModel = viewModel,
                habit = habit,
                context = context,
                isToday = isToday,
                selectedDate = selectedDate,
                settings = settings,
                lizardShimmerGen = lizardShimmerGen,
                toastScope = toastScope,
                onShowRollForward = { rollForwardDialogState = it },
                onShowIncrementToast = { habitName, isTimeless ->
                    incrementToastVersion++
                    incrementToastHabit = habitName
                    incrementToastIsTimeless = isTimeless
                    incrementToastOriginalTime = when {
                        !isToday -> ""
                        habitName in settings.timelessHabits ->
                            com.example.tail.data.HabitTimestampRepository.TIMELESS_TIME
                        else -> com.example.tail.data.HabitTimestampRepository.nowTime()
                    }
                    val currentVersion = incrementToastVersion
                    toastScope.launch {
                        delay(3500)
                        if (incrementToastVersion == currentVersion) {
                            incrementToastHabit = null
                        }
                    }
                }
            )
        }
    }

    // Deep link (combined-scene widget's water glass): a habit NAME to open
    // exactly as if its grid square had been tapped. Deferred until the
    // habit is present on the displayed list — switching to its screen
    // reloads the list, which re-triggers this effect — then it replays the
    // shared square-tap dispatch above (type-correct input dialog, or a
    // plain increment for plain habits).
    androidx.compose.runtime.LaunchedEffect(deepLink.habitName, habitScreens, habits) {
        var name = deepLink.habitName ?: return@LaunchedEffect
        // Still loading (cold start): wait for screens/habits to arrive.
        if (habitScreens.isEmpty() && habits.isEmpty()) return@LaunchedEffect
        var target = habits.firstOrNull { it.name == name }
        // Stale-name fallback: the only producer of this deep link is the
        // scene widget's water glass, whose persisted habit NAME can go
        // stale (habit renamed/deleted since the widget last refreshed).
        // Retarget to a still-configured water habit instead of silently
        // dropping the request — the "app opens but no water popup"
        // regression (2026-11-22). The fallback is deterministic, so the
        // post-switchScreen re-run of this effect resolves the same habit.
        if (target == null && name !in settings.waterHabits) {
            val fallback = settings.waterHabits.firstOrNull { fb ->
                habits.any { it.name == fb }
            } ?: settings.waterHabits.firstOrNull()
            if (fallback != null && fallback != name) {
                name = fallback
                target = habits.firstOrNull { it.name == name }
            }
        }
        val resolved = target
        if (resolved != null) {
            deepLink.habitName = null
            handleHabitTap(resolved, habits.indexOf(resolved))
            return@LaunchedEffect
        }
        val screenIdx = habitScreens.indexOfFirst { name in it.habitNames }
        when {
            // Habit lives on another screen: switch there — the habit-list
            // reload re-triggers this effect with the target present.
            screenIdx >= 0 && screenIdx != activeScreenIndex ->
                viewModel.switchScreen(screenIdx)
            // Same screen but the list hasn't settled yet: wait for the reload.
            screenIdx >= 0 -> Unit
            // Data loaded and the habit isn't placed anywhere (renamed or
            // deleted since the widget last refreshed): drop the stale
            // request so it can't fire later unexpectedly.
            else -> deepLink.habitName = null
        }
    }

    // Movie confirmation flash state — asks "did you watch X?" once per
    // desktop-detected movie when the app is opened (movie bridge feature).
    var moviePromptChecked by remember { mutableStateOf(false) }
    // Pending ask currently shown in the one-time bottom flash (null = none)
    var flashAsk by remember { mutableStateOf<HabitNotification?>(null) }
    // Bumped to re-check for unseen asks after a flash is closed unanswered
    var flashCycle by remember { mutableIntStateOf(0) }

    // File picker for per-habit text log files (used from EditModeControlBar)
    var textInputPickerHabit by remember { mutableStateOf<String?>(null) }
    val textInputFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val habitName = textInputPickerHabit
        if (uri != null && habitName != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            viewModel.setTextInputFileUri(habitName, uri)
        }
        textInputPickerHabit = null
    }

    // Directory picker for CREATING a new text log file for a habit that has
    // none yet (used from EditModeControlBar). The app creates, names and
    // associates the file inside the chosen directory.
    var textInputCreateHabit by remember { mutableStateOf<String?>(null) }
    val textInputCreateDirPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        val habitName = textInputCreateHabit
        if (uri != null && habitName != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            viewModel.createTextInputFileInDir(habitName, uri)
        }
        textInputCreateHabit = null
    }

    // File picker for per-habit dated-entry source files (read-only is sufficient)
    var datedEntryPickerHabit by remember { mutableStateOf<String?>(null) }
    val datedEntryFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val habitName = datedEntryPickerHabit
        if (uri != null && habitName != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            viewModel.setDatedEntryFileUri(habitName, uri)
        }
        datedEntryPickerHabit = null
    }

    // ── Restore a single habit from a backup file ─────────────────────────
    // The picker remembers which habit we're restoring for; once a file is
    // chosen we ask the ViewModel for a non-destructive preview, which drives
    // the confirmation dialog below.
    var restoreBackupHabitName by remember { mutableStateOf<String?>(null) }
    val restoreBackupPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val habitName = restoreBackupHabitName
        if (uri != null && habitName != null) {
            viewModel.previewHabitRestore(uri, habitName)
        }
        restoreBackupHabitName = null
    }
    val habitRestorePreview by viewModel.habitRestorePreview.collectAsState()
    val habitRestoreStatus by viewModel.habitRestoreStatus.collectAsState()
    val datedEntryRefreshPreview by viewModel.datedEntryRefreshPreview.collectAsState()
    val datedEntryRefreshStatus by viewModel.datedEntryRefreshStatus.collectAsState()

    // Show errors as snackbar
    LaunchedEffect(errorMessage) {
        if (errorMessage != null) {
            snackbarHostState.showSnackbar(errorMessage!!)
            viewModel.clearError()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { suggestionRootOrigin = it.positionInWindow() }
            // Observe every pointer event (Initial pass — before children
            // handle it, without consuming) so ANY touch counts as user
            // activity for the idle shimmer — and so a tap landing OUTSIDE
            // the suggestion flash closes it while still reaching (and
            // acting on) whatever was actually tapped underneath.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        shimmerInteractionGen.intValue++
                        // Outside-tap dismissal for the suggestion flash:
                        // any DOWN whose window position falls outside the
                        // flash popup's bounds closes it. The event is never
                        // consumed, so the tap performs its normal action
                        // (screen tab switch, habit increment, ...) too.
                        val down = event.changes.firstOrNull { it.pressed }
                        if (down != null && suggestionFlashVisible) {
                            val bounds = suggestionFlashBounds
                            if (bounds != null) {
                                val windowPos = suggestionRootOrigin + down.position
                                if (!bounds.contains(windowPos)) {
                                    suggestionOutsideTapScreen = activeScreenIndex
                                    suggestionFlashVisible = false
                                }
                            }
                        }
                    }
                }
            }
    ) {
    // ── REAL system-bar geometry, immune to Compose's inset-animation gating ──
    //
    // Compose's WindowInsetsHolder drops every insets dispatch while a bar
    // animation is running and only commits from onEnd (durationMillis > 0).
    // Leaving the map while the phone is physically LANDSCAPE makes the
    // portrait rotation land during the map's bar-show animation; if that
    // animation is cancelled the holder freezes on the bars-hidden landscape
    // frame (top = 0) and the whole grid renders under the status bar —
    // "everything shifted upwards". The platform's rootWindowInsets is
    // updated by ViewRootImpl regardless of any animation, so every padding
    // below is derived from it (see PlatformBarInsets). Orientation-proof by
    // construction: whatever order the window rotates/composes in, the very
    // next frame carries the true bar sizes.
    val barInsets: PlatformBarInsets = rememberPlatformBarInsets()

    Scaffold(
        topBar = {
            Box {
            // NOTE: the offset must live on the title/actions CONTENT, never on
            // the TopAppBar modifier itself — ghostGlassSquares panels must not
            // shift, or the neighbouring panels' lattice tiling overlaps/gaps
            // (grey/black seam lines). This ALSO means the status-bar inset
            // must never be a modifier padding here: a modifier padding applied
            // before ghostGlassSquares pushes the lattice DOWN and leaves the
            // strip behind the status bar unpainted (black band, 2026-12-06).
            //
            // windowInsets: the bar must NOT consume Compose's (possibly
            // frozen) status-bar inset, so it is given the LIVE platform value
            // (barInsets.top) instead. TopAppBar applies windowInsets as
            // INTERNAL padding — the bar grows by the status-bar height and
            // its content is pushed below it, while the modifier/ghostGlass
            // lattice still spans the whole bar, edge-to-edge behind the
            // status bar exactly as it always has.
            val density = LocalDensity.current
            val liveTopInset = with(density) {
                WindowInsets(left = 0, top = barInsets.top.roundToPx(), right = 0, bottom = 0)
            }
            TopAppBar(
                modifier = Modifier.ghostGlassSquares(
                    shimmerSweep = { shimmerSweep.value },
                    shimmerDirection = { shimmerDirection.value }
                ),
                windowInsets = liveTopInset,
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Start,
                        modifier = Modifier
                            .fillMaxWidth()
                            // Nudge the whole date widget a little left to make
                            // room for the sixth action icon on the right, and
                            // up to sit closer to the status bar.
                            .offset(x = (-4).dp, y = (-12).dp)
                    ) {
                        // Red-tile accent shared by the Today label and its arrows.
                        val dateNavTint = TileVividRed

                        // Back arrow — always available, hold to rapid-step
                        RepeatIconButton(
                            onClick = { viewModel.navigateDay(-1) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Previous day",
                                tint = dateNavTint
                            )
                        }

                        // Date label — tappable to open the calendar picker
                        val dateLabel = if (isToday) "Today" else selectedDate.format(DISPLAY_DATE_FMT)
                        val dateLabelColor = if (isToday) dateNavTint else TileVividRed
                        Text(
                            text = dateLabel,
                            color = dateLabelColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable(
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() }
                                ) { showCalendarPicker = true }
                                .padding(horizontal = 2.dp, vertical = 2.dp)
                        )

                        // Forward arrow — disabled when already on today, hold to rapid-step
                        RepeatIconButton(
                            onClick = { viewModel.navigateDay(+1) },
                            enabled = !isToday,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Next day",
                                tint = if (isToday) Color.Gray else dateNavTint
                            )
                        }

                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent
                ),
                actions = {
                    // Six compact actions (edit, graph, schedule, notifications,
                    // search, settings) — sized down and tightly packed so all
                    // six fit in the top bar. Each icon keeps a light but
                    // visible tint of its accent colour.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(0.dp),
                        modifier = Modifier.offset(y = (-12).dp)
                    ) {
                        // Edit mode toggle — slight orange tint
                        IconButton(
                            onClick = { viewModel.toggleEditMode() },
                            modifier = Modifier.size(34.dp),
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = if (editMode) TileAccentOrange else Color.Transparent
                            )
                        ) {
                            Icon(
                                Icons.Default.Edit,
                                contentDescription = if (editMode) "Edit mode ON" else "Edit mode OFF",
                                tint = TileVividOrange,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        // Graph mode toggle — slight green tint
                        IconButton(
                            onClick = { viewModel.toggleGraphMode() },
                            modifier = Modifier.size(34.dp),
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = if (graphMode) TileAccentGreen else Color.Transparent
                            )
                        ) {
                            Icon(
                                Icons.Default.BarChart,
                                contentDescription = if (graphMode) "Graph mode ON" else "Graph mode OFF",
                                tint = TileVividGreen,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        // Daily schedule (retrospective timeline) — slight blue
                        // tint; highlighted while active
                        IconButton(
                            onClick = { viewModel.toggleScheduleMode() },
                            modifier = Modifier.size(34.dp),
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = if (scheduleMode) TileAccentBlue else Color.Transparent
                            )
                        ) {
                            Icon(
                                Icons.Default.Schedule,
                                contentDescription = if (scheduleMode) "Day timeline ON" else "Day timeline",
                                tint = TileVividBlue,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        // Notifications — slight yellow tint; highlighted while
                        // asks are waiting for an answer
                        IconButton(
                            onClick = { showNotificationsDialog = true },
                            modifier = Modifier.size(34.dp),
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = if (pendingNotifications > 0) TileAccentYellow else Color.Transparent
                            )
                        ) {
                            BadgedBox(
                                badge = {
                                    if (pendingNotifications > 0) {
                                        // White circle, very slightly transparent, black number
                                        Badge(
                                            containerColor = Color.White.copy(alpha = 0.88f),
                                            contentColor = Color.Black
                                        ) {
                                            Text("$pendingNotifications", fontSize = 9.sp)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Default.Notifications,
                                    contentDescription = "Notifications",
                                    tint = TileVividYellow,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        // Suggestions — pink lightning bolt; rebuilds and shows
                        // the increment-suggestion flash (the same one that
                        // appears on app open). The globe button moved to the
                        // location popup (LocationEditDialog).
                        IconButton(
                            onClick = {
                                viewModel.buildHabitSuggestions { built ->
                                    suggestions = built
                                    suggestionFlashVisible = built.isNotEmpty()
                                    // New card set → re-key the feedback session.
                                    suggestionRebuildGen++
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.lightning2_sc48),
                                contentDescription = "Suggestions",
                                colorFilter = ColorFilter.tint(TileVividPink),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        // Settings — white tint
                        IconButton(
                            onClick = onNavigateToSettings,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Default.Settings,
                                contentDescription = "Settings",
                                tint = TileVividGlass,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            )
            // ── Location-strip hit band ──────────────────────────────────────
            // The location label's glyphs are nudged -10dp up OUT of the 16dp
            // strip below, so they visually paint across the bottom edge of
            // this top bar. Taps aimed at the visible text therefore landed
            // on the (non-clickable) TopAppBar and did nothing — the popup
            // only opened when a tap happened to hit the tiny strip itself.
            // This invisible band overlays the bottom of the top bar and
            // opens the same dialog, so the whole area where the label
            // appears (and then some) is a reliable touch target. The action
            // icons sit above this band (their row is offset -12dp), so
            // their taps are unaffected.
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(30.dp)
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() }
                    ) { showLocationEditDialog = true }
            )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        // EXPLICIT, portrait-shaped content insets (2026-12-05, fix #2 of the
        // "grid shifted left after the map" bug). The default
        // contentWindowInsets is systemBars, whose paddingValues include the
        // LEFT/RIGHT bar insets. On the return trip from the landscape map the
        // Scaffold could keep the landscape RIGHT inset (~42px) in paddingValues
        // after the window was already portrait again, so every row BELOW the
        // top bar (location strip, tabs, grid) was padded on the right by the
        // width of a navigation bar that no longer exists — the measured
        // ~40px dead zone on the right edge and the "shifted left" grid.
        //
        // In this portrait-locked screen there is NEVER a horizontal system
        // bar, and the TopAppBar already consumes the TOP inset. So the only
        // inset the content ever needs is the BOTTOM one. Constraining it here
        // makes a stale landscape value structurally impossible: a right/left
        // inset can no longer reach the grid through paddingValues.
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { paddingValues ->
        // Top = whatever the TopAppBar measured (keeps content below it; the
        // bar itself already carries the live status-bar padding).
        // Bottom = the real, current navigation-bar inset from the PLATFORM
        // (rootWindowInsets), never Compose's animation-gated holder and never
        // cached from a previous orientation. Left/right = always 0 in portrait.
        val contentPadding = PaddingValues(
            top = paddingValues.calculateTopPadding(),
            bottom = barInsets.bottom
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .imePadding()
        ) {
            // ── Permission restore banner — after a reinstall / backup
            // restore the special access grants (overlay, notification
            // listener, usage access) are gone while the settings that need
            // them survived. Surface one-click re-grant suggestions.
            PermissionRestoreBanner(settings = settings)

            // ── Location strip — fills the thin gap between the top bar and
            // the tab row/grid below. Purely additive: nothing above or below
            // moves. Falls back to the assumed location (suffix "*") when the
            // selected day has no stored label, mirroring the map top bar.
            val storedLocation = selectedDateLocation
            val locationLabelStrip = storedLocation
                ?: viewModel.getAssumedLocationForDate(selectedDate)
            val locationAssumed = storedLocation == null && locationLabelStrip != null
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    // The whole strip is the touch target. The clickable used
                    // to live on the Text itself, which is offset -10dp up
                    // out of this 16dp band (its hit area mostly sat under
                    // the TopAppBar, which stole the taps) — that's why the
                    // popup often needed several clicks to open.
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() }
                    ) { showLocationEditDialog = true }
                    // ghostGlassSquares keeps the background lattice visible
                    // through the strip (matches the top bar / tab row panels)
                    // instead of showing the Scaffold's plain black container.
                    .ghostGlassSquares(
                        shimmerSweep = { shimmerSweep.value },
                        shimmerDirection = { shimmerDirection.value }
                    )
            ) {
                Text(
                    text = if (locationAssumed) "$locationLabelStrip *" else (locationLabelStrip ?: " "),
                    color = Color(0xFFCCCCCC),
                    fontSize = 13.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        // The 16dp strip is SHORTER than the text's natural line
                        // box, so a plain Text here gets measured with
                        // maxHeight = 16dp and clips glyph bottoms (descenders
                        // chopped, slivers missing off every letter). Measure the
                        // text at its UNBOUNDED natural height, but report the
                        // strip's 16dp size so the surrounding layout is unchanged.
                        // The strip Box doesn't clip, so the glyphs simply paint
                        // beyond the 16dp band.
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(
                                Constraints(
                                    minWidth = constraints.minWidth,
                                    maxWidth = constraints.maxWidth
                                    // height: unbounded — no clipping
                                )
                            )
                            layout(placeable.width, placeable.height) {
                                placeable.placeRelative(0, 0)
                            }
                        }
                        // Nudge the glyphs up into the gap so the visual text
                        // clears the tab row below.
                        .offset(y = (-10).dp)
                        .padding(horizontal = 4.dp)
                )
            }

            if (showLocationEditDialog) {
                LocationEditDialog(
                    currentLocation = selectedDateLocation
                        ?: viewModel.getAssumedLocationForDate(selectedDate),
                    suggestions = viewModel.getAllStoredLocations(),
                    onConfirm = { label ->
                        if (label == null) {
                            viewModel.removeLocationForDate(selectedDate)
                        } else {
                            viewModel.setLocationForDate(selectedDate, label)
                        }
                        showLocationEditDialog = false
                    },
                    onDismiss = { showLocationEditDialog = false },
                    onOpenMap = {
                        showLocationEditDialog = false
                        onNavigateToMap()
                    },
                    onFetchCandidates = { onResult ->
                        viewModel.fetchLocationCandidates(selectedDate, onResult)
                    },
                    onSavePreferredCandidateIndex = { index ->
                        viewModel.savePreferredAutoCandidateIndex(index)
                    }
                )
            }

            // Screen tabs — shown when multiple screens exist (hidden in
            // landscape and in schedule mode, which aggregates all screens)
            if (habitScreens.size > 1 && !isLandscape && !scheduleMode) {
                ScreenTabRow(
                    shimmerSweep = { shimmerSweep.value },
                    shimmerDirection = { shimmerDirection.value },
                    screens = habitScreens,
                    activeIndex = activeScreenIndex,
                    editMode = editMode,
                    hiddenScreenIds = settings.hiddenScreens,
                    onTabClick = { idx ->
                        if (editMode && idx == activeScreenIndex) {
                            renamingScreenIndex = idx
                        } else {
                            userSwitchScreen(idx)
                        }
                    },
                    onReorderScreen = { from, to ->
                        viewModel.reorderScreen(from, to)
                    },
                    onTabLayout = { idx, rect -> dragState.tabBounds[idx] = rect },
                    scrollState = tabRowScrollState,
                    onRowLayout = { dragState.tabRowBoundsInWindow = it }
                )
            }

            if (isLoading) {
                // "The Orrery" — triple-metric loading animation. The monthly
                // average drives the core form & colour, the weekly average the
                // orbital halo, today's points the central spark. Reads the
                // retained loadingMetrics StateFlow (not the stale habits list)
                // so the tiers are correct even mid-load.
                // ghostGlassSquares keeps the full-screen background lattice
                // alive while the grid itself is not composed (loading),
                // using the same brightness/fade as the real grid.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .ghostGlassSquares(
                            shimmerSweep = { shimmerSweep.value },
                            shimmerDirection = { shimmerDirection.value },
                            isGridAnchor = true
                        )
                ) {
                    HabitLoadingSpinner(
                        monthlyAverage = loadingMetrics.monthlyAverage,
                        weeklyAverage = loadingMetrics.weeklyAverage,
                        todayPoints = loadingMetrics.todayPoints,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            } else if (habits.isEmpty() && settings.fileUri.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Text(
                        text = "Go to ⚙ Settings to select your habitsdb.txt file",
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
                }
            } else if (graphMode && isLandscape) {
                // ── Landscape + Graph mode: fullscreen graph ───────────────
                GraphsPanel(
                    viewModel = viewModel,
                    isLandscape = true,
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    garminHabitLinks = settings.garminHabitLinks
                )
            } else if (scheduleMode) {
                // ── Schedule mode: retrospective hour-by-hour timeline ────
                // Replaces the grid with everything that was timestamped on
                // the selected day. Habits without time data are absent.
                ScheduleTimelineScreen(
                    // ALL habits across ALL screens — the schedule is a
                    // whole-day view and must not filter to the active grid.
                    habitNames = habitScreens.flatMap { it.habitNames }
                        .filter { it.isNotEmpty() && !com.example.tail.data.isAppLink(it) }
                        .distinct(),
                    mealHabits = settings.mealHabits,
                    textInputHabits = settings.textInputHabits,
                    timelineExcludedHabits = settings.timelineExcludedHabits,
                    // Movie-bridge habits: their blocks are sized to the
                    // watched minutes annotated on the day's text entries —
                    // the text log is the source of truth, so past films
                    // appear even without increment timestamps.
                    movieHabits = if (settings.bridgeEnabled) settings.bridgeMovieHabits else emptySet(),
                    loadMovieEntries = { habitName ->
                        viewModel.loadMovieEntriesForDay(habitName, selectedDate)
                    },
                    // Media habits (podcasts, music): their blocks come from
                    // the play-by-play text log, so listening shows on the
                    // timeline for all history with logged plays.
                    mediaHabits = settings.mediaHabits,
                    loadMediaEntries = { habitName ->
                        viewModel.loadMediaEntriesForDay(habitName, selectedDate)
                    },
                    // Garmin-linked habits: activity blocks are sized (and,
                    // when the watch start time is known, placed) from the
                    // cached daily activity minutes.
                    garminHabits = settings.garminHabitLinks.keys,
                    loadGarminActivity = { habitName ->
                        viewModel.loadGarminActivityForDay(habitName, selectedDate)
                    },
                    // Chip colour encodes the habits screen (tab) each
                    // habit lives on in the main grid.
                    screenIndexOfHabit = habitScreens.flatMapIndexed { idx, screen ->
                        screen.habitNames.mapNotNull { name ->
                            if (name.isEmpty() || com.example.tail.data.isAppLink(name)) null
                            else name to idx
                        }
                    }.toMap(),
                    selectedDate = selectedDate,
                    isToday = isToday,
                    refreshTrigger = scheduleRefresh,
                    // Same "Orrery" loading animation as the main screen/map,
                    // driven by the current day/week/month points tiers.
                    loadingMetrics = loadingMetrics,
                    timestampRepo = viewModel.timestampRepo,
                    onBlockClick = { block ->
                        // Instance popup: show what we know about THIS
                        // block (times, duration, points, logged text) —
                        // not the whole-habit timestamp editor.
                        scheduleDetailsTexts = emptyList()
                        scheduleDetailsBlock = block
                        viewModel.loadTextEntriesWithTimestamps(block.habitName, selectedDate) { entries ->
                            // Guard against a stale out-of-order load from
                            // an earlier tap overwriting the current popup.
                            if (scheduleDetailsBlock == block) {
                                val from = block.firstTime
                                val to = block.lastTime
                                // Blank-filtered day entries, sorted by key.
                                val day = entries
                                    .filter { it.second.isNotBlank() }
                                    .sortedBy { it.first }
                                val seed = day.filter { (fullTs, _) ->
                                    fullTs.takeLast(8) in from..to
                                }
                                val texts = seed.map { it.second }.toMutableList()
                                // Multi-line submissions (e.g. a pill-log dose)
                                // store each line as its OWN entry, offset +1s
                                // past the single increment stamp the block is
                                // keyed on — pull in that consecutive run so
                                // every pill of the dose is listed, not just
                                // the first line.
                                if (seed.isNotEmpty()) {
                                    val tsFmt = java.time.format.DateTimeFormatter
                                        .ofPattern("yyyy-MM-dd HH:mm:ss")
                                    val byKey = day.associateBy { it.first }
                                    var cursor = java.time.LocalDateTime
                                        .parse(seed.last().first, tsFmt)
                                    while (true) {
                                        cursor = cursor.plusSeconds(1)
                                        texts += byKey[cursor.format(tsFmt)]?.second ?: break
                                    }
                                }
                                scheduleDetailsTexts = texts
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f)
                )
            } else {
                // ── Portrait (or landscape without graph mode) ─────────────
                // Grid takes up most of the screen
                Box(modifier = Modifier
                    .weight(1f)
                    .then(if (habitScreens.size > 1 && !editMode) {
                        Modifier.pointerInput(habitScreens.size, activeScreenIndex) {
                            var totalDragX = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { totalDragX = 0f },
                                onDragEnd = {
                                    val swipeThreshold = 60f
                                    when {
                                        totalDragX < -swipeThreshold -> {
                                            val next = (activeScreenIndex + 1) % habitScreens.size
                                            userSwitchScreen(next)
                                        }
                                        totalDragX > swipeThreshold -> {
                                            val prev = (activeScreenIndex - 1 + habitScreens.size) % habitScreens.size
                                            userSwitchScreen(prev)
                                        }
                                    }
                                },
                                onDragCancel = { totalDragX = 0f },
                                onHorizontalDrag = { _, dragAmount -> totalDragX += dragAmount }
                            )
                        }
                    } else Modifier)
                    // ── Edit-mode drag-to-reorder ──────────────────────────────
                    // Long-press a habit cell to lift it; drag over other cells
                    // to preview the shift; hover a screen tab to switch screens
                    // mid-drag; release to commit — or drift away / cancel and
                    // everything snaps back. The gesture itself lives in
                    // Modifier.habitDragGesture (keeps this composable lean).
                    .then(if (editMode) {
                        Modifier.habitDragGesture(
                            state = dragState,
                            gridState = gridDragState,
                            habits = currentHabits,
                            activeScreen = currentActiveScreen,
                            screenCount = currentScreenCount,
                            scope = dragScope,
                            onSwitchScreen = viewModel::switchScreen,
                            onBeginDrag = viewModel::beginHabitDrag,
                            onCommitMove = viewModel::commitHabitMove,
                            onCommitCrossScreen = viewModel::commitCrossScreenDrag,
                            tabScroll = tabRowScrollState
                        )
                    } else Modifier)
                ) {
                    HabitGrid(
                        habits = displayHabits,
                        gridState = gridDragState,
                        dragTargetIndex = if (dragState.isActive) dragState.targetIndex else -1,
                        onGridLayout = { dragState.gridOriginInWindow = it },
                        shimmerSweep = { shimmerSweep.value },
                        shimmerDirection = { shimmerDirection.value },
                        editMode = editMode,
                        graphMode = graphMode,
                        highlightedHabit = highlightedHabit,
                        graphSelectedHabits = graphSelectedHabits,
                        selectedEditIndex = selectedEditIndex,
                        movePendingSourceIndex = movePendingSourceIndex,
                        customIconOverrides = settings.habitIcons,
                        habitIconScales = settings.habitIconScales,
                        disabledHabits = settings.disabledHabits,
                        aiIconRepo = if (settings.aiIconsEnabled) viewModel.getAiIconRepo() else null,
                        aiIconPendingHabits = aiIconPendingHabits,
                        garminHabitLinks = settings.garminHabitLinks,
                        appLinks = settings.appLinks,
                        habitAppAssociations = settings.habitAppAssociations,
                        mealHabits = settings.mealHabits,
                        weightsHabits = settings.weightsHabits,
                        sleepHabits = settings.sleepHabits,
                        pillLogHabits = settings.pillLogHabits,
                        episodeHabits = settings.episodeHabits,
                        sickEpisodeHabits = settings.sickEpisodeHabits,
                        waterHabits = settings.waterHabits,
                        bloodTestHabits = settings.bloodTestHabits,
                        mediaHabits = settings.mediaHabits,
                        environmentHabitMetrics = if (settings.environmentEnabled)
                            settings.environmentHabitMetrics else emptyMap(),
                        phoneUsageHabitMetrics = if (settings.phoneUsageEnabled)
                            settings.phoneUsageHabitMetrics else emptyMap(),
                        githubRepoUrls = if (settings.githubEnabled)
                            settings.githubRepoUrls else emptyMap(),
                        comboInputHabits = settings.comboInputHabits,
                        bridgeMovieHabits = if (settings.bridgeEnabled) settings.bridgeMovieHabits else emptySet(),
                        chessComHabitLinks = settings.chessComHabitLinks,
                        habitLongPressActions = settings.habitLongPressActions,
                        habitLongPressUrls = settings.habitLongPressUrls,
                        onHabitClick = handleHabitTap,
                        onHabitLongClick = { habit ->
                            if (!editMode && !graphMode && !isAppLink(habit.name)) {
                                // URL configured for the LONG_PRESS_URL action (null/blank = not set)
                                val longPressUrl = settings.habitLongPressUrls[habit.name]
                                // Determine the configured long-press action (defaults to "app").
                                // A URL action without a configured URL falls back to the app behaviour.
                                val action = com.example.tail.data.effectiveLongPressAction(
                                    settings.habitLongPressActions[habit.name]
                                ).let { effective ->
                                    if (effective == com.example.tail.data.LONG_PRESS_URL &&
                                        longPressUrl.isNullOrBlank()
                                    ) com.example.tail.data.LONG_PRESS_APP else effective
                                }
                                when (action) {
                                    com.example.tail.data.LONG_PRESS_CAMERA -> {
                                        // Launch camera capture for this meal habit
                                        val intent = android.content.Intent(
                                            context,
                                            com.example.tail.QuickCaptureActivity::class.java
                                        ).apply {
                                            putExtra(
                                                com.example.tail.QuickCaptureActivity.EXTRA_HABIT_NAME,
                                                habit.name
                                            )
                                        }
                                        context.startActivity(intent)
                                    }
                                    com.example.tail.data.LONG_PRESS_DETAILS -> {
                                        // Open the meal details dialog
                                        mealDialogHabit = habit.name
                                    }
                                    com.example.tail.data.LONG_PRESS_URL -> {
                                        // Open the configured URI — inside the chosen app
                                        // when one is set, otherwise via the default handler
                                        // (browser for https, the target app for deep links
                                        // like obsidian://open?vault=…&file=…).
                                        // Normalize again at launch so legacy entries saved
                                        // before URI normalization exist still resolve.
                                        val normalizedUrl = com.example.tail.data.normalizeLongPressUri(longPressUrl!!)
                                        val uri = android.net.Uri.parse(normalizedUrl)
                                        val urlIntent = android.content.Intent(
                                            android.content.Intent.ACTION_VIEW,
                                            uri
                                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        val urlApp = settings.habitLongPressUrlApps[habit.name]
                                        if (!urlApp.isNullOrBlank()) urlIntent.setPackage(urlApp)
                                        fun showNoHandlerToast() {
                                            val scheme = uri.scheme ?: normalizedUrl.take(20)
                                            android.widget.Toast.makeText(
                                                context,
                                                "No app found that opens \"$scheme\" links",
                                                android.widget.Toast.LENGTH_LONG
                                            ).show()
                                        }
                                        try {
                                            context.startActivity(urlIntent)
                                        } catch (_: Exception) {
                                            // Chosen app can't handle this URL — fall back to any handler
                                            if (!urlApp.isNullOrBlank()) {
                                                // Tell the user WHY the browser opened — the chosen
                                                // app declares no intent filter for this link's host/path.
                                                val appLabel = try {
                                                    context.packageManager.getApplicationLabel(
                                                        context.packageManager.getApplicationInfo(urlApp, 0)
                                                    ).toString()
                                                } catch (_: Exception) { urlApp }
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "$appLabel can't open this link — opening in browser",
                                                    android.widget.Toast.LENGTH_LONG
                                                ).show()
                                                try {
                                                    context.startActivity(
                                                        android.content.Intent(
                                                            android.content.Intent.ACTION_VIEW,
                                                            uri
                                                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    )
                                                } catch (_: Exception) {
                                                    // No handler at all — tell the user
                                                    showNoHandlerToast()
                                                }
                                            } else {
                                                // No chosen app and no system handler for this scheme
                                                showNoHandlerToast()
                                            }
                                        }
                                    }
                                    else -> {
                                        // LONG_PRESS_APP (default) — launch associated app(s)
                                        val associations = settings.habitAppAssociations[habit.name]
                                        if (!associations.isNullOrEmpty()) {
                                            if (associations.size == 1) {
                                                // Single entry — launch directly, bypass list.
                                                // Shortcut entries open their specific shortcut;
                                                // plain entries open the app's launch intent.
                                                val entry = associations[0]
                                                if (!launchShortcutEntry(context, entry)) {
                                                    val launchIntent = context.packageManager
                                                        .getLaunchIntentForPackage(entry)
                                                    if (launchIntent != null) {
                                                        context.startActivity(launchIntent)
                                                    }
                                                }
                                            } else {
                                                // Multiple apps — show picker dialog
                                                appLauncherHabit = habit.name
                                            }
                                        } else {
                                            // No app associations — open app picker to set first association
                                            appAssociationPickerHabit = habit.name
                                        }
                                    }
                                }
                            }
                        },
                        onPlaceholderClick = { index ->
                            // In edit mode, selecting a placeholder works like selecting a habit
                            viewModel.selectEditHabit(index)
                            revealCellIndex = index
                            revealNonce++
                        }
                    )

                    // ── Dragged-habit overlay ─────────────────────────────────
                    // The lifted habit floats under the finger (Box children
                    // aren't clipped, so it also draws over the tab bar) while
                    // its vacated landing cell pulses cyan in the grid below.
                    DraggedHabitOverlay(
                        state = dragState,
                        customIconOverrides = settings.habitIcons,
                        aiIconRepo = if (settings.aiIconsEnabled) viewModel.getAiIconRepo() else null
                    )
                }

                // Graph panel — shown below grid when in graph mode (portrait)
                // Capped at half the screen height so the habit grid is never covered
                if (graphMode) {
                    val maxGraphHeight = (configuration.screenHeightDp / 2).dp
                    Box(modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxGraphHeight)
                    ) {
                        GraphsPanel(
                            viewModel = viewModel,
                            isLandscape = false,
                            modifier = Modifier.fillMaxWidth(),
                            garminHabitLinks = settings.garminHabitLinks
                        )
                    }
                }

                // Edit mode control bar — shown below grid when in edit mode
                if (editMode) {
                    // A cell is a "real habit" only if it has a non-empty name.
                    // Empty-name entries are embedded placeholders (moved-away habits).
                    val selectedHabitAtIndex = if (selectedEditIndex >= 0 && selectedEditIndex < habits.size)
                        habits[selectedEditIndex] else null
                    val selectedHabitName = selectedHabitAtIndex?.name?.takeIf { it.isNotEmpty() }
                    val isPlaceholderSelected = selectedEditIndex >= 0 &&
                        (selectedEditIndex >= habits.size || selectedHabitAtIndex?.name?.isEmpty() == true)
                    // The selected weights habit's exercise names recorded for
                    // the selected day (slot key → name), shown in the summary
                    // and used to pre-fill the day editor.
                    val weightsDayExerciseNames = selectedHabitName
                        ?.let { name -> weightsExerciseNamesForDay[name] }
                        ?: emptyMap()
                    EditBarHost(
                        viewModel = viewModel,
                        settings = settings,
                        selectedEditIndex = selectedEditIndex,
                        selectedHabitName = selectedHabitName,
                        selectedHabitRawTodayCount = selectedHabitAtIndex?.rawTodayCount ?: 0,
                        selectedHabitTodayCount = selectedHabitAtIndex?.todayCount ?: 0,
                        isPlaceholderSelected = isPlaceholderSelected,
                        habitScreens = habitScreens,
                        activeScreenIndex = activeScreenIndex,
                        selectedDate = selectedDate,
                        selectedHabitTimestampCount = selectedHabitTimestampCount,
                        editModeTextEntries = editModeTextEntries,
                        weightsDayExerciseNames = weightsDayExerciseNames,
                        onAddHabit = { addHabitAtIndex = selectedEditIndex },
                        onAddAppLink = { addAppLinkAtIndex = selectedEditIndex },
                        onShowAddScreen = { showAddScreenDialog = true },
                        onToggleMaxOne = { name ->
                            if (name in settings.maxOneHabits) {
                                // Disabling — ask whether to restore past entries from timestamps
                                maxOneRestoreHabit = name
                            } else {
                                // Enabling — ask whether to cap all past entries to 1
                                maxOneRecalcHabit = name
                            }
                        },
                        onPickTextInputFile = { name ->
                            textInputPickerHabit = name
                            textInputFilePicker.launch(arrayOf("application/json", "*/*"))
                        },
                        onCreateTextInputFile = { name ->
                            textInputCreateHabit = name
                            textInputCreateDirPicker.launch(null)
                        },
                        onPickDatedEntryFile = { name ->
                            datedEntryPickerHabit = name
                            datedEntryFilePicker.launch(arrayOf("text/plain", "text/markdown", "*/*"))
                        },
                        onDeleteHabit = { name -> deleteConfirmHabitName = name },
                        onChangeIcon = { name -> iconPickerHabitName = name },
                        onSetConditionalLinks = { name -> conditionalLinksPickerHabit = name },
                        onBackfillConditional = { name -> conditionalBackfillHabit = name },
                        onOpenMealDetails = { name ->
                            mealDialogHabit = name
                        },
                        onPickLongPressUrlApp = { name -> longPressUrlAppPickerHabit = name },
                        onPickAppAssociation = { name -> appAssociationPickerHabit = name },
                        onPickWidgetTriggerApp = { name -> widgetTriggerPickerHabit = name },
                        onPickMediaApp = { name -> mediaAppPickerHabit = name },
                        onRestoreFromBackup = {
                            val name = editHabitName
                            if (name != null) {
                                restoreBackupHabitName = name
                                restoreBackupPicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                            }
                        },
                        onShowRollForward = { rollForwardDialogState = it },
                        setEditModeTextEntries = { editModeTextEntries = it },
                        setTimestampHabit = { timestampEditorHabitName = it },
                        setTimestampList = { timestampEditorList = it },
                        setTimestampMinutes = { timestampEditorMinutes = it },
                        setTimestampSubtypes = { timestampEditorSubtypes = it }
                    )
                }
            }
        }
    }

    // Quick Capture review banner at top of screen — unrecognised captures
    if (quickCaptureReviewCount > 0 && !showQuickCaptureHistory) {
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = barInsets.top)
                .padding(top = 8.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.tertiaryContainer)
                .clickable { showQuickCaptureHistory = true }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Default.PhotoCamera,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = if (quickCaptureReviewCount == 1) "1 quick capture needs review"
                else "$quickCaptureReviewCount quick captures need review",
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                fontSize = 13.sp
            )
        }
    }

    // Quick Capture History full-screen overlay
    if (showQuickCaptureHistory) {
        Box(modifier = Modifier.fillMaxSize()) {
            QuickCaptureHistoryScreen(
                onNavigateBack = {
                    showQuickCaptureHistory = false
                    refreshQuickCaptureReviewCount()
                }
            )
        }
    }

    // All-time PR flash overlay at bottom of screen (above the increment toast)
    val prCheck = weightsPrCheck
    val prMeta = weightsPrMeta
    if (prCheck != null && prMeta != null) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 140.dp)
        ) {
            WeightsPrFlash(
                prCheck = prCheck,
                exerciseName = prMeta.first,
                unit = settings.graphWeightUnit,
                visible = true,
                onDismiss = { viewModel.dismissWeightsPrFlash() }
            )
        }
    }

    // "New record" flash overlay at bottom of screen (above the PR flash)
    val currentRecordEvent = recordEvent
    if (currentRecordEvent != null) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 260.dp)
        ) {
            RecordFlashPopup(
                event = currentRecordEvent,
                visible = true,
                onDismiss = { viewModel.dismissRecordFlash() }
            )
        }
    }

    // Increment toast overlay at bottom of screen
    incrementToastHabit?.let { toastHabit ->
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 48.dp)
        ) {
            HabitIncrementToast(
                habitName = toastHabit,
                visible = true,
                isTimeless = incrementToastIsTimeless,
                onEditTime = {
                    // Dismiss toast and open quick editor
                    quickEditHabitName = toastHabit
                    quickEditOriginalTime = incrementToastOriginalTime
                    quickEditWasTimeless = incrementToastIsTimeless
                    incrementToastVersion++
                    incrementToastHabit = null
                },
                onTimeless = {
                    // Mark the just-recorded timestamps as timeless. The units
                    // STAY in the timestamp store — rewritten to the timeless
                    // sentinel so they show in the timestamps list with no
                    // time — instead of being deleted. ALL units of the
                    // same-moment group move together (a multi-increment is
                    // N duplicate time strings).
                    toastScope.launch {
                        if (incrementToastOriginalTime.isNotBlank() &&
                            incrementToastOriginalTime !=
                                com.example.tail.data.HabitTimestampRepository.TIMELESS_TIME
                        ) {
                            viewModel.timestampRepo.updateTimestampsAtTime(
                                toastHabit, selectedDate, incrementToastOriginalTime,
                                com.example.tail.data.HabitTimestampRepository.TIMELESS_TIME
                            )
                        }
                    }
                    incrementToastIsTimeless = true
                }
            )
        }
    }

    // Habit-ask flash overlay at bottom of screen. Shows the oldest ask that
    // has not flashed yet (movie-bridge or scheduled) exactly once; there is
    // NO auto-confirm — an unanswered ask keeps waiting in the notification
    // center (bell icon) and as a system notification until answered.
    flashAsk?.let { ask ->
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 48.dp)
        ) {
            // Movie asks carry "HH:mm:ss|<minutes>" in the payload — the
            // time feeds the meta label, the file-derived minutes seed the
            // editable Length wheel (partial watches can be logged shorter).
            val flashMovieMinutes = if (ask.type == HabitNotification.TYPE_MOVIE) {
                HabitNotification.parseMoviePayload(ask.payload).second.takeIf { it > 0 } ?: 0
            } else null
            HabitAskFlash(
                title = ask.title,
                question = ask.question,
                metaLabel = when {
                    ask.type == HabitNotification.TYPE_MOVIE && ask.payload.isNotBlank() ->
                        "at ${ask.payload.substringBefore('|')}"
                    else -> ask.habitName
                },
                visible = true,
                editableMovieMinutes = flashMovieMinutes,
                onConfirm = { minutesOverride ->
                    flashAsk = null
                    flashCycle++
                    viewModel.answerNotification(ask, yes = true, minutesOverride = minutesOverride) { entryTime ->
                        if (ask.type == HabitNotification.TYPE_MOVIE && entryTime != null) {
                            // Show the standard increment toast so the time can
                            // still be edited / made timeless, like a manual entry.
                            incrementToastVersion++
                            incrementToastHabit = ask.habitName
                            incrementToastIsTimeless = false
                            incrementToastOriginalTime = entryTime
                            val currentVersion = incrementToastVersion
                            toastScope.launch {
                                delay(3500)
                                if (incrementToastVersion == currentVersion) {
                                    incrementToastHabit = null
                                }
                            }
                        }
                    }
                },
                onDismiss = {
                    flashAsk = null
                    flashCycle++
                    viewModel.answerNotification(ask, yes = false)
                },
                onHide = {
                    // Timeout — hide without answering; the ask keeps waiting
                    // in the notification center and as a system notification.
                    flashAsk = null
                    flashCycle++
                }
            )
        }
    }

    // ── Increment-suggestion flash ─────────────────────────────────────────
    // Built ONCE per session (when the feature is enabled, the DB is loaded
    // and today is the viewed date): time-of-day scoring over the timestamp
    // history, minus meal / special-flow / automatically-incremented habits
    // and (for 1-max binaries) already-done ones. See
    // HabitViewModelSuggestions.kt and SuggestionFlash.kt.
    LaunchedEffect(
        settings.suggestionFlashEnabled, isLoading, isToday, suggestionsRequested,
        deepLink.screenIndex
    ) {
        if (suggestionsRequested || isLoading || !isToday) return@LaunchedEffect
        if (!settings.suggestionFlashEnabled) return@LaunchedEffect
        // A pending smart-open / widget screen switch hasn't been applied yet —
        // wait for it so "what is on screen" is known when suggestions are built.
        if (deepLink.screenIndex >= 0) return@LaunchedEffect
        // Home-button reset (Tail is the launcher): the grid instance created
        // by a HOME press must land on the PLAIN grid — skip the app-open
        // suggestion flash for it (one-shot, consumed here).
        if (com.example.tail.MainActivity.HomeResetSignal.consumeSuppressFlash()) {
            suggestionsRequested = true
            return@LaunchedEffect
        }
        // Let the persisted active screen finish restoring (async settings sync).
        kotlinx.coroutines.delay(350)
        suggestionsRequested = true
        viewModel.buildHabitSuggestions { built ->
            suggestions = built
            suggestionFlashVisible = built.isNotEmpty()
            suggestionRebuildGen++
        }
    }
    // Auto-close the suggestion flash once the user interacts with anything else
    // on the habit screen: a normal increment (habits list changes) or entering
    // edit/graph/schedule mode. Switching habit screens does NOT close it —
    // the rebuild effect below re-scopes the suggestions to the new screen.
    var suggestionHideSnapshot by remember {
        mutableStateOf<Triple<Int, Int, Boolean>?>(null)
    }
    // Feedback session lifecycle. A session is opened when the flash
    // becomes visible and whenever a REBUILD hands us a new card set while
    // the flash stays visible (per-screen switch). It must NOT re-open
    // when a card is merely consumed by a ✓ tap (the list shrinks, the
    // remaining cards are still on screen with live impressions) — so the
    // effect is keyed on an explicit rebuild generation, not on the list.
    // `beginSuggestionSession` settles the previous session first (cards
    // the rebuild dropped that were never used → IGNORED); the else-branch
    // settles everything when the flash hides.
    LaunchedEffect(suggestionFlashVisible, suggestionRebuildGen) {
        if (suggestionFlashVisible) {
            suggestionHideSnapshot = Triple(habits.hashCode(), activeScreenIndex, false)
            viewModel.beginSuggestionSession(suggestions.map { it.habitName })
        } else {
            suggestionHideSnapshot = null
            viewModel.settleSuggestionSession()
        }
    }
    // Leaving the grid entirely (navigation / dispose) must still settle the
    // open session so its impressions are never lost.
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { viewModel.settleSuggestionSession() }
    }
    LaunchedEffect(habits, activeScreenIndex, editMode, graphMode, scheduleMode, selectedDate) {
        val snap = suggestionHideSnapshot ?: return@LaunchedEffect
        if (!suggestionFlashVisible) return@LaunchedEffect
        // A habit-screen switch triggers the per-screen rebuild below instead
        // of hiding; the habits-list hash also changes on a screen switch
        // (each screen shows its own habits), so skip it while switched.
        val screenSwitched = activeScreenIndex != snap.second
        val changed = (habits.hashCode() != snap.first && !screenSwitched) ||
            editMode || graphMode || scheduleMode ||
            selectedDate != java.time.LocalDate.now()
        if (changed) {
            if (suggestionConfirming && habits.hashCode() != snap.first &&
                !screenSwitched && !editMode && !graphMode &&
                !scheduleMode && selectedDate == java.time.LocalDate.now()
            ) {
                // The habits-list change came from a suggestion-card ✓ —
                // refresh the snapshot instead of hiding, so the flash stays
                // open for another suggestion tap.
                suggestionConfirming = false
                suggestionHideSnapshot = Triple(habits.hashCode(), activeScreenIndex, false)
            } else {
                suggestionFlashVisible = false
            }
        }
    }
    // ── Per-screen suggestion flash ────────────────────────────────────────
    // When the USER navigates to a different habits grid screen (tab tap or
    // swipe — see [userSwitchScreen]), rebuild the suggestions scoped to that
    // screen only. Automatic switches (cold-start restore, smart-open, deep
    // links) never reach here, so the app-open flash stays app-wide.
    LaunchedEffect(activeScreenIndex, habitScreens.size, isLoading, isToday) {
        if (isLoading || !isToday || habitScreens.size < 2) return@LaunchedEffect
        if (suggestionUserNavTarget != activeScreenIndex) return@LaunchedEffect
        suggestionUserNavTarget = -1
        if (!settings.suggestionFlashEnabled) return@LaunchedEffect
        if (editMode || graphMode || scheduleMode) return@LaunchedEffect
        // An outside-tap dismissal on this same screen wins over the rebuild:
        // the popup closes and stays closed; the tap itself was already
        // passed through to the underlying UI (tab tap, habit tile, ...).
        if (suggestionOutsideTapScreen == activeScreenIndex) {
            suggestionOutsideTapScreen = -1
            return@LaunchedEffect
        }
        suggestionOutsideTapScreen = -1
        viewModel.buildHabitSuggestions(screenIndex = activeScreenIndex) { built ->
            suggestions = built
            suggestionFlashVisible = built.isNotEmpty()
            // Refresh the auto-hide snapshot directly: if the flash was
            // already visible, the LaunchedEffect(suggestionFlashVisible)
            // won't re-run, and the snapshot must track the NEW screen.
            suggestionHideSnapshot = if (built.isNotEmpty()) {
                Triple(habits.hashCode(), activeScreenIndex, false)
            } else null
            // New card set from a rebuild → re-key the feedback session.
            suggestionRebuildGen++
        }
    }
    if (suggestionFlashVisible && !editMode && !graphMode && !scheduleMode) {
        // No overlay here — outside-tap dismissal is handled by the root
        // Box's Initial-pass pointer observer (see top of the composable),
        // so taps on tabs / tiles beneath pass through and act normally.
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 150.dp)
                // Publish the flash's window-space bounds so the root pointer
                // observer can tell inside-taps (flash buttons) from
                // outside-taps (everything else → dismiss).
                .onGloballyPositioned { suggestionFlashBounds = it.boundsInWindow() }
        ) {
            SuggestionFlash(
                suggestions = suggestions,
                visible = suggestionFlashVisible,
                iconOverrides = settings.habitIcons,
                aiIconRepo = if (settings.aiIconsEnabled) viewModel.getAiIconRepo() else null,
                onConfirm = { s ->
                    // Keep the flash open after this increment (see the
                    // auto-hide effect above) so another card can be tapped.
                    suggestionConfirming = true
                    // Feedback learning: ✓ = the suggestion was right.
                    viewModel.markSuggestionAccepted(s.habitName)
                    when (s.kind) {
                        SuggestionKind.TEXT -> viewModel.saveTextEntries(
                            s.habitName,
                            // Multi-option groupings are stored '\n'-joined.
                            (s.text ?: "").split('\n').map { it.trim() }.filter { it.isNotEmpty() },
                            null, java.time.LocalTime.now()
                        )
                        SuggestionKind.SUBTYPE -> viewModel.saveSubtypeIncrement(
                            s.habitName,
                            mapOf((s.subtype ?: return@SuggestionFlash) to s.amount.coerceAtLeast(1))
                        )
                        SuggestionKind.PILLS -> viewModel.savePillLines(
                            s.habitName, java.time.LocalDate.now(),
                            s.pills.orEmpty().flatMap { (pill, n) -> List(n.coerceAtLeast(1)) { pill } }
                        )
                        SuggestionKind.CUSTOM_AMOUNT -> {
                            viewModel.incrementCustomAmount(s.habitName, s.amount, recordTimestamp = true)
                            viewModel.checkRecordNotificationTotal(s.habitName, s.amount)
                            viewModel.recordRecentIncrementAmount(s.habitName, s.amount)
                        }
                        else -> viewModel.incrementHabit(s.habitName, s.amount)
                    }
                    lizardShimmerGen.intValue++
                    suggestions = suggestions - s
                    if (suggestions.isEmpty()) suggestionFlashVisible = false
                },
                onEdit = { s ->
                    suggestionFlashVisible = false
                    // Feedback learning: ✎ = the habit was right (only the
                    // value needed adjusting) — counts as an accept.
                    viewModel.markSuggestionAccepted(s.habitName)
                    // Suggestions span all screens: resolve the habit from any screen.
                    val habit = habits.firstOrNull { it.name == s.habitName }
                        ?: viewModel.habitForSuggestion(s.habitName)
                    when (s.kind) {
                        SuggestionKind.PILLS -> if (habit != null) {
                            viewModel.loadPillDay(habit.name, java.time.LocalDate.now()) { pillDialogToday = it }
                            viewModel.loadPillOptions(habit.name) { pills, catalog ->
                                pillDialogCatalogPills = pills
                                pillDialogCatalog = catalog
                            }
                            viewModel.loadPillSuggestions(habit.name) { pillDialogSuggestions = it }
                            pillDialogHabit = habit
                        }
                        SuggestionKind.TEXT -> {
                            if (habit != null) {
                                openTextInputDialog(
                                    setState = { textInputDialogState = it },
                                    getState = { textInputDialogState },
                                    viewModel = viewModel,
                                    habit = habit,
                                    selectedDate = selectedDate,
                                    showOpts = habit.name in settings.textInputOptionsHabits,
                                    isMovieLinked = false
                                )
                                // Pre-fill the suggested text into the just-opened dialog
                                textInputDialogState = textInputDialogState?.copy(
                                    suggestedText = s.text ?: "",
                                    suggestionLabel = "⚡ From suggestion"
                                )
                            }
                        }
                        SuggestionKind.SUBTYPE -> viewModel.loadSubtypeBreakdown(s.habitName) { breakdown ->
                            subtypeDialogBreakdown = breakdown
                            subtypeDialogHabit = habit
                        }
                        SuggestionKind.WEIGHTS -> weightsDialogHabit = habit
                        SuggestionKind.CUSTOM_AMOUNT -> { if (habit != null) dialogHabit = habit }
                        SuggestionKind.PLAIN -> { /* plain habits have nothing to edit */ }
                    }
                },
                onExcludeRequest = { s -> excludePopupSuggestion = s },
                onDismiss = {
                    // Explicit ✕: the remaining cards were seen and skipped.
                    viewModel.settleSuggestionSession()
                    suggestionFlashVisible = false
                }
            )
        }
        // "Don't suggest this habit anymore" confirmation popup
        SuggestionExcludePopup(
            suggestion = excludePopupSuggestion,
            onExclude = { s ->
                viewModel.setSuggestionExcluded(s.habitName, excluded = true)
                suggestions = suggestions - s
                if (suggestions.isEmpty()) suggestionFlashVisible = false
                excludePopupSuggestion = null
            },
            onDismiss = { excludePopupSuggestion = null }
        )
    }

    // ── Advice banner at bottom of screen (hidden in edit/graph/schedule modes) ──
    if (!editMode && !graphMode && !scheduleMode) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
        ) {
            AdviceBanner(
                viewModel = adviceViewModel,
                shimmerSweep = { shimmerSweep.value },
                shimmerDirection = { shimmerDirection.value }
            )
        }
    }
    } // end Box

    // Movie-bridge detection: once per session, when the bridge is enabled
    // and a linked movie habit exists, check for an unconfirmed
    // recently-watched desktop movie. The ViewModel registers it as a
    // persistent ask (notification store + system notification); the flash
    // effect below then picks it up via consumeUnseenAskForFlash.
    LaunchedEffect(settings.bridgeEnabled, settings.bridgeMovieHabits, isLoading, moviePromptChecked) {
        if (moviePromptChecked || isLoading || !settings.bridgeEnabled) return@LaunchedEffect
        val habitName = settings.bridgeMovieHabits.firstOrNull {
            it in settings.textInputHabits
        } ?: return@LaunchedEffect
        moviePromptChecked = true
        viewModel.prepareMoviePrompt(habitName, today) { }
    }

    // One-time ask flash: consume the oldest ask whose flash has not been
    // shown yet (registered by the movie bridge or a scheduled alarm).
    // Re-runs whenever the pending set changes or a flash was closed.
    LaunchedEffect(notifications, flashCycle) {
        if (flashAsk == null && notifications.isNotEmpty()) {
            viewModel.consumeUnseenAskForFlash { ask ->
                if (ask != null) flashAsk = ask
            }
        }
    }

    // Load timestamp count when selected edit habit changes (or the viewed day
    // changes). Also keyed on the timestamp store's dataVersion: increment
    // stamps land asynchronously AFTER the habits-list update, so without
    // this the label read the still-empty store and — nothing re-firing —
    // stayed blank even with many stamps recorded ("took pills" bug).
    val tsDataVersion by com.example.tail.data.HabitTimestampRepository
        .dataVersion.collectAsState()
    LaunchedEffect(selectedEditIndex, editMode, habits, selectedDate, tsDataVersion) {
        if (editMode && selectedEditIndex >= 0 && selectedEditIndex < habits.size) {
            val name = habits[selectedEditIndex].name
            if (name.isNotEmpty()) {
                val timestamps = viewModel.timestampRepo.getTimestampsForDay(name, selectedDate)
                selectedHabitTimestampCount = timestamps.size
            } else {
                selectedHabitTimestampCount = 0
            }
        } else {
            selectedHabitTimestampCount = 0
        }
    }

    // Timestamp editor dialog — card-based: each same-moment increment group
    // shows its time (underlined = tappable to re-time), the increment amount,
    // and any text logged at that time; the pencil edits amount/text in place
    // ── Schedule block details popup (the tapped instance) ────────────────
    scheduleDetailsBlock?.let { block ->
        ScheduleBlockDetailsDialog(
            habitName = block.habitName,
            movieTitle = block.movieTitle,
            firstTime = block.firstTime,
            lastTime = block.lastTime,
            eventCount = block.eventCount,
            spanMinutes = block.spanMinutes,
            durationMinutes = block.durationMinutes,
            amount = block.amount,
            points = viewModel.scheduleInstancePoints(block.habitName, block.amount),
            textEntries = scheduleDetailsTexts,
            onShowAllTimestamps = {
                val habitName = block.habitName
                scheduleDetailsBlock = null
                timestampScope.launch {
                    timestampEditorList = viewModel.timestampRepo
                        .getTimestampsForDay(habitName, selectedDate)
                    timestampEditorMinutes =
                        if (viewModel.isMinutesPrimaryHabit(habitName)) {
                            viewModel.timestampRepo.getMinutesForDay(habitName, selectedDate)
                        } else emptyMap()
                    timestampEditorHabitName = habitName
                    timestampEditorSubtypes = emptyMap()
                    // Clear stale text entries first so the editor never
                    // briefly shows another habit's log (e.g. movie
                    // titles), then load this habit's — discarding
                    // out-of-order results.
                    editModeTextEntries = emptyList()
                    if (habitName in settings.textInputHabits) {
                        viewModel.loadTextEntriesWithTimestamps(habitName, selectedDate) { entries ->
                            if (timestampEditorHabitName == habitName) {
                                editModeTextEntries = entries
                            }
                        }
                    }
                    // Subtyped habits: badge each card with the subtype(s)
                    // logged at that time.
                    viewModel.loadSubtypeTimestampLabels(
                        habitName, selectedDate, timestampEditorList
                    ) { labels ->
                        if (timestampEditorHabitName == habitName) {
                            timestampEditorSubtypes = labels
                        }
                    }
                }
            },
            onDismiss = { scheduleDetailsBlock = null }
        )
    }

    // (or jumps to the meal editor for meal habits).
    timestampEditorHabitName?.let { habitName ->
        val isWeights = habitName in settings.weightsHabits
        if (isWeights) {
            // Weights habits: badge each card with the SET logged at that
            // time ("Machine · 60 kg ×8 (Bench Press)").
            LaunchedEffect(habitName, timestampEditorList) {
                viewModel.loadWeightsTimestampLabels(habitName, selectedDate, timestampEditorList) { labels ->
                    if (timestampEditorHabitName == habitName) timestampEditorWeights = labels
                }
            }
        }
        TimestampEditorDialog(
            habitName = habitName,
            timestamps = timestampEditorList,
            textEntries = editModeTextEntries.associate { (fullTs, text) ->
                fullTs.takeLast(8) to text
            },
            isMealHabit = habitName in settings.mealHabits,
            isMovieHabit = habitName in settings.bridgeMovieHabits,
            canEditText = habitName in settings.textInputHabits,
            isSleepHabit = habitName in settings.sleepHabits,
            onEditSleepForm = {
                // Sleep-suite habits: the pencil opens the per-day sleep form
                // (bed/wake wheels + survey) instead of the generic amount /
                // text inputs, which don't apply to this habit type.
                viewModel.habits.value.firstOrNull { it.name == habitName }
                    ?.let { sleepHabit ->
                        timestampEditorHabitName = null
                        openSleepDialog(sleepDialogState, viewModel, sleepHabit, selectedDate)
                    }
            },
            isMinutesPrimary = viewModel.isMinutesPrimaryHabit(habitName),
            minutesByTime = timestampEditorMinutes,
            subtypeLabelsByTime = timestampEditorSubtypes +
                if (isWeights) timestampEditorWeights else emptyMap(),
            isWeightsHabit = isWeights,
            onEditWeightsSet = { time -> if (isWeights) weightsSetEditTime = time },
            viewedDate = selectedDate,
            onMoveTimeGroupToDay = { time, toDate ->
                timestampScope.launch {
                    viewModel.moveHabitDayInstances(habitName, selectedDate, toDate, time) { moved ->
                        if (moved) {
                            timestampScope.launch {
                                timestampEditorList = viewModel.timestampRepo
                                    .getTimestampsForDay(habitName, selectedDate)
                                timestampEditorMinutes =
                                    if (viewModel.isMinutesPrimaryHabit(habitName)) {
                                        viewModel.timestampRepo.getMinutesForDay(habitName, selectedDate)
                                    } else emptyMap()
                                selectedHabitTimestampCount = timestampEditorList.size
                                viewModel.loadTextEntriesWithTimestamps(habitName, selectedDate) { entries ->
                                    editModeTextEntries = entries
                                }
                            }
                        }
                    }
                }
            },
            onMoveWholeDay = { toDate ->
                timestampScope.launch {
                    viewModel.moveHabitDayInstances(habitName, selectedDate, toDate, null) { moved ->
                        if (moved) {
                            timestampScope.launch {
                                timestampEditorList = viewModel.timestampRepo
                                    .getTimestampsForDay(habitName, selectedDate)
                                timestampEditorMinutes =
                                    if (viewModel.isMinutesPrimaryHabit(habitName)) {
                                        viewModel.timestampRepo.getMinutesForDay(habitName, selectedDate)
                                    } else emptyMap()
                                selectedHabitTimestampCount = timestampEditorList.size
                                editModeTextEntries = emptyList()
                            }
                        }
                    }
                }
            },
            onUpdateTimeGroup = { oldTime, newTime ->
                timestampScope.launch {
                    // Drop the stale pre-edit text entries FIRST: the editor
                    // builds its card list from timestamps AND text entries,
                    // so keeping the old full timestamp around one frame too
                    // long rendered it as a text-only card at the OLD time —
                    // the "edit made a duplicate timestamp" bug.
                    editModeTextEntries = emptyList()
                    timestampEditorList = viewModel.timestampRepo.updateTimestampsAtTime(
                        habitName, selectedDate, oldTime, newTime
                    )
                    selectedHabitTimestampCount = timestampEditorList.size
                    // The group's per-timestamp minutes moved with it.
                    if (viewModel.isMinutesPrimaryHabit(habitName)) {
                        timestampEditorMinutes = viewModel.timestampRepo
                            .getMinutesForDay(habitName, selectedDate)
                    }
                    // Movie-bridge habits: the TEXT LOG owns the entry's time.
                    // Move the text key(s) too — editing only the timestamp
                    // store was reverted by the next movie sync (the "can't
                    // edit a watched movie's time" bug).
                    // Ordinary text-input habits: the text entry shares the
                    // timestamp key, so it must move with it or the editor
                    // shows the old time as a leftover text-only card.
                    val textMoved = viewModel.moveMovieEntryTime(habitName, selectedDate, oldTime, newTime)
                    if (textMoved || viewModel.isMovieBridgeHabit(habitName)) {
                        timestampEditorList = viewModel.timestampRepo
                            .getTimestampsForDay(habitName, selectedDate)
                        selectedHabitTimestampCount = timestampEditorList.size
                    }
                    // ALWAYS reload the text entries from current state — they
                    // are derived from the store's timestamps, so the old time
                    // can never linger as a phantom card after a re-time.
                    viewModel.loadTextEntriesWithTimestamps(habitName, selectedDate) { entries ->
                        editModeTextEntries = entries
                    }
                    // Group size unchanged — no habit count adjustment needed.
                }
            },
            onDeleteTimeGroup = { time ->
                // INSTANT RESPONSE: flip the editor state optimistically the
                // moment delete is tapped; the store write (full-file JSON
                // rewrite + backup snapshot under the timestamp mutex) lands
                // in the background. Previously the UI awaited the whole
                // round trip — slow whenever the backup snapshot hogged the
                // mutex — and a thrown error (e.g. the torn-read guard)
                // killed the coroutine SILENTLY, so the timestamp "just
                // didn't delete" with zero feedback.
                val listBefore = timestampEditorList
                val minutesBefore = timestampEditorMinutes
                val removed = listBefore.count { it == time }
                val minutesPrimary = viewModel.isMinutesPrimaryHabit(habitName)
                // Minutes-primary: the group's minutes leave the day total too.
                val groupMinutes = if (minutesPrimary) {
                    minutesBefore[time] ?: removed
                } else 0
                val currentHabit = habits.find { it.name == habitName }
                // Optimistic flip — the card disappears immediately.
                timestampEditorList = listBefore.filterNot { it == time }
                selectedHabitTimestampCount = timestampEditorList.size
                if (minutesPrimary) {
                    timestampEditorMinutes = minutesBefore - time
                }
                timestampScope.launch {
                    try {
                        timestampEditorList = viewModel.timestampRepo.deleteTimestampsAtTime(
                            habitName, selectedDate, time
                        )
                        selectedHabitTimestampCount = timestampEditorList.size
                        if (minutesPrimary) {
                            timestampEditorMinutes = viewModel.timestampRepo
                                .getMinutesForDay(habitName, selectedDate)
                            if (groupMinutes > 0) {
                                viewModel.setHabitMinutesCount(
                                    habitName,
                                    (viewModel.getMinutesTodayCount(habitName) - groupMinutes)
                                        .coerceAtLeast(0)
                                )
                            }
                        }
                        // Decrement the habit count to match the removed units
                        if (currentHabit != null && removed > 0 &&
                            currentHabit.rawTodayCount > timestampEditorList.size
                        ) {
                            viewModel.setHabitCount(habitName, currentHabit.rawTodayCount - removed)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(
                            "HabitGridScreen",
                            "Failed to delete timestamp group '$time' for '$habitName'",
                            e
                        )
                        // Revert to the store's truth (falling back to the
                        // pre-tap snapshot when even the re-read fails) and
                        // surface the failure — never a silent no-op again.
                        val reloaded = runCatching {
                            viewModel.timestampRepo.getTimestampsForDay(habitName, selectedDate)
                        }.getOrDefault(listBefore)
                        timestampEditorList = reloaded
                        selectedHabitTimestampCount = reloaded.size
                        timestampEditorMinutes = if (minutesPrimary) {
                            runCatching {
                                viewModel.timestampRepo.getMinutesForDay(habitName, selectedDate)
                            }.getOrDefault(minutesBefore)
                        } else minutesBefore
                        android.widget.Toast.makeText(
                            context,
                            "Couldn't delete timestamp: ${e.message}",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            },
            onSetGroupAmount = { time, newAmount ->
                timestampScope.launch {
                    val before = timestampEditorList.count { it == time }
                    timestampEditorList = viewModel.timestampRepo.setTimestampCountAtTime(
                        habitName, selectedDate, time, newAmount
                    )
                    selectedHabitTimestampCount = timestampEditorList.size
                    // Keep the habit count in step with the edited amount
                    val delta = newAmount - before
                    if (delta != 0) {
                        val currentHabit = habits.find { it.name == habitName }
                        if (currentHabit != null) {
                            if (delta > 0 && currentHabit.rawTodayCount < timestampEditorList.size) {
                                viewModel.setHabitCount(habitName, timestampEditorList.size)
                            } else if (delta < 0 && currentHabit.rawTodayCount > timestampEditorList.size) {
                                viewModel.setHabitCount(habitName, currentHabit.rawTodayCount + delta)
                            }
                        }
                    }
                }
            },
            onSetGroupMinutes = { time, newMinutes ->
                timestampScope.launch {
                    val oldMinutes = timestampEditorMinutes[time]
                        ?: timestampEditorList.count { it == time }
                    timestampEditorMinutes = viewModel.timestampRepo.setMinutesAtTime(
                        habitName, selectedDate, time, newMinutes
                    )
                    // Keep the day's minutes total (minutes:<habit>) in step
                    // with the edited per-timestamp value.
                    val delta = newMinutes - oldMinutes
                    if (delta != 0) {
                        viewModel.setHabitMinutesCount(
                            habitName,
                            (viewModel.getMinutesTodayCount(habitName) + delta)
                                .coerceAtLeast(0)
                        )
                    }
                }
            },
            onUpdateText = { time, newText ->
                val fullTs = "${com.example.tail.data.dateString(selectedDate)} $time"
                fun reloadTextEntries() {
                    viewModel.loadTextEntriesWithTimestamps(habitName, selectedDate) { entries ->
                        editModeTextEntries = entries
                    }
                }
                if (newText.isBlank()) {
                    viewModel.deleteTextEntry(habitName, fullTs) { reloadTextEntries() }
                } else {
                    viewModel.updateTextEntry(habitName, fullTs, newText) { reloadTextEntries() }
                }
            },
            onEditMeal = { time ->
                // Jump to the pre-existing meal editor for the meal logged
                // closest to this increment time (same day).
                val parsedTime = runCatching { java.time.LocalTime.parse(time) }.getOrNull()
                val targetEpoch = parsedTime?.let {
                    java.time.LocalDateTime.of(selectedDate, it)
                        .atZone(java.time.ZoneId.systemDefault())
                        .toInstant().toEpochMilli()
                }
                val logs = viewModel.mealLogsForHabit.value
                val focus = if (targetEpoch != null) {
                    logs.filter {
                        java.time.Instant.ofEpochMilli(it.anchorTime())
                            .atZone(java.time.ZoneId.systemDefault()).toLocalDate() == selectedDate
                    }.minByOrNull { kotlin.math.abs(it.anchorTime() - targetEpoch) }
                } else {
                    null
                }
                timestampEditorHabitName = null
                mealDialogFocusLogId = focus?.id
                mealDialogHabit = habitName
            },
            onAddTimestamp = { time ->
                timestampScope.launch {
                    viewModel.timestampRepo.addTimestamp(habitName, selectedDate, time)
                    timestampEditorList = viewModel.timestampRepo.getTimestampsForDay(habitName, selectedDate)
                    selectedHabitTimestampCount = timestampEditorList.size
                    // Auto-increase the habit count so it is never lower than the
                    // number of timestamps. If the count already meets or exceeds
                    // the timestamp total it is left untouched.
                    val currentHabit = habits.find { it.name == habitName }
                    if (currentHabit != null && currentHabit.rawTodayCount < timestampEditorList.size) {
                        viewModel.setHabitCount(habitName, timestampEditorList.size)
                    }
                }
            },
            onDismiss = {
                timestampEditorHabitName = null
                // Reload the schedule timeline so it reflects any edits
                scheduleRefresh++
            }
        )

        // Weights habits: the pencil on a timestamp card opens the familiar
        // weights popup, pre-filled with the SET logged at that time.
        weightsSetEditTime?.let { editTime ->
            val set = viewModel.getWeightsDaySets(habitName).firstOrNull { it.time == editTime }
            if (set != null) {
                WeightsInputDialog(
                    habitName = habitName,
                    defaultUnit = settings.graphWeightUnit,
                    recentExercises = settings.weightsRecentExercises[habitName] ?: emptyList(),
                    exerciseDefaults = settings.weightsExerciseDefaults[habitName] ?: emptyMap(),
                    initialWeightGrams = set.weightGrams,
                    initialReps = set.reps,
                    initialMachine = set.machine,
                    initialExerciseName = set.exercise,
                    onConfirm = { grams, reps, machine, name, unit ->
                        val time = editTime
                        weightsSetEditTime = null
                        viewModel.updateWeightsSet(
                            habitName, time,
                            com.example.tail.data.WeightsSet(machine, name, grams, reps, time),
                            unit
                        )
                        // Refresh the badges for the edited set.
                        viewModel.loadWeightsTimestampLabels(habitName, selectedDate, timestampEditorList) { labels ->
                            if (timestampEditorHabitName == habitName) timestampEditorWeights = labels
                        }
                    },
                    onDismiss = { weightsSetEditTime = null }
                )
            } else {
                weightsSetEditTime = null
            }
        }
    }

    // (Location edit dialog moved to the map screen — tapping the location
    // label there opens it.)

    // Calendar picker dialog
    if (showCalendarPicker) {
        val earliestYear = remember {
            val fromLocations = viewModel.getEarliestLocationDate()?.year
            val fromHabits = viewModel.getEarliestDate(viewModel.getAllHabitNames().toSet())?.year
            listOfNotNull(fromLocations, fromHabits).minOrNull() ?: 2000
        }
        CalendarPickerDialog(
            initialDate     = selectedDate,
            getDailyTotals  = { yr, mo -> viewModel.getDailyTotals(yr, mo) },
            onDateSelected  = { date ->
                showCalendarPicker = false
                viewModel.navigateToDate(date)
            },
            onDismiss       = { showCalendarPicker = false },
            minYear         = earliestYear
        )
    }

    // Combo-input popup: batch-increment the configured member habits with
    // per-session minutes and one anchor (start/end) time.
    comboDialogHabit?.let { comboName ->
        val comboMembers = (settings.comboHabitMembers[comboName] ?: emptySet()).sorted()
        if (comboMembers.isEmpty()) {
            android.widget.Toast.makeText(
                context,
                "No members selected for '$comboName' — pick them in edit mode",
                android.widget.Toast.LENGTH_LONG
            ).show()
            comboDialogHabit = null
        } else {
        ComboHabitDialog(
            memberHabits = comboMembers,
            initialEndMode = settings.comboHabitEndMode,
            onModeChange = { viewModel.setComboHabitEndMode(it) },
            onSubmit = { sessions, anchorHour, anchorMinute, endMode ->
                comboDialogHabit = null
                viewModel.submitComboHabit(sessions, anchorHour, anchorMinute, endMode)
                // Popup-gated increment: the combo was submitted — the lizard
                // shimmer may fire.
                lizardShimmerGen.intValue++
            },
            onDismiss = { comboDialogHabit = null }
        )
        }
    }

    // Custom increment dialog
    dialogHabit?.let { habit ->
        val customAmounts = settings.customInputAmounts[habit.name]
            ?: com.example.tail.data.DEFAULT_CUSTOM_INPUT_AMOUNTS
        val recentAmounts = settings.customInputRecentAmounts[habit.name] ?: emptyList()
        // Minutes-primary habits: the entered number is MINUTES (routed to
        // the first-class minutes slot by incrementCustomAmount), not points.
        val isMinutesPrimary = viewModel.isMinutesPrimaryHabit(habit.name)
        // True-value companion line: show the raw measurement (e.g. ml for
        // water habits) whenever it is a separate scale from the points.
        val isWater = habit.name in settings.waterHabits
        val trueValue = if (isMinutesPrimary) null
            else viewModel.getTrueValueToday(habit.name)
        IncrementDialog(
            habitName = habit.name,
            currentCount = if (isMinutesPrimary)
                viewModel.getMinutesTodayCount(habit.name) else habit.todayCount,
            quickAmounts = customAmounts,
            recentAmounts = recentAmounts,
            unitLabel = if (isMinutesPrimary) "minutes" else null,
            currentTrueValue = trueValue,
            trueValueUnit = if (isWater) "ml" else null,
            onConfirm = { amount ->
                // Increment FIRST, then the record check — the engine reads
                // the post-write day total so the new amount is part of the
                // judged day (day-total record semantics).
                viewModel.incrementCustomAmount(habit.name, amount, recordTimestamp = isToday)
                viewModel.checkRecordNotificationTotal(habit.name, amount)
                viewModel.recordRecentIncrementAmount(habit.name, amount, recordExact = isToday)
                dialogHabit = null
                // Popup-gated increment: the lizard shimmer fires only now,
                // when the custom-amount dialog is actually submitted — not
                // on the square tap that opened it.
                lizardShimmerGen.intValue++
                // Show increment toast with edit-time option (same as normal increment)
                incrementToastVersion++
                incrementToastHabit = habit.name
                incrementToastIsTimeless = !isToday || habit.name in settings.timelessHabits
                incrementToastOriginalTime = when {
                    !isToday -> ""
                    habit.name in settings.timelessHabits ->
                        com.example.tail.data.HabitTimestampRepository.TIMELESS_TIME
                    else -> com.example.tail.data.HabitTimestampRepository.nowTime()
                }
                val currentVersion = incrementToastVersion
                toastScope.launch {
                    delay(3500)
                    if (incrementToastVersion == currentVersion) {
                        incrementToastHabit = null
                    }
                }
            },
            onDismiss = { dialogHabit = null }
        )
    }

    // First-tap length dialog of a "Habit Timer" habit (no remembered length
    // yet) — Start remembers the length and launches the countdown bubble
    // (see ui/timer/HabitTimerLengthDialog.kt).
    com.example.tail.ui.timer.HabitTimerLengthDialogHost(
        habit = countdownLengthDialogHabit,
        context = context,
        viewModel = viewModel,
        onDismiss = { countdownLengthDialogHabit = null }
    )

    // Timer-session review dialog ("minutes + end time") — opened by a
    // PAST-day tap on a timer habit (see handleHabitTap). Empty minutes +
    // noon: the user fills in how long the forgotten session was and when
    // it ended; Save records one session through saveTimerSession. The
    // bubble timer opens the SAME dialog prefilled with its own result.
    timerSessionDialogHabit?.let { sessionHabit ->
        val sessionDateLabel = selectedDate.format(
            java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")
        )
        TimerSessionDialog(
            habitName = sessionHabit,
            dateLabel = sessionDateLabel,
            initialMinutes = 0,
            initialHour24 = 12,
            initialMinute = 0,
            onSave = { minutes, hour, minute ->
                viewModel.saveTimerSession(
                    sessionHabit, minutes,
                    endTime = com.example.tail.widget.timerSessionStamp(hour, minute),
                    date = selectedDate
                )
                timerSessionDialogHabit = null
                // Popup-gated increment: the lizard shimmer fires only now,
                // when the session dialog is actually submitted.
                lizardShimmerGen.intValue++
                scheduleIncrementToast(
                    habitName = sessionHabit,
                    isToday = selectedDate == today,
                    settings = settings,
                    version = incrementToastVersionState,
                    setHabit = { incrementToastHabit = it },
                    setTimeless = { incrementToastIsTimeless = it },
                    setOriginalTime = { incrementToastOriginalTime = it },
                    scope = toastScope
                )
            },
            onDismiss = { timerSessionDialogHabit = null }
        )
    }

    // Sleep-suite dialog (sleep time / wake time variant forms)
    SleepDialogRenderer(
        holder = sleepDialogState,
        viewModel = viewModel,
        date = selectedDate,
        onDismiss = { sleepDialogState.habit = null }
    )

    // Subtype increment dialog
    subtypeDialogHabit?.let { habit ->
        SubtypeDialogHost(
            habit = habit,
            subtypes = settings.habitSubtypes[habit.name] ?: emptyList(),
            currentBreakdown = subtypeDialogBreakdown,
            displayLabels = settings.valueDisplayLabels[habit.name] ?: emptyMap(),
            viewModel = viewModel,
            lizardShimmerGen = lizardShimmerGen,
            onShowToast = {
                scheduleIncrementToast(
                    habitName = habit.name,
                    isToday = isToday,
                    settings = settings,
                    version = incrementToastVersionState,
                    setHabit = { incrementToastHabit = it },
                    setTimeless = { incrementToastIsTimeless = it },
                    setOriginalTime = { incrementToastOriginalTime = it },
                    scope = toastScope
                )
            },
            onDismiss = { subtypeDialogHabit = null }
        )
    }

    // Pill-log dialog (count-coded dosing)
    bloodTestDialogHabit?.let { habit ->
        val btData = bloodTestDialogData
        if (btData != null) {
            BloodTestDialog(
                habitName = habit.name,
                date = selectedDate,
                data = btData,
                onParseAi = { text, docText, docImages, onResult ->
                    viewModel.parseBloodTestWithAi(text, docText, docImages, onResult)
                },
                onReadDocuments = { uris, onResult ->
                    viewModel.readBloodTestDocuments(uris, onResult)
                },
                onConfirm = { source, rawText, items, entryDate, note ->
                    viewModel.saveBloodTestEntry(
                        habit.name, entryDate, null, source, rawText, items, note
                    )
                    bloodTestDialogHabit = null
                    // Popup-gated increment: show the increment toast (Edit
                    // Time / Timeless) for the entry's stamp, like a manual
                    // increment. The entry's own time (if picked) is the
                    // recorded stamp; otherwise "now".
                    scheduleIncrementToast(
                        habitName = habit.name,
                        isToday = entryDate == today,
                        settings = settings,
                        version = incrementToastVersionState,
                        setHabit = { incrementToastHabit = it },
                        setTimeless = { incrementToastIsTimeless = it },
                        setOriginalTime = { incrementToastOriginalTime = it },
                        scope = toastScope
                    )
                },
                onDismiss = { bloodTestDialogHabit = null }
            )
        }
    }
    pillDialogHabit?.let { habit ->
        PillLogDialog(
            habitName = habit.name,
            date = selectedDate,
            catalogPills = pillDialogCatalogPills,
            existingToday = pillDialogToday,
            catalog = pillDialogCatalog,
            suggestions = pillDialogSuggestions,
            onAddPill = { name, description ->
                viewModel.addPillToCatalog(name, description) {
                    viewModel.loadPillOptions(habit.name) { pills, catalog ->
                        pillDialogCatalogPills = pills
                        pillDialogCatalog = catalog
                    }
                }
            },
            onUpdatePill = { oldName, newName, description ->
                viewModel.updatePillInCatalog(oldName, newName, description) {
                    viewModel.loadPillOptions(habit.name) { pills, catalog ->
                        pillDialogCatalogPills = pills
                        pillDialogCatalog = catalog
                    }
                }
            },
            onGenerateDescription = { pillName, instruction, imageFile, onResult ->
                viewModel.generateOptionDescriptionFromCamera(
                    habit.name, pillName, instruction, imageFile, onResult
                )
            },
            onConfirm = { lines ->
                viewModel.savePillLines(habit.name, selectedDate, lines)
                pillDialogHabit = null
                // Popup-gated increment: the pill dialog was submitted — show
                // the increment toast (Edit Time / Timeless) for the dose's
                // shared timestamp, same as the plain-tap path.
                scheduleIncrementToast(
                    habitName = habit.name,
                    isToday = isToday,
                    settings = settings,
                    version = incrementToastVersionState,
                    setHabit = { incrementToastHabit = it },
                    setTimeless = { incrementToastIsTimeless = it },
                    setOriginalTime = { incrementToastOriginalTime = it },
                    scope = toastScope
                )
            },
            onDismiss = { pillDialogHabit = null }
        )
    }

    // Injury (episode) dialog — create on onset, update/resolve while open.
    // Illness variant ("Sick" type) when the habit has that toggle.
    episodeDialogHabit?.let { habit ->
        InjuryEpisodeDialog(
            habitName = habit.name,
            openEpisode = episodeDialogEpisodes.lastOrNull { it.resolvedDate == null },
            viewModel = viewModel,
            onDismiss = { episodeDialogHabit = null },
            illness = viewModel.isIllnessEpisodeHabit(habit.name)
        )
    }

    // Soreness nightly dialog — 0–3 per region + trained-today.
    if (sorenessDialogOpen) {
        SorenessDialog(
            date = selectedDate,
            existing = sorenessDialogDay,
            viewModel = viewModel,
            onDismiss = { sorenessDialogOpen = false }
        )
    }

    // Conditional feed into a subtyped habit: one popup per pending feed so
    // the user can route the whole amount to the subtype of their choice.
    val pendingSubtypeFeeds by viewModel.pendingSubtypeFeeds.collectAsState()
    pendingSubtypeFeeds.firstOrNull()?.let { feed ->
        val feedSubtypes = settings.habitSubtypes[feed.habitName] ?: emptyList()
        if (feedSubtypes.isNotEmpty()) {
            ConditionalSubtypeFeedDialog(
                habitName = feed.habitName,
                amount = feed.amount,
                subtypes = feedSubtypes,
                displayLabels = settings.valueDisplayLabels[feed.habitName] ?: emptyMap(),
                onPick = { subtype -> viewModel.confirmPendingSubtypeFeed(feed.habitName, subtype) },
                onSkip = { viewModel.skipPendingSubtypeFeed() }
            )
        }
    }

    // Weights input dialog (weights-type habits)
    weightsDialogHabit?.let { habit ->
        WeightsDialogHost(
            habit = habit,
            settings = settings,
            viewModel = viewModel,
            lizardShimmerGen = lizardShimmerGen,
            onShowToast = {
                scheduleIncrementToast(
                    habitName = habit.name,
                    isToday = isToday,
                    settings = settings,
                    version = incrementToastVersionState,
                    setHabit = { incrementToastHabit = it },
                    setTimeless = { incrementToastIsTimeless = it },
                    setOriginalTime = { incrementToastOriginalTime = it },
                    scope = toastScope
                )
            },
            onDismiss = { weightsDialogHabit = null }
        )
    }

    // Meal detail dialog
    mealDialogHabit?.let { habitName ->
        MealDialogHost(
            habitName = habitName,
            viewModel = viewModel,
            selectedDate = selectedDate,
            focusLogId = mealDialogFocusLogId,
            onDismiss = {
                mealDialogHabit = null
                mealDialogFocusLogId = null
            }
        )
    }

    // Text-input dialog (host extracted to HabitGridTextDialogHost.kt to keep
    // this composable under the JVM method-size limit)
    textInputDialogState?.let { state ->
        TextInputDialogHost(
            state = state,
            isToday = isToday,
            selectedDate = selectedDate,
            today = today,
            loadingMetrics = loadingMetrics,
            settings = settings,
            viewModel = viewModel,
            lizardShimmerGen = lizardShimmerGen,
            toastScope = toastScope,
            onDismiss = { textInputDialogState = null },
            onUpdateState = { textInputDialogState = it },
            onShowRollForward = { rollForwardDialogState = it },
            onShowIncrementToast = { habitName, isTimeless ->
                incrementToastVersion++
                incrementToastHabit = habitName
                incrementToastIsTimeless = isTimeless || habitName in settings.timelessHabits
                incrementToastOriginalTime = when {
                    !isToday -> ""
                    habitName in settings.timelessHabits ->
                        com.example.tail.data.HabitTimestampRepository.TIMELESS_TIME
                    else -> com.example.tail.data.HabitTimestampRepository.nowTime()
                }
                val currentVersion = incrementToastVersion
                toastScope.launch {
                    delay(3500)
                    if (incrementToastVersion == currentVersion) {
                        incrementToastHabit = null
                    }
                }
            }
        )
    }

    // Add screen dialog
    if (showAddScreenDialog) {
        AddScreenDialog(
            onConfirm = { name ->
                viewModel.addScreen(name)
                showAddScreenDialog = false
            },
            onDismiss = { showAddScreenDialog = false }
        )
    }

    // Add habit dialog — triggered when user taps a placeholder in edit mode
    if (addHabitAtIndex >= 0) {
        AddHabitDialog(
            onConfirm = { name ->
                viewModel.addHabit(name, addHabitAtIndex)
                addHabitAtIndex = -1
            },
            onDismiss = { addHabitAtIndex = -1 }
        )
    }

    // App picker dialog — triggered when user taps "+ App" in edit mode
    if (addAppLinkAtIndex >= 0) {
        AppPickerDialog(
            context = context,
            onConfirm = { packageName, label ->
                viewModel.addAppLink(packageName, label, addAppLinkAtIndex)
                addAppLinkAtIndex = -1
            },
            onDismiss = { addAppLinkAtIndex = -1 }
        )
    }

    // App association picker — triggered when user taps "Add App" in the
    // app association section of edit mode for a selected habit
    if (appAssociationPickerHabit != null) {
        val habitName = appAssociationPickerHabit!!
        AppPickerDialog(
            context = context,
            onConfirm = { packageName, _ ->
                viewModel.addHabitAppAssociation(habitName, packageName)
                appAssociationPickerHabit = null
            },
            // A specific shortcut of an app is associated as an encoded entry
            onConfirmShortcut = { packageName, shortcutId, _ ->
                viewModel.addHabitAppAssociation(
                    habitName,
                    encodeShortcutEntry(packageName, shortcutId)
                )
                appAssociationPickerHabit = null
            },
            onDismiss = { appAssociationPickerHabit = null }
        )
    }

    // Widget trigger app picker — triggered when user taps "Select App" in the
    // Use Widget section of edit mode for a selected habit
    if (widgetTriggerPickerHabit != null) {
        val habitName = widgetTriggerPickerHabit!!
        AppPickerDialog(
            context = context,
            onConfirm = { packageName, _ ->
                viewModel.setWidgetTriggerApp(habitName, packageName)
                widgetTriggerPickerHabit = null
            },
            onDismiss = { widgetTriggerPickerHabit = null }
        )
    }

    // Media app picker — triggered when user taps "Select App" in the
    // Media section of edit mode for a selected habit
    if (mediaAppPickerHabit != null) {
        val habitName = mediaAppPickerHabit!!
        AppPickerDialog(
            context = context,
            onConfirm = { packageName, _ ->
                viewModel.setMediaApp(habitName, packageName)
                mediaAppPickerHabit = null
            },
            onDismiss = { mediaAppPickerHabit = null }
        )
    }

    // Long-press URL app picker — triggered when user taps "Select App" in the
    // URL section of the long-press action settings for a selected habit
    if (longPressUrlAppPickerHabit != null) {
        val habitName = longPressUrlAppPickerHabit!!
        AppPickerDialog(
            context = context,
            onConfirm = { packageName, _ ->
                viewModel.setHabitLongPressUrlApp(habitName, packageName)
                longPressUrlAppPickerHabit = null
            },
            onDismiss = { longPressUrlAppPickerHabit = null }
        )
    }

    // Multi-app launcher — triggered when long-pressing a habit with
    // multiple associated apps (single-app habits launch directly)
    if (appLauncherHabit != null) {
        val habitName = appLauncherHabit!!
        val packages = settings.habitAppAssociations[habitName] ?: emptyList()
        if (packages.isNotEmpty()) {
            AssociatedAppLauncherDialog(
                habitName = habitName,
                entries = packages,
                onLaunch = { entry ->
                    // Shortcut entries launch their specific shortcut;
                    // plain entries fall through to the app's launch intent.
                    if (!launchShortcutEntry(context, entry)) {
                        val launchIntent = context.packageManager.getLaunchIntentForPackage(entry)
                        if (launchIntent != null) {
                            context.startActivity(launchIntent)
                        }
                    }
                    appLauncherHabit = null
                },
                onDismiss = { appLauncherHabit = null }
            )
        } else {
            // Associations were cleared while dialog was pending
            appLauncherHabit = null
        }
    }

    // Rename screen dialog
    if (renamingScreenIndex >= 0) {
        val currentName = habitScreens.getOrNull(renamingScreenIndex)?.name ?: ""
        RenameScreenDialog(
            currentName = currentName,
            onConfirm = { newName ->
                viewModel.renameScreen(renamingScreenIndex, newName)
                renamingScreenIndex = -1
            },
            onDismiss = { renamingScreenIndex = -1 }
        )
    }

    // Delete habit confirmation dialog
    deleteConfirmHabitName?.let { habitName ->
        val isLink = isAppLink(habitName)
        val displayName = if (isLink) settings.appLinks[habitName] ?: habitName else habitName
        val dataDays = remember(habitName) { viewModel.getDeleteDataDayCount(habitName) }
        DeleteHabitConfirmDialog(
            habitName = displayName,
            isAppLink = isLink,
            dataDayCount = dataDays,
            onConfirm = { deleteData ->
                val idx = habits.indexOfFirst { it.name == habitName }
                if (idx >= 0) viewModel.deleteHabit(idx)
                if (deleteData && !isLink) viewModel.deleteHabitData(habitName)
                deleteConfirmHabitName = null
            },
            onDismiss = { deleteConfirmHabitName = null }
        )
    }

    // Icon picker dialog
    iconPickerHabitName?.let { habitName ->
        IconPickerDialog(
            habitName = habitName,
            currentIconName = settings.habitIcons[habitName],
            currentIconScalePercent = settings.habitIconScales[habitName] ?: 100,
            onIconScaleChanged = { scale ->
                viewModel.setHabitIconScale(habitName, scale)
            },
            onIconSelected = { iconName ->
                viewModel.setHabitIcon(habitName, iconName)
                iconPickerHabitName = null
            },
            onDismiss = { iconPickerHabitName = null },
            viewModel = viewModel
        )
    }

    // Conditional links picker dialog
    conditionalLinksPickerHabit?.let { habitName ->
        ConditionalLinksPickerDialog(
            habitName = habitName,
            allHabitNames = viewModel.getAllHabitNames(),
            currentLinks = viewModel.getConditionalLinks(habitName),
            currentValues = viewModel.getConditionalLinkValues(habitName),
            currentAmounts = viewModel.getConditionalLinkAmounts(habitName),
            currentFeedMinutes = viewModel.getConditionalLinkFeedMinutes(habitName),
            secondaryValueHabits = settings.secondaryValueHabits,
            chessComHabitLinks = settings.chessComHabitLinks,
            valueDisplayLabels = settings.valueDisplayLabels,
            onConfirm = { links, values, amounts, feedMinutes ->
                // Atomic save: links + feed values + amounts + feed-minutes
                // in ONE write, so a first-time setup can't race the
                // in-memory settings update and drop the amounts.
                viewModel.setConditionalLinks(habitName, links, values, amounts, feedMinutes)
                conditionalLinksPickerHabit = null
            },
            onDismiss = { conditionalLinksPickerHabit = null }
        )
    }

    // Conditional backfill confirmation dialog
    conditionalBackfillHabit?.let { habitName ->
        val backfillSources = remember(habitName) { viewModel.getConditionalSources(habitName) }
        val backfillTotal = remember(habitName) { viewModel.previewConditionalBackfillTotal(habitName) }
        ConditionalBackfillConfirmDialog(
            habitName = habitName,
            sources = backfillSources,
            totalIncrements = backfillTotal,
            onConfirm = {
                viewModel.performConditionalBackfill(habitName)
                conditionalBackfillHabit = null
            },
            onDismiss = { conditionalBackfillHabit = null }
        )
    }

    // "1 max" recalc confirmation dialog — asks whether to cap all past entries to 1
    maxOneRecalcHabit?.let { habitName ->
        val affectedDays = remember(habitName) { viewModel.previewMaxOneAffectedDays(habitName) }
        MaxOneRecalcConfirmDialog(
            habitName = habitName,
            affectedDays = affectedDays,
            onUpdatePast = {
                viewModel.toggleMaxOne(habitName)
                viewModel.applyMaxOneToHistory(habitName)
                maxOneRecalcHabit = null
            },
            onFutureOnly = {
                viewModel.toggleMaxOne(habitName)
                maxOneRecalcHabit = null
            },
            onDismiss = { maxOneRecalcHabit = null }
        )
    }

    // "1 max" restore confirmation dialog — asks whether to restore past entries from timestamps
    maxOneRestoreHabit?.let { habitName ->
        val restorableDays = remember(habitName) { viewModel.previewMaxOneRestorableDays(habitName) }
        MaxOneRestoreConfirmDialog(
            habitName = habitName,
            restorableDays = restorableDays,
            onRestore = {
                viewModel.toggleMaxOne(habitName)
                viewModel.restoreMaxOneFromTimestamps(habitName)
                maxOneRestoreHabit = null
            },
            onLeaveAsIs = {
                viewModel.toggleMaxOne(habitName)
                maxOneRestoreHabit = null
            },
            onDismiss = { maxOneRestoreHabit = null }
        )
    }

    // Quick timestamp editor dialog — opened from increment toast
    quickEditHabitName?.let { habitName ->
        QuickTimestampEditorDialog(
            habitName = habitName,
            originalTime = quickEditOriginalTime,
            onConfirm = { newTime ->
                timestampScope.launch {
                    if (quickEditWasTimeless) {
                        // Was timeless. Timeless increments now live in the
                        // store as the timeless sentinel: re-time that group
                        // in place (ALL its units move together). Only when
                        // NO sentinel exists — e.g. a past-day increment that
                        // recorded no stamp at all — does a new timestamp get
                        // added for the chosen time.
                        val timelessTime =
                            com.example.tail.data.HabitTimestampRepository.TIMELESS_TIME
                        val hasSentinel = runCatching {
                            viewModel.timestampRepo
                                .getTimestampsForDay(habitName, selectedDate)
                                .contains(timelessTime)
                        }.getOrDefault(false)
                        if (hasSentinel) {
                            viewModel.timestampRepo.updateTimestampsAtTime(
                                habitName, selectedDate, timelessTime, newTime
                            )
                        } else {
                            viewModel.timestampRepo.addTimestamp(habitName, selectedDate, newTime)
                        }
                    } else {
                        // Race fix (2026-10-15): the timestamp is written by the
                        // increment coroutine AFTER the toast captured its own
                        // nowTime() on the main thread, so quickEditOriginalTime
                        // can drift from the actually-recorded stamp (the SAF
                        // persist delays the second clock read), making the
                        // update below silently no-op. Resolve the REAL
                        // just-recorded time — the day's latest stamp — at
                        // confirm time instead of trusting the captured guess.
                        val actualOldTime = runCatching {
                            viewModel.timestampRepo.getTimestampsForDay(habitName, selectedDate)
                                .maxOrNull()
                        }.getOrNull()?.takeIf { it.isNotBlank() }
                            ?: quickEditOriginalTime.takeIf { it.isNotBlank() }
                        // Move the WHOLE same-moment group. A multi-increment of
                        // N units is stored as N duplicate time strings; moving
                        // only the last one (updateLastTimestamp) strands the
                        // other N-1 units at the original time, duplicating the
                        // event on the schedule screen.
                        if (actualOldTime != null) {
                        viewModel.timestampRepo.updateTimestampsAtTime(
                            habitName, selectedDate, actualOldTime, newTime
                        )
                        // Movie-bridge habits: move the text-log key(s) too —
                        // the next movie sync reverts store-only re-times.
                        // Text-input habits (movie or ordinary): move the text
                        // key too; no-op when the habit has no text log.
                        viewModel.moveMovieEntryTime(
                            habitName, selectedDate, actualOldTime, newTime
                        )
                        }
                    }
                }
                quickEditHabitName = null
            },
            onDismiss = { quickEditHabitName = null }
        )
    }

    // Roll forward confirmation dialog
    rollForwardDialogState?.let { state ->
        RollForwardConfirmDialog(
            habitName = state.habitName,
            actionType = state.actionType,
            startDate = state.startDate,
            initialEndDate = state.initialEndDate,
            onConfirm = { endDate ->
                state.onConfirm(endDate)
                rollForwardDialogState = null
            },
            onDismiss = { rollForwardDialogState = null }
        )
    }

    // Restore-from-backup confirmation dialog (single habit only)
    habitRestorePreview?.let { preview ->
        HabitRestoreConfirmDialog(
            preview = preview,
            onConfirm = { viewModel.applyHabitRestore() },
            onDismiss = { viewModel.cancelHabitRestore() }
        )
    }

    // Restore-from-backup status / error toast
    LaunchedEffect(habitRestoreStatus) {
        val status = habitRestoreStatus ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(status)
        viewModel.clearHabitRestoreStatus()
    }

    // Dated-entry refresh confirmation dialog (single habit only)
    datedEntryRefreshPreview?.let { preview ->
        DatedEntryRefreshConfirmDialog(
            preview = preview,
            onConfirm = { viewModel.applyDatedEntryRefresh() },
            onDismiss = { viewModel.cancelDatedEntryRefresh() }
        )
    }

    // Dated-entry refresh status / error toast
    LaunchedEffect(datedEntryRefreshStatus) {
        val status = datedEntryRefreshStatus ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(status)
        viewModel.clearDatedEntryRefreshStatus()
    }

    // (Global search dialog moved to the Settings screen top bar.)

    // In-app notification center — lists every pending ask (movie-bridge
    // and scheduled). Answering here applies the effect everywhere at once.
    if (showNotificationsDialog) {
        NotificationsDialog(
            notifications = notifications,
            onAnswer = { ask, yes, minutesOverride ->
                viewModel.answerNotification(ask, yes, minutesOverride)
            },
            onDismiss = { showNotificationsDialog = false },
            onOpenAppStats = {
                showNotificationsDialog = false
                onNavigateToAppStats()
            }
        )
    }
}

// ── Screen tab row ────────────────────────────────────────────────────────────


@Composable
internal fun ScreenTabRow(
    screens: List<HabitScreen>,
    /** The grid's shimmer sweep + direction, mirrored onto the ghost squares. */
    shimmerSweep: (() -> Float)? = null,
    shimmerDirection: (() -> ShimmerDirection)? = null,
    activeIndex: Int,
    editMode: Boolean,
    hiddenScreenIds: Set<String>,
    onTabClick: (Int) -> Unit,
    /** Live reorder: move screen at [fromIndex] to [toIndex] (long-press drag). */
    onReorderScreen: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    /** Reports each tab's window-space bounds (for drag-hover screen switching). */
    onTabLayout: ((index: Int, bounds: Rect) -> Unit)? = null,
    /** Shared scroll state — hoisted so a held-habit drag can auto-scroll the row. */
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
    /** Reports the whole tab row's window-space bounds (edge auto-scroll zones). */
    onRowLayout: ((Rect) -> Unit)? = null
) {
    // ── Long-press drag-to-reorder (works in NORMAL mode) ─────────────────────
    // Window-space bounds of every chip (hidden blanks included), maintained
    // via each chip's onGloballyPositioned and used to resolve the drop target.
    val chipBounds = remember { mutableMapOf<Int, Rect>() }
    // ORIGINAL index of the chip currently lifted by a long-press drag; -1 = none.
    var dragTabIndex by remember { mutableIntStateOf(-1) }
    // Current drop slot as an INSERTION index into the list WITHOUT the lifted
    // chip (i.e. the position the gap is shown at). -1 = no drag active.
    var dropTarget by remember { mutableIntStateOf(-1) }
    // Finger position in window space — the ghost chip follows it.
    var dragPosition by remember { mutableStateOf(Offset.Zero) }
    // The scrollable Row's bounds in window space — used for edge auto-scroll
    // and to convert drag positions into the overlay's local coordinates.
    var rowRectInWindow by remember { mutableStateOf(Rect.Zero) }
    // Chip geometry is deterministic — hoisted so the floating ghost can reuse
    // the exact same size as the real chips.
    val chipShape = RoundedCornerShape(6.dp)
    val chipHeight =
        ((LocalConfiguration.current.screenWidthDp - 8) / GRID_COLUMNS - 4).dp
    val chipWidth = chipHeight * 1.1f
    // Box wrapper so the tiny scroll-direction arrowheads can float over the
    // row's ends without scrolling away with the content.
    Box(
        // No offset on this Box: ghostGlassSquares panels must tile EXACTLY
        // with their neighbours — a shifted panel double-paints the overlap
        // (grey seam line at top) and leaves the vacated strip unpainted
        // (black line at bottom).
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (shimmerSweep != null && shimmerDirection != null) {
                    Modifier.ghostGlassSquares(
                        shimmerSweep = shimmerSweep,
                        shimmerDirection = shimmerDirection
                    )
                } else {
                    Modifier
                }
            )
    ) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // Measured OUTSIDE horizontalScroll so its window origin stays
            // stable while the row scrolls (the drag gesture converts local
            // pointer coords to window coords against this rect).
            .onGloballyPositioned { coords ->
                val rect = Rect(coords.positionInWindow(), coords.size.toSize())
                rowRectInWindow = rect
                onRowLayout?.invoke(rect)
            }
            // Long-press anywhere on a chip lifts it into a drag; dragging
            // over neighbouring chips live-reorders them (normal mode — no
            // edit mode, no arrows). Attached BEFORE horizontalScroll so its
            // layout coordinates match the non-scrolling Row origin (window
            // position = rowRectInWindow.topLeft + local change.position);
            // the scroll gesture still wins if the finger moves before the
            // long-press fires, since it consumes the touch-slop first.
            .pointerInput(screens.size) {
                val edgeZone = 40.dp.toPx()
                val scrollSpeed = 6.dp.toPx()
                // Local position → window position (Row origin is stable).
                val toWindow: (Offset) -> Offset = { it + rowRectInWindow.topLeft }
                detectDragGesturesAfterLongPress(
                    onDragStart = { startOffset ->
                        val finger = toWindow(startOffset)
                        // Lift the chip whose centre-x is nearest the finger.
                        dragTabIndex = chipBounds.entries
                            .minByOrNull { abs(it.value.center.x - finger.x) }
                            ?.key ?: -1
                        // The gap starts exactly where the chip was lifted
                        // from (same insertion index in the reduced list).
                        dropTarget = dragTabIndex
                        dragPosition = finger
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        if (dragTabIndex < 0) return@detectDragGesturesAfterLongPress
                        val finger = toWindow(change.position)
                        dragPosition = finger
                        // Edge auto-scroll while dragging near the row's ends.
                        if (rowRectInWindow != Rect.Zero) {
                            when {
                                finger.x < rowRectInWindow.left + edgeZone ->
                                    scrollState.dispatchRawDelta(+scrollSpeed)
                                finger.x > rowRectInWindow.right - edgeZone ->
                                    scrollState.dispatchRawDelta(-scrollSpeed)
                            }
                        }
                        // GAP PREVIEW (no commit yet): the drop slot is how many
                        // other chips lie entirely left of the finger — i.e. an
                        // insertion index into the list without the lifted chip.
                        dropTarget = chipBounds.entries
                            .count { (idx, rect) -> idx != dragTabIndex && rect.center.x < finger.x }
                            .coerceIn(0, screens.size - 1)
                    },
                    onDragEnd = {
                        // Commit ONCE, only if the drop slot differs from the
                        // chip's original position.
                        if (dragTabIndex >= 0 && dropTarget != dragTabIndex) {
                            onReorderScreen(dragTabIndex, dropTarget)
                        }
                        dragTabIndex = -1
                        dropTarget = -1
                    },
                    onDragCancel = {
                        dragTabIndex = -1
                        dropTarget = -1
                    }
                )
            }
            .horizontalScroll(scrollState)
            .padding(horizontal = 6.dp, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        screens.forEachIndexed { index, screen ->
            val isActive = index == activeIndex
            val isHidden = screen.id in hiddenScreenIds
            // ── Gap preview for the active long-press drag ───────────────────
            // dropTarget is an insertion index in the list WITHOUT the lifted
            // chip; translate it to the original index the gap goes BEFORE.
            val gapBeforeOriginal = when {
                dragTabIndex < 0 -> -1
                dropTarget > dragTabIndex -> dropTarget + 1
                else -> dropTarget
            }
            if (index == gapBeforeOriginal) {
                // Empty slot where the chip would land — filled only on release.
                Box(
                    modifier = Modifier
                        .height(chipHeight)
                        .width(chipWidth)
                        .clip(chipShape)
                        .border(1.dp, Color(0xFFFFAA00).copy(alpha = 0.7f), chipShape)
                )
            }
            // The lifted chip is not rendered in the row — it floats under the
            // finger as a ghost overlay (added at the bottom of this composable).
            if (index == dragTabIndex) return@forEachIndexed
            // Hidden screens: show a small blank clickable area when not active and not in edit mode
            if (!isActive && isHidden && !editMode) {
                TextButton(
                    onClick = { onTabClick(index) },
                    colors = ButtonDefaults.textButtonColors(
                        containerColor = Color.Transparent,
                        contentColor = Color.Transparent
                    ),
                    modifier = Modifier
                        .height(32.dp)
                        .width(24.dp)
                        .onGloballyPositioned { coords ->
                            val rect = Rect(coords.positionInWindow(), coords.size.toSize())
                            chipBounds[index] = rect
                            onTabLayout?.invoke(index, rect)
                        },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                ) {
                    // Blank — no text, just a clickable area
                }
                return@forEachIndexed
            }
            val label = when {
                editMode && isActive -> "✎ ${screen.name}"
                isHidden && isActive -> screen.name  // show name when active even if hidden
                else -> screen.name
            }
            // Each screen name sits in its OWN glass rectangle (chip) — same
            // visual language as the old selection square, but the whole chip
            // is the hit target. The ACTIVE screen's chip carries the bright
            // steel gradient; inactive chips are faint translucent glass.
            // HEIGHT: exactly the ghost background square's size — a grid cell
            // (screen width / 8) minus 2×2.dp cell padding — so chip tops AND
            // bottoms line up with the background squares. A Box is used
            // instead of TextButton because Material3 silently inflates
            // buttons to the ~48 dp minimum-interactive size, pushing the
            // bottoms past the squares.
            // (chipShape / chipHeight / chipWidth are hoisted above — the
            // floating ghost overlay reuses the exact same geometry.)
            // Pick the largest font size (12sp → 8sp) whose two-line layout
            // fits the chip's inner width; falls back to 8sp + 2 lines.
            val textMeasurer = rememberTextMeasurer()
            val tabText = if (editMode && isHidden && !isActive) "👁‍🗨 ${screen.name}" else label
            val density = LocalDensity.current
            // Single line is strongly preferred: names of ≤7 letters NEVER
            // wrap; longer ones may fall back to two lines after the font
            // shrink has been exhausted (down to 7sp).
            val chipAllowsWrap = tabText.count { it.isLetter() } > 8
            val chipFontSize = remember(tabText, chipWidth, isActive, density, chipAllowsWrap) {
                val baseStyle = TextStyle(
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal
                )
                val maxWpx = with(density) { (chipWidth - 4.dp).roundToPx() }
                (12 downTo 7).firstOrNull { sp ->
                    val layout = textMeasurer.measure(
                        text = tabText,
                        style = baseStyle.copy(fontSize = sp.sp),
                        maxLines = if (chipAllowsWrap) 2 else 1,
                        overflow = TextOverflow.Clip,
                        softWrap = chipAllowsWrap,
                        constraints = Constraints(maxWidth = maxWpx)
                    )
                    !layout.hasVisualOverflow
                }?.sp ?: 7.sp
            }
            Box(
                modifier = Modifier
                    .height(chipHeight)
                    .width(chipWidth)
                    .clip(chipShape)
                    .then(
                        if (!isActive) {
                            Modifier.border(0.75.dp, Color.White.copy(alpha = 0.45f), chipShape)
                        } else {
                            Modifier
                        }
                    )
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() }
                    ) { onTabClick(index) }
                    .onGloballyPositioned { coords ->
                        val rect = Rect(coords.positionInWindow(), coords.size.toSize())
                        chipBounds[index] = rect
                        onTabLayout?.invoke(index, rect)
                    },
                contentAlignment = Alignment.Center
            ) {
                // Shared frosted-glass backdrop (static, faint lattice copy +
                // blur + white fog) — size-independent, so small and large
                // chips frost identically.
                FrostGlassLayer(
                    blurRadius = if (isActive) 10.dp else 3.dp,
                    fogAlpha = if (isActive) 0.55f else 0.12f,
                    fogShape = chipShape
                )
                Text(
                    text = tabText,
                    fontSize = chipFontSize,
                    lineHeight = chipFontSize * 1.1f,
                    maxLines = if (chipAllowsWrap) 2 else 1,
                    overflow = TextOverflow.Clip,
                    softWrap = chipAllowsWrap,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 2.dp),
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                    color = when {
                        isActive -> Color.White
                        editMode && isHidden -> Color(0xFF999999)
                        else -> Color(0xFFE2E2E2)
                    }
                )
            }
        }
        // Trailing gap when the drop slot is past the last chip.
        if (dragTabIndex >= 0 && dropTarget == screens.size - 1 && dragTabIndex != screens.size - 1) {
            Box(
                modifier = Modifier
                    .height(chipHeight)
                    .width(chipWidth)
                    .clip(chipShape)
                    .border(1.dp, Color(0xFFFFAA00).copy(alpha = 0.7f), chipShape)
            )
        }
    }
    // Minimal scroll affordance: a very faint arrowhead at whichever end can
    // still scroll, hinting the row continues in that direction. Non-clickable
    // and barely visible, so the row stays minimalist.
    if (scrollState.canScrollBackward) {
        Text(
            text = "‹",
            fontSize = 11.sp,
            color = Color(0x669AA6B2),
            modifier = Modifier.align(Alignment.CenterStart)
        )
    }
    if (scrollState.canScrollForward) {
        Text(
            text = "›",
            fontSize = 11.sp,
            color = Color(0x669AA6B2),
            modifier = Modifier.align(Alignment.CenterEnd)
        )
    }
    // Floating ghost of the lifted chip — follows the finger while the row
    // below shows only the gap preview; nothing commits until release.
    if (dragTabIndex in screens.indices) {
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (dragPosition.x - rowRectInWindow.left - chipWidth.toPx() / 2).roundToInt(),
                        (dragPosition.y - rowRectInWindow.top - chipHeight.toPx() / 2).roundToInt()
                    )
                }
                .height(chipHeight)
                .width(chipWidth)
                .clip(chipShape)
                .background(Color(0xCC202020))
                .border(1.25.dp, Color(0xFFFFAA00), chipShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = screens[dragTabIndex].name,
                fontSize = 10.sp,
                lineHeight = 10.sp * 1.1f,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                color = Color.White,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }
    }
    }
}

// ── Habit grid ────────────────────────────────────────────────────────────────

/**
 * The 8-column lazy grid. In edit mode, empty cells (placeholders) are shown as
 * clickable dashed cells. In normal mode they are invisible.
 */

// ── Edit-mode drag-to-reorder support ────────────────────────────────────────

/**
 * All mutable bookkeeping for an edit-mode drag-to-reorder gesture. Held in a
 * dedicated class (and consumed by Modifier.habitDragGesture /
 * computeDragDisplayHabits / DraggedHabitOverlay below) so the already-huge
 * HabitGridScreen composable stays under the JVM 64 KB method limit.
 */
internal class HabitDragState {
    /** The lifted habit; null while no drag is active. */
    var habit by mutableStateOf<Habit?>(null)
    /** Grid index the habit was lifted from (on [originScreen]). */
    var fromIndex by mutableIntStateOf(-1)
    /** Screen the drag started on — a drop elsewhere is a cross-screen move. */
    var originScreen by mutableIntStateOf(-1)
    /** Current landing cell (-1 = none: over the tab bar or just lifted). */
    var targetIndex by mutableIntStateOf(-1)
    /** Finger position in the grid Box's local coordinates (overlay follows). */
    var position by mutableStateOf(Offset.Zero)
    /** Size of one grid cell, for sizing the floating overlay. */
    var cellSize by mutableStateOf(IntSize.Zero)
    /** Screen-tab index currently hovered (-1 = none). */
    var hoverTab by mutableIntStateOf(-1)
    /** Pending dwell job that switches screens after TAB_DRAG_SWITCH_DWELL_MS. */
    var hoverJob: Job? = null
    /** Tab index → window-space bounds, reported by ScreenTabRow. */
    val tabBounds = mutableStateMapOf<Int, Rect>()
    /** The grid Box's origin in window coordinates (pointerInput is Box-local). */
    var gridBoxOriginInWindow by mutableStateOf(Offset.Zero)
    /** The lazy grid's origin in window coordinates (cell hit-testing). */
    var gridOriginInWindow by mutableStateOf(Offset.Zero)
    /** The screen-tab row's window bounds (edge auto-scroll while dragging). */
    var tabRowBoundsInWindow by mutableStateOf(Rect.Zero)
    /** Active tab-row edge auto-scroll direction (-1 left, +1 right, 0 none). */
    var tabScrollDir by mutableIntStateOf(0)
    /** Pending tab-row edge auto-scroll job. */
    var tabScrollJob: Job? = null

    val isActive: Boolean get() = habit != null

    fun reset() {
        hoverJob?.cancel()
        hoverJob = null
        tabScrollJob?.cancel()
        tabScrollJob = null
        tabScrollDir = 0
        habit = null
        fromIndex = -1
        originScreen = -1
        targetIndex = -1
        hoverTab = -1
    }
}

/**
 * The list the grid renders: during an active drag it applies the live shift
 * preview (displaced habits slide right; the vacated source cell and the
 * landing cell stay empty for the floating overlay), otherwise the real
 * habits. Pure function of its inputs so it only recomputes when needed.
 */


internal fun computeDragDisplayHabits(
    habits: List<Habit>,
    drag: HabitDragState,
    activeScreenIndex: Int
): List<Habit> {
    val lifted = drag.habit ?: return habits
    val toIdx = drag.targetIndex
    if (toIdx < 0) return habits
    val names = habits.map { it.name }
    val previewNames = if (drag.originScreen == activeScreenIndex) {
        vacateMovePreview(names, drag.fromIndex, toIdx)
    } else {
        vacateInsertPreview(names, toIdx)
    }
    val byName = habits.associateBy { it.name }
    return previewNames.map { name ->
        if (name.isEmpty()) Habit("") else byName[name] ?: Habit(name)
    }
}

/**
 * Edit-mode drag-to-reorder gesture. Long-press lifts a habit; dragging over
 * cells updates the live preview; hovering a screen tab for
 * TAB_DRAG_SWITCH_DWELL_MS switches screens mid-drag; releasing commits
 * (same screen → onCommitMove, other screen → onCommitCrossScreen). A
 * cancelled or missed drop reverts everything.
 */


internal fun Modifier.habitDragGesture(
    state: HabitDragState,
    gridState: LazyGridState,
    habits: State<List<Habit>>,
    activeScreen: State<Int>,
    screenCount: State<Int>,
    scope: kotlinx.coroutines.CoroutineScope,
    onSwitchScreen: (Int) -> Unit,
    onBeginDrag: (Int) -> Unit,
    onCommitMove: (Int, Int) -> Unit,
    onCommitCrossScreen: (String, Int, Int) -> Unit,
    /** The screen-tab row's scroll state (edge auto-scroll mid-drag). */
    tabScroll: androidx.compose.foundation.ScrollState
): Modifier = onGloballyPositioned { coords ->
    state.gridBoxOriginInWindow = coords.positionInWindow()
}.pointerInput(Unit) {
    detectDragGesturesAfterLongPress(
        onDragStart = { start ->
            val posInWindow = start + state.gridBoxOriginInWindow
            val index = gridCellIndexAt(gridState, posInWindow - state.gridOriginInWindow)
            val habit = habits.value.getOrNull(index)
            if (habit != null && habit.name.isNotEmpty()) {
                state.habit = habit
                state.fromIndex = index
                state.originScreen = activeScreen.value
                state.targetIndex = index
                state.hoverTab = -1
                state.position = start
                state.cellSize = gridState.layoutInfo
                    .visibleItemsInfo.firstOrNull()?.size ?: IntSize.Zero
                onBeginDrag(index)
            }
        },
        onDrag = { change, _ ->
            change.consume()
            if (state.habit == null) return@detectDragGesturesAfterLongPress
            state.position = change.position
            val posInWindow = change.position + state.gridBoxOriginInWindow
            // Hovering a screen tab? Dwell there to switch screens.
            val hoveredTab = state.tabBounds.entries.firstOrNull {
                it.key < screenCount.value &&
                    it.value.contains(posInWindow)
            }?.key ?: -1
            if (hoveredTab != state.hoverTab) {
                state.hoverTab = hoveredTab
                state.hoverJob?.cancel()
                if (hoveredTab >= 0 && hoveredTab != activeScreen.value) {
                    state.hoverJob = scope.launch {
                        delay(TAB_DRAG_SWITCH_DWELL_MS)
                        if (state.hoverTab == hoveredTab && state.habit != null &&
                            hoveredTab != activeScreen.value
                        ) {
                            // Clear the preview; the new screen's habit list
                            // arrives (from cache) and the preview resumes
                            // once the finger moves.
                            state.targetIndex = -1
                            onSwitchScreen(hoveredTab)
                        }
                    }
                }
            }
            val row = state.tabRowBoundsInWindow
            val inTabBand = row != Rect.Zero &&
                posInWindow.y >= row.top && posInWindow.y <= row.bottom
            if (inTabBand) {
                // Auto-scroll the tab row when the finger parks at its far
                // left/right edge, so off-screen tabs can be reached mid-drag.
                val edge = 56f
                val dir = when {
                    posInWindow.x <= row.left + edge -> -1
                    posInWindow.x >= row.right - edge -> 1
                    else -> 0
                }
                if (dir != state.tabScrollDir) {
                    state.tabScrollDir = dir
                    state.tabScrollJob?.cancel()
                    if (dir != 0) {
                        state.tabScrollJob = scope.launch {
                            while (true) {
                                val next = (tabScroll.value + dir * 14).coerceIn(0, tabScroll.maxValue)
                                if (next == tabScroll.value) break
                                tabScroll.scrollTo(next)
                                delay(16)
                            }
                        }
                    }
                }
                // Over the tab bar — shifted habits revert home.
                state.targetIndex = -1
                return@detectDragGesturesAfterLongPress
            }
            if (state.tabScrollDir != 0) {
                state.tabScrollDir = 0
                state.tabScrollJob?.cancel()
            }
            // Only hit-test cells while the finger is over the grid area —
            // the nearest-cell fallback would otherwise grab top-row cells
            // while hovering the header above the grid.
            if (posInWindow.y < state.gridBoxOriginInWindow.y) {
                state.targetIndex = -1
                return@detectDragGesturesAfterLongPress
            }
            val index = gridCellIndexAt(gridState, posInWindow - state.gridOriginInWindow)
            if (index >= 0) state.targetIndex = index
        },
        onDragEnd = {
            val habit = state.habit
            val fromIdx = state.fromIndex
            val toIdx = state.targetIndex
            val originScreen = state.originScreen
            state.reset()
            if (habit != null && toIdx >= 0) {
                if (activeScreen.value == originScreen) {
                    onCommitMove(fromIdx, toIdx)
                } else {
                    onCommitCrossScreen(habit.name, activeScreen.value, toIdx)
                }
            } else if (habit != null && originScreen >= 0 &&
                originScreen != activeScreen.value
            ) {
                // Dropped on the tab bar after crossing screens —
                // revert: jump back to the drag's origin screen.
                onSwitchScreen(originScreen)
            }
        },
        onDragCancel = {
            val originScreen = state.originScreen
            state.reset()
            if (originScreen >= 0 && originScreen != activeScreen.value) {
                onSwitchScreen(originScreen)
            }
        }
    )
}

/**
 * The lifted habit floating under the finger during an edit-mode drag. Box
 * children aren't clipped, so it also draws over the screen tab bar while its
 * vacated landing cell pulses cyan in the grid below.
 */


@Composable
internal fun DraggedHabitOverlay(
    state: HabitDragState,
    customIconOverrides: Map<String, String>,
    aiIconRepo: AiIconRepository?
) {
    val habit = state.habit ?: return
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .offset(
                x = with(density) { (state.position.x - state.cellSize.width / 2f).toDp() },
                y = with(density) { (state.position.y - state.cellSize.height / 2f).toDp() }
            )
            .size(
                width = with(density) { state.cellSize.width.toDp() },
                height = with(density) { state.cellSize.height.toDp() }
            )
            .graphicsLayer {
                scaleX = 1.15f
                scaleY = 1.15f
                alpha = 0.92f
            }
    ) {
        HabitButton(
            habit = habit,
            onClick = {},
            onLongClick = {},
            editMode = true,
            isSelected = true,
            customIconOverrides = customIconOverrides,
            aiIconRepo = aiIconRepo,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Maps a point (relative to the lazy grid's origin) to a grid cell index
 * using the grid's layout info. Falls back to the nearest visible cell so
 * the drag preview keeps updating while the finger travels between cells.
 */


internal fun gridCellIndexAt(gridState: LazyGridState, positionInGrid: Offset): Int {
    val visible = gridState.layoutInfo.visibleItemsInfo
    if (visible.isEmpty()) return -1
    // Exact containment first.
    visible.forEach { item ->
        val dx = positionInGrid.x - item.offset.x
        val dy = positionInGrid.y - item.offset.y
        if (dx >= 0f && dy >= 0f && dx < item.size.width && dy < item.size.height) {
            return item.index
        }
    }
    // Between cells / past the last row: nearest cell by center distance.
    var bestIndex = -1
    var bestDistance = Float.MAX_VALUE
    visible.forEach { item ->
        val cx = item.offset.x + item.size.width / 2f
        val cy = item.offset.y + item.size.height / 2f
        val ddx = positionInGrid.x - cx
        val ddy = positionInGrid.y - cy
        val d = ddx * ddx + ddy * ddy
        if (d < bestDistance) {
            bestDistance = d
            bestIndex = item.index
        }
    }
    return bestIndex
}


@Composable
internal fun HabitGrid(
    habits: List<Habit>,
    editMode: Boolean,
    graphMode: Boolean = false,
    /** Habit name whose cell should pulse (e.g. after a search-result jump). */
    highlightedHabit: String? = null,
    graphSelectedHabits: Set<String> = emptySet(),
    selectedEditIndex: Int,
    movePendingSourceIndex: Int = -1,
    /** Grid index of the live drag-and-drop landing cell (-1 = none). */
    dragTargetIndex: Int = -1,
    /** Shared grid state — the drag gesture hit-tests cells via its layout info. */
    gridState: LazyGridState = rememberLazyGridState(),
    /** Reports the lazy grid's origin in window coordinates (drag hit-testing). */
    onGridLayout: ((Offset) -> Unit)? = null,
    customIconOverrides: Map<String, String> = emptyMap(),
    /** Map of habit name → icon size scale (×100; 100 = default 20 dp). */
    habitIconScales: Map<String, Int> = emptyMap(),
    disabledHabits: Set<String> = emptySet(),
    aiIconRepo: AiIconRepository? = null,
    /** Habits with an AI icon generation in flight (tile shows a spinner). */
    aiIconPendingHabits: Set<String> = emptySet(),
    garminHabitLinks: Map<String, String> = emptyMap(),
    appLinks: Map<String, String> = emptyMap(),
    habitAppAssociations: Map<String, List<String>> = emptyMap(),
    /** Meal habits (camera/details long-press actions, meal dialog on tap). */
    mealHabits: Set<String> = emptySet(),
    /** Weights-type habits (weights input dialog on tap, 🏋️ corner badge). */
    weightsHabits: Set<String> = emptySet(),
    /** Sleep-suite habits (sleep/wake dialog on tap, 😴 corner badge). */
    sleepHabits: Set<String> = emptySet(),
    /** Pill-log habits (count-coded dosing dialog on tap, 💊 corner badge). */
    pillLogHabits: Set<String> = emptySet(),
    /** Injury-episode habits (episode dialog on tap, 🤕 corner badge). */
    episodeHabits: Set<String> = emptySet(),
    /** Illness-episode habits (Sick variant, 🤒 corner badge). */
    sickEpisodeHabits: Set<String> = emptySet(),
    /** Water-type habits (daily ml goal, 💧 corner badge). */
    waterHabits: Set<String> = emptySet(),
    /** Blood-test habits (lab-item dialog on tap, 🩸 corner badge). */
    bloodTestHabits: Set<String> = emptySet(),
    /** Media-tracking habits (🎧 corner badge). */
    mediaHabits: Set<String> = emptySet(),
    /** Environment-linked habits (🌍 corner badge). */
    environmentHabitMetrics: Map<String, String> = emptyMap(),
    /** Phone-usage habits (📱 corner badge). */
    phoneUsageHabitMetrics: Map<String, String> = emptyMap(),
    /** GitHub-linked habits (🐙 corner badge). */
    githubRepoUrls: Map<String, String> = emptyMap(),
    /** Habits marked as the "⚡ Combo input" type (batch-input launchers). */
    comboInputHabits: Set<String> = emptySet(),
    /** Movie-bridge-linked habits (auto-filled from the tail_bridge watcher). */
    bridgeMovieHabits: Set<String> = emptySet(),
    /** Map of habit name → chess.com time control for chess.com-linked habits. */
    chessComHabitLinks: Map<String, String> = emptyMap(),
    /** Map of habit name → configured long-press action string. */
    habitLongPressActions: Map<String, String> = emptyMap(),
    /** Map of habit name → URL opened on long-press (LONG_PRESS_URL action). */
    habitLongPressUrls: Map<String, String> = emptyMap(),
    onHabitClick: (Habit, Int) -> Unit,
    onHabitLongClick: (Habit) -> Unit,
    onPlaceholderClick: (Int) -> Unit,
    /** Current idle-shimmer sweep progress (0..1); null disables the shimmer. */
    shimmerSweep: (() -> Float)? = null,
    /** Current idle-shimmer direction; null disables the shimmer. */
    shimmerDirection: (() -> ShimmerDirection)? = null
) {
    // Build the list of nullable items (null = placeholder), padded to WHOLE
    // rows: the full 8×11 sheet (TOTAL_CELLS) is the minimum, and a list that
    // outgrows it (a flat order with 88+ habits) rounds up to the next row
    // instead of ending in a ragged partial one.
    // Habits with an empty name are embedded placeholders (moved to another screen) —
    // treat them as null so the grid renders a placeholder cell in their position.
    val cells: List<Habit?> = buildList {
        habits.forEach { habit -> add(if (habit.name.isEmpty()) null else habit) }
        repeat(gridCellCount(habits.size) - habits.size) { add(null) }
    }

    // Publish the real occupancy to the shared ghost-scene state so the
    // shimmer lizard's perching solver (LizardPerch.kt) knows which cells
    // are solid habit squares (surfaces to stand on / hang from / climb)
    // and which are empty (where its footprint must fit).
    androidx.compose.runtime.SideEffect {
        GhostSceneState.publish(
            buildSet {
                cells.forEachIndexed { i, h -> if (h != null) add(i) }
            }
        )
    }

    val isMovePending = movePendingSourceIndex >= 0

    LazyVerticalGrid(
        columns = GridCells.Fixed(GRID_COLUMNS),
        state = gridState,
        modifier = Modifier
            .fillMaxSize()
            // Ghost squares continue behind the grid itself, fading out over
            // the first rows and fading back in over the last rows (toward the
            // advice banner). Only visible through empty cells / gaps.
            .then(
                if (shimmerSweep != null && shimmerDirection != null) {
                    Modifier.ghostGlassSquares(
                        shimmerSweep = shimmerSweep,
                        shimmerDirection = shimmerDirection,
                        isGridAnchor = true
                    )
                } else {
                    Modifier
                }
            )
            .padding(4.dp)
            .onGloballyPositioned { coords ->
                onGridLayout?.invoke(coords.positionInWindow())
            }
    ) {
        itemsIndexed(cells) { index, habit ->
            // This cell's shimmer alpha. The sweep progress and direction
            // are both read inside the draw lambda, so a direction change
            // between the forward and return legs only invalidates draw.
            val cellShimmer: (() -> Float)? = shimmerSweep?.let { sweep ->
                shimmerDirection?.let { direction ->
                    val row = index / GRID_COLUMNS
                    val col = index % GRID_COLUMNS
                    { idleShimmerAlpha(sweep(), direction().u(row, col)) }
                }
            }
            if (habit != null) {
                val isEditSelected = editMode && index == selectedEditIndex
                val isGraphSelected = graphMode && habit.name in graphSelectedHabits
                val isMovePendingSource = editMode && index == movePendingSourceIndex
                if (isAppLink(habit.name)) {
                    // App link cell — render with AppLinkButton
                    AppLinkButton(
                        appLinkKey = habit.name,
                        label = appLinks[habit.name] ?: "",
                        onClick = { onHabitClick(habit, index) },
                        // No cell-level long-press in edit mode — the grid's
                        // long-press-drag gesture must always win.
                        onLongClick = if (editMode) null else {
                            { onHabitLongClick(habit) }
                        },
                        modifier = Modifier.padding(2.dp),
                        editMode = editMode,
                        isSelected = isEditSelected,
                        isMovePendingSource = isMovePendingSource,
                        isMovePendingTarget = isMovePending && !isMovePendingSource && editMode,
                        shimmerAlpha = cellShimmer
                    )
                } else {
                    // Effective long-press action — mirrors the grid's long-press handler:
                    // a URL action without a configured URL falls back to the app behaviour.
                    val longPressUrl = habitLongPressUrls[habit.name]
                    val effectiveAction = com.example.tail.data.effectiveLongPressAction(
                        habitLongPressActions[habit.name]
                    ).let { effective ->
                        if (effective == com.example.tail.data.LONG_PRESS_URL && longPressUrl.isNullOrBlank())
                            com.example.tail.data.LONG_PRESS_APP else effective
                    }
                    // Tiny corner badge for special (integration-linked) habits
                    val isSickHabit = habit.name in sickEpisodeHabits ||
                        habit.name.equals("Sick", ignoreCase = true)
                    val specialBadge = when {
                        habit.name in bridgeMovieHabits -> HabitSpecialBadge.MOVIE
                        habit.name in mealHabits -> HabitSpecialBadge.MEAL
                        habit.name in garminHabitLinks -> HabitSpecialBadge.GARMIN
                        habit.name in chessComHabitLinks -> HabitSpecialBadge.CHESS
                        habit.name in weightsHabits -> HabitSpecialBadge.WEIGHTS
                        habit.name in sleepHabits -> HabitSpecialBadge.SLEEP
                        habit.name in pillLogHabits -> HabitSpecialBadge.PILL
                        isSickHabit -> HabitSpecialBadge.SICK
                        habit.name in episodeHabits -> HabitSpecialBadge.INJURY
                        habit.name in waterHabits -> HabitSpecialBadge.WATER
                        habit.name in bloodTestHabits -> HabitSpecialBadge.BLOOD
                        habit.name in mediaHabits -> HabitSpecialBadge.MEDIA
                        habit.name in environmentHabitMetrics -> HabitSpecialBadge.ENVIRONMENT
                        habit.name in phoneUsageHabitMetrics -> HabitSpecialBadge.PHONE
                        habit.name in githubRepoUrls -> HabitSpecialBadge.GITHUB
                        else -> null
                    }
                    HabitButton(
                        habit = habit,
                        onClick = { onHabitClick(habit, index) },
                        // No cell-level long-press in edit mode — the grid's
                        // long-press-drag gesture must always win.
                        onLongClick = if (editMode) null else {
                            { onHabitLongClick(habit) }
                        },
                        modifier = Modifier.padding(2.dp),
                        editMode = editMode,
                        isHighlighted = habit.name == highlightedHabit,
                        isSelected = isEditSelected || isGraphSelected,
                        isMovePendingSource = isMovePendingSource,
                        isMovePendingTarget = isMovePending && !isMovePendingSource && editMode,
                        customIconOverrides = customIconOverrides,
                        iconScalePercent = habitIconScales[habit.name] ?: 100,
                        graphMode = graphMode,
                        isGraphSelected = isGraphSelected,
                        isDisabled = habit.name in disabledHabits,
                        isAiIconGenerating = habit.name in aiIconPendingHabits,
                        aiIconRepo = aiIconRepo,
                        garminHabitLinks = garminHabitLinks,
                        hasAppAssociation = effectiveAction == com.example.tail.data.LONG_PRESS_APP &&
                            habit.name in habitAppAssociations,
                        hasLongPressUrl = effectiveAction == com.example.tail.data.LONG_PRESS_URL,
                        specialBadge = specialBadge,
                        isComboInput = habit.name in comboInputHabits,
                        shimmerAlpha = cellShimmer
                    )
                }
            } else if (editMode) {
                // In edit mode, placeholders are selectable cells
                PlaceholderCell(
                    isSelected = index == selectedEditIndex,
                    isMovePendingTarget = isMovePending || index == dragTargetIndex,
                    onClick = { onPlaceholderClick(index) },
                    modifier = Modifier.padding(2.dp)
                )
            } else {
                Box(modifier = Modifier.aspectRatio(1f))
            }
        }
    }
}

/**
 * A placeholder cell shown in edit mode. Tapping selects it (orange highlight).
 * When [isMovePendingTarget] is true the cell pulses cyan to invite a drop.
 */


@Composable
internal fun PlaceholderCell(
    isSelected: Boolean,
    isMovePendingTarget: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor = when {
        isSelected -> Color(0xFF3A2000)
        isMovePendingTarget -> Color(0xFF003A3A)
        else -> Color(0xFF0D0D0D)
    }
    val textColor = when {
        isSelected -> Color(0xFFFFAA00)
        isMovePendingTarget -> Color(0xFF44FFFF)
        else -> Color(0xFF2A2A2A)
    }
    val text = when {
        isSelected -> "+"
        isMovePendingTarget -> "→"
        else -> "·"
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .background(color = bgColor, shape = RoundedCornerShape(4.dp))
            .then(
                if (isMovePendingTarget) Modifier.border(1.dp, Color(0xFF44FFFF), RoundedCornerShape(4.dp))
                else Modifier
            )
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = if (isSelected || isMovePendingTarget) 18.sp else 12.sp,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Edit-mode control section shown when an app link cell is selected.
 * Extracted from [EditModeControlBar] to keep the parent composable under the
 * JVM method-size limit.
 */


@Composable
internal fun AppLinkEditSection(
    selectedHabitName: String,
    onDeleteHabit: (String) -> Unit
) {

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "🔗 ${appLinkPackageName(selectedHabitName) ?: selectedHabitName}",
            color = Color(0xFF66CCFF),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        Button(
            onClick = { onDeleteHabit(selectedHabitName) },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A1A00)),
            modifier = Modifier.height(32.dp)
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = "Remove app link",
                tint = Color(0xFFFF6644),
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text("Remove", fontSize = 11.sp, color = Color(0xFFFF6644))
        }
    }
    // (Reordering moved to long-press-drag — drag the app link up to the
    // screen tab bar to move it between screens.)
}

/**
 * A single row showing an associated app in the edit-mode app association list.
 * Shows the app icon, label, and up/down/remove controls for reordering.
 */
/**
 * "Use Widget" section for a habit in edit mode.
 *
 * When enabled, the user picks a trigger app. Whenever that app is in the
 * foreground, the floating bubble widget appears over it; when the app is
 * left, the bubble disappears.
 */
