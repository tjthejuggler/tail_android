package com.example.tail.ui.map

import android.app.Activity
import android.content.pm.ActivityInfo
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.tail.data.DayStats
import com.example.tail.data.location.SecondaryLocation
import com.example.tail.ui.viewmodel.addIgnoredCountryName
import com.example.tail.ui.viewmodel.addManualSecondaryLocation
import com.example.tail.ui.viewmodel.getAllSecondaryLocations
import com.example.tail.ui.viewmodel.getAllStoredLabels
import com.example.tail.ui.viewmodel.getAllStoredLocations
import com.example.tail.ui.viewmodel.getCoordsForDate
import com.example.tail.ui.viewmodel.getIgnoredCountryNames
import com.example.tail.ui.viewmodel.getSecondaryLocationsForDate
import com.example.tail.ui.viewmodel.removeIgnoredCountryName
import com.example.tail.ui.viewmodel.removeLocationForDate
import com.example.tail.ui.viewmodel.removeSecondaryLocation
import com.example.tail.ui.viewmodel.savePreferredAutoCandidateIndex
import com.example.tail.ui.viewmodel.setCoordsForDate
import com.example.tail.ui.viewmodel.setLocationForDate
import com.example.tail.ui.viewmodel.updateSecondaryLocationTime
import com.example.tail.ui.common.BorderBlue
import com.example.tail.ui.common.BorderGlass
import com.example.tail.ui.common.BorderGreen
import com.example.tail.ui.common.BorderOrange
import com.example.tail.ui.common.BorderPink
import com.example.tail.ui.common.BorderRed
import com.example.tail.ui.common.BorderYellow
import com.example.tail.ui.common.RepeatIconButton
import com.example.tail.ui.common.TimeWheelPicker
import com.example.tail.ui.loading.HabitLoadingSpinner
import com.example.tail.ui.map.CountryFacts
import com.example.tail.ui.map.DayClock
import com.example.tail.ui.map.MapDetailData
import com.example.tail.ui.map.WorldLandData
import com.example.tail.ui.settings.MapSettingsDialog
import com.example.tail.ui.viewmodel.HabitViewModel
import com.example.tail.ui.viewmodel.buildCountryTimeline
import com.example.tail.ui.viewmodel.fetchLocationCandidates
import com.example.tail.ui.viewmodel.getAllStoredCoordsParsed
import com.example.tail.ui.viewmodel.getAssumedLocationForDate
import com.example.tail.ui.viewmodel.getDayHabitBreakdown
import com.example.tail.ui.viewmodel.getDayStats
import com.example.tail.ui.viewmodel.getDayStatsLight
import com.example.tail.ui.viewmodel.getLocationLabelForDate
import com.example.tail.ui.viewmodel.getMonthlyAveragesBulk
import com.example.tail.ui.viewmodel.navigateToDate
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.tail.ui.theme.tailPanel

/** 4-tuple helper for the LaunchedEffect that loads map data in one pass. */
private data class Result4<A, B, C, D>(
    val first: A, val second: B, val third: C, val fourth: D
)

// Display formatting for the map screen.
private val MAP_DATE_FMT = DateTimeFormatter.ofPattern("yyyy, MMM dd, EEE")

/**
 * Fuzzy location-label comparison: two labels are considered the "same place"
 * if their last two comma-separated parts match (e.g. "Dublin, County Dublin,
 * Leinster, Ireland" ≈ "Dublin, Ireland" because both end with "Dublin, Ireland").
 * Returns true when the labels refer to the same place.
 */
private fun isSameLocationLabel(a: String?, b: String?): Boolean {
    if (a == null || b == null) return a == b
    val partsA = a.split(",").map { it.trim() }
    val partsB = b.split(",").map { it.trim() }
    val lastTwoA = partsA.takeLast(2).joinToString(", ")
    val lastTwoB = partsB.takeLast(2).joinToString(", ")
    return lastTwoA == lastTwoB
}

// Available playback speeds in days/sec. -1f represents "Auto" mode.
private val PLAY_SPEEDS = listOf(0.5f, 1f, 2f, 5f, 15f, 30f, 60f, 120f, -1f)
private const val DEFAULT_SPEED_INDEX = 8  // Auto

/**
 * Maximum allowed marker travel speed, expressed as a fraction of the map's
 * width per second. At 0.6 the little man can cross 60% of the map width
 * (≈ continent-spanning) per second — fast enough to feel snappy but slow
 * enough to never visually teleport. The playback loop will *wait* longer
 * than the nominal day-tick when the marker needs more time to arrive.
 */
private const val MAX_MARKER_SPEED_FRAC_PER_SEC = 0.6f

/**
 * Floor for how short a single-day animation can be. Even short hops get at
 * least this much animation time so they don't snap visibly.
 */
private const val MIN_MARKER_ANIM_MS = 60L

/**
 * Returns the animation duration (ms) needed to traverse [distancePx] without
 * exceeding [MAX_MARKER_SPEED_FRAC_PER_SEC] of [mapWidthPx] per second.
 * Returns 0 when [mapWidthPx] is 0 (map not measured yet).
 */
private fun requiredAnimMs(distancePx: Float, mapWidthPx: Float): Long {
    if (mapWidthPx <= 0f) return 0L
    val maxPxPerSec = MAX_MARKER_SPEED_FRAC_PER_SEC * mapWidthPx
    if (maxPxPerSec <= 0f) return 0L
    return ((distancePx / maxPxPerSec) * 1000f).toLong()
}

/**
 * Full-screen world-map "where I was" timeline screen.
 *
 * • Forces landscape orientation while visible.
 * • Shows continent outlines via [WorldMapBackground].
 * • Plots a marker for each day with known coords; the *currently selected*
 *   day's marker is highlighted and animates as the user drags / plays the
 *   timeline.
 * • Side panel shows simple stats for the selected day (habits done, points,
 *   streak) and the location label.
 * • Selected date is shared with the main grid via the same [HabitViewModel],
 *   so navigating in/out preserves the day in both directions.
 */
@Composable
fun MapScreen(
    viewModel: HabitViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToStats: () -> Unit = {},
    enteredByRotation: Boolean = false
) {
    // ── Force landscape + immersive while this screen is visible ────────────
    //
    // OWNERSHIP (2026-12-05): this effect is the SINGLE owner of the system
    // bars' visibility and of the window animation style while the map is on
    // screen. It hides the bars on entry and shows them on dispose; nothing
    // else (grid, activity) may call show()/hide() or touch windowAnimations
    // — a second writer is what made the return trip racy for weeks.
    //
    // HOW THE BUG IS PREVENTED (not "timed around"):
    // Compose's WindowInsetsHolder DROPS every plain onApplyWindowInsets while
    // a system-bar animation is running and only commits the final value from
    // onEnd — and only when that animation's durationMillis > 0. If a bar
    // animation is cancelled mid-flight (by the rotation landing, by a second
    // show(), by a relayout), the holder is left frozen on its last mid-frame:
    // landscape insets (top=206, right=42) applied to a portrait window, i.e.
    // the "top too high / grid shifted left" bug. Three racing show() calls
    // (here, in HabitGridScreen, in MainActivity's watchdog) plus two
    // orientation writes made which frame won a coin toss — hence
    // "sometimes it happens, sometimes not".
    //
    // The deterministic fix is to make the hide/show transitions NOT animate
    // at all for the lifetime of this screen: `windowAnimations = 0` makes
    // WindowInsetsController apply the visibility change immediately, so
    // there is no runningAnimation window in which a dispatch can be dropped
    // and no onEnd whose duration can come back as 0. Insets therefore always
    // reflect the real, current geometry, on entry AND on exit.
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val activity = context as? Activity
        val previousOrientation = activity?.requestedOrientation
        val window = activity?.window
        // Disable window animations for the lifetime of this screen so the
        // immersive enter/exit and the bar show/hide are applied without a
        // WindowInsetsAnimation (restored verbatim on dispose).
        val previousWindowAnimations = window?.attributes?.windowAnimations
        window?.let {
            it.attributes = it.attributes.apply { windowAnimations = 0 }
        }
        // Button entry: pinned to landscape however the phone is held. Entry
        // by ROTATING the phone on the grid: follow the sensor (the phone is
        // already sideways), so turning back to portrait really changes the
        // configuration and the effect below pops the map (returning to the
        // grid that was showing). previousOrientation is the grid's own
        // UNSPECIFIED, so the dispose() restore below is a no-op for it.
        activity?.requestedOrientation = if (enteredByRotation) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }

        // ── Immersive mode: hide status bar, navigation bar, and clock ──
        val insetsController = window?.let { WindowInsetsControllerCompat(it, it.decorView) }
        insetsController?.hide(WindowInsetsCompat.Type.systemBars())
        insetsController?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        onDispose {
            insetsController?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            if (activity != null && previousOrientation != null) {
                activity.requestedOrientation = previousOrientation
            }
            // Bars are restored SYNCHRONOUSLY: with windowAnimations == 0 the
            // show() applies without an animation callback, so Compose never
            // enters the "runningAnimation" state and cannot freeze on a
            // mid-animation frame. No postDelayed, no settle window.
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
            // Restore the theme's window animation style now that the
            // non-animated show() above has been issued.
            window?.let {
                val attr = it.attributes
                attr.windowAnimations = previousWindowAnimations ?: 0
                it.attributes = attr
            }
        }
    }

    // Wrap back navigation so we always sync the selected date to the grid
    // before popping the back stack. Also intercept the system back gesture.
    // ONE exit per map. The map stays composed for the pop's exit transition,
    // and its dispose() restores the sensor orientation — so a phone that is
    // physically portrait rotates the window WHILE the map is still on screen.
    // That made the rotate-to-leave effect below fire a second popBackStack
    // after a back press, which popped the GRID too and left a blank app
    // (2026-12-24). Any trigger after the first is ignored.
    var leaving by remember { mutableStateOf(false) }
    val handleBack: () -> Unit = leave@{
        if (leaving) return@leave
        leaving = true
        viewModel.navigateToDate(viewModel.selectedDate.value)
        onNavigateBack()
    }
    BackHandler(onBack = handleBack)

    // Rotate-to-leave: only for a map that was opened by rotating the phone
    // to landscape. That map follows the SENSOR (no orientation lock), so
    // turning back to portrait really changes the configuration and this
    // leaves the same way a back press does. SENSOR_LANDSCAPE would NOT do:
    // it pins the screen to landscape however the phone is held.
    // Not on the very first frame (the landscape we entered with), and never
    // for button entry.
    val isPortrait = LocalConfiguration.current.orientation ==
        Configuration.ORIENTATION_PORTRAIT
    var mapHasDrawn by remember { mutableStateOf(false) }
    LaunchedEffect(enteredByRotation, isPortrait) {
        if (!enteredByRotation) return@LaunchedEffect
        if (!mapHasDrawn) {
            mapHasDrawn = true
            return@LaunchedEffect
        }
        if (isPortrait) handleBack()
    }
    // Leaving by rotation: don't draw a portrait map under the pop.
    if (enteredByRotation && mapHasDrawn && isPortrait) {
        // Leaving by rotation: plain black (as the map is) instead of a
        // portrait map, and never the window's light background.
        Box(Modifier.background(Color.Black).fillMaxSize(1f))
        return
    }

    val selectedDate by viewModel.selectedDate.collectAsState()
    val settings by viewModel.settings.collectAsState()

    // ── Snapshot ALL day-coords ONCE on entry, OFF the main thread.
    // Reading SharedPrefs + parsing thousands of JSON entries on the UI thread
    // would freeze for many seconds and trigger an ANR (the Compose `remember`
    // block runs on the composition thread, but the JSON parse work is heavy
    // enough to lock the frame). We do it in a LaunchedEffect via withContext.
    var coordsByDate by remember { mutableStateOf<Map<LocalDate, Pair<Double, Double>>>(emptyMap()) }
    var dataLoaded by remember { mutableStateOf(false) }
    // "The Orrery" reads the ViewModel's canonical loading-metrics StateFlow —
    // the exact same source the habit grid collects (cache-seeded so the very
    // first frame already shows likely-correct tiers, refined once the DB
    // loads, and refreshed whenever habits change).
    // Recomputing independently here used to race the DB catch-up sync and
    // could latch a stale, lower tier (a pink layer where the grid showed
    // yellow); collecting the flow keeps both screens identical and
    // self-correcting.
    val loadingMetrics by viewModel.loadingMetrics.collectAsState()
    // Sorted (date, country) timeline → enables O(N) "countries up to date X"
    // scans without touching SharedPrefs on every slider tick. Re-loaded only
    // when the user adds/edits a location (locationDataVersion bumps).
    var countryTimeline by remember { mutableStateOf<List<Pair<LocalDate, String>>>(emptyList()) }
    // Per-date accent colours — each dot is locked to the colour of the day it
    // represents, so dots don't all shift when the current day changes.
    var dotColorsByDate by remember { mutableStateOf<Map<LocalDate, Color?>>(emptyMap()) }
    // Secondary locations per date — logged each time the app is opened.
    var secondaryByDate by remember { mutableStateOf<Map<LocalDate, List<SecondaryLocation>>>(emptyMap()) }
    val locationVersion by viewModel.locationDataVersion.collectAsState()
    LaunchedEffect(locationVersion, settings.mapMainHabit, settings.mapHideZeroDays) {
        val (coords, countries, colors, secondaries) = withContext(Dispatchers.Default) {
            // Single SharedPrefs read + single JSON parse → O(N) instead of
            // O(N²) date-by-date lookups.
            val c = viewModel.getAllStoredCoordsParsed()
            val ct = viewModel.buildCountryTimeline()
            
            // Compute each date's accent colour based on main habit or monthly average.
            val mainHabit = settings.mapMainHabit
            val hideZero = settings.mapHideZeroDays
            // ONE bulk sliding-window pass for every date's 30-day average.
            // The old per-date getDayStatsLight() call re-scanned 30 days ×
            // every tracked habit per date — with years of seeded location
            // data that was O(D·30·H) and took ~20 s to load the map.
            val monthlyAvgByDate = if (mainHabit != null) emptyMap() else
                viewModel.getMonthlyAveragesBulk(c.keys)
            val dc = c.keys.associateWith { date ->
                val points = if (mainHabit != null) {
                    // Use main habit value for this date
                    viewModel.getHabitValueForDate(mainHabit, date)
                } else {
                    // Use monthly average (precomputed in bulk above)
                    monthlyAvgByDate[date] ?: 0
                }
                
                // Skip zero values if hideZero is enabled
                if (hideZero && points == 0) null
                else if (mainHabit != null) {
                    // Use vivid border colors for main habit (same as monthly average)
                    habitPointColorForPoints(points)
                } else {
                    // Use accent coloring for monthly average
                    accentColorForPoints(points)
                }
            }
            
            // Load secondary locations in one pass
            val sec = viewModel.getAllSecondaryLocations()
                .mapNotNull { (dateStr, list) ->
                    runCatching { LocalDate.parse(dateStr) to list }.getOrNull()
                }
                .toMap()
            Result4(c, ct, dc, sec)
        }
        coordsByDate = coords
        countryTimeline = countries
        dotColorsByDate = colors
        secondaryByDate = secondaries
        dataLoaded = true
    }

    val firstDate = remember(coordsByDate, settings.mapBeginDate) {
        if (settings.mapBeginDate.isNotEmpty()) {
            runCatching { LocalDate.parse(settings.mapBeginDate) }.getOrNull()
                ?.let { customDate ->
                    // Use custom date, but ensure it's not after the last date
                    val last = coordsByDate.keys.maxOrNull() ?: selectedDate
                    if (customDate.isAfter(last)) last else customDate
                }
                ?: (coordsByDate.keys.minOrNull() ?: selectedDate)
        } else {
            coordsByDate.keys.minOrNull() ?: selectedDate
        }
    }
    val lastDate = remember(coordsByDate) {
        coordsByDate.keys.maxOrNull() ?: selectedDate
    }
    val totalDays = remember(firstDate, lastDate) {
        java.time.temporal.ChronoUnit.DAYS.between(firstDate, lastDate)
            .coerceAtLeast(0L).toInt()
    }

    // Resolve the marker's coords for the *current* day. If the selected day
    // itself has no coords, fall back to the nearest preceding day with
    // coords — that's the user's last known location. Empty map → null.
    // During secondary-location playback, secondaryPlaybackCoords overrides this.
    var secondaryPlaybackCoords by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    val currentDisplayCoords = remember(selectedDate, coordsByDate, secondaryPlaybackCoords) {
        secondaryPlaybackCoords
            ?: coordsByDate[selectedDate]
            ?: coordsByDate.entries
                .filter { it.key.isBefore(selectedDate) }
                .maxByOrNull { it.key }
                ?.value
            ?: coordsByDate.entries.minByOrNull { it.key }?.value
    }

    // ── "All" mode: show secondary locations on map + clock ─────────────────
    var showAll by remember { mutableStateOf(true) }

    // ── Timeline range start (left marker on the slider) ─────────────────────
    // Days before this date are hidden from the map and greyed out on the
    // timeline. null = marker sits at the very beginning (nothing hidden).
    var rangeStartDate by remember { mutableStateOf<LocalDate?>(null) }
    val rangeStart = rangeStartDate ?: firstDate

    // ── Map selection: node / travel-line picked by tapping ─────────────────
    var selectedNodeDate by remember { mutableStateOf<LocalDate?>(null) }
    var selectedSegmentDates by remember { mutableStateOf<Set<LocalDate>>(emptySet()) }

    // ── Secondary stepping state ────────────────────────────────────────────
    // null = currently viewing the day's PRIMARY (whole-number label).
    // 0..N-1 = currently viewing the Nth distinct secondary for the day.
    // Driven by the left/right arrow buttons.
    var secondaryStepIndex by remember { mutableStateOf<Int?>(null) }
    // When the BACKWARD arrow crosses to the previous day we want to land on
    // that day's LAST distinct secondary. We park the desired index here so
    // it survives the date-change auto-reset below.
    var pendingStepIndexOnDateChange by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(selectedDate) {
        secondaryStepIndex = pendingStepIndexOnDateChange
        pendingStepIndexOnDateChange = null
    }

    // ── Clock state ────────────────────────────────────────────────────────
    // Derived from secondaryStepIndex (and overridden by the auto-play loop).
    // null → primary view (clock spins or shows nothing).
    var clockTimeMinutes by remember { mutableStateOf<Int?>(null) }
    var clockSpinPhase by remember { mutableStateOf(0f) }

    // ── Manual secondary location entry dialog ─────────────────────────────
    var showAddLocationDialog by remember { mutableStateOf(false) }

    // ── Map settings dialog ────────────────────────────────────────────────
    var showMapSettingsDialog by remember { mutableStateOf(false) }
    // Country whose bbox currently fills >50% of the map — set from the
    // canvas renderer, drives the country facts section in the side panel.
    var dominantCountry by remember { mutableStateOf<String?>(null) }

    // ── Playback state ──────────────────────────────────────────────────────
    var isPlaying by remember { mutableStateOf(false) }
    var speedIndex by remember { mutableStateOf(DEFAULT_SPEED_INDEX) }
    val speed = PLAY_SPEEDS[speedIndex]
    val scope = rememberCoroutineScope()

    // Measured map size — populated by WorldMapWithMarker once the canvas
    // is laid out. Used by the playback loop to compute how much real time
    // the marker needs to travel between two days without exceeding its
    // max speed (so the little man never visually teleports).
    var mapSize by remember { mutableStateOf(Size.Zero) }

    LaunchedEffect(isPlaying, speed, mapSize) {
        if (!isPlaying) return@LaunchedEffect

        // Auto-play owns secondary marker + clock writes directly; clear any
        // manual step-index so it doesn't fight us through the derivation
        // effect once playback finishes.
        secondaryStepIndex = null

        val isAuto = speed == -1f
        val effectiveSpeed = if (isAuto) 240f else speed
        // Nominal time per day at the current speed.
        val msPerDay = (1000f / effectiveSpeed).toLong().coerceAtLeast(15L)
        // Speed for secondary locations — always fast (quick traversal).
        val msPerSecondary = (1000f / effectiveSpeed).toLong().coerceAtLeast(10L)
        
        while (isPlaying) {
            val cur = viewModel.selectedDate.value
            if (!cur.isBefore(lastDate)) {
                isPlaying = false
                break
            }

            // ── Traverse secondary locations for the current day at quick speed ──
            // Only when "All" mode is active. Filter by GPS distance (≥250m
            // from the day's primary AND from each previously-shown secondary)
            // so we don't dwell on labels that are physically the same place.
            if (showAll) {
                val curSecondaries = secondaryByDate[cur]?.sortedBy { it.timeMinutes }.orEmpty()
                val curPrimaryCoords = coordsByDate[cur]
                val differentSecondaries = run {
                    val kept = mutableListOf<SecondaryLocation>()
                    for (sec in curSecondaries) {
                        val tooClosePrimary = curPrimaryCoords != null &&
                            com.example.tail.data.location.haversineMeters(
                                curPrimaryCoords.first, curPrimaryCoords.second, sec.lat, sec.lon
                            ) < 250.0
                        if (tooClosePrimary) continue
                        val tooCloseKept = kept.any {
                            com.example.tail.data.location.haversineMeters(
                                it.lat, it.lon, sec.lat, sec.lon
                            ) < 250.0
                        }
                        if (tooCloseKept) continue
                        kept.add(sec)
                    }
                    kept
                }
                if (differentSecondaries.isNotEmpty()) {
                    // Show the whole-number day briefly before stepping into secondaries
                    clockTimeMinutes = null
                    secondaryPlaybackCoords = null
                    delay(msPerSecondary)
                    for (sec in differentSecondaries) {
                        if (!isPlaying) break
                        secondaryPlaybackCoords = Pair(sec.lat, sec.lon)
                        clockTimeMinutes = sec.timeMinutes
                        delay(msPerSecondary)
                    }
                    secondaryPlaybackCoords = null
                }
            }

            // Compute the next day's display coords (with the same fallback
            // logic as currentDisplayCoords) so we can size the wait window
            // to "however long the marker needs to traverse the distance".
            val nextDate = cur.plusDays(1)
            val curCoords = coordsByDate[cur]
                ?: coordsByDate.entries.filter { it.key.isBefore(cur) }
                    .maxByOrNull { it.key }?.value
            val nextCoords = coordsByDate[nextDate]
                ?: coordsByDate.entries.filter { it.key.isBefore(nextDate) }
                    .maxByOrNull { it.key }?.value
            val travelMs = if (curCoords != null && nextCoords != null && mapSize.width > 0f) {
                val (lat1, lon1) = curCoords
                val (lat2, lon2) = nextCoords
                // Use shortest longitude difference (world wrapping)
                var lonDiff = lon2 - lon1
                if (lonDiff > 180.0) lonDiff -= 360.0
                if (lonDiff < -180.0) lonDiff += 360.0
                val dx = (lonDiff / 360.0 * mapSize.width).toFloat()
                val dy = latToY(lat2, mapSize.height) - latToY(lat1, mapSize.height)
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                requiredAnimMs(dist, mapSize.width)
            } else 0L
            
            // Check for location change in Auto mode — only novel MAIN
            // locations trigger the slow pause, not secondary locations.
            var autoPauseMs = 0L
            if (isAuto) {
                val curLabel = viewModel.getLocationLabelForDate(cur)
                val nextLabel = viewModel.getLocationLabelForDate(nextDate)
                
                val allLabels = viewModel.getAllStoredLabels()
                
                val effectiveCurLabel = curLabel ?: allLabels.entries
                    .mapNotNull { (k, v) -> runCatching { java.time.LocalDate.parse(k) }.getOrNull()?.let { it to v } }
                    .filter { (d, _) -> d.isBefore(cur) }
                    .maxByOrNull { (d, _) -> d }?.second ?: allLabels.values.firstOrNull()
                    
                val effectiveNextLabel = nextLabel ?: allLabels.entries
                    .mapNotNull { (k, v) -> runCatching { java.time.LocalDate.parse(k) }.getOrNull()?.let { it to v } }
                    .filter { (d, _) -> d.isBefore(nextDate) }
                    .maxByOrNull { (d, _) -> d }?.second ?: allLabels.values.firstOrNull()

                if (nextLabel != null && effectiveCurLabel != null) {
                    val curParts = effectiveCurLabel.split(",").map { it.trim() }
                    val nextParts = nextLabel.split(",").map { it.trim() }
                    
                    val curLastTwo = curParts.takeLast(2).joinToString(", ")
                    val nextLastTwo = nextParts.takeLast(2).joinToString(", ")
                    
                    if (curLastTwo != nextLastTwo) {
                        autoPauseMs = 500L
                    }
                } else if (nextLabel != null && effectiveCurLabel == null) {
                    autoPauseMs = 500L
                }
            }

            // Wait at least the nominal day-tick, but stretch out for long
            // jumps so the marker can finish its slide.
            val wait = kotlin.math.max(msPerDay, travelMs) + autoPauseMs
            delay(wait)
            // navigateToDate clamps to today and triggers the same grid rebuild.
            viewModel.navigateToDate(cur.plusDays(1))
        }
        // Clean up secondary playback state when playback stops
        secondaryPlaybackCoords = null
    }

    // ── Day-driven accent colour ────────────────────────────────────────────
    // Light stats (points + monthly avg) are computed on every tick for the accent.
    // Full stats (streak/anti-streak) are debounced: only computed after the user
    // pauses on a day for 400ms, so rapid playback stays smooth.
    val lightStats = remember(selectedDate) { viewModel.getDayStatsLight(selectedDate) }
    val accent = remember(selectedDate, settings.mapMainHabit, lightStats.monthlyAverage) {
        val mainHabit = settings.mapMainHabit
        val points = if (mainHabit != null) {
            viewModel.getHabitValueForDate(mainHabit, selectedDate)
        } else {
            kotlin.math.round(lightStats.monthlyAverage).toInt()
        }
        if (mainHabit != null) {
            habitPointColorForPoints(points)
        } else {
            accentColorForPoints(points)
        }
    }

    // ── Day secondaries (raw + distinct-from-primary, GPS distance based) ──
    // `daySecondaries` = ALL secondaries logged for the day (sorted by time).
    // `distinctDaySecondaries` = only those that are physically distant from
    // the day's primary coords AND from any earlier-in-the-day secondary
    // we'll be showing — this is what the user steps through and what
    // determines whether the day has a decimal in the "N / M" label.
    val daySecondaries = remember(selectedDate, secondaryByDate) {
        secondaryByDate[selectedDate]?.sortedBy { it.timeMinutes } ?: emptyList()
    }
    val distinctDaySecondaries = remember(selectedDate, daySecondaries, coordsByDate) {
        val primary = coordsByDate[selectedDate]
        val kept = mutableListOf<SecondaryLocation>()
        for (sec in daySecondaries) {
            val tooCloseToPrimary = primary != null &&
                com.example.tail.data.location.haversineMeters(primary.first, primary.second, sec.lat, sec.lon) < 250.0
            if (tooCloseToPrimary) continue
            val tooCloseToKept = kept.any {
                com.example.tail.data.location.haversineMeters(it.lat, it.lon, sec.lat, sec.lon) < 250.0
            }
            if (tooCloseToKept) continue
            kept.add(sec)
        }
        kept
    }

    // Drive the clock + secondary marker from secondaryStepIndex (manual
    // stepping); auto-play has its own override branch. Suppressed while
    // isPlaying so the play loop's direct writes aren't clobbered.
    LaunchedEffect(selectedDate, secondaryStepIndex, distinctDaySecondaries, showAll, isPlaying) {
        if (isPlaying) return@LaunchedEffect
        val idx = secondaryStepIndex
        val active = showAll && idx != null && idx in distinctDaySecondaries.indices
        if (active) {
            val sec = distinctDaySecondaries[idx!!]
            clockTimeMinutes = sec.timeMinutes
            secondaryPlaybackCoords = Pair(sec.lat, sec.lon)
        } else {
            clockTimeMinutes = null
            secondaryPlaybackCoords = null
        }
    }

    // Continuous clock spin during autoplay — keeps the hands flying
    // through days without resetting on each day change.
    LaunchedEffect(isPlaying) {
        if (!isPlaying) return@LaunchedEffect
        while (isPlaying) {
            clockSpinPhase += 0.025f
            delay(16L)
        }
    }

    // Single 24h sweep when not playing (day change without autoplay).
    // Resets and sweeps once, then stops.
    LaunchedEffect(selectedDate) {
        if (isPlaying) return@LaunchedEffect  // autoplay loop handles it
        clockSpinPhase = 0f
        val hasSecondaries = showAll && secondaryByDate[selectedDate]?.isNotEmpty() == true
        if (!hasSecondaries) {
            var minute = 0f
            while (minute < 1440f) {
                minute = (minute + 16f).coerceAtMost(1440f)
                clockSpinPhase = minute / 1440f
                delay(16L)
            }
        }
    }

    // Full stats — debounced. While waiting, show "..." for streak/anti-streak.
    // Computed off the main thread so it never stalls the clock animation.
    var dayStats by remember { mutableStateOf(lightStats) }
    var statsLoading by remember { mutableStateOf(true) }
    LaunchedEffect(selectedDate) {
        // Reset to light stats immediately (shows "..." for streak/anti-streak)
        dayStats = lightStats
        statsLoading = true
        // Wait 400ms — cancelled if selectedDate changes again (rapid playback)
        delay(400L)
        val stats = withContext(Dispatchers.Default) {
            viewModel.getDayStats(selectedDate)
        }
        dayStats = stats
        statsLoading = false
    }

    // ── Country counts derived from the in-memory cache (fast O(N) scan) ────
    val countriesVisited = remember(selectedDate, countryTimeline) {
        val seen = HashSet<String>()
        for ((d, c) in countryTimeline) {
            if (d.isAfter(selectedDate)) break  // timeline is sorted ascending
            seen.add(c)
        }
        seen.size
    }

    // ── Distance travelled between the range-start marker and the selected
    // day, summed over consecutive tracked coords (haversine). Cached via
    // remember keyed on (coords snapshot, window) so playback ticks and
    // recompositions never re-sum more than once per actual change.
    val distanceTravelledKm = remember(selectedDate, rangeStart, coordsByDate) {
        val window = coordsByDate.entries
            .filter { !it.key.isBefore(rangeStart) && !it.key.isAfter(selectedDate) }
            .sortedBy { it.key }
        var km = 0.0
        for (i in 1 until window.size) {
            val a = window[i - 1].value
            val b = window[i].value
            km += com.example.tail.data.location.haversineMeters(
                a.first, a.second, b.first, b.second
            ) / 1000.0
        }
        km
    }
    // Cached PRIMARY location label for the top bar (avoid SharedPrefs on
    // every recomp). Always show a label: use the exact entry for the day
    // if present, otherwise fall back to the most recent preceding entry
    // and mark it as assumed (*).
    val primaryLabelPair = remember(selectedDate, locationVersion) {
        val exact = viewModel.getLocationLabelForDate(selectedDate)
        if (exact != null) {
            exact to false
        } else {
            // Walk backwards through stored labels to find the last known one.
            val allLabels = viewModel.getAllStoredLabels()
            val lastKnown = allLabels.entries
                .mapNotNull { (k, v) ->
                    runCatching { java.time.LocalDate.parse(k) }.getOrNull()?.let { it to v }
                }
                .filter { (d, _) -> d.isBefore(selectedDate) }
                .maxByOrNull { (d, _) -> d }
                ?.second
            (lastKnown ?: allLabels.values.firstOrNull()) to true
        }
    }
    // When the user has stepped to a distinct secondary, show that
    // secondary's label (produced via the same pipeline as the primary —
    // see LocationRepository.deriveSecondaryLabel). It will naturally
    // collapse back to the primary's label if the labeling method yields
    // the same string for both coordinates.
    val activeSecondary = secondaryStepIndex?.let { idx ->
        distinctDaySecondaries.getOrNull(idx)
    }
    val locationLabel = activeSecondary?.label ?: primaryLabelPair.first
    val locationIsAssumed = activeSecondary == null && primaryLabelPair.second

    // ── Location timeline popup state (opened via the history icon in the
    // top-right corner) ────────────────────────────────────────────────────
    var showLocationTimeline by remember { mutableStateOf(false) }

    // ── Location edit dialog state — opened by tapping the location name
    // label in the top bar (moved here from the main habit screen) ─────────
    var showLocationEditDialog by remember { mutableStateOf(false) }
    val selectedDateLocation by viewModel.selectedDateLocation.collectAsState()

    // ── Stats panel scroll state — persists across day changes ─────────────
    val statsListState = rememberLazyListState()

    // ── Layout ──────────────────────────────────────────────────────────────
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF0A0A0A)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            MapTopBar(
                locationLabel = locationLabel,
                isAssumed = locationIsAssumed,
                onClick = { showLocationEditDialog = true },
                onAddLocationClick = { showAddLocationDialog = true }
            )

            if (showLocationTimeline) {
                val timelineEntries = remember(locationVersion) {
                    viewModel.getAllStoredLabels().entries
                        .mapNotNull { (dateStr, label) ->
                            runCatching { LocalDate.parse(dateStr) to label }.getOrNull()
                        }
                        .sortedBy { it.first }
                }
                LocationTimelinePopup(
                    entries = timelineEntries,
                    selectedDate = selectedDate,
                    accent = accent,
                    onNavigate = { date ->
                        isPlaying = false
                        viewModel.navigateToDate(date)
                        showLocationTimeline = false
                    },
                    onDismiss = { showLocationTimeline = false },
                    onGetCoords = { date -> viewModel.getCoordsForDate(date) },
                    onSetCoords = { date, lat, lon -> viewModel.setCoordsForDate(date, lat, lon) }
                )
            }

            if (showLocationEditDialog) {
                // Effective location (stored or assumed) so the field is
                // pre-filled even for days with no stored location.
                val effectiveLocation = selectedDateLocation
                    ?: viewModel.getAssumedLocationForDate(selectedDate)
                LocationEditDialog(
                    currentLocation = effectiveLocation,
                    suggestions = viewModel.getAllStoredLocations(),
                    // Already on the map screen — the popup's globe button
                    // just closes the dialog.
                    onOpenMap = { showLocationEditDialog = false },
                    onConfirm = { label ->
                        if (label == null) {
                            viewModel.removeLocationForDate(selectedDate)
                        } else {
                            viewModel.setLocationForDate(selectedDate, label)
                        }
                        showLocationEditDialog = false
                    },
                    onDismiss = { showLocationEditDialog = false },
                    onFetchCandidates = { onResult ->
                        viewModel.fetchLocationCandidates(selectedDate, onResult)
                    },
                    onSavePreferredCandidateIndex = { index ->
                        viewModel.savePreferredAutoCandidateIndex(index)
                    }
                )
            }

            if (showMapSettingsDialog) {
                val allHabits = remember { viewModel.getAllHabitNames() }
                MapSettingsDialog(
                    allHabits = allHabits,
                    selectedHabits = settings.mapStatsHabits,
                    textInputHabits = settings.textInputHabits,
                    showTextHabits = settings.mapStatsShowTextHabits,
                    mapMainHabit = settings.mapMainHabit,
                    mapHideZeroDays = settings.mapHideZeroDays,
                    mapBeginDate = settings.mapBeginDate,
                    onToggleHabit = { viewModel.toggleMapStatsHabit(it) },
                    onToggleShowText = { viewModel.toggleMapStatsShowText(it) },
                    onToggleMainHabit = { viewModel.toggleMapMainHabit(it) },
                    onToggleHideZeroDays = { viewModel.toggleMapHideZeroDays() },
                    onSetBeginDate = { viewModel.setMapBeginDate(it) },
                    onUpdatePopulations = {
                        val ctx = context
                        scope.launch {
                            val n = CountryFacts.updatePopulations(ctx)
                            if (n >= 0) {
                                CountryFacts.invalidate()
                                Toast.makeText(ctx, "Updated populations for $n countries", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(ctx, "Population update failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onDismiss = { showMapSettingsDialog = false }
                )
            }

            if (showAddLocationDialog) {
                val currentSecondaries = remember(selectedDate, locationVersion) {
                    viewModel.getSecondaryLocationsForDate(selectedDate)
                }
                AddSecondaryLocationDialog(
                    date = selectedDate,
                    accent = accent,
                    showAll = showAll,
                    existingSecondaries = currentSecondaries,
                    onShowAllChange = { showAll = it },
                    onAdd = { address, timeMinutes ->
                        scope.launch {
                            viewModel.addManualSecondaryLocation(selectedDate, address, timeMinutes)
                        }
                        showAddLocationDialog = false
                    },
                    onRemove = { index ->
                        viewModel.removeSecondaryLocation(selectedDate, index)
                    },
                    onUpdateTime = { index, newTimeMinutes ->
                        viewModel.updateSecondaryLocationTime(selectedDate, index, newTimeMinutes)
                    },
                    onDismiss = { showAddLocationDialog = false }
                )
            }

            Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                // ── Map area (left, takes remaining width) ─────────────────
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .weight(1f)
                ) {
                    WorldMapWithMarker(
                        currentCoords = currentDisplayCoords,
                        onDominantCountry = { dominantCountry = it },
                        labelForDate = { viewModel.getLocationLabelForDate(it) },
                        allCoordsTrail = coordsByDate,
                        selectedDate = selectedDate,
                        dotColorsByDate = dotColorsByDate,
                        secondaryByDate = if (showAll) secondaryByDate else emptyMap(),
                        accent = accent,
                        speed = speed,
                        rangeStart = rangeStart,
                        selectedNodeDate = selectedNodeDate,
                        selectedSegmentDates = selectedSegmentDates,
                        onMapTap = { node, segs ->
                            selectedNodeDate = node
                            selectedSegmentDates = segs
                        },
                        onSizeChanged = { mapSize = it }
                    )

                    // ── Clock overlay (bottom-left of map) ──────────────────
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                    ) {
                        DayClock(
                            timeMinutes = clockTimeMinutes,
                            spinPhase = clockSpinPhase,
                            accent = accent
                        )
                    }

                    // ── Loading overlay (shows during initial data load) ──────
                    if (!dataLoaded) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF0A0A0A)),
                            contentAlignment = Alignment.Center
                        ) {
                            HabitLoadingSpinner(
                                monthlyAverage = loadingMetrics.monthlyAverage,
                                weeklyAverage = loadingMetrics.weeklyAverage,
                                todayPoints = loadingMetrics.todayPoints
                            )
                        }
                    }
                }
                // ── Side info panel (right) ────────────────────────────────
                MapInfoPanel(
                    date = selectedDate,
                    dominantCountry = dominantCountry,
                    stats = dayStats,
                    statsLoading = statsLoading,
                    countriesVisited = countriesVisited,
                    distanceTravelledKm = distanceTravelledKm,
                    onCountriesClick = {
                        // Build sorted distinct list from the cache only when the popup opens
                        val seen = LinkedHashSet<String>()
                        for ((d, c) in countryTimeline) {
                            if (d.isAfter(selectedDate)) break
                            seen.add(c)
                        }
                        seen.toList().sorted()
                    },
                    onPointsClick = { viewModel.getDayHabitBreakdown(selectedDate) },
                    onGetIgnoredCountries = { viewModel.getIgnoredCountryNames() },
                    onAddIgnoredCountry = { name -> viewModel.addIgnoredCountryName(name) },
                    onRemoveIgnoredCountry = { name -> viewModel.removeIgnoredCountryName(name) },
                    mapStatsHabits = settings.mapStatsHabits,
                    mapStatsShowTextHabits = settings.mapStatsShowTextHabits,
                    textInputHabits = settings.textInputHabits,
                    onGetHabitValue = { habitName -> viewModel.getHabitValueForDate(habitName, selectedDate) },
                    onLoadTextEntries = { habitName, onResult ->
                        viewModel.loadTextEntriesForDate(habitName, selectedDate, onResult)
                    },
                    accent = accent,
                    listState = statsListState,
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(220.dp)
                )
            }

            // ── Timeline + transport controls ──────────────────────────────
            TimelineBar(
                firstDate = firstDate,
                lastDate = lastDate,
                totalDays = totalDays,
                selectedDate = selectedDate,
                clockTimeMinutes = clockTimeMinutes,
                // Decimal in the "N / M" label is only shown when the user
                // is actively viewing a secondary for this day (Bug B fix).
                // When secondaryStepIndex == null, the WHOLE-NUMBER primary
                // is shown — matching the legacy behaviour.
                dayHasSecondaries = showAll && secondaryStepIndex != null &&
                    secondaryStepIndex!! in distinctDaySecondaries.indices,
                onScrub = { newDate ->
                    isPlaying = false
                    // Slider scrub always returns to the day's primary view.
                    secondaryStepIndex = null
                    // Never scrub earlier than the range-start marker.
                    val clamped = if (newDate.isBefore(rangeStart)) rangeStart else newDate
                    viewModel.navigateToDate(clamped)
                },
                onStepDay = { delta ->
                    isPlaying = false
                    // Walk secondaries within the current day first, then
                    // cross to the adjacent day's primary (Bug D fix).
                    // State machine (forward / delta = +1):
                    //   primary (null) → secondary 0 → secondary 1 → ... →
                    //   secondary N-1 → next day primary (null).
                    // Reverse for delta = -1.
                    val n = distinctDaySecondaries.size
                    val curIdx = secondaryStepIndex
                    if (delta > 0) {
                        when {
                            // Currently on primary: jump to first secondary if any.
                            curIdx == null && n > 0 -> secondaryStepIndex = 0
                            // Currently on a secondary, more remain: advance.
                            curIdx != null && curIdx < n - 1 -> secondaryStepIndex = curIdx + 1
                            // No more secondaries for today: move to next day's primary.
                            else -> {
                                val target = selectedDate.plusDays(1)
                                val clamped = if (target.isAfter(lastDate)) lastDate else target
                                if (clamped != selectedDate) viewModel.navigateToDate(clamped)
                            }
                        }
                    } else {
                        when {
                            // Currently on secondary 0: back to primary.
                            curIdx == 0 -> secondaryStepIndex = null
                            // Currently on a later secondary: step back one.
                            curIdx != null && curIdx > 0 -> secondaryStepIndex = curIdx - 1
                            // Currently on primary: cross to previous day's
                            // LAST distinct secondary (or primary if none).
                            else -> {
                                val target = selectedDate.minusDays(1)
                                val clamped = if (target.isBefore(rangeStart)) rangeStart else target
                                if (clamped != selectedDate) {
                                    viewModel.navigateToDate(clamped)
                                    val prevSecs = secondaryByDate[clamped]
                                        ?.sortedBy { it.timeMinutes }.orEmpty()
                                    val prevPrimary = coordsByDate[clamped]
                                    val prevDistinct = run {
                                        val kept = mutableListOf<SecondaryLocation>()
                                        for (sec in prevSecs) {
                                            val tooClosePrimary = prevPrimary != null &&
                                                com.example.tail.data.location.haversineMeters(
                                                    prevPrimary.first, prevPrimary.second,
                                                    sec.lat, sec.lon
                                                ) < 250.0
                                            if (tooClosePrimary) continue
                                            val tooCloseKept = kept.any {
                                                com.example.tail.data.location.haversineMeters(
                                                    it.lat, it.lon, sec.lat, sec.lon
                                                ) < 250.0
                                            }
                                            if (tooCloseKept) continue
                                            kept.add(sec)
                                        }
                                        kept
                                    }
                                    // LaunchedEffect(selectedDate) will set
                                    // secondaryStepIndex = pendingStepIndexOnDateChange
                                    // after the navigation recomposes. We park the
                                    // desired "last distinct secondary" here so it
                                    // survives the date-change handler.
                                    pendingStepIndexOnDateChange =
                                        if (prevDistinct.isNotEmpty()) prevDistinct.size - 1
                                        else null
                                }
                            }
                        }
                    }
                },
                isPlaying = isPlaying,
                onTogglePlay = {
                    // Play always starts from the range-start marker.
                    if (!isPlaying && selectedDate.isBefore(rangeStart)) {
                        viewModel.navigateToDate(rangeStart)
                    }
                    isPlaying = !isPlaying
                },
                speed = speed,
                onSpeedChange = { newIndex -> speedIndex = newIndex },
                rangeStart = rangeStart,
                onRangeStartChange = { rangeStartDate = it },
                accent = accent
            )
        }

        // Stats + settings overlays at absolute top-right corner
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 8.dp, end = 8.dp)
        ) {
            IconButton(
                onClick = { showLocationTimeline = true },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    Icons.Default.History,
                    contentDescription = "Location timeline",
                    tint = Color(0xFF888888),
                    modifier = Modifier.size(16.dp)
                )
            }
            IconButton(
                onClick = onNavigateToStats,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    Icons.Default.BarChart,
                    contentDescription = "Travel stats",
                    tint = Color(0xFF888888),
                    modifier = Modifier.size(16.dp)
                )
            }
            IconButton(
                onClick = { showMapSettingsDialog = true },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    Icons.Default.Settings,
                    contentDescription = "Map settings",
                    tint = Color(0xFF888888),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
    }
}

// ── Day → accent colour mapping ─────────────────────────────────────────────
// Maps daily total points onto the Border* palette (vivid versions of the
// habit colours) so the accent reads clearly against the dark map background.
// Thresholds: <14 red · 14-20 orange · 21-30 green · 31-41 blue ·
//             42-48 pink · 49-55 yellow · 56-62 white ·
//             63-69 white/red · 70-76 white/orange · 77-83 white/green ·
//             84-90 white/blue · 91-97 white/pink · 98+ white/yellow.
// The white+colour combo tiers use a bright pastel of their hue — clearly
// neither the plain white below them nor the deep vivid hue of tier 0-5 days.
private fun accentColorForPoints(points: Int): Color = when {
    points >= 98 -> whiteCombo(BorderYellow)
    points >= 91 -> whiteCombo(BorderPink)
    points >= 84 -> whiteCombo(BorderBlue)
    points >= 77 -> whiteCombo(BorderGreen)
    points >= 70 -> whiteCombo(BorderOrange)
    points >= 63 -> whiteCombo(BorderRed)
    points >= 56 -> BorderGlass    // white
    points >= 49 -> BorderYellow
    points >= 42 -> BorderPink
    points >= 31 -> BorderBlue
    points >= 21 -> BorderGreen
    points >= 14 -> BorderOrange
    else         -> BorderRed
}

/** A white+colour combo tier's accent: the hue brightened far toward white. */
private fun whiteCombo(hue: Color): Color = Color(
    red   = (hue.red   + (1f - hue.red)   * 0.55f).coerceIn(0f, 1f),
    green = (hue.green + (1f - hue.green) * 0.55f).coerceIn(0f, 1f),
    blue  = (hue.blue  + (1f - hue.blue)  * 0.55f).coerceIn(0f, 1f),
    alpha = 1f
)

// ── Habit point → vivid colour mapping ─────────────────────────────────────
// Maps habit point values (0-6+) to the same vivid Border* palette used for
// monthly average coloring. This ensures consistency when using a main habit
// for map dot coloring.
// Mapping: 0=red · 1=orange · 2=green · 3=blue · 4=pink · 5=yellow · 6+=white
private fun habitPointColorForPoints(points: Int): Color = when {
    points >= 6 -> BorderGlass
    points == 5 -> BorderYellow
    points == 4 -> BorderPink
    points == 3 -> BorderBlue
    points == 2 -> BorderGreen
    points == 1 -> BorderOrange
    else         -> BorderRed
}

/** Slightly darker variant of [c], used for slider active track. */
private fun Color.darker(factor: Float = 0.75f): Color =
    Color(
        red   = (red   * factor).coerceIn(0f, 1f),
        green = (green * factor).coerceIn(0f, 1f),
        blue  = (blue  * factor).coerceIn(0f, 1f),
        alpha = alpha
    )

/** Translucent halo colour derived from [c]. */
private fun Color.halo(alpha: Float = 0.20f): Color =
    Color(red = red, green = green, blue = blue, alpha = alpha)

// ── Top bar: location name aligned to the right of the map area ─────────────
//
// No back arrow — system back handles navigation. The location label is
// aligned to the right side of the world map (which takes up the space
// minus the 220dp info panel).

@Composable
private fun MapTopBar(
    locationLabel: String?,
    isAssumed: Boolean,
    onClick: () -> Unit = {},
    onAddLocationClick: () -> Unit = {}
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF111111))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Always show something — if no label at all, reserve space so layout
        // doesn't jump. The " *" suffix is always reserved in layout but rendered
        // transparent when not assumed, so the label itself never shifts position.
        val labelText = locationLabel ?: " "
        val suffixColor = when {
            locationLabel == null -> Color.Transparent
            isAssumed             -> Color(0xFFCCCCCC)
            else                  -> Color.Transparent
        }
        val display = buildAnnotatedString {
            withStyle(SpanStyle(color = if (locationLabel != null) Color(0xFFCCCCCC) else Color.Transparent)) {
                append(labelText)
            }
            withStyle(SpanStyle(color = suffixColor)) {
                append(" *")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Spacer to push the text to the right edge of the map area.
            // The map area takes weight(1f) and the info panel takes 220.dp.
            // So we want the text to be aligned to the end of the weight(1f) section.
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = display,
                fontSize = 14.sp,
                modifier = Modifier
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = onClick
                    )
            )
            // Plus button — directly to the right of the location label
            Text(
                text = "+",
                color = Color(0xFF888888),
                fontSize = 20.sp,
                modifier = Modifier
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = onAddLocationClick
                    )
                    .padding(start = 8.dp)
            )
            // Reserve space for the 220dp info panel on the right
            Spacer(modifier = Modifier.width(220.dp))
        }
    }
}

// ── Map background + marker ─────────────────────────────────────────────────

@Composable
private fun WorldMapWithMarker(
    currentCoords: Pair<Double, Double>?,
    onDominantCountry: (String?) -> Unit = {},
    labelForDate: (LocalDate) -> String? = { null },
    allCoordsTrail: Map<LocalDate, Pair<Double, Double>>,
    selectedDate: LocalDate,
    dotColorsByDate: Map<LocalDate, Color?>,
    secondaryByDate: Map<LocalDate, List<SecondaryLocation>>,
    accent: Color,
    speed: Float = 2f,
    rangeStart: LocalDate = LocalDate.MIN,
    selectedNodeDate: LocalDate? = null,
    selectedSegmentDates: Set<LocalDate> = emptySet(),
    onMapTap: (node: LocalDate?, segments: Set<LocalDate>) -> Unit = { _, _ -> },
    onSizeChanged: (Size) -> Unit = {}
) {
    val effectiveSpeed = if (speed == -1f) 240f else speed
    val context = LocalContext.current
    // Load world polygons OFF the main thread so the screen doesn't freeze
    // while the asset is parsed. Empty list until ready (just shows the dark
    // background + dots, which is fine).
    var land by remember { mutableStateOf<List<List<Pair<Double, Double>>>>(emptyList()) }
    // Zoom-dependent detail layers (country borders, high-res land, cities).
    // The 110m set loads together with the base land so the faint country
    // lines appear immediately; the heavier 50m set + cities stream in right
    // after — until ready the map simply renders without them.
    var borders110 by remember { mutableStateOf<List<List<Pair<Double, Double>>>>(emptyList()) }
    var land50 by remember { mutableStateOf<List<List<Pair<Double, Double>>>>(emptyList()) }
    var borders50 by remember { mutableStateOf<List<List<Pair<Double, Double>>>>(emptyList()) }
    var cities by remember { mutableStateOf<List<MapDetailData.LabelPoint>>(emptyList()) }
    var countryLabels by remember { mutableStateOf<List<MapDetailData.LabelPoint>>(emptyList()) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            land = WorldLandData.load(context)
            borders110 = MapDetailData.loadBorders110(context)
            countryLabels = MapDetailData.loadCountryLabels(context)
        }
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            land50 = MapDetailData.loadLand50(context)
            borders50 = MapDetailData.loadBorders50(context)
            cities = MapDetailData.loadCities(context)
        }
    }

    // Animate the marker between coord changes for a smooth slide.
    // The animation duration is computed per-jump from the actual distance,
    // capped so the marker never moves faster than MAX_MARKER_SPEED_FRAC_PER_SEC
    // — that's why long jumps look smooth (the playback loop also waits the
    // same duration before advancing the date).
    val animX = remember { Animatable(0f) }
    val animY = remember { Animatable(0f) }
    var lastSize by remember { mutableStateOf(Size.Zero) }
    var hasInitialPosition by remember { mutableStateOf(false) }
    var hasOpenedCentred by remember { mutableStateOf(false) }

    // Pinch-to-zoom state
    var zoomScale by remember { mutableStateOf(1f) }
    var zoomOffset by remember { mutableStateOf(Offset.Zero) }
    // Last reported dominant country (bbox covers >50% of the screen) —
    // drives the country facts section in the side panel.
    var lastDominantCountry by remember { mutableStateOf<String?>(null) }

    // ── Tap hit-testing for node/line selection ─────────────────────────────
    // Converts a screen tap into map coordinates, finds the nearest trail
    // node (screen-space radius) or the nearest travel segment, and reports
    // the selection upward. Tapping anywhere else reports an empty selection.
    // Kept fresh across recompositions via rememberUpdatedState so the
    // pointerInput(Unit) gesture handler always calls the latest closure.
    val currentOnMapTap by rememberUpdatedState(onMapTap)
    val handleMapTap by rememberUpdatedState<(Offset) -> Unit>({ tapPos ->
        val scale = zoomScale.coerceAtLeast(1f)
        val trail = allCoordsTrail.entries
            .filter { !it.key.isBefore(rangeStart) && !it.key.isAfter(selectedDate) && dotColorsByDate[it.key] != null }
            .sortedBy { it.key }
        if (scale < 8f || trail.isEmpty() || lastSize == Size.Zero) {
            android.util.Log.d("MapTap", "clear: scale=$scale trail=${trail.size}")
            currentOnMapTap(null, emptySet())
        } else {
            val my = (tapPos.y - zoomOffset.y) / scale
            // The map wraps horizontally, so the tap is tested against every
            // world copy that is on screen (map-space x of the tap per copy).
            val worldPx = lastSize.width * scale
            val foldedX = wrapOffsetX(zoomOffset.x, worldPx)
            // (map-space x of the tap, shift of that copy in map px)
            val tapXs = visibleMapShifts(foldedX, worldPx, lastSize.width)
                .map { (tapPos.x - foldedX - it) / scale to (it / scale) }
            // 1) Node hit — nearest visited dot within ~28 screen px.
            var bestDate: LocalDate? = null
            var bestDist = 28f / scale
            for ((d, c) in trail) {
                val ny = latToY(c.first, lastSize.height)
                for ((mx, _) in tapXs) {
                    val dx = lonToX(c.second, lastSize.width) - mx
                    val dy = ny - my
                    val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                    if (dist < bestDist) { bestDist = dist; bestDate = d }
                }
            }
            if (bestDate != null) {
                // Selecting a node selects EVERY line coming in or out of it:
                // any segment with an endpoint at (approximately) the tapped
                // node's coordinates — repeat visits to the same place count
                // too. Coordinates compare in map pixels (~3 screen px).
                val nodeCoord = trail.first { it.key == bestDate }.value
                val nx = lonToX(nodeCoord.second, lastSize.width)
                val ny = latToY(nodeCoord.first, lastSize.height)
                val eps = 3f / scale
                val segs = mutableSetOf<LocalDate>()
                for (i in 1 until trail.size) {
                    val p1 = trail[i - 1].value
                    val p2 = trail[i].value
                    val x1 = lonToX(p1.second, lastSize.width)
                    val y1 = latToY(p1.first, lastSize.height)
                    val x2 = lonToX(p2.second, lastSize.width)
                    val y2 = latToY(p2.first, lastSize.height)
                    val touches = (kotlin.math.abs(x1 - nx) < eps && kotlin.math.abs(y1 - ny) < eps) ||
                        (kotlin.math.abs(x2 - nx) < eps && kotlin.math.abs(y2 - ny) < eps)
                    if (touches) segs.add(trail[i].key)
                }
                android.util.Log.d("MapTap", "node hit: $bestDate segs=$segs")
                currentOnMapTap(bestDate, segs)
            } else {
                // 2) Segment hit — point-to-segment distance < ~16 screen px.
                var hitSeg: LocalDate? = null
                var bestLine = 16f / scale
                for (i in 1 until trail.size) {
                    val p1 = trail[i - 1].value
                    val p2 = trail[i].value
                    var x1 = lonToX(p1.second, lastSize.width)
                    var x2 = lonToX(p2.second, lastSize.width)
                    if (x2 - x1 > lastSize.width / 2f) x2 -= lastSize.width
                    if (x2 - x1 < -lastSize.width / 2f) x2 += lastSize.width
                    val y1 = latToY(p1.first, lastSize.height)
                    val y2 = latToY(p2.first, lastSize.height)
                    val vx = x2 - x1
                    val vy = y2 - y1
                    val len2 = vx * vx + vy * vy
                    for ((mx, copyShift) in tapXs) {
                        val t = if (len2 < 1e-6f) 0f
                            else (((mx - (x1 + copyShift)) * vx + (my - y1) * vy) / len2).coerceIn(0f, 1f)
                        val dx = x1 + copyShift + vx * t - mx
                        val dy = y1 + vy * t - my
                        val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                        if (dist < bestLine) { bestLine = dist; hitSeg = trail[i].key }
                    }
                }
                android.util.Log.d("MapTap", "seg hit: $hitSeg")
                currentOnMapTap(hitSeg, if (hitSeg != null) setOf(hitSeg) else emptySet())
            }
        }
    })

    LaunchedEffect(currentCoords, lastSize) {
        if (currentCoords == null || lastSize == Size.Zero) return@LaunchedEffect
        val (lat, lon) = currentCoords
        val tx = lonToX(lon, lastSize.width)
        val ty = latToY(lat, lastSize.height)
        if (!hasInitialPosition) {
            // Snap (don't animate) on first measure so the marker doesn't crawl
            // in from the corner.
            animX.snapTo(tx)
            animY.snapTo(ty)
            hasInitialPosition = true
            // Fresh open: the user's position sits exactly in the centre of
            // the screen and the map wraps around it (one world width is a
            // whole screen at 1×, so there is nothing to centre at that zoom).
            if (!hasOpenedCentred) {
                hasOpenedCentred = true
                zoomScale = OPEN_MAP_ZOOM
                zoomOffset = centredMapOffset(
                    tx, ty, OPEN_MAP_ZOOM,
                    lastSize.width, lastSize.height, lastSize.width, lastSize.height
                )
            }
        } else {
            // Distance-based animation duration. The speed-cap (max pixels/sec
            // = MAX_MARKER_SPEED_FRAC_PER_SEC * mapWidth) means a continent-
            // crossing jump takes longer than a same-city day, even at high
            // playback speeds. The day-tick window (msPerDay) is the lower
            // bound — we never animate slower than the user's chosen speed.
            // World wrapping: if the shortest path crosses the map edge,
            // animate through the virtual off-screen coordinate.
            var dx = tx - animX.value
            if (dx > lastSize.width / 2f) dx -= lastSize.width
            if (dx < -lastSize.width / 2f) dx += lastSize.width
            val virtualTx = animX.value + dx
            val dy = ty - animY.value
            val dist = kotlin.math.sqrt(dx * dx + dy * dy)
            val msPerDay = (1000f / effectiveSpeed).toLong().coerceAtLeast(15L)
            val travelMs = requiredAnimMs(dist, lastSize.width)
            val durMs = kotlin.math.max(MIN_MARKER_ANIM_MS, kotlin.math.max(msPerDay, travelMs))
                .coerceAtMost(2000L)
                .toInt()
            // Animate X and Y in PARALLEL so the marker moves diagonally in a
            // straight line between two days. After X animation, snap back to
            // screen-space so the next animation starts from a normalised pos.
            launch {
                animX.animateTo(virtualTx, animationSpec = tween(durMs))
                animX.snapTo(tx)
            }
            launch { animY.animateTo(ty, animationSpec = tween(durMs)) }
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(0.dp))
            .background(Color(0xFF080808))
            .pointerInput(Unit) {
                var lastTapUpTime = 0L

                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val downTime = firstDown.uptimeMillis

                    var isTransform = false
                    var totalMovement = 0f
                    var prevCentroid = firstDown.position
                    var prevPinchDist = 0f
                    val pointerPositions = mutableMapOf(firstDown.id to firstDown.position)

                    while (pointerPositions.isNotEmpty()) {
                        val event = awaitPointerEvent()

                        // Update pointer tracking
                        for (change in event.changes) {
                            if (change.pressed) {
                                pointerPositions[change.id] = change.position
                            } else {
                                pointerPositions.remove(change.id)
                            }
                        }

                        if (pointerPositions.size >= 2) {
                            isTransform = true
                            val positions = pointerPositions.values.toList()
                            val centroid = Offset(
                                positions.map { it.x }.average().toFloat(),
                                positions.map { it.y }.average().toFloat()
                            )
                            val dx = positions[0].x - positions[1].x
                            val dy = positions[0].y - positions[1].y
                            val dist = kotlin.math.sqrt(dx * dx + dy * dy)

                            if (prevPinchDist > 0f) {
                                val zoom = dist / prevPinchDist
                                val newScale = (zoomScale * zoom).coerceIn(1f, 1000f)
                                if (newScale > 1f) {
                                    val scaleRatio = newScale / zoomScale
                                    val pan = Offset(
                                        centroid.x - prevCentroid.x,
                                        centroid.y - prevCentroid.y
                                    )
                                    val nx = centroid.x - (centroid.x - zoomOffset.x) * scaleRatio + pan.x
                                    zoomOffset = Offset(
                                        wrapOffsetX(nx, size.width * newScale),
                                        centroid.y - (centroid.y - zoomOffset.y) * scaleRatio + pan.y
                                    )
                                    zoomScale = newScale
                                } else {
                                    zoomScale = 1f
                                    zoomOffset = Offset.Zero
                                }
                            }
                            prevCentroid = centroid
                            prevPinchDist = dist
                        } else if (pointerPositions.size == 1) {
                            val pos = pointerPositions.values.first()

                            // When transitioning from pinch (2 fingers) to single finger,
                            // skip the pan delta to avoid a snap — just update the reference point.
                            if (prevPinchDist > 0f) {
                                prevCentroid = pos
                                prevPinchDist = 0f
                            } else {
                                val dx = pos.x - prevCentroid.x
                                val dy = pos.y - prevCentroid.y
                                val move = kotlin.math.sqrt(dx * dx + dy * dy)
                                totalMovement += move

                                // Panning: the map wraps around horizontally at
                                // every zoom level; vertically only when zoomed in.
                                if (totalMovement > 8f) {
                                    isTransform = true
                                    zoomOffset = panMapOffset(
                                        zoomOffset, dx, dy, zoomScale, size.width.toFloat()
                                    )
                                }
                                prevCentroid = pos
                            }
                        }

                        event.changes.forEach { it.consume() }
                    }

                    // Tap detection: not a transform, short duration, small movement.
                    // NOTE: must use the same clock as firstDown.uptimeMillis
                    // (elapsed-since-boot), NOT System.currentTimeMillis() —
                    // mixing epoch time with uptime made every duration look
                    // like centuries and no tap was ever recognised.
                    val upTime = android.os.SystemClock.uptimeMillis()
                    val isTap = !isTransform && (upTime - downTime) < 300 && totalMovement < 20f

                    if (isTap) {
                        handleMapTap(pointerPositions.values.firstOrNull() ?: firstDown.position)
                        if (upTime - lastTapUpTime < 300) {
                            // Double tap → reset zoom
                            zoomScale = 1f
                            zoomOffset = Offset.Zero
                            lastTapUpTime = 0L
                        } else {
                            lastTapUpTime = upTime
                        }
                    } else {
                        lastTapUpTime = 0L
                    }
                }
            }
            .onSizeChanged { newSize ->
                val s = Size(newSize.width.toFloat(), newSize.height.toFloat())
                lastSize = s
                onSizeChanged(s)
            }
    ) {
        // The map is a cylinder: fold the pan offset into one world width
        // and draw the world once per copy that can be seen, so panning
        // left or right brings the other side around with no seam.
        val worldPx = size.width * zoomScale
        val foldedX = wrapOffsetX(zoomOffset.x, worldPx)
        val mapShifts = visibleMapShifts(foldedX, worldPx, size.width)
        // Screen x of a map-space x on whichever visible copy is on screen.
        fun wrappedScreenX(mapX: Float, margin: Float): Float? {
            for (shift in mapShifts) {
                val sx = mapX * zoomScale + foldedX + shift
                if (sx > -margin && sx < size.width + margin) return sx
            }
            return null
        }
        drawContext.canvas.save()
        drawContext.canvas.translate(foldedX, zoomOffset.y)
        drawContext.canvas.scale(zoomScale, zoomScale)

        // Screen-constant element helper: radii/strokes are divided by
        // zoomScale because the whole canvas is scaled by the zoom transform.
        // Visible region in UNSCALED map coordinates (for cheap culling of
        // detail layers while zoomed in). Horizontal bounds depend on which
        // world copy is being drawn, so they are taken per copy.
        val viewTop = -zoomOffset.y / zoomScale
        val viewBottom = viewTop + size.height / zoomScale
        fun ringVisible(ring: List<Pair<Double, Double>>, copyShift: Float = 0f): Boolean {
            val viewLeft = -(foldedX + copyShift) / zoomScale
            val viewRight = viewLeft + size.width / zoomScale
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            for ((lon, lat) in ring) {
                val x = lonToX(lon, size.width)
                val y = latToY(lat, size.height)
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
            }
            return maxX >= viewLeft && minX <= viewRight && maxY >= viewTop && minY <= viewBottom
        }
        // Stroke widths are divided by zoomScale so features keep a constant
        // on-screen thickness instead of thickening with the canvas scale.
        val detailZoom = zoomScale >= 3f
        // User dots/marker grow only SLIGHTLY with zoom (asymptotic: at
        // infinite zoom they are 1.4× their world-view size) instead of
        // scaling with the map.
        val dotGrow = 1f + 1.5f * (1f - 1f / zoomScale)

        for (shift in mapShifts) {
            drawContext.canvas.save()
            // The scale() above is already in force, so this shift is in
            // SCALED map units: divide by the zoom to move one screen-width
            // world (mapShifts are screen px) — else the copy lands one
            // world further away per zoom level.
            drawContext.canvas.translate(shift / zoomScale, 0f)
            // Continent fills — swap in the higher-resolution polygon set once
            // the user zooms in far enough for the extra detail to matter.
            val landColor = Color(0xFF2A2A2A)
            val landStroke = Color(0xFF444444)
            val landSource = if (detailZoom && land50.isNotEmpty()) land50 else land
            for (ring in landSource) {
                if (ring.size < 3) continue
                if (zoomScale > 1f && !ringVisible(ring, shift)) continue
                val path = Path()
                val first = ring[0]
                path.moveTo(lonToX(first.first, size.width), latToY(first.second, size.height))
                for (i in 1 until ring.size) {
                    val (lon, lat) = ring[i]
                    path.lineTo(lonToX(lon, size.width), latToY(lat, size.height))
                }
                path.close()
                drawPath(path, color = landColor)
                drawPath(path, color = landStroke, style = Stroke(width = 0.6f / zoomScale))
            }

            // Country borders. At world zoom: faint 110m lines (no labels — the
            // minimalist look is preserved). Zoomed in: crisper 50m lines that
            // replace the coarse set.
            val borderSet = if (detailZoom && borders50.isNotEmpty()) borders50 else borders110
            val borderColor = if (detailZoom) Color(0xFF555555) else Color(0xFF363636)
            for (line in borderSet) {
                if (line.size < 2) continue
                if (zoomScale > 1f && !ringVisible(line, shift)) continue
                val path = Path()
                val first = line[0]
                path.moveTo(lonToX(first.first, size.width), latToY(first.second, size.height))
                for (i in 1 until line.size) {
                    val (lon, lat) = line[i]
                    path.lineTo(lonToX(lon, size.width), latToY(lat, size.height))
                }
                drawPath(path, color = borderColor, style = Stroke(width = 0.7f / zoomScale))
            }

            // Equator + prime meridian — faint guides. Stroke divided by
            // zoomScale so these unimportant reference lines keep a constant
            // hairline thickness on screen instead of thickening with the zoom.
            val gridColor = Color(0xFF1A1A1A)
            drawLine(
                color = gridColor,
                start = Offset(0f, size.height / 2f),
                end = Offset(size.width, size.height / 2f),
                strokeWidth = 0.5f / zoomScale
            )
            drawLine(
                color = gridColor,
                start = Offset(size.width / 2f, 0f),
                end = Offset(size.width / 2f, size.height),
                strokeWidth = 0.5f / zoomScale
            )

            // Trail of visited dots — only show dots for days up to the selected
            // date, so they appear progressively as the timeline advances.
            // Each dot is locked to the accent colour of its own day.
            // Skip dots when color is null (hide zero days feature).
            for ((date, coord) in allCoordsTrail) {
                if (date.isAfter(selectedDate) || date.isBefore(rangeStart)) continue
                val dotColor = dotColorsByDate[date]
                if (dotColor == null) continue  // Skip hidden zero days
                val (lat, lon) = coord
                val center = Offset(lonToX(lon, size.width), latToY(lat, size.height))
                drawCircle(
                    color = if (date == selectedNodeDate) dotColor else dotColor.copy(alpha = 0.55f),
                    radius = (if (date == selectedNodeDate) 3.2f else 2.0f) * dotGrow / zoomScale,
                    center = center
                )
                // Selection halo around the tapped node — outer white ring +
                // inner accent ring, clearly visible at any zoom level.
                if (date == selectedNodeDate) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.9f),
                        radius = 9f * dotGrow / zoomScale,
                        center = center,
                        style = Stroke(width = 1.5f / zoomScale)
                    )
                    drawCircle(
                        color = dotColor,
                        radius = 6f * dotGrow / zoomScale,
                        center = center,
                        style = Stroke(width = 1.5f / zoomScale)
                    )
                }
            }

            // ── Travel arrows ────────────────────────────────────────────────────
            // Once zoomed in close (zoom ≥ 8×), connect consecutive visited days
            // with very thin lines carrying a small arrowhead, showing the
            // direction of travel from one place to the next. Strokes and
            // arrowheads are divided by zoomScale for constant on-screen size.
            // SELECTED segments (via tap) are always drawn — at any zoom level —
            // brighter and slightly thicker, so a picked travel line stays
            // visible even when zooming back out.
            val arrowTrail = allCoordsTrail.entries
                .filter { !it.key.isBefore(rangeStart) && !it.key.isAfter(selectedDate) && dotColorsByDate[it.key] != null }
                .sortedBy { it.key }
            if (arrowTrail.size >= 2 && (zoomScale >= 8f || selectedSegmentDates.isNotEmpty())) {
                fun drawSegment(
                    prev: Pair<Double, Double>,
                    cur: Pair<Double, Double>,
                    lineColor: Color,
                    arrowStroke: Float,
                    headLen: Float
                ) {
                    val y1 = latToY(prev.first, size.height)
                    val x1 = lonToX(prev.second, size.width)
                    val y2 = latToY(cur.first, size.height)
                    var x2 = lonToX(cur.second, size.width)
                    // World wrap: take the shortest path like the marker anim does.
                    if (x2 - x1 > size.width / 2f) x2 -= size.width
                    if (x2 - x1 < -size.width / 2f) x2 += size.width
                    // Draw the segment three times (shifted by ±map width) so
                    // wrapped paths stay visible on both screen edges.
                    for (shiftPx in listOf(-size.width, 0f, size.width)) {
                        val sx1 = x1 + shiftPx
                        val sx2 = x2 + shiftPx
                        drawLine(
                            color = lineColor,
                            start = Offset(sx1, y1),
                            end = Offset(sx2, y2),
                            strokeWidth = arrowStroke
                        )
                        // Arrowhead at 2/3 along the segment, pointing at the
                        // direction of travel.
                        val t = 0.6667f
                        val ax = sx1 + (sx2 - sx1) * t
                        val ay = y1 + (y2 - y1) * t
                        var dx = sx2 - sx1
                        var dy = y2 - y1
                        val len = kotlin.math.sqrt(dx * dx + dy * dy)
                        if (len < 1f) continue
                        dx /= len; dy /= len
                        val nx = -dy
                        val ny = dx
                        val wing = headLen * 0.5f
                        val headPath = Path().apply {
                            moveTo(ax + dx * headLen, ay + dy * headLen)
                            lineTo(ax - nx * wing, ay - ny * wing)
                            lineTo(ax + nx * wing, ay + ny * wing)
                            close()
                        }
                        drawPath(headPath, color = lineColor)
                    }
                }
                for (i in 1 until arrowTrail.size) {
                    val curDate = arrowTrail[i].key
                    val isSelected = curDate in selectedSegmentDates
                    if (!isSelected && zoomScale < 8f) continue
                    val baseColor = dotColorsByDate[curDate] ?: Color(0xFF888888)
                    if (isSelected) {
                        // Soft wide glow underneath + bold full-opacity line on
                        // top, so a selected travel line is unmistakable.
                        drawSegment(
                            prev = arrowTrail[i - 1].value,
                            cur = arrowTrail[i].value,
                            lineColor = baseColor.copy(alpha = 0.30f),
                            arrowStroke = 5f / zoomScale,
                            headLen = 16f / zoomScale
                        )
                        drawSegment(
                            prev = arrowTrail[i - 1].value,
                            cur = arrowTrail[i].value,
                            lineColor = baseColor.copy(alpha = 1f),
                            arrowStroke = 2.4f / zoomScale,
                            headLen = 16f / zoomScale
                        )
                    } else {
                        drawSegment(
                            prev = arrowTrail[i - 1].value,
                            cur = arrowTrail[i].value,
                            lineColor = baseColor.copy(alpha = 0.45f),
                            arrowStroke = 0.8f / zoomScale,
                            headLen = 11.2f / zoomScale
                        )
                    }
                }
            }

            // Secondary location dots — smaller, slightly more transparent dots
            // for positions logged each time the app was opened throughout the day.
            // Only shown for days up to the selected date.
            // Skip dots when color is null (hide zero days feature).
            for ((date, secondaries) in secondaryByDate) {
                if (date.isAfter(selectedDate) || date.isBefore(rangeStart)) continue
                val secColor = dotColorsByDate[date]
                if (secColor == null) continue  // Skip hidden zero days
                for (sec in secondaries) {
                    drawCircle(
                        color = secColor.copy(alpha = 0.35f),
                        radius = 1.3f * dotGrow / zoomScale,
                        center = Offset(lonToX(sec.lon, size.width), latToY(sec.lat, size.height))
                    )
                }
            }

            // Current-day marker — a stylised "person pin" (head + body), tinted
            // by the day's accent colour. Wrap X for world-circling travel.
            if (currentCoords != null) {
                val cx = ((animX.value % size.width) + size.width) % size.width
                val cy = animY.value
                // Lighter "head" tone — blend accent → near-white.
                val headColor = Color(
                    red = (accent.red + (1f - accent.red) * 0.45f).coerceIn(0f, 1f),
                    green = (accent.green + (1f - accent.green) * 0.45f).coerceIn(0f, 1f),
                    blue = (accent.blue + (1f - accent.blue) * 0.45f).coerceIn(0f, 1f),
                    alpha = 1f
                )
                // Halo
                drawCircle(color = accent.halo(0.20f), radius = 22f * dotGrow / zoomScale, center = Offset(cx, cy))
                // Body
                drawCircle(color = accent, radius = 8.5f * dotGrow / zoomScale, center = Offset(cx, cy + 6f * dotGrow / zoomScale))
                // Head
                drawCircle(color = headColor, radius = 6.5f * dotGrow / zoomScale, center = Offset(cx, cy - 7f * dotGrow / zoomScale))
                // Outline
                drawCircle(
                    color = Color(0xFF111111),
                    radius = 8.5f * dotGrow / zoomScale,
                    center = Offset(cx, cy + 6f * dotGrow / zoomScale),
                    style = Stroke(width = 1.5f / zoomScale)
                )
            }
            drawContext.canvas.restore()
        }

        drawContext.canvas.restore()

        // ── Labels, drawn in SCREEN space ────────────────────────────────────
        // Text must be drawn OUTSIDE the zoom transform: inside it, text
        // sizes become sub-pixel in canvas units and the renderer collapses
        // every letter of a word onto one point. Screen-space drawing also
        // keeps labels at a constant, readable dp size at any zoom.
        val native = drawContext.canvas.nativeCanvas
        // Occupied screen-space label bounds (l, t, r, b) for overlap
        // prevention — a label is only drawn if it fits without touching
        // any already-drawn label.
        val occupiedBounds = ArrayList<FloatArray>(0)
        fun overlaps(l: Float, t: Float, r: Float, b: Float): Boolean {
            for (o in occupiedBounds) {
                if (l < o[2] && r > o[0] && t < o[3] && b > o[1]) return true
            }
            return false
        }

        // Country names — uppercase, centred. A name only shows once the
        // country's bbox comfortably contains the rendered text (so long
        // names / small countries wait for deeper zoom) AND it doesn't
        // overlap another visible label.
        if (zoomScale >= 6f && countryLabels.isNotEmpty()) {
            val countryPaint = android.graphics.Paint().apply {
                color = android.graphics.Color.argb(210, 0x8C, 0x8C, 0x8C)
                textSize = 13.dp.toPx()
                textAlign = android.graphics.Paint.Align.CENTER
                isAntiAlias = true
                isFakeBoldText = true
                letterSpacing = 0.08f
            }
            val rankMinZoom = floatArrayOf(6f, 8f, 11f, 15f, 20f)
            for (country in countryLabels) {
                if (zoomScale < rankMinZoom[country.rank.coerceIn(0, 4)]) continue
                val sx = wrappedScreenX(lonToX(country.lon, size.width), 300f) ?: continue
                val sy = latToY(country.lat, size.height) * zoomScale + zoomOffset.y
                if (sx < -200f || sx > size.width + 200f || sy < -100f || sy > size.height + 100f) continue
                val text = country.name.uppercase()
                val w = countryPaint.measureText(text)
                val h = countryPaint.textSize
                val countryWpx = (country.wDeg / 360.0 * size.width * zoomScale).toFloat()
                val countryHpx = (country.hDeg / 180.0 * size.height * zoomScale).toFloat()
                // The label must fit inside the country with margin.
                if (countryWpx < w * 1.25f || countryHpx < h * 1.7f) continue
                val l = sx - w / 2f
                val t = sy - h
                val r = sx + w / 2f
                val b = sy + h * 0.3f
                if (overlaps(l, t, r, b)) continue
                occupiedBounds.add(floatArrayOf(l, t, r, b))
                native.drawText(text, sx, sy, countryPaint)
            }
        }

        // Cities — small dots + labels, only once deeply zoomed in
        // (zoom ≥ 25× → ≥ 1M, ≥ 45× → ≥ 250k, ≥ 80× → ≥ 50k), skipping
        // any label that would overlap an existing label.
        if (zoomScale >= 25f && cities.isNotEmpty()) {
            val maxRank = when {
                zoomScale >= 80f -> 4
                zoomScale >= 45f -> 3
                else -> 2
            }
            val cityDot = Color(0xFF888888)
            val cityPaint = android.graphics.Paint().apply {
                color = android.graphics.Color.argb(220, 0x99, 0x99, 0x99)
                textSize = 11.dp.toPx()
                isAntiAlias = true
            }
            val dotR = 1.5.dp.toPx()
            for (city in cities) {
                if (city.rank > maxRank) break  // list is sorted big → small
                val sx = wrappedScreenX(lonToX(city.lon, size.width), 300f) ?: continue
                val sy = latToY(city.lat, size.height) * zoomScale + zoomOffset.y
                if (sx < -100f || sx > size.width + 100f || sy < -50f || sy > size.height + 50f) continue
                val w = cityPaint.measureText(city.name)
                val h = cityPaint.textSize
                val l = sx + 5.dp.toPx()
                val t = sy - h
                val r = l + w
                val b = sy + dotR
                if (overlaps(l - dotR, t - dotR, r, b)) continue
                occupiedBounds.add(floatArrayOf(l - dotR, t - dotR, r, b))
                drawCircle(color = cityDot, radius = dotR, center = Offset(sx, sy))
                native.drawText(city.name, l, sy, cityPaint)
            }
        }

        // ── Visited-place labels ─────────────────────────────────────────────
        // Once zoomed to city level, name the place each visited dot was
        // logged in. One label per unique place name (repeated stays in the
        // same town produce a single label) and no overlap with any other
        // visible label.
        if (zoomScale >= 25f) {
            val placePaint = android.graphics.Paint().apply {
                color = android.graphics.Color.argb(235, 0xBB, 0xBB, 0xBB)
                textSize = 11.dp.toPx()
                textAlign = android.graphics.Paint.Align.CENTER
                isAntiAlias = true
                isFakeBoldText = true
            }
            val drawnPlaces = HashSet<String>()
            for ((date, coord) in allCoordsTrail) {
                if (date.isAfter(selectedDate) || date.isBefore(rangeStart)) continue
                // Label is the city part of "City, Region, Country".
                val label = labelForDate(date)?.split(",")?.firstOrNull()?.trim()
                if (label.isNullOrBlank() || !drawnPlaces.add(label)) continue
                val sx = wrappedScreenX(lonToX(coord.second, size.width), 300f) ?: continue
                val sy = latToY(coord.first, size.height) * zoomScale + zoomOffset.y
                if (sx < -100f || sx > size.width + 100f || sy < -60f || sy > size.height + 60f) continue
                val w = placePaint.measureText(label)
                val h = placePaint.textSize
                val l = sx - w / 2f
                val t = sy - 10.dp.toPx() - h
                val r = sx + w / 2f
                val b = sy - 8.dp.toPx()
                if (overlaps(l, t, r, b)) continue
                occupiedBounds.add(floatArrayOf(l, t, r, b))
                native.drawText(label, sx, t + h, placePaint)
            }
        }

        // ── Dominant-country detection ───────────────────────────────────────
        // Among countries whose bbox covers >50% of the screen, report the one
        // with the SMALLEST bbox — the most specific country filling the view.
        // (Picking the largest coverage made big neighbours' bboxes like Croatia
        // or Serbia always swallow small countries such as Slovenia or Bosnia.)
        if (countryLabels.isNotEmpty()) {
            var bestName: String? = null
            var bestArea = Float.MAX_VALUE
            val screenArea = size.width * size.height
            for (c in countryLabels) {
                val w = (c.wDeg / 360.0 * size.width * zoomScale).toFloat()
                val h = (c.hDeg / 180.0 * size.height * zoomScale).toFloat()
                if (w * h <= 0.5f * screenArea) continue
                val sx = wrappedScreenX(lonToX(c.lon, size.width), 300f) ?: continue
                val sy = latToY(c.lat, size.height) * zoomScale + zoomOffset.y
                val iw = minOf(sx + w / 2f, size.width) - maxOf(sx - w / 2f, 0f)
                val ih = minOf(sy + h / 2f, size.height) - maxOf(sy - h / 2f, 0f)
                if (iw <= 0f || ih <= 0f) continue
                val coverage = iw * ih / screenArea
                if (coverage > 0.5f && w * h < bestArea) {
                    bestArea = w * h
                    bestName = c.name
                }
            }
            val dominant = bestName
            if (dominant != lastDominantCountry) {
                lastDominantCountry = dominant
                onDominantCountry(dominant)
            }
        }
    }
}

/**
 * Looks up a country fact with fuzzy name matching — the map's country
 * detection uses Natural Earth names which occasionally differ from the
 * facts keys (e.g. "North Macedonia" vs "Macedonia").
 */
private fun lookupCountryFact(
    facts: Map<String, CountryFacts.Fact>,
    name: String?
): CountryFacts.Fact? {
    if (name == null) return null
    facts[name]?.let { return it }
    val normalized = name.lowercase()
        .removePrefix("north ").removePrefix("the ")
        .replace(".", "").trim()
    // Containment both ways catches NE abbreviations like
    // "Bosnia and Herz." vs "Bosnia and Herzegovina".
    return facts.entries.firstOrNull {
        val k = it.key.lowercase().replace(".", "").trim()
        k == normalized ||
            k.removePrefix("north ").removePrefix("the ") == normalized ||
            (k.length > 5 && normalized.length > 5 &&
                (k.contains(normalized) || normalized.contains(k)))
    }?.value
}

/** ISO-3166 alpha-2 code → emoji flag (e.g. "SI" → 🇸🇮). */
private fun flagEmoji(iso2: String?): String {
    if (iso2 == null || iso2.length != 2) return ""
    val base = 0x1F1E6 - 'A'.code
    val sb = StringBuilder()
    for (ch in iso2.uppercase()) sb.append(Character.toChars(base + ch.code))
    return sb.toString()
}

/**
 * Country fact row: prefers a single line "label  value (pron)" and only
 * wraps onto further lines when the text does not fit the panel width.
 * When [onClick] is provided the whole row is tappable (used for TTS).
 */
@Composable
private fun CountryFactLine(
    label: String,
    value: String,
    pron: String?,
    accent: Color,
    onClick: (() -> Unit)? = null
) {
    val text = buildAnnotatedString {
        withStyle(SpanStyle(color = Color(0xFF888888), fontSize = 11.sp)) {
            append("$label  ")
        }
        withStyle(SpanStyle(color = Color.White, fontSize = 12.sp)) {
            append(value)
        }
        if (pron != null) {
            withStyle(SpanStyle(color = Color(0xFF999999), fontSize = 10.sp)) {
                append(" ($pron)")
            }
        }
    }
    Text(
        text = text,
        softWrap = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick)
                else Modifier
            )
    )
}

/** Human-friendly population: 1.41B / 33.9M / 590k. */
private fun formatPopulation(pop: Long): String = when {
    pop >= 1_000_000_000 -> String.format("%.2fB", pop / 1e9)
    pop >= 1_000_000 -> String.format("%.1fM", pop / 1e6)
    pop >= 1_000 -> "${pop / 1_000}k"
    else -> pop.toString()
}

/** Equirectangular projection: lon ∈ [-180, 180] → [0, width]. */
private fun lonToX(lon: Double, width: Float): Float =
    ((lon + 180.0) / 360.0 * width).toFloat()

/** Equirectangular projection: lat ∈ [90, -90] → [0, height]. */
private fun latToY(lat: Double, height: Float): Float =
    ((90.0 - lat) / 180.0 * height).toFloat()

// ── Side info panel ─────────────────────────────────────────────────────────

@Composable
private fun MapInfoPanel(
    date: LocalDate,
    dominantCountry: String? = null,
    stats: DayStats,
    statsLoading: Boolean,
    countriesVisited: Int,
    distanceTravelledKm: Double = 0.0,
    onCountriesClick: () -> List<String>,
    onPointsClick: () -> List<Pair<String, Int>>,
    onGetIgnoredCountries: () -> Set<String>,
    onAddIgnoredCountry: (String) -> Unit,
    onRemoveIgnoredCountry: (String) -> Unit,
    mapStatsHabits: Set<String>,
    mapStatsShowTextHabits: Set<String>,
    textInputHabits: Set<String>,
    onGetHabitValue: (String) -> Int,
    onLoadTextEntries: (String, (List<String>) -> Unit) -> Unit,
    accent: Color,
    listState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
    modifier: Modifier = Modifier
) {
    var showCountriesPopup by remember { mutableStateOf(false) }
    // Distance unit toggle — survives recomposition AND process recreation.
    var distanceInMiles by rememberSaveable { mutableStateOf(true) }
    var showIgnoredDialog  by remember { mutableStateOf(false) }
    var showPointsPopup    by remember { mutableStateOf(false) }
    var countrySectionExpanded by remember { mutableStateOf(true) }

    // Country facts for the dominant-country section (loaded once, lazily).
    val context = LocalContext.current
    var countryFacts by remember { mutableStateOf<Map<String, CountryFacts.Fact>>(emptyMap()) }
    var countryFlags by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(dominantCountry) {
        if (dominantCountry != null && countryFacts.isEmpty()) {
            countryFacts = withContext(Dispatchers.Default) { CountryFacts.load(context) }
            countryFlags = withContext(Dispatchers.Default) { CountryFacts.loadFlags(context) }
        }
    }
    // While a country dominates the screen the stats section auto-collapses,
    // but the user can still expand it manually. Manual overrides are cleared
    // once zooming out removes the dominant country again.
    val statsAutoCollapsed = dominantCountry != null
    var statsUserOverride by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(statsAutoCollapsed) {
        if (!statsAutoCollapsed) statsUserOverride = null
    }
    val statsHidden = statsUserOverride ?: statsAutoCollapsed

    // Text-to-speech for tapping the Hello / Thank-you words.
    val tts = remember {
        android.speech.tts.TextToSpeech(context) { }
    }
    DisposableEffect(Unit) {
        onDispose { tts.shutdown() }
    }
    fun speakWord(word: String, lang: String) {
        try {
            val loc = java.util.Locale.forLanguageTag(lang)
            // Prefer a native voice for the language when the engine has one;
            // otherwise setLanguage falls back to the default voice.
            val voice = tts.voices?.firstOrNull { it.locale.language == loc.language }
            if (voice != null) tts.voice = voice else tts.language = loc
            tts.speak(word, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "country_word")
        } catch (_: Exception) {
        }
    }

    // Text entries for habits that have "show text" enabled — loaded asynchronously.
    // Each load completes via a callback, so update Compose state inside the callback
    // instead of assigning the result map before those callbacks have returned.
    var textEntries by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    LaunchedEffect(date, mapStatsShowTextHabits, textInputHabits) {
        val showTextHabits = mapStatsShowTextHabits.intersect(textInputHabits)
        textEntries = emptyMap()
        if (showTextHabits.isEmpty()) return@LaunchedEffect

        for (habitName in showTextHabits) {
            onLoadTextEntries(habitName) { entries ->
                textEntries = if (entries.isNotEmpty()) {
                    textEntries + (habitName to entries)
                } else {
                    textEntries - habitName
                }
            }
        }
    }

    Column(
        modifier = modifier
            .background(Color(0xFF0E0E0E))
            .fillMaxHeight()
    ) {
        // ── Fixed date header (not scrollable) ────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0E0E0E))
                .padding(12.dp)
        ) {
            Text(
                text = date.format(MAP_DATE_FMT),
                color = Color.White,
                fontSize = 14.sp
            )
        }

        // ── Collapsible stats section ─────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0E0E0E))
                .padding(horizontal = 12.dp)
        ) {
            Column {
                // Stats toggle header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { statsUserOverride = !statsHidden }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Stats",
                        color = Color(0xFF888888),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (statsHidden) "+" else "−",
                        color = accent,
                        fontSize = 16.sp
                    )
                }

                // Stats content (collapsible)
                if (!statsHidden) {
                    Column {
                        ClickableStatLine(
                            label = "Day points",
                            value = stats.totalPoints.toString(),
                            accent = accent,
                            onClick = { showPointsPopup = true }
                        )
                        StatLine(
                            "Monthly avg",
                            String.format("%.1f", stats.monthlyAverage),
                            accent
                        )
                        StatLine("Streak",      if (statsLoading) "..." else "${stats.streakDays} d",     accent)
                        StatLine("Anti-streak", if (statsLoading) "..." else "${stats.antiStreakDays} d", accent)
                        ClickableStatLine(
                            label = "Countries",
                            value = countriesVisited.toString(),
                            accent = accent,
                            onClick = { showCountriesPopup = true }
                        )
                        ClickableStatLine(
                            label = "Distance",
                            value = if (distanceInMiles) {
                                String.format(
                                    "%,d mi",
                                    (distanceTravelledKm / 1.609344).roundToInt()
                                )
                            } else {
                                String.format(
                                    "%,d km",
                                    distanceTravelledKm.roundToInt()
                                )
                            },
                            accent = accent,
                            onClick = { distanceInMiles = !distanceInMiles }
                        )
                    }
                }
            }
        }

        // ── Dominant-country facts section ───────────────────────────────────
        // Appears when one country fills >50% of the map. The stats section
        // auto-collapses while this is visible and restores on zoom-out.
        if (dominantCountry != null) {
            HorizontalDivider(color = Color(0xFF222222))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0E0E0E))
                    .padding(horizontal = 12.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { countrySectionExpanded = !countrySectionExpanded }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = flagEmoji(countryFlags[dominantCountry])
                                .let { if (it.isEmpty()) dominantCountry else "$it  $dominantCountry" },
                            color = accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (countrySectionExpanded) "−" else "+",
                            color = accent,
                            fontSize = 16.sp
                        )
                    }
                    if (countrySectionExpanded) {
                        val fact = lookupCountryFact(countryFacts, dominantCountry)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            if (fact == null) {
                                StatLine("Loading…", "", accent)
                            } else {
                                CountryFactLine("Hello", fact.hello, fact.helloPron, accent) {
                                    speakWord(fact.hello, fact.lang)
                                }
                                CountryFactLine("Thank you", fact.thanks, fact.thanksPron, accent) {
                                    speakWord(fact.thanks, fact.lang)
                                }
                                CountryFactLine("Founded", fact.founded, null, accent)
                                CountryFactLine(
                                    "Population",
                                    "${formatPopulation(fact.population)} (${fact.popYear})",
                                    null,
                                    accent
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── Divider between stats and habits ─────────────────────────────────
        if (mapStatsHabits.isNotEmpty()) {
            HorizontalDivider(color = Color(0xFF222222))
        }

        // ── Habit info section (separate, always scrollable) ─────────────────
        if (mapStatsHabits.isNotEmpty()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(12.dp)
            ) {
                items(mapStatsHabits.toList()) { habitName ->
                    val isShowText = habitName in mapStatsShowTextHabits && habitName in textInputHabits
                    if (isShowText) {
                        // Show only text entries for this habit, not the count
                        Column {
                            Text(
                                text = habitName,
                                color = accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val entries = textEntries[habitName]
                            if (entries != null && entries.isNotEmpty()) {
                                for (entry in entries) {
                                    Text(
                                        text = entry,
                                        color = Color(0xFF999999),
                                        fontSize = 10.sp,
                                        maxLines = 2,
                                        modifier = Modifier.padding(start = 8.dp, top = 1.dp, bottom = 2.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        val value = onGetHabitValue(habitName)
                        StatLine(habitName, value.toString(), accent)
                    }
                }
            }
        }
    }

    if (showCountriesPopup) {
        val countries = remember { onCountriesClick() }
        SimpleListPopup(
            title = "Countries visited",
            items = countries,
            accent = accent,
            onDismiss = { showCountriesPopup = false },
            onEditIgnored = { showIgnoredDialog = true }
        )
    }

    if (showIgnoredDialog) {
        IgnoredCountriesDialog(
            ignoredNames = remember(showIgnoredDialog) { onGetIgnoredCountries().sorted() },
            accent = accent,
            onAdd = onAddIgnoredCountry,
            onRemove = onRemoveIgnoredCountry,
            onDismiss = { showIgnoredDialog = false }
        )
    }

    if (showPointsPopup) {
        val breakdown = remember { onPointsClick() }
        HabitBreakdownPopup(
            items = breakdown,
            accent = accent,
            onDismiss = { showPointsPopup = false }
        )
    }
}

@Composable
private fun StatLine(label: String, value: String, accent: Color = Color.White) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = Color(0xFF888888), fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(text = value, color = accent, fontSize = 14.sp)
    }
}

/** A stat row whose value text is tappable (underlined hint via colour). */
@Composable
private fun ClickableStatLine(label: String, value: String, accent: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = Color(0xFF888888), fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(
            text = value,
            color = accent,
            fontSize = 14.sp,
            modifier = Modifier.clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onClick
            )
        )
    }
}

// ── Popup: scrollable list of strings ───────────────────────────────────────

@Composable
private fun SimpleListPopup(
    title: String,
    items: List<String>,
    accent: Color,
    onDismiss: () -> Unit,
    onEditIgnored: (() -> Unit)? = null
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .tailPanel(accent = null)
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, color = accent, fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (onEditIgnored != null) {
                    TextButton(onClick = onEditIgnored) {
                        Text("Edit", color = Color(0xFF999999), fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = Color(0xFF222222))
            Spacer(Modifier.height(4.dp))
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(items) { item ->
                    Text(
                        text = item,
                        color = Color(0xFFCCCCCC),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }
        }
    }
}

// ── Popup: habit breakdown (name + points) ───────────────────────────────────

@Composable
private fun HabitBreakdownPopup(
    items: List<Pair<String, Int>>,
    accent: Color,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .tailPanel(accent = null)
                .padding(16.dp)
        ) {
            Text("Habits today", color = accent, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = Color(0xFF222222))
            Spacer(Modifier.height(4.dp))
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(items) { (name, pts) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(name, color = Color(0xFFCCCCCC), fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(pts.toString(), color = accent, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

// ── Popup: location timeline (all date → location pairs) ────────────────────

/**
 * Normalizes text by removing diacritics and converting to lowercase.
 * This makes search more forgiving: 'a' matches 'ā', 'á', 'à', 'ä', etc.,
 * and Turkish 'i' symbols (İ, ı, I, i) all match each other.
 */
private fun normalizeForSearch(text: String): String {
    val normalized = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
    return normalized.replace("\\p{M}".toRegex(), "").lowercase()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LocationTimelinePopup(
    entries: List<Pair<LocalDate, String>>,
    selectedDate: LocalDate,
    accent: Color,
    onNavigate: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
    onGetCoords: (LocalDate) -> Pair<Double, Double>?,
    onSetCoords: (LocalDate, Double, Double) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    
    val filteredEntries = remember(searchQuery, entries) {
        if (searchQuery.isBlank()) {
            entries
        } else {
            val query = normalizeForSearch(searchQuery.trim())
            entries.filter { (_, label) ->
                normalizeForSearch(label).contains(query)
            }
        }
    }
    
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = filteredEntries.indexOfFirst { it.first == selectedDate }
            .coerceAtLeast(0)
    )

    // Track which date's coordinates are being edited via long-press
    var editingCoordsDate by remember { mutableStateOf<LocalDate?>(null) }
    var coordsText by remember { mutableStateOf("") }
    val context = LocalContext.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 480.dp, max = 700.dp)
                .fillMaxHeight(0.75f)
                .tailPanel(accent = null)
                .padding(16.dp)
        ) {
            Text("Location Timeline", color = accent, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = Color(0xFF222222))
            Spacer(Modifier.height(8.dp))
            
            // Search input field
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search locations...", fontSize = 12.sp, color = Color(0xFF555555)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = Color(0xFF333333),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = accent
                ),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
            )
            
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = Color(0xFF222222))
            Spacer(Modifier.height(4.dp))
            
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth()
            ) {
                items(filteredEntries) { (date, label) ->
                    val isSelected = date == selectedDate
                    val isEditingCoords = editingCoordsDate == date

                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onNavigate(date) },
                                    onLongClick = {
                                        val coords = onGetCoords(date)
                                        coordsText = if (coords != null) {
                                            "${coords.first}, ${coords.second}"
                                        } else ""
                                        editingCoordsDate = date
                                    }
                                )
                                .padding(vertical = 5.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = date.format(MAP_DATE_FMT),
                                color = if (isSelected) accent else Color(0xFF888888),
                                fontSize = 12.sp,
                                modifier = Modifier.width(140.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = label,
                                color = if (isSelected) Color.White else Color(0xFFCCCCCC),
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Editable coordinates field — shown when long-pressed
                        if (isEditingCoords) {
                            val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 152.dp, top = 2.dp, bottom = 4.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = coordsText,
                                    onValueChange = { coordsText = it },
                                    placeholder = {
                                        Text("lat,lon", fontSize = 12.sp, color = Color(0xFF555555))
                                    },
                                    singleLine = true,
                                    modifier = Modifier.widthIn(min = 180.dp, max = 260.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = accent,
                                        unfocusedBorderColor = Color(0xFF333333),
                                        focusedTextColor = Color(0xFFCCCCCC),
                                        unfocusedTextColor = Color(0xFFCCCCCC),
                                        cursorColor = accent
                                    ),
                                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(onDone = {
                                        val trimmed = coordsText.trim()
                                        if (trimmed.isEmpty()) {
                                            editingCoordsDate = null
                                        } else {
                                            val parsed = parseCoordsInput(trimmed)
                                            if (parsed != null) {
                                                onSetCoords(date, parsed.first, parsed.second)
                                                editingCoordsDate = null
                                            } else {
                                                Toast.makeText(
                                                    context,
                                                    "Invalid coordinates. Use format: lat,lon",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    })
                                )
                                Spacer(Modifier.width(6.dp))
                                TextButton(onClick = {
                                    clipboardManager.setText(
                                        androidx.compose.ui.text.AnnotatedString(coordsText)
                                    )
                                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                                }, enabled = coordsText.isNotBlank()) {
                                    Text("Copy", color = if (coordsText.isNotBlank()) accent else Color(0xFF444444), fontSize = 11.sp)
                                }
                                TextButton(onClick = {
                                    val pasted = clipboardManager.getText()?.text ?: ""
                                    if (pasted.isNotBlank()) {
                                        val parsed = parseCoordsInput(pasted.trim())
                                        if (parsed != null) {
                                            coordsText = "$pasted"
                                            onSetCoords(date, parsed.first, parsed.second)
                                            editingCoordsDate = null
                                        } else {
                                            coordsText = pasted
                                            Toast.makeText(
                                                context,
                                                "Invalid coordinates. Use format: lat,lon",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                }) {
                                    Text("Paste", color = Color(0xFF999999), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Parses a "lat,lon" string. Returns (lat, lon) or null if invalid. */
private fun parseCoordsInput(input: String): Pair<Double, Double>? {
    val parts = input.split(",").map { it.trim() }
    if (parts.size != 2) return null
    return try {
        val lat = parts[0].toDouble()
        val lon = parts[1].toDouble()
        if (lat in -90.0..90.0 && lon in -180.0..180.0) Pair(lat, lon) else null
    } catch (_: NumberFormatException) {
        null
    }
}

// ── Ignored-country editor dialog ───────────────────────────────────────────

/**
 * Dialog that shows the current ignored-country list and lets the user
 * add new entries or remove existing ones.
 */
@Composable
private fun IgnoredCountriesDialog(
    ignoredNames: List<String>,
    accent: Color,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var inputText by remember { mutableStateOf("") }
    // Local mutable copy so removals feel instant without waiting for a
    // recomposition triggered by the ViewModel version bump.
    var localList by remember(ignoredNames) { mutableStateOf(ignoredNames) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .tailPanel(accent = null)
                .padding(16.dp)
        ) {
            Text("Ignored country names", color = accent, fontSize = 14.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                "Names in this list are excluded from the countries count.",
                color = Color(0xFF777777),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = Color(0xFF222222))
            Spacer(Modifier.height(6.dp))

            // ── Add row ──────────────────────────────────────────────────
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Add name…", fontSize = 12.sp, color = Color(0xFF555555)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = accent,
                        unfocusedBorderColor = Color(0xFF333333),
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = accent
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        val trimmed = inputText.trim()
                        if (trimmed.isNotEmpty() && trimmed !in localList) {
                            onAdd(trimmed)
                            localList = (localList + trimmed).sorted()
                        }
                        inputText = ""
                    })
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    val trimmed = inputText.trim()
                    if (trimmed.isNotEmpty() && trimmed !in localList) {
                        onAdd(trimmed)
                        localList = (localList + trimmed).sorted()
                    }
                    inputText = ""
                }) {
                    Text("Add", color = accent, fontSize = 13.sp)
                }
            }

            Spacer(Modifier.height(8.dp))

            // ── List of current ignored names ─────────────────────────────
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(localList) { name ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = name,
                            color = Color(0xFFCCCCCC),
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            onRemove(name)
                            localList = localList - name
                        }) {
                            Text("✕", color = Color(0xFF666666), fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

// ── Timeline + transport controls ───────────────────────────────────────────

@Composable
private fun TimelineBar(
    firstDate: LocalDate,
    lastDate: LocalDate,
    totalDays: Int,
    selectedDate: LocalDate,
    onScrub: (LocalDate) -> Unit,
    onStepDay: (Int) -> Unit,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    speed: Float,
    onSpeedChange: (Int) -> Unit,
    rangeStart: LocalDate,
    onRangeStartChange: (LocalDate) -> Unit,
    accent: Color,
    clockTimeMinutes: Int? = null,
    dayHasSecondaries: Boolean = false
) {
    var showSpeedDropdown by remember { mutableStateOf(false) }

    val daysFromStart = java.time.temporal.ChronoUnit.DAYS
        .between(firstDate, selectedDate)
        .coerceIn(0L, totalDays.toLong())
        .toInt()

    // Always round to a single decimal place to prevent layout shifts.
    // For days with secondary locations, add a decimal based on time of day.
    val daysDisplay = if (dayHasSecondaries && clockTimeMinutes != null) {
        val fraction = (clockTimeMinutes / 1440.0 * 10).roundToInt() / 10.0
        String.format("%.1f", daysFromStart + fraction)
    } else {
        String.format("%.1f", daysFromStart.toDouble())
    }
    val canStepBack = selectedDate.isAfter(rangeStart)
    val canStepForward = selectedDate.isBefore(lastDate)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF111111))
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Play / pause
            IconButton(onClick = onTogglePlay) {
                if (isPlaying) {
                    Icon(Icons.Default.Pause, contentDescription = "Pause", tint = accent)
                } else {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = accent)
                }
            }
            Spacer(Modifier.width(6.dp))
            
            Box {
                Text(
                    text = if (speed == -1f) "Auto" else "${if (speed == speed.toLong().toFloat()) speed.toLong() else speed}×",
                    color = Color(0xFFAAAAAA),
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clickable { showSpeedDropdown = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
                
                androidx.compose.material3.DropdownMenu(
                    expanded = showSpeedDropdown,
                    onDismissRequest = { showSpeedDropdown = false },
                    modifier = Modifier.background(Color(0xFF1A1A1A))
                ) {
                    PLAY_SPEEDS.forEachIndexed { index, s ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                Text(
                                    text = if (s == -1f) "Auto" else "${if (s == s.toLong().toFloat()) s.toLong() else s}×",
                                    color = if (s == speed) accent else Color.White
                                )
                            },
                            onClick = {
                                onSpeedChange(index)
                                showSpeedDropdown = false
                            }
                        )
                    }
                }
            }
            
            Spacer(Modifier.width(8.dp))
            // Slider takes the rest of the row. A second, draggable "range
            // start" marker (same look as the main thumb) sits on the same
            // track: everything to its left is greyed out on the timeline and
            // hidden from the map, and playback starts from it.
            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val thumbInset = 10.dp
                val trackSpan = (maxWidth - thumbInset * 2).coerceAtLeast(1.dp)
                val totalForFrac = totalDays.coerceAtLeast(1)
                val startFrac = (java.time.temporal.ChronoUnit.DAYS
                    .between(firstDate, rangeStart)
                    .coerceIn(0L, totalForFrac.toLong()).toFloat() / totalForFrac)
                val markerXDp = thumbInset + trackSpan * startFrac
                Slider(
                    value = daysFromStart.toFloat(),
                    valueRange = 0f..totalDays.coerceAtLeast(1).toFloat(),
                    onValueChange = { v ->
                        val newDate = firstDate.plusDays(v.toLong())
                        onScrub(newDate)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = SliderDefaults.colors(
                        thumbColor = accent,
                        activeTrackColor = accent.darker(0.8f),
                        inactiveTrackColor = Color(0xFF333333)
                    )
                )
                // Grey bar + marker drawn over the slider's active track.
                Canvas(modifier = Modifier.matchParentSize()) {
                    val barH = 4.dp.toPx()
                    val cy = size.height / 2f
                    val markerX = markerXDp.toPx()
                    drawRect(
                        color = Color(0xFF333333),
                        topLeft = Offset(0f, cy - barH / 2f),
                        size = androidx.compose.ui.geometry.Size(markerX, barH)
                    )
                    drawCircle(
                        color = Color(0xFF141414),
                        radius = 10.dp.toPx(),
                        center = Offset(markerX, cy)
                    )
                    drawCircle(
                        color = accent,
                        radius = 8.dp.toPx(),
                        center = Offset(markerX, cy)
                    )
                }
                // ── Drag-only gesture layer for BOTH markers ─────────────────
                // A plain tap anywhere on the track does nothing — markers
                // only move when a drag STARTS near them (within ~24dp). The
                // overlay also swallows every pointer event, so the Material
                // slider underneath never snaps its thumb to a random tap.
                val mainMarkerXDp = thumbInset + trackSpan *
                    (daysFromStart.toFloat() / totalForFrac)
                val markerXs by rememberUpdatedState<Pair<Dp, Dp>>(markerXDp to mainMarkerXDp)
                val handleMarkerDrag by rememberUpdatedState({ xDp: Dp, isStart: Boolean ->
                    val frac = ((xDp - thumbInset) / trackSpan).coerceIn(0f, 1f)
                    val d = firstDate.plusDays((frac * totalForFrac).toLong())
                    if (isStart) {
                        // The start marker can never pass the main marker.
                        val nd = if (d.isAfter(selectedDate)) selectedDate else d
                        onRangeStartChange(nd)
                    } else {
                        val nd = when {
                            d.isBefore(rangeStart) -> rangeStart
                            d.isAfter(lastDate) -> lastDate
                            else -> d
                        }
                        onScrub(nd)
                    }
                })
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(firstDate, totalForFrac) {
                            var activeStart: Boolean? = null
                            fun near(x: Dp, m: Dp) = kotlin.math.abs((x - m).value) <= 24f
                            detectDragGestures(
                                onDragStart = { off ->
                                    val x = off.x.toDp()
                                    val (sx, mx) = markerXs
                                    val nearStart = near(x, sx)
                                    val nearMain = near(x, mx)
                                    activeStart = when {
                                        nearStart && nearMain ->
                                            (x - sx).value <= (x - mx).value
                                        nearStart -> true
                                        nearMain -> false
                                        else -> null  // too far from either marker
                                    }
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val isStart = activeStart
                                    if (isStart != null) {
                                        handleMarkerDrag(change.position.x.toDp(), isStart)
                                    }
                                },
                                onDragEnd = { activeStart = null },
                                onDragCancel = { activeStart = null }
                            )
                        }
                )
            }
            Spacer(Modifier.width(4.dp))
            // ── Step-by-day controls (sit right next to the day counter) ──
            RepeatIconButton(
                onClick = { if (canStepBack) onStepDay(-1) },
                enabled = canStepBack
            ) {
                Text(
                    text = "‹",
                    color = if (canStepBack) Color.White else Color(0xFF444444),
                    fontSize = 22.sp
                )
            }
            Text(
                text = "$daysDisplay / $totalDays",
                color = Color(0xFFAAAAAA),
                fontSize = 11.sp,
                modifier = Modifier.width(80.dp)
            )
            RepeatIconButton(
                onClick = { if (canStepForward) onStepDay(1) },
                enabled = canStepForward
            ) {
                Text(
                    text = "›",
                    color = if (canStepForward) Color.White else Color(0xFF444444),
                    fontSize = 22.sp
                )
            }
        }
    }
}

// ── Add secondary location dialog ──────────────────────────────────────────

/**
 * Dialog for manually adding a secondary location by pasting an address
 * (e.g. from Google Maps). The address is forward-geocoded to get coords.
 * Also allows setting the time of day for the visit via swipe wheel pickers.
 * Includes a toggle for showing all locations on the map.
 */
@Composable
private fun AddSecondaryLocationDialog(
    date: LocalDate,
    accent: Color,
    showAll: Boolean,
    existingSecondaries: List<SecondaryLocation>,
    onShowAllChange: (Boolean) -> Unit,
    onAdd: (address: String, timeMinutes: Int) -> Unit,
    onRemove: (index: Int) -> Unit,
    onUpdateTime: (index: Int, newTimeMinutes: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var addressText by remember { mutableStateOf("") }
    val now = java.time.LocalTime.now()
    var selectedHour by remember { mutableStateOf(now.hour) }
    var selectedMinute by remember { mutableStateOf(now.minute) }
    var editingIndex by remember { mutableStateOf<Int?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .tailPanel(accent = null)
                .padding(16.dp)
        ) {
            Text("Locations for ${date.format(MAP_DATE_FMT)}", color = accent, fontSize = 14.sp)
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = Color(0xFF222222))
            Spacer(Modifier.height(8.dp))

            // ── Existing secondary locations ──
            if (existingSecondaries.isNotEmpty()) {
                Text("Existing locations:", color = Color(0xFF888888), fontSize = 11.sp)
                Spacer(Modifier.height(4.dp))
                existingSecondaries.forEachIndexed { idx, sec ->
                    val isEditing = editingIndex == idx
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = sec.label,
                            color = Color(0xFFCCCCCC),
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1
                        )
                        if (isEditing) {
                            // Inline time editor for this entry
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TimeWheelPicker(
                                    hour24 = sec.timeMinutes / 60,
                                    minute = sec.timeMinutes % 60,
                                    onTimeChange = { h, m ->
                                        onUpdateTime(idx, h * 60 + m)
                                    },
                                    accent = accent,
                                    compact = true
                                )
                            }
                            TextButton(onClick = { editingIndex = null }) {
                                Text("Done", color = accent, fontSize = 11.sp)
                            }
                        } else {
                            Text(
                                text = String.format("%02d:%02d", sec.timeMinutes / 60, sec.timeMinutes % 60),
                                color = Color(0xFF999999),
                                fontSize = 11.sp,
                                modifier = Modifier.clickable { editingIndex = idx }
                            )
                            Spacer(Modifier.width(4.dp))
                            TextButton(
                                onClick = { onRemove(idx) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                            ) {
                                Text("✕", color = Color(0xFF666666), fontSize = 14.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = Color(0xFF222222))
                Spacer(Modifier.height(8.dp))
            }

            // ── Add new location ──
            Text("Add new location", color = Color(0xFFCCCCCC), fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                "Paste a Google Maps address or place name. It will be geocoded to coordinates.",
                color = Color(0xFF777777),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = addressText,
                onValueChange = { addressText = it },
                placeholder = { Text("Address or place name…", fontSize = 12.sp, color = Color(0xFF555555)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    unfocusedBorderColor = Color(0xFF333333),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    cursorColor = accent
                ),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp)
            )

            Spacer(Modifier.height(12.dp))

            // Show all locations toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Show all locations", color = Color(0xFFCCCCCC), fontSize = 13.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = showAll,
                    onCheckedChange = onShowAllChange,
                    colors = androidx.compose.material3.SwitchDefaults.colors(
                        checkedTrackColor = accent,
                        checkedThumbColor = Color.White,
                        uncheckedTrackColor = Color(0xFF333333),
                        uncheckedThumbColor = Color(0xFF888888)
                    )
                )
            }

            Spacer(Modifier.height(12.dp))

            Text("Time of visit:", color = Color(0xFF888888), fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))

            // Wheel-based time picker with AM/PM
            TimeWheelPicker(
                hour24 = selectedHour,
                minute = selectedMinute,
                onTimeChange = { h, m ->
                    selectedHour = h
                    selectedMinute = m
                },
                accent = accent
            )

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = Color(0xFF888888), fontSize = 13.sp)
                }
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = {
                        val timeMinutes = selectedHour * 60 + selectedMinute
                        onAdd(addressText.trim(), timeMinutes)
                    },
                    enabled = addressText.isNotBlank()
                ) {
                    Text("Add", color = if (addressText.isNotBlank()) accent else Color(0xFF444444), fontSize = 13.sp)
                }
            }
        }
    }
}

