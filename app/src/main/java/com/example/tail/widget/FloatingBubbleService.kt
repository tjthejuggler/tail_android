package com.example.tail.widget

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.example.tail.MainActivity
import com.example.tail.R
import com.example.tail.data.AiIconRepository
import com.example.tail.data.AppSettings
import com.example.tail.data.health.GarminRepository
import com.example.tail.data.health.GarminType
import com.example.tail.data.HabitIncrementBus
import com.example.tail.data.HabitTimestampRepository
import com.example.tail.data.HabitsRepository
import com.example.tail.data.PcEventQueueProcessor
import com.example.tail.data.SettingsRepository
import com.example.tail.data.appIconMonochromeOf
import com.example.tail.data.appPackageNameOf
import com.example.tail.data.bridge.bridgeCandidates
import com.example.tail.data.bridge.PC_TODAY_SNAPSHOT_PERIODIC_MS
import com.example.tail.data.bridge.holdPcEventLongPoll
import com.example.tail.data.bridge.pushPcTodaySnapshot
import com.example.tail.data.dateString
import com.example.tail.data.loadAppIconBitmap
import com.example.tail.data.renderTextIconBitmap
import com.example.tail.data.secondaryValueKey
import com.example.tail.data.textIconCharOf
import com.example.tail.ui.common.getHabitIconRes
import com.example.tail.ui.timer.HabitCountdownRun
import com.example.tail.ui.timer.countdownRecordedMinutes
import com.example.tail.ui.timer.CountdownAlarm
import com.example.tail.data.CountdownEndAlert
import com.example.tail.ui.timer.CountdownFinishSound
import com.example.tail.ui.timer.formatCountdownRemaining
import com.example.tail.ui.timer.notifyCountdownCompleted
import com.example.tail.widget.bubble.BubbleStateStore
import com.example.tail.widget.bubble.FloatingBubbleNotification
import com.example.tail.widget.bubble.HabitTimerBubbleKeeper
import java.time.LocalDate
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Foreground service that displays a draggable floating bubble over other apps.
 *
 * The bubble shows the Tail app icon and can be:
 *  - Dragged anywhere on the screen
 *  - Dismissed by dragging to the X zone at the bottom center
 *  - Tapped to start/stop the trigger habit's timer — while it runs, the live
 *    elapsed time is shown in a small pill right above the bubble
 *  - Long-pressed to stop a running timer (recording it) and open the Tail app
 *  - Stopped automatically when the trigger app closes/leaves the foreground —
 *    a still-running timer is stopped and recorded at that moment
 *    (see [ACTION_TRIGGER_APP_LEFT])
 *
 * Requires [android.Manifest.permission.SYSTEM_ALERT_WINDOW] ("draw over other apps").
 */
class FloatingBubbleService : Service() {

    companion object {
        /**
         * How long to stay alive after the trigger app left while a timer was
         * running: the increment flash shows for ~3 s and [onDestroy] would
         * tear it down, so the actual stopSelf() waits out the flash.
         */
        private const val LINGER_STOP_DELAY_MS = 3500L

        /** Habit icon size inside the persistent timer chip (dp). */
        private const val CHIP_ICON_SIZE_DP = 22

        /**
         * Asks the bubble/chip windows to draw over the lock screen.
         * Best-effort: honoured for TYPE_APPLICATION_OVERLAY on most
         * devices, but some OEM keyguards block overlays regardless.
         */
        @Suppress("DEPRECATION")
        private val LOCK_FLAGS = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED

        /** dp → px helper */
        private fun Int.dp(resources: Resources): Int =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                this.toFloat(),
                resources.displayMetrics
            ).toInt()

        /**
         * Action to stop the bubble from anywhere (e.g. notification action).
         * Ends any running session first — the user asked for a stop, and a
         * timer must never keep counting with its only visible control gone.
         * The monitor's hide-without-stopping requests use
         * [ACTION_CANCEL_BUBBLE] instead.
         */
        const val ACTION_STOP_BUBBLE = "com.example.tail.widget.STOP_BUBBLE"

        /**
         * Action sent by [WidgetTriggerService] (screen-off sweep / orphan
         * sweep) to stop and record timed sessions WITHOUT showing a bubble:
         * names the habits in [EXTRA_STOP_HABITS] whose timers must end, and
         * [EXTRA_END_MULTI] when a live multi-timer group must be ended as a
         * whole. Guarantees a timer can never keep counting invisibly after
         * its trigger app is gone.
         */
        const val ACTION_STOP_TIMERS = "com.example.tail.widget.STOP_TIMERS"

        /**
         * Action sent by [WidgetTriggerService] when the bubble must hide
         * WITHOUT ending any running timer (monitor shutdown / trigger apps
         * deconfigured) — the session is meant to resume when the bubble
         * comes back. User-facing stop requests use [ACTION_STOP_BUBBLE],
         * which ends sessions.
         */
        const val ACTION_CANCEL_BUBBLE = "com.example.tail.widget.CANCEL_BUBBLE"

        /**
         * Action sent by [WidgetTriggerService] when Tail itself is in the
         * foreground AND a persistent timer (started in another app) is still
         * running: the bubble shows over Tail in "tail mode" — with the timed
         * habit's icon, the live elapsed time and tap-to-stop.
         */
        const val ACTION_TAIL_MODE = "com.example.tail.widget.TAIL_MODE"

        /**
         * Action used by the per-habit "Habit Stopwatch" feature (called "Habit Timer"
         * when this was introduced — the string is kept): the bubble is started from
         * a habit tap, shows the habit's icon and runs its stopwatch over ALL apps until
         * tapped; that tap stops & records the elapsed time and opens the habit's input window / increments it.
         */
        const val ACTION_HABIT_TIMER = "com.example.tail.widget.HABIT_TIMER"

        /** Per-habit "Habit Timer" COUNTDOWN: the [ACTION_HABIT_TIMER] bubble counting DOWN to a wall-clock end ([EXTRA_COUNTDOWN_SECONDS]); at zero the FULL length is recorded. */
        const val ACTION_HABIT_COUNTDOWN = "com.example.tail.widget.HABIT_COUNTDOWN"

        /** AlarmManager wake-up at a countdown's wall-clock end (see ui/timer/CountdownAlarm). */
        const val ACTION_HABIT_COUNTDOWN_FINISH = "com.example.tail.widget.HABIT_COUNTDOWN_FINISH"

        /** A countdown that ended longer ago than this when revived completes silently (no end sound). */
        private const val LATE_COMPLETION_SILENT_AFTER_MS = 60_000L

        /**
         * Action sent by [WidgetTriggerService] when the trigger app left the
         * foreground (closed or switched away from): any still-running habit
         * timer is stopped and recorded before the bubble hides itself.
         */
        const val ACTION_TRIGGER_APP_LEFT = "com.example.tail.widget.TRIGGER_APP_LEFT"

        /**
         * Intent extra: habits whose still-running timers the headless
         * [ACTION_STOP_TIMERS] sweep must stop and record.
         */
        const val EXTRA_STOP_HABITS = "stop_habits"

        /**
         * Intent extra for [ACTION_STOP_TIMERS]: true when a live
         * multi-timer group must be ended and recorded along with the named
         * single timers. Decided by the monitor, which knows the
         * persistent-timer config (a group with any persistent member is
         * left running).
         */
        const val EXTRA_END_MULTI = "end_multi"

        /** Intent extra: name of the habit whose trigger app opened the bubble. */
        const val EXTRA_HABIT_NAME = "habit_name"

        /** Intent extra for [ACTION_HABIT_COUNTDOWN]: the full length in SECONDS. */
        const val EXTRA_COUNTDOWN_SECONDS = "countdown_seconds"

        /** Intent extra for an [ACTION_HABIT_COUNTDOWN] revive: the run's wall-clock end (epoch millis) — a keeper / sticky restart re-arms the recorded countdown with it. */
        const val EXTRA_COUNTDOWN_END_AT = "countdown_end_at"

        /** Intent extra: names of ALL habits sharing the trigger app (picker menu). */
        const val EXTRA_HABIT_NAMES = "habit_names"

        /** Intent extra: true when the trigger app is the Chess Readiness app. */
        const val EXTRA_CHESS_READINESS = "chess_readiness"

        /**
         * Intent extra: true when the bubble should stay visible over ALL
         * apps while its timer runs (the "Persistent Timer" sub-option).
         */
        const val EXTRA_PERSISTENT_MODE = "persistent_mode"

        /**
         * True while this service is alive. Lets [WidgetTriggerService] detect
         * when the bubble died unexpectedly (process kill / crash) and revive
         * it — the widget must never stay gone.
         */
        @Volatile
        var isRunning = false
            private set

        /**
         * True when the last stop was deliberate (dismiss drag or
         * ACTION_STOP_BUBBLE) rather than an unexpected death. The trigger
         * service only auto-revives the bubble when this is false.
         */
        @Volatile
        var stoppedByUser = false
            private set

        /** True while this process's bubble service is the per-habit stopwatch / countdown bubble (mirrors [habitTimerMode]) — read by [HabitTimerBubbleKeeper]; a fresh process starts at false. */
        @Volatile
        var habitTimerModeLive = false
            private set
    }

    /** Marks the current/next stop as deliberate (user or monitor initiated). */
    private fun noteDeliberateStop() {
        stoppedByUser = true
    }

    /** Clears the deliberate-stop flag — the bubble was (re)started on purpose. */
    private fun noteRestarted() {
        stoppedByUser = false
    }

    private lateinit var windowManager: WindowManager
    private var bubbleView: View? = null
    private var bubbleRingView: View? = null
    private var dismissZoneView: View? = null

    /** Habit whose trigger app opened the bubble (drives the tap timer). */
    private var triggerHabitName: String? = null

    /** Every habit sharing the trigger app that opened the bubble. */
    private var triggerHabitNames: List<String> = emptyList()

    /** True when the bubble was opened over the Chess Readiness app. */
    private var chessReadinessActive = false

    /**
     * Tail mode: Tail itself is the foreground app and the bubble is showing
     * a persistent timer that was started in ANOTHER app. The bubble displays
     * the habit's icon + live elapsed time; tapping it stops and records the
     * timer (and dismisses the bubble).
     */
    private var tailMode = false

    /**
     * Habit-timer mode: this bubble instance was started by tapping a habit
     * with the "Habit Stopwatch" or "Habit Timer" (countdown) type on. The
     * clock runs persistently over all apps; a tap stops & records it (a
     * countdown stopped early records the elapsed time). Tracked in [countdown].
     * Leaving the mode forgets the wanted-bubble record (see
     * [HabitTimerBubbleKeeper]) and mirrors into [habitTimerModeLive].
     */
    private var habitTimerMode = false
        set(value) {
            val leaving = field && !value
            field = value
            habitTimerModeLive = value
            if (leaving) HabitTimerBubbleKeeper.forget(this)
        }

    /** Live countdown of the "Habit Timer" type (null elsewhere, incl. the stopwatch). */
    private var countdown: HabitCountdownRun? = null

    // ── Timer chip overlay (live elapsed time above the bubble) ───────────
    private var timerChipView: TextView? = null

    /** The bubble's icon ImageView — swapped to the habit's icon in tail mode. */
    private var bubbleIconView: ImageView? = null

    /**
     * True while the running timer belongs to a habit with the "Persistent
     * Timer" sub-option: the bubble stays visible over ALL apps until the
     * timer is stopped, and the chip shows the habit icon above the time.
     */
    private var persistentMode = false

    /** Vertical stack (habit icon + time) shown in place of the plain chip. */
    private var timerChipContainer: View? = null

    /** Habit icon inside [timerChipContainer] (persistent mode only). */
    private var timerChipIconView: ImageView? = null

    /** Total chip window height (icon + time in persistent mode). */
    private var timerChipTotalHeightPx = 0

    // ── Multi-timer group (linked timers for all habits on one app) ──────

    /** Cached trigger-app → multi-timer-enabled config (menus are sync). */
    @Volatile private var multiTimerAppsCache: Set<String> = emptySet()
    @Volatile private var triggerAppsCache: Map<String, String> = emptyMap()

    // ── V3 survival gate panel (side banner next to the bubble) ──────────
    private var survivalPanelView: LinearLayout? = null
    private var survivalArmed = false        // armed = waiting for ▶ START
    private var survivalRunning = false
    private var survivalSessionStartedAt = 0L
    private var survivalTarget = 0
    private var survivalVariant: String? = null
    private var survivalPassed = 0
    private var survivalRunStartMs = 0L      // elapsedRealtime when ▶ was tapped
    private var survivalPuzzleStartMs = 0L
    private var survivalReflex: ChessReadinessV3Engine.ReflexSummary? = null

    /**
     * Free-play mode: after the official v3 gate ends, a linked survival
     * habit keeps the banner alive as a plain increasing timer so the user
     * can keep drilling and earn habit minutes for the extra time.
     */
    private var survivalFreePlay = false
    private var survivalFreePlayStartMs = 0L
    private var survivalCounterText: TextView? = null
    private var survivalStopwatchText: TextView? = null
    private var survivalTotalText: TextView? = null
    private var survivalPctText: TextView? = null

    /** 70th-percentile personal target (null until 8 past runs exist). */
    private var survivalPctTarget: Int? = null

    /**
     * The pass bar actually enforced: the rating-derived guaranteed target,
     * relaxed to the user's own 70th-percentile history when that is lower
     * (but never below the hard floor). 0 until the run starts.
     */
    private var survivalPassAt = 0

    /** Percentile win already secured this run (run continues regardless). */
    private var survivalPctWon = false

    /**
     * Guaranteed target already reached mid-run. The verdict is SECURED but
     * the run keeps going to the full 5:00 cap (data for future readiness
     * modelling) — the user can end it early with ■ FINISH & SAVE.
     */
    private var survivalGatePassed = false

    /** Elapsed run time (ms) when the guaranteed target was reached (0 = never). */
    private var survivalTargetReachedMs = 0L

    /** ■ FINISH & SAVE button — hidden until the gate target is reached. */
    private var survivalFinishButton: TextView? = null

    /** Slot INSIDE the bubble's window where the survival banner is attached. */
    private var survivalSlot: FrameLayout? = null

    /**
     * Cumulative survival time (every past run, including the one that just
     * ended) — the free-play timer STARTS from this, so the displayed time is
     * the user's TOTAL time in survival mode, not just the free-play portion.
     */
    private var survivalFreePlayBaseMs = 0L

    /** Verdict popup shown when a survival run ends (pass / fail). */
    private var survivalResultPopup: ChessOverlayDialog? = null

    // ── Habit picker menu (several habits share one trigger app) ──────────
    private var habitMenuView: LinearLayout? = null

    // ── Full-screen menu overlay (opt-in "start a session?" prompt) ───────
    private var fullScreenMenuView: LinearLayout? = null

    // ── Increment flash message (shown after a session is recorded) ──────
    private var flashView: LinearLayout? = null
    private val flashDismissRunnable = Runnable { hideIncrementFlash() }
    private val handler = Handler(Looper.getMainLooper())
    /** Fires once a live countdown reaches its wall-clock end (see [finishCountdown]). */
    private val countdownFinishRunnable = Runnable { finishCountdown() }

    // ── Delayed self-stop after the trigger app left ─────────────────────
    // When the trigger app closes mid-timer the session is recorded and a
    // confirmation flash shown; the service must outlive that flash because
    // onDestroy removes it. The generation counter cancels the pending stop
    // if the bubble is re-started (user re-entered the app) meanwhile.
    private var startGeneration = 0
    private var lingerStopGeneration = -1
    private val delayedStopRunnable: Runnable = object : Runnable {
        override fun run() {
            if (lingerStopGeneration == startGeneration) {
                // A Puzzle Rush report still due? The overlay window dies
                // with the service, so hold off until it is answered or
                // skipped — the pending report itself is persisted, so an
                // expired prompt simply never re-opens.
                if (chessPuzzleRushOverlay?.isShowing() == true) {
                    handler.postDelayed(this, LINGER_STOP_DELAY_MS)
                } else {
                    stopSelf()
                }
            }
        }
    }

    // ── Long-press detection ──────────────────────────────────────────────
    private var longPressConsumed = false
    private val longPressRunnable = Runnable { onBubbleLongPressed() }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // NOT cancelled in onDestroy: stopping the timer and immediately leaving
    // the trigger app (or any other stopSelf()) used to cancel the in-flight
    // minutes write — serviceScope is torn down in onDestroy — killing the
    // save with "Job was cancelled" and losing the recorded minutes.
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val settingsRepo by lazy { SettingsRepository(applicationContext) }
    private val habitsRepo by lazy { HabitsRepository() }

    // ── PC widget event queue poll ────────────────────────────────────────
    // The PC bubble widget appends habit events to the Tail Bridge queue.
    // While this service runs we drain that queue into the phone DB
    // (acking what we applied), so PC sessions are recorded even when the
    // Tail app itself is not open. Remote-first: the laptop replicates its
    // queue to the always-on server (tail_bridge/peer_sync.py), so PC
    // sessions are drained whether or not the laptop is on. No-op when no
    // Tail Bridge connection is configured.
    private val pcEventPollIntervalMs = 45_000L
    /** Per-bridge set for [holdPcEventLongPoll]: URLs without the long-poll. */
    private val pcEventLongPollUnsupported = mutableSetOf<String>()
    private val pcEventPollRunnable = Runnable { pollPcEventQueue() }
    /** elapsedRealtime of the last successful pc_widget/today push (0 = never). */
    @Volatile private var pcTodayPushedAtMs = 0L

    private fun pollPcEventQueue() {
        serviceScope.launch(Dispatchers.IO) {
            var nextDelayMs = pcEventPollIntervalMs
            try {
                val settings = settingsRepo.settingsFlow.first()
                // Remote-first: the laptop replicates its queue to the
                // always-on server (tail_bridge/peer_sync.py), so PC sessions
                // are drained whether or not the laptop is on.
                val bridges = bridgeCandidates(settings)
                if (bridges.isNotEmpty()) {
                    PcEventQueueProcessor(applicationContext).processOnce()
                    // processOnce pushes today's values itself right after
                    // it applies PC events; this is the slow cadence for
                    // phone-side changes (taps, corrections, a new day).
                    val nowMs = SystemClock.elapsedRealtime()
                    if (nowMs - pcTodayPushedAtMs >= PC_TODAY_SNAPSHOT_PERIODIC_MS &&
                        pushPcTodaySnapshot(applicationContext, settings)) {
                        pcTodayPushedAtMs = nowMs
                    }
                    // Holds the poll on the first bridge that answers; true =
                    // it answered 200 (event or timeout), so re-drain at once.
                    val answered = holdPcEventLongPoll(
                        bridges, pcEventLongPollUnsupported,
                        waitSec = (pcEventPollIntervalMs / 1000).toInt(),
                        readTimeoutMs = (pcEventPollIntervalMs + 10_000L).toInt())
                    if (answered) nextDelayMs = 1_000L
                }
            } catch (e: Exception) {
                Log.w("FloatingBubbleService", "PC event poll failed: ${e.message}")
            } finally {
                handler.postDelayed(pcEventPollRunnable, nextDelayMs)
            }
        }
    }

    // Bubble layout params (positioned on screen)
    private lateinit var bubbleParams: WindowManager.LayoutParams

    // Bubble size in px
    private val bubbleSize by lazy { 56.dp(resources) }
    private val dismissZoneSize by lazy { 72.dp(resources) }
    private val timerChipHeight by lazy { 30.dp(resources) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        stoppedByUser = false
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startForeground(FloatingBubbleNotification.NOTIFICATION_ID, FloatingBubbleNotification.build(this))
        // Install the Chess Guard wall hooks (same process): the full-screen
        // "readiness test required" notice opens the wizard through this
        // callback, and the YELLOW warning's habit buttons start timers via
        // this one. Late-bound so a wall shown before the bubble came up
        // (accessibility path) still works once this service exists.
        ChessGuardWallOverlay.onReadinessTestRequested = { openChessReadiness() }
        ChessGuardWallOverlay.onHabitStart = { habit -> startTimerForHabit(habit) }
        // Start the PC widget event queue poll (short first delay so a
        // freshly-started bubble picks up queued events quickly).
        handler.postDelayed(pcEventPollRunnable, 5_000L)
        // (Removed 2026-11-25) The weekly chess-freeplay accrual alarm was
        // retired: ChessFreeplayStore.accrueWeekly is lazy on every read, so
        // the eager Monday-midnight wakeup bought nothing but battery.
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Sticky restart after a process kill (null intent): a habit-timer bubble
        // whose clock is still running comes back through its own start path.
        if (intent == null && reviveHabitTimerBubble()) return START_STICKY
        when (intent?.action) {
            ACTION_STOP_BUBBLE -> {
                // A user-facing stop ends any running session first —
                // exactly like the trigger app leaving (stop & record, then
                // hide; the self-stop is delayed past the increment flash).
                noteDeliberateStop()
                handleTriggerAppLeft()
                return START_NOT_STICKY
            }
            ACTION_CANCEL_BUBBLE -> {
                // Monitor shutdown / deconfig: hide the bubble but LEAVE any
                // running timer alone so it can resume when the bubble
                // returns (documented resume-on-return contract).
                if (habitTimerOwnsBubble()) return START_STICKY // never ends the user's habit timer
                noteDeliberateStop()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_TIMERS -> {
                // Headless finaliser (screen-off sweep / trigger-app-left
                // with no bubble): stop & record the named timers — plus a
                // live multi group when [EXTRA_END_MULTI] is set — while
                // showing nothing on screen. Idempotent: already-stopped
                // timers are skipped, so racing with ACTION_TRIGGER_APP_LEFT
                // is harmless.
                noteDeliberateStop()
                val habits = intent.getStringArrayListExtra(EXTRA_STOP_HABITS).orEmpty()
                val endMulti = intent.getBooleanExtra(EXTRA_END_MULTI, false)
                val anyTimer = endMulti ||
                    habits.any { WidgetTimerStore.isTimerRunning(this, it) }
                if (!anyTimer && !habitTimerOwnsBubble()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (endMulti) stopMultiGroupAndRecord()
                habits.forEach { habit ->
                    if (WidgetTimerStore.isTimerRunning(this, habit)) {
                        stopTimerAndRecord(habit)
                    }
                }
                if (habitTimerOwnsBubble()) {
                    reviveHabitTimerBubble() // stays up: the sweep hid its chip / dropped its countdown
                    return START_STICKY
                }
                // The writes above run on persistenceScope and survive the
                // stop; the linger only keeps the increment flash visible.
                scheduleLingerStop()
                return START_NOT_STICKY
            }
            ACTION_TRIGGER_APP_LEFT -> {
                // The trigger app closed/left the foreground — stop & record
                // any running timer, then hide the bubble.
                if (habitTimerOwnsBubble()) return START_STICKY // never ends the user's habit timer
                noteDeliberateStop()
                handleTriggerAppLeft()
                return START_NOT_STICKY
            }
            ACTION_HABIT_COUNTDOWN_FINISH -> {
                // AlarmManager wake-up at the countdown's end (the in-process callback sleeps with
                // the CPU). A stale alarm — stopped early or lost to a process restart — must not
                // disturb the bubble or leave a headless service.
                // This alarm itself restarted the process (no in-memory countdown): rebuild the
                // bubble from its record — a countdown that ended meanwhile completes right there.
                if (countdown == null && reviveHabitTimerBubble()) return START_STICKY
                val run = countdown
                if (run != null && run.isFinished(System.currentTimeMillis())) {
                    finishCountdown()
                    return START_STICKY
                }
                if (bubbleView == null && triggerHabitNames.none { WidgetTimerStore.isTimerRunning(this, it) }) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
            ACTION_HABIT_TIMER, ACTION_HABIT_COUNTDOWN -> {
                // Per-habit timer bubble — started from a habit tap, or revived by
                // HabitTimerBubbleKeeper / a sticky restart: the habit's icon and
                // its clock over every app until the user taps to stop.
                showHabitTimerBubble(intent)
                return START_STICKY
            }
            ACTION_TAIL_MODE -> {
                // Tail is the foreground app and a persistent timer started
                // in another app is still running — show the bubble over Tail
                // with that habit's icon + live elapsed time. Tapping stops
                // and records the timer (then the bubble dismisses itself).
                if (habitTimerOwnsBubble()) return START_STICKY // never replaces the user's habit timer
                handler.removeCallbacks(delayedStopRunnable)
                startGeneration++
                noteRestarted()
                tailMode = true
                persistentMode = intent.getBooleanExtra(EXTRA_PERSISTENT_MODE, false)
                val habit = intent.getStringExtra(EXTRA_HABIT_NAME)
                if (habit != null) {
                    triggerHabitNames = listOf(habit)
                    triggerHabitName = habit
                    chessReadinessActive = false
                    try {
                        BubbleStateStore.save(this, triggerHabitNames, false)
                    } catch (_: Exception) { /* prefs are best-effort */ }
                }
                if (bubbleView == null) showBubble() else applyTailModeVisuals()
                return START_STICKY
            }
        }

        // A plain (re)start (trigger app / launcher shortcut) re-purposes the bubble — never over a habit-timer bubble whose clock still runs.
        if (habitTimerOwnsBubble()) return START_STICKY

        // A (re)start cancels any pending linger-stop scheduled when the
        // trigger app was last left (the user re-entered it during the flash
        // linger) — the bubble is back in business. A normal (re)start also
        // leaves tail mode — only ACTION_TAIL_MODE keeps it.
        handler.removeCallbacks(delayedStopRunnable)
        startGeneration++
        noteRestarted()
        tailMode = false
        habitTimerMode = false
        clearCountdown()
        // The "stay visible over everything" mode comes from the monitor.
        persistentMode = intent?.getBooleanExtra(EXTRA_PERSISTENT_MODE, false) ?: false

        // Remember which habits' trigger app opened the bubble (for the timer).
        // Several habits can share one trigger app; if so, the first tap shows
        // a picker menu instead of starting a timer right away.
        val habits = intent?.getStringArrayListExtra(EXTRA_HABIT_NAMES)
            ?: intent?.getStringExtra(EXTRA_HABIT_NAME)?.let { arrayListOf(it) }
        if (habits != null) {
            triggerHabitNames = habits
            // Auto-select the single habit, or the one already being timed
            // (bubble re-shown mid-session); otherwise wait for the user to pick.
            // With Chess Readiness active the menu always offers a choice, so
            // no auto-selection happens (the user must pick explicitly).
            triggerHabitName = if (intent?.getBooleanExtra(EXTRA_CHESS_READINESS, false) == true) {
                habits.firstOrNull { WidgetTimerStore.isTimerRunning(this, it) }
            } else {
                habits.firstOrNull { WidgetTimerStore.isTimerRunning(this, it) }
                    ?: habits.singleOrNull()
            }
        }
        chessReadinessActive = intent?.getBooleanExtra(EXTRA_CHESS_READINESS, false) == true
        // Mirror the chess-app habits into the Chess Guard YELLOW warning so
        // its full-screen "start any chess habit" buttons stay in sync —
        // including the late-arrival case where the warning was already on
        // screen before this (re)start delivered the habit list.
        if (chessReadinessActive) {
            ChessGuardWallOverlay.updateChessHabitButtons(triggerHabitNames)
        }

        if (intent != null) {
            // Remember the configuration so a sticky restart after a process
            // kill can restore it (the trigger service normally re-sends it,
            // but it may itself be dead at that moment).
            try {
                BubbleStateStore.save(this, triggerHabitNames, chessReadinessActive)
            } catch (_: Exception) { /* prefs are best-effort */ }
        } else if (triggerHabitNames.isEmpty()) {
            // Sticky restart with a null intent — restore the last config.
            val saved = BubbleStateStore.load(this)
            triggerHabitNames = saved.habitNames
            triggerHabitName =
                saved.habitNames.firstOrNull { WidgetTimerStore.isTimerRunning(this, it) }
                    ?: if (saved.chessReadiness) null else saved.habitNames.singleOrNull()
            chessReadinessActive = saved.chessReadiness
        }

        if (bubbleView == null) {
            refreshMultiTimerConfig()
            showBubble()
            // "Auto Start" sub-option: start an auto-start habit's timer
            // without waiting for a tap.
            maybeAutoStartTimer()
            // Opt-in subsetting: a fresh stint over a trigger app with no
            // timer running can open the full-screen "start a session?"
            // overlay (the bubble menu's options, big-screen edition).
            maybeShowFullScreenMenu()
        }

        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        dismissChessOverlays()
        removeBubble()
        removeDismissZone()
        hideTimerChip()
        survivalResultPopup?.dismiss()
        survivalResultPopup = null
        hideSurvivalPanel()
        hideHabitPickerMenu()
        hideFullScreenMenu()
        hideIncrementFlash()
        clearCountdown()
        handler.removeCallbacks(pcEventPollRunnable)
        serviceScope.cancel()
    }

    /**
     * True while this instance is a habit-timer bubble whose clock is still
     * running — the USER's bubble (a habit tap started it), ended only by the
     * user, never by a monitor request that would stop or re-purpose it.
     */
    private fun habitTimerOwnsBubble(): Boolean =
        habitTimerMode && triggerHabitName?.let { WidgetTimerStore.isTimerRunning(this, it) } == true

    /** Re-shows the wanted habit-timer bubble from its record (see [showHabitTimerBubble]); false when none is wanted. */
    private fun reviveHabitTimerBubble(): Boolean =
        BubbleStateStore.liveHabitTimer(this)?.let { showHabitTimerBubble(BubbleStateStore.startIntent(this, it)) } != null

    /**
     * Shows (or re-shows) the per-habit timer bubble requested by [intent]:
     * [ACTION_HABIT_TIMER] is the Habit Stopwatch, [ACTION_HABIT_COUNTDOWN] the
     * countdown. A countdown start with no running clock arms a fresh countdown
     * from [EXTRA_COUNTDOWN_SECONDS]; a revive (keeper / sticky restart,
     * carrying [EXTRA_COUNTDOWN_END_AT]) re-arms the recorded run — completing
     * it at once if its end passed while the process was gone. The bubble is
     * then recorded as wanted, so [HabitTimerBubbleKeeper] brings it back
     * after any kill that skipped the sticky restart.
     */
    private fun showHabitTimerBubble(intent: Intent) {
        handler.removeCallbacks(delayedStopRunnable)
        startGeneration++
        noteRestarted()
        tailMode = false
        habitTimerMode = true
        persistentMode = true
        val habit = intent.getStringExtra(EXTRA_HABIT_NAME)
        val running = habit != null && WidgetTimerStore.isTimerRunning(this, habit)
        val countdownStart = intent.action == ACTION_HABIT_COUNTDOWN
        val revived = if (countdownStart && running) BubbleStateStore.revivedRun(intent) else null
        when {
            revived != null -> startCountdown(revived.habit, revived.lengthSeconds, revived.endAtMillis)
            // Countdown: a fresh start arms the wall-clock end; a tap on a running clock re-shows it.
            countdownStart -> if (habit != null && !running) {
                startCountdown(habit, intent.getIntExtra(EXTRA_COUNTDOWN_SECONDS, 0))
            }
            else -> clearCountdown()
        }
        if (habit != null) {
            triggerHabitNames = listOf(habit)
            triggerHabitName = habit
            chessReadinessActive = false
            // Wanted until the clock stops: this record is what revives the
            // bubble after a kill (HabitTimerBubbleKeeper).
            BubbleStateStore.saveHabitTimer(this, habit, countdown)
        }
        if (bubbleView == null) {
            refreshMultiTimerConfig()
            showBubble()
        }
        val timerHabit = triggerHabitName
        if (timerHabit != null) {
            setHabitIconOnBubble(timerHabit)
            if (running) {
                setBubbleRunningVisuals(running = true)
                hideTimerChip()
                showTimerChip()
            } else {
                startTimerForHabit(timerHabit)
            }
        }
        // The countdown ended while the process was gone: complete it now (same write). Only an
        // end missed by under a minute (a plain kill + revive) still sounds — not one hours old.
        if (revived != null && revived.isFinished(System.currentTimeMillis())) {
            val missedBy = System.currentTimeMillis() - revived.endAtMillis
            finishCountdown(onTime = missedBy <= LATE_COMPLETION_SILENT_AFTER_MS)
        }
        HabitTimerBubbleKeeper.ensureRunning(this)
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Bubble setup
    // ──────────────────────────────────────────────────────────────────────

    private fun showBubble() {
        val layoutParamsType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutParamsType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                // Persistent-timer bubbles (and chips) try to stay visible
                // over the lock screen — best-effort, OEM keyguards may block.
                LOCK_FLAGS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Always open in the top-right corner
            x = Resources.getSystem().displayMetrics.widthPixels - bubbleSize - 16.dp(resources)
            y = 48.dp(resources) // below the status bar
        }

        // Border ring around the bubble (turns green while the timer runs)
        val ring = View(this).apply {
            background = createRingDrawable(running = false)
        }
        bubbleRingView = ring

        val container = FrameLayout(this).apply {
            // Render the app icon as a circular bitmap inside an ImageView
            val imageView = ImageView(this@FloatingBubbleService).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                // Load the adaptive launcher icon
                val iconRes = resources.getIdentifier(
                    "ic_launcher_foreground_custom", "drawable", packageName
                )
                if (iconRes != 0) {
                    val drawable = resources.getDrawable(iconRes, theme)
                    setImageDrawable(drawable)
                }
                // Circular background behind the icon
                background = createCircularBackground()
            }
            bubbleIconView = imageView

            addView(ring, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
            addView(imageView, FrameLayout.LayoutParams(
                bubbleSize - 8.dp(resources),
                bubbleSize - 8.dp(resources),
                Gravity.CENTER
            ))
        }

        // Apply rounded clipping via outline
        container.clipToOutline = true
        container.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }

        container.setOnTouchListener(BubbleTouchListener())

        // The bubble window is a horizontal COMPOSITE: the round bubble plus
        // an (initially hidden) slot to its right where the V3 survival
        // banner (gate controls / free-play timer) attaches. One window →
        // banner and bubble always move, snap and clamp together.
        val slot = FrameLayout(this).apply { visibility = View.GONE }
        survivalSlot = slot
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(container, LinearLayout.LayoutParams(bubbleSize, bubbleSize))
            addView(
                slot,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        bubbleView = root

        try {
            windowManager.addView(root, bubbleParams)
        } catch (e: Exception) {
            // Permission not granted or other error — stop the service
            stopSelf()
            return
        }

        // If the habit's timer is already running (e.g. the bubble was hidden
        // while the trigger app was left, or this is a tail-mode bubble over
        // Tail showing a persistent timer from another app), resume the live
        // timer display — and in tail mode swap the icon to the habit's own.
        val habit = triggerHabitName
        if (tailMode) {
            applyTailModeVisuals()
        } else if (multiModeLive()) {
            // A multi-timer group survived the bubble being hidden — resume
            // the live display (active member's icon + banked+running time).
            val active = activeMultiHabit() ?: triggerHabitNames.firstOrNull()
            if (active != null) {
                triggerHabitName = active
                setBubbleRunningVisuals(running = activeMultiHabit() != null)
                showTimerChip()
            }
        } else if (habit != null && WidgetTimerStore.isTimerRunning(this, habit)) {
            setBubbleRunningVisuals(running = true)
            showTimerChip()
        }

        // Restore an armed (or running) V3 survival panel after the bubble
        // service was recreated while the gate was in progress.
        maybeRestoreSurvivalPanel()
    }

    private fun createCircularBackground(): android.graphics.drawable.GradientDrawable {
        return android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
    }

    private fun createRingDrawable(running: Boolean): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setStroke(
                3.dp(resources),
                if (running) 0xFF4CAF50.toInt() else Color.argb(80, 0, 0, 0)
            )
            setColor(Color.TRANSPARENT)
        }
    }

    /** Toggles the bubble's "timer running" look (green ring while running). */
    private fun setBubbleRunningVisuals(running: Boolean) {
        bubbleRingView?.background = createRingDrawable(running)
    }

    /**
     * Applies tail-mode visuals: swaps the bubble's app icon for the timed
     * habit's own icon (custom app/text/default icon, exactly as it appears
     * in the habit grid) and starts the live elapsed-time chip. Falls back to
     * keeping the Tail launcher icon when the habit has no resolvable icon.
     */
    private fun applyTailModeVisuals() {
        val habit = triggerHabitName ?: return
        hideHabitPickerMenu()
        setHabitIconOnBubble(habit)
        setBubbleRunningVisuals(running = true)
        hideTimerChip()
        showTimerChip()
    }

    /**
     * Resolves [habit]'s icon (custom app icon / text glyph / built-in
     * resource / map default) and shows it on the bubble. Best-effort: on any
     * failure the existing (Tail launcher) icon is left untouched.
     */
    private fun setHabitIconOnBubble(habit: String) {
        val iconView = bubbleIconView ?: return
        try {
            serviceScope.launch(Dispatchers.IO) {
                val settings = settingsRepo.settingsFlow.first()
                val iconName = settings.habitIcons[habit]
                val appPkg = appPackageNameOf(iconName)
                val textChar = textIconCharOf(iconName)
                val size = bubbleSize - 8.dp(resources)
                val drawable: android.graphics.drawable.Drawable? = when {
                    appPkg != null -> {
                        val bmp = loadAppIconBitmap(applicationContext, appPkg, appIconMonochromeOf(iconName))
                        bmp?.let { android.graphics.drawable.BitmapDrawable(resources, it) }
                    }
                    textChar != null -> {
                        val bmp = renderTextIconBitmap(textChar, size)
                        android.graphics.drawable.BitmapDrawable(resources, bmp)
                    }
                    else -> getHabitIconRes(habit, settings.habitIcons)?.let {
                        resources.getDrawable(it, theme)
                    }
                }
                if (drawable != null) {
                    runOnUiThread { iconView.setImageDrawable(drawable) }
                }
            }
        } catch (e: Exception) {
            Log.w("FloatingBubbleService", "Habit icon load failed: ${e.message}")
        }
    }

    private fun runOnUiThread(block: () -> Unit) {
        handler.post(block)
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Dismiss zone (the X at the bottom center)
    // ──────────────────────────────────────────────────────────────────────

    private fun showDismissZone() {
        if (dismissZoneView != null) return

        val params = WindowManager.LayoutParams(
            dismissZoneSize,
            dismissZoneSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 48.dp(resources)
        }

        val container = FrameLayout(this).apply {
            background = createDismissZoneBackground()
            val xLabel = TextView(this@FloatingBubbleService).apply {
                text = "✕"
                setTextColor(Color.WHITE)
                textSize = 28f
                gravity = Gravity.CENTER
            }
            addView(xLabel, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            ))
        }

        container.alpha = 0f
        container.animate().alpha(1f).setDuration(200).start()

        dismissZoneView = container
        try {
            windowManager.addView(container, params)
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun hideDismissZone() {
        dismissZoneView?.let { zone ->
            zone.animate()
                .alpha(0f)
                .setDuration(150)
                .withEndAction {
                    try {
                        windowManager.removeView(zone)
                    } catch (e: Exception) { /* already removed */ }
                }
                .start()
        }
        dismissZoneView = null
    }

    private fun createDismissZoneBackground(): android.graphics.drawable.GradientDrawable {
        return android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(Color.argb(180, 244, 67, 54)) // semi-transparent red
            setStroke(4.dp(resources), Color.argb(200, 255, 255, 255))
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Touch handling — drag + tap + dismiss
    // ──────────────────────────────────────────────────────────────────────

    private inner class BubbleTouchListener : View.OnTouchListener {

        private var initialX = 0
        private var initialY = 0
        private var initialTouchX = 0f
        private var initialTouchY = 0f
        private var isDragging = false
        private val touchSlop = 10.dp(resources) // px threshold to distinguish tap from drag

        /** System long-press timeout, used to detect long-presses on the bubble. */
        private val longPressTimeout = ViewConfiguration.getLongPressTimeout()

        // For dismiss-zone proximity detection
        private val dismissProximityRadius by lazy { dismissZoneSize.toFloat() * 0.8f }

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = bubbleParams.x
                    initialY = bubbleParams.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    longPressConsumed = false
                    handler.postDelayed(longPressRunnable, longPressTimeout.toLong())
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY

                    if (!isDragging && hypot(dx, dy) > touchSlop) {
                        isDragging = true
                        cancelLongPress()
                        hideHabitPickerMenu()
                        showDismissZone()
                    }

                    if (isDragging) {
                        bubbleParams.x = initialX + dx.toInt()
                        bubbleParams.y = initialY + dy.toInt()

                        // Clamp to screen bounds (window = bubble + any
                        // attached survival banner)
                        val maxX = Resources.getSystem().displayMetrics.widthPixels -
                            bubbleWindowWidth()
                        val maxY = Resources.getSystem().displayMetrics.heightPixels - bubbleSize
                        bubbleParams.x = bubbleParams.x.coerceIn(0, maxX)
                        bubbleParams.y = bubbleParams.y.coerceIn(0, maxY)

                        try {
                            windowManager.updateViewLayout(bubbleView, bubbleParams)
                        } catch (e: Exception) { /* view removed */ }

                        // Keep the timer chip glued above the bubble
                        positionTimerChip()
                        positionSurvivalPanel()

                        // Highlight dismiss zone when bubble is near it
                        updateDismissZoneHighlight()
                    }
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    cancelLongPress()

                    // The long-press already acted — don't treat the release as a tap
                    if (longPressConsumed) {
                        longPressConsumed = false
                        return true
                    }

                    if (isDragging) {
                        hideDismissZone()

                        // Check if dropped on dismiss zone
                        if (isOverDismissZone(event.rawX, event.rawY)) {
                            noteDeliberateStop()
                            // Dismissing the bubble ENDS any running session
                            // (stop & record, then linger-stop): a timer must
                            // never keep counting with its only visible
                            // control gone. No-op when nothing is running.
                            handleTriggerAppLeft()
                            return true
                        }

                        // Snap to nearest horizontal edge (left or right)
                        snapToEdge()
                    } else {
                        // It was a tap — toggle the habit timer
                        onBubbleTapped()
                    }
                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    cancelLongPress()
                    longPressConsumed = false
                    if (isDragging) {
                        hideDismissZone()
                        snapToEdge()
                    }
                    return true
                }
            }
            return false
        }

        /** Check if the touch position is over the dismiss zone area. */
        private fun isOverDismissZone(rawX: Float, rawY: Float): Boolean {
            val displayMetrics = Resources.getSystem().displayMetrics
            val screenWidth = displayMetrics.widthPixels
            val screenHeight = displayMetrics.heightPixels

            // Dismiss zone center: bottom center, 48dp from bottom
            val zoneCenterX = screenWidth / 2f
            val zoneCenterY = screenHeight - 48.dp(resources) - dismissZoneSize / 2f

            val dist = hypot(rawX - zoneCenterX, rawY - zoneCenterY)
            return dist < dismissProximityRadius
        }

        /** Scale up the dismiss zone when the bubble is close to it. */
        private fun updateDismissZoneHighlight() {
            val displayMetrics = Resources.getSystem().displayMetrics
            val screenWidth = displayMetrics.widthPixels
            val screenHeight = displayMetrics.heightPixels

            val zoneCenterX = screenWidth / 2f
            val zoneCenterY = screenHeight - 48.dp(resources) - dismissZoneSize / 2f

            // Bubble center
            val bubbleCenterX = bubbleParams.x + bubbleSize / 2f
            val bubbleCenterY = bubbleParams.y + bubbleSize / 2f

            val dist = hypot(bubbleCenterX - zoneCenterX, bubbleCenterY - zoneCenterY)
            val nearZone = dist < dismissProximityRadius * 1.5f

            dismissZoneView?.let { zone ->
                val targetScale = if (nearZone) 1.25f else 1.0f
                zone.animate().scaleX(targetScale).scaleY(targetScale).setDuration(100).start()
            }
        }

        /** Animate the bubble to the nearest screen edge (left or right). */
        private fun snapToEdge() {
            val displayMetrics = Resources.getSystem().displayMetrics
            val screenWidth = displayMetrics.widthPixels
            val margin = 8.dp(resources)

            val targetX = if (bubbleParams.x + bubbleSize / 2 < screenWidth / 2) {
                margin
            } else {
                screenWidth - bubbleWindowWidth() - margin
            }

            val startX = bubbleParams.x
            val startY = bubbleParams.y
            val targetY = bubbleParams.y

            // Simple animation by progressively updating the view position
            val duration = 200L
            val startTime = System.currentTimeMillis()

            val updateRunnable = object : Runnable {
                override fun run() {
                    val elapsed = System.currentTimeMillis() - startTime
                    val progress = (elapsed.toFloat() / duration).coerceAtMost(1f)
                    // Ease-out interpolation
                    val interpolated = 1f - (1f - progress) * (1f - progress)

                    bubbleParams.x = (startX + (targetX - startX) * interpolated).toInt()
                    bubbleParams.y = targetY

                    try {
                        windowManager.updateViewLayout(bubbleView, bubbleParams)
                        positionTimerChip()
                        positionSurvivalPanel()
                    } catch (e: Exception) { return }

                    if (progress < 1f) {
                        bubbleView?.postOnAnimation(this)
                    }
                }
            }
            bubbleView?.postOnAnimation(updateRunnable)
        }
    }

    /**
     * Called when the bubble is tapped (not dragged). Toggles the trigger
     * habit's timer: first tap starts it (a live elapsed-time pill appears
     * above the bubble), second tap stops it and records the minutes.
     */
    private fun onBubbleTapped() {
        try {
            onBubbleTappedInner()
        } catch (e: Exception) {
            // A menu/overlay failure must NEVER take the bubble (and with it
            // the whole widget) down.
        }
    }

    private fun onBubbleTappedInner() {
        // Brief scale animation to give visual feedback
        bubbleView?.let { bubble ->
            bubble.animate()
                .scaleX(0.85f)
                .scaleY(0.85f)
                .setDuration(80)
                .withEndAction {
                    bubble.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(80)
                        .start()
                }
                .start()
        }

        // A Chess Readiness test in progress owns the bubble: resume the
        // wizard straight at its current step (puzzle/rush result entry) —
        // no picker menu, no other options. loadSession() self-clears
        // expired sessions, so a null here simply falls through to the
        // normal menu/timer behaviour.
        if (chessReadinessActive &&
            ChessReadinessStore.loadSession(this) != null
        ) {
            hideHabitPickerMenu()
            openChessReadiness()
            return
        }

        // A due Puzzle Rush report equally owns the bubble: the rush timer
        // ended and its result was never entered. loadPending() self-clears
        // expired reports, so a null here falls through to normal behaviour.
        if (ChessPuzzleRushStore.loadPending(this) != null) {
            hideHabitPickerMenu()
            openPuzzleRushReport()
            return
        }

        // Habit-timer mode: the tap ENDS the timer — stop & record the
        // minutes, then open the habit's input window (text-input habits)
        // or let the stop's session increment stand on its own.
        if (habitTimerMode) {
            val timerHabit = triggerHabitName
            if (timerHabit != null && WidgetTimerStore.isTimerRunning(this, timerHabit)) {
                stopHabitTimerAndFinish(timerHabit)
            } else {
                noteDeliberateStop()
                stopSelf()
            }
            return
        }

        // Multi-timer group live: the tap STOPS the whole group (every
        // member's banked + running time is recorded) — the same contract as
        // the other modes, where tapping the bubble ends the running timer.
        // Switching the running clock is the timer chip's job (tap the chip).
        if (multiModeLive()) {
            stopMultiGroupAndRecord()
            return
        }

        // Tail mode: the bubble exists solely to show/stop a persistent
        // timer that was started in another app. Tap = stop & record (then
        // dismiss once the increment flash has shown); if the timer already
        // ended some other way, just dismiss.
        if (tailMode) {
            val tailHabit = triggerHabitName
            if (tailHabit != null && WidgetTimerStore.isTimerRunning(this, tailHabit)) {
                stopTimerAndRecord(tailHabit) { scheduleLingerStop() }
            } else {
                noteDeliberateStop()
                stopSelf()
            }
            return
        }

        val habit = triggerHabitName
        if (habit == null) {
            if (chessReadinessActive || triggerHabitNames.size > 1) {
                // Chess Readiness option and/or several habits share this
                // trigger app — show the picker menu
                showHabitPickerMenu()
            } else {
                // Bubble started manually (no trigger habit) — tapping just opens Tail
                openTailApp()
            }
            return
        }

        if (WidgetTimerStore.isTimerRunning(this, habit)) {
            stopTimerAndRecord(habit)
        } else if (chessReadinessActive || triggerHabitNames.size > 1) {
            // Chess Readiness option and/or multiple habits available and
            // nothing running — pick from the menu
            showHabitPickerMenu()
        } else {
            startTimerForHabit(habit)
        }
    }

    /**
     * Called when the bubble is long-pressed. Stops a running timer (recording
     * the elapsed minutes) and opens the Tail app either way.
     */
    private fun onBubbleLongPressed() {
        longPressConsumed = true
        hideHabitPickerMenu()

        // Haptic confirmation
        try {
            getSystemService(Vibrator::class.java)?.vibrate(
                VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        } catch (e: Exception) { /* no vibrator */ }

        // A live multi-timer group stops as a whole: every member's banked +
        // running time is recorded, then Tail opens as usual.
        if (multiModeLive()) {
            stopMultiGroupAndRecord { openTailApp() }
            return
        }

        // Habit-timer mode: same as a tap — stop, record, open the input.
        if (habitTimerMode) {
            val timerHabit = triggerHabitName
            if (timerHabit != null && WidgetTimerStore.isTimerRunning(this, timerHabit)) {
                stopHabitTimerAndFinish(timerHabit)
            } else {
                noteDeliberateStop()
                stopSelf()
            }
            return
        }

        val habit = triggerHabitName
        if (tailMode) {
            // Already inside Tail — stop & record, then linger out the
            // increment flash before dismissing the bubble.
            if (habit != null && WidgetTimerStore.isTimerRunning(this, habit)) {
                stopTimerAndRecord(habit) { scheduleLingerStop() }
            } else {
                noteDeliberateStop()
                stopSelf()
            }
            return
        }
        if (habit != null && WidgetTimerStore.isTimerRunning(this, habit)) {
            // Record first, then open Tail once the write has landed —
            // opening immediately would race the app's startup DB load
            // against our write and could clobber it (lost increments).
            stopTimerAndRecord(habit) { openTailApp() }
        } else {
            openTailApp()
        }
    }

    /** Cancels a pending long-press detection (drag started / finger lifted). */
    private fun cancelLongPress() {
        handler.removeCallbacks(longPressRunnable)
    }

    /** Launches the Tail app's main activity from the overlay. */
    private fun openTailApp() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: Exception) { /* activity unavailable */ }
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Timer chip (live elapsed time above the bubble)
    // ──────────────────────────────────────────────────────────────────────

    /** Live-update runnable — refreshes the elapsed-time pill while visible. */
    private val timerTickRunnable = object : Runnable {
        override fun run() {
            val multi = multiModeLive()
            val habit = (if (multi) activeMultiHabit() else triggerHabitName) ?: return
            val chip = timerChipView ?: return
            if (WidgetTimerStore.isTimerRunning(this@FloatingBubbleService, habit)) {
                // Countdown: the time LEFT until the wall-clock end (finishing is the handler callback's job).
                val countdownText = countdown?.let { formatCountdownRemaining(it.remainingMillis(System.currentTimeMillis())) }
                val elapsed = countdownText ?: WidgetTimerStore.formatElapsed(
                    if (multi) WidgetTimerStore.totalMillis(this@FloatingBubbleService, habit)
                    else WidgetTimerStore.elapsedMillis(this@FloatingBubbleService, habit)
                )
                chip.text = elapsed
                // Shrink slightly once the string gets long (e.g. h:mm:ss)
                chip.textSize = if (elapsed.length > 5) 12f else 14f
                handler.postDelayed(this, 500L)
            } else {
                hideTimerChip()
            }
        }
    }

    /**
     * Shows the live elapsed-time pill anchored above the bubble (or directly
     * below it when the bubble sits at the very top of the screen).
     *
     * In persistent mode the chip is a vertical stack: the timed HABIT's icon
     * sits above the time, so the floating timer is identifiable at a glance
     * no matter which app it is floating over.
     */
    private fun showTimerChip() {
        if (timerChipView != null) return
        val multi = multiModeLive()
        val habit = (if (multi) activeMultiHabit() else triggerHabitName) ?: return

        val density = resources.displayMetrics.density
        val chipBg = GradientDrawable().apply {
            setColor(0xEE161616.toInt())
            cornerRadius = 14f * density
            setStroke(1, 0xFF334455.toInt())
        }

        val timeText = TextView(this).apply {
            // A countdown starts on its full remaining time, not on "0:00" elapsed.
            val countdownText = countdown?.let { formatCountdownRemaining(it.remainingMillis(System.currentTimeMillis())) }
            text = countdownText ?: WidgetTimerStore.formatElapsed(
                if (multi) WidgetTimerStore.totalMillis(this@FloatingBubbleService, habit)
                else WidgetTimerStore.elapsedMillis(this@FloatingBubbleService, habit)
            )
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = Typeface.MONOSPACE
        }
        timerChipView = timeText

        val chipView: View = if (multi) {
            // Multi-timer: a member-selector chip — every group habit's icon
            // in a row (frozen totals under the inactive ones, the active one
            // highlighted), the active member's live total big underneath.
            // The whole box is tappable: tapping it switches to the next
            // member (stopping the group is the bubble tap's job).
            buildMultiChipView(habit, timeText, chipBg)
        } else if (persistentMode) {
            // Persistent mode: habit icon above the time.
            timerChipTotalHeightPx = timerChipHeight + CHIP_ICON_SIZE_DP.dp(resources) + 4.dp(resources)
            val icon = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                // Show the Tail icon immediately; swapped to the habit's own
                // icon as soon as it resolves (off the main thread).
                val iconRes = resources.getIdentifier(
                    "ic_launcher_foreground_custom", "drawable", packageName
                )
                if (iconRes != 0) setImageResource(iconRes)
            }
            timerChipIconView = icon
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = chipBg
                addView(
                    icon,
                    LinearLayout.LayoutParams(
                        CHIP_ICON_SIZE_DP.dp(resources), CHIP_ICON_SIZE_DP.dp(resources)
                    ).apply { topMargin = 3.dp(resources) }
                )
                addView(
                    timeText,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, timerChipHeight
                    )
                )
            }
        } else {
            timerChipTotalHeightPx = timerChipHeight
            timeText.apply { background = chipBg }
        }

        val params = WindowManager.LayoutParams(
            if (multi) WindowManager.LayoutParams.WRAP_CONTENT else bubbleSize,
            timerChipTotalHeightPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                LOCK_FLAGS or
                // The multi chip is tappable (tap = switch member); every
                // other chip stays touch-through.
                (if (multi) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        try {
            windowManager.addView(chipView, params)
            timerChipContainer = chipView
            positionTimerChip()
            // WRAP_CONTENT chips only know their width after the first
            // layout pass — re-centre once measured.
            chipView.post { positionTimerChip() }
            if (persistentMode) setHabitIconOnChip(habit)
            handler.removeCallbacks(timerTickRunnable)
            handler.postDelayed(timerTickRunnable, 500L)
        } catch (e: Exception) {
            timerChipView = null
            timerChipIconView = null
            timerChipContainer = null
        }
    }

    /**
     * Builds the multi-timer member-selector chip: one column per group
     * habit — its icon with the member's FROZEN total in small text
     * underneath; the active member is highlighted (green ring + ▶) and its
     * live banked+running total is the big time line at the bottom. The
     * WHOLE box is one button: tapping it switches the running clock to the
     * next member (the bubble tap stops the group).
     */
    private fun buildMultiChipView(activeHabit: String, timeText: TextView, chipBg: GradientDrawable): View {
        val iconSize = 26.dp(resources)
        val pad = 4.dp(resources)
        val members = WidgetTimerStore.multiMembers(this)
            .filter { it in triggerHabitNames }
            .ifEmpty { listOf(activeHabit) }

        val iconRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        members.forEach { member ->
            val isActive = member == activeHabit
            val icon = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                // Tail icon placeholder; swapped for the habit's own icon
                // as soon as it resolves (off the main thread).
                val iconRes = resources.getIdentifier(
                    "ic_launcher_foreground_custom", "drawable", packageName
                )
                if (iconRes != 0) setImageResource(iconRes)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (isActive) {
                        setColor(0x332A6A2A.toInt())
                        setStroke(2, 0xFF4CAF50.toInt())
                    } else {
                        setColor(0x22000000.toInt())
                        setStroke(1, 0xFF334455.toInt())
                    }
                }
            }
            loadHabitIconInto(member, icon)

            val frozenTime = TextView(this).apply {
                text = if (isActive) "▶" else formatCompact(
                    WidgetTimerStore.bankMillis(this@FloatingBubbleService, member)
                )
                textSize = 8f
                setTextColor(if (isActive) 0xFF66BB6A.toInt() else 0xFF999999.toInt())
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER
            }

            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(pad, 3.dp(resources), pad, 0)
                addView(icon, LinearLayout.LayoutParams(iconSize, iconSize))
                addView(
                    frozenTime,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            iconRow.addView(
                column,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        timerChipTotalHeightPx = timerChipHeight + iconSize + 18.dp(resources)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = chipBg
            setMinimumWidth(bubbleSize)
            addView(
                iconRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            addView(
                timeText,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, timerChipHeight
                )
            )
            // One button for the whole box: tap = switch to the next member.
            setOnClickListener { switchMultiTimer() }
        }
    }

    /** Compact frozen-total label: "12m" / "1h05". */
    private fun formatCompact(millis: Long): String {
        val totalMinutes = (millis / 60_000L).toInt()
        return if (totalMinutes < 60) "${totalMinutes}m"
        else String.format(java.util.Locale.US, "%dh%02d", totalMinutes / 60, totalMinutes % 60)
    }

    /**
     * Resolves [habit]'s icon and swaps it into the persistent-mode chip
     * (icon above the time). Best-effort: keeps the placeholder on failure.
     */
    private fun setHabitIconOnChip(habit: String) {
        val iconView = timerChipIconView ?: return
        loadHabitIconInto(habit, iconView)
    }

    /**
     * Resolves [habit]'s icon and swaps it into [iconView]. Best-effort:
     * keeps the placeholder on failure.
     */
    private fun loadHabitIconInto(habit: String, iconView: ImageView) {
        try {
            serviceScope.launch(Dispatchers.IO) {
                val settings = settingsRepo.settingsFlow.first()
                val iconName = settings.habitIcons[habit]
                // Same resolution order as the habit squares on the main
                // grid (HabitButton): AI-generated icon → installed-app icon
                // → text/emoji icon → built-in drawable.
                val aiIconId = iconName?.takeIf { it.startsWith("ai_") }
                val appPkg = appPackageNameOf(iconName)
                val textChar = textIconCharOf(iconName)
                val size = CHIP_ICON_SIZE_DP.dp(resources)
                val drawable: android.graphics.drawable.Drawable? = when {
                    aiIconId != null -> AiIconRepository(applicationContext)
                        .loadBitmap(aiIconId)
                        ?.let { android.graphics.drawable.BitmapDrawable(resources, it) }
                    appPkg != null -> loadAppIconBitmap(applicationContext, appPkg, appIconMonochromeOf(iconName))
                        ?.let { android.graphics.drawable.BitmapDrawable(resources, it) }
                    textChar != null -> android.graphics.drawable.BitmapDrawable(
                        resources, renderTextIconBitmap(textChar, size)
                    )
                    else -> getHabitIconRes(habit, settings.habitIcons)?.let {
                        resources.getDrawable(it, theme)
                    }
                }
                if (drawable != null) {
                    handler.post { iconView.setImageDrawable(drawable) }
                }
            }
        } catch (e: Exception) {
            Log.w("FloatingBubbleService", "Chip icon load failed: ${e.message}")
        }
    }

    /** Removes the timer chip overlay and stops the live tick updates. */
    private fun hideTimerChip() {
        handler.removeCallbacks(timerTickRunnable)
        timerChipContainer?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) { /* already removed */ }
        }
        timerChipContainer = null
        timerChipView = null
        timerChipIconView = null
    }

    /**
     * Repositions the timer chip so it floats just above the bubble (flipping
     * below it if the bubble is at the top edge). Called whenever the bubble
     * moves — drag, snap animation, or chip creation.
     */
    private fun positionTimerChip() {
        val chip = timerChipContainer ?: return
        val params = chip.layoutParams as? WindowManager.LayoutParams ?: return
        val gap = 8.dp(resources)
        // The multi chip is WRAP_CONTENT (icon row) — centre it on the
        // bubble once its measured width is known; fixed-width chips just
        // left-align with the bubble (same width → already centred).
        params.x = if (multiModeLive() && chip.width > 0) {
            bubbleParams.x + (bubbleSize - chip.width) / 2
        } else {
            bubbleParams.x
        }
        params.y = if (bubbleParams.y - timerChipTotalHeightPx - gap >= 0) {
            bubbleParams.y - timerChipTotalHeightPx - gap
        } else {
            bubbleParams.y + bubbleSize + gap
        }
        try {
            windowManager.updateViewLayout(chip, params)
        } catch (e: Exception) { /* view removed */ }
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Multi-timer group (linked timers for habits sharing one trigger app)
    // ──────────────────────────────────────────────────────────────────────

    /** True while a multi-timer session is live for THIS bubble's habits. */
    private fun multiModeLive(): Boolean =
        WidgetTimerStore.multiMembers(this).any { it in triggerHabitNames }

    /** The group member whose clock is currently running (null if none). */
    private fun activeMultiHabit(): String? =
        WidgetTimerStore.multiMembers(this)
            .filter { it in triggerHabitNames }
            .firstOrNull { WidgetTimerStore.isTimerRunning(this, it) }

    /**
     * The habits a "Multi-timer" menu entry should arm, or null when the
     * sub-option is off for the trigger app / fewer than 2 habits are on it.
     */
    private fun multiTimerOfferedHabits(offered: List<String>): List<String>? {
        if (offered.size < 2) return null
        val enabled = offered.any { habit ->
            triggerAppsCache[habit]?.let { it in multiTimerAppsCache } == true
        }
        return if (enabled) offered else null
    }

    /** Refreshes the cached trigger-app config the sync menu builders use. */
    private fun refreshMultiTimerConfig(settings: AppSettings? = null) {
        serviceScope.launch {
            val s = settings ?: settingsRepo.settingsFlow.first()
            multiTimerAppsCache = s.bubbleMultiTimerApps
            triggerAppsCache = s.widgetTriggerApps
        }
    }

    /**
     * Starts the timer of the first "Auto Start" habit on this trigger app
     * when the bubble just opened and nothing is running yet. Deliberately
     * skipped when the app's full-screen menu would prompt anyway (both
     * competing for the same fresh stint), over the Chess app, and while a
     * multi-timer group or another of the app's timers is already live. The
     * bubble stays the user's afterwards: stopping the timer from it does
     * not restart anything until the app is reopened.
     */
    private fun maybeAutoStartTimer() {
        if (chessReadinessActive) return
        val generation = startGeneration
        serviceScope.launch {
            val settings = settingsRepo.settingsFlow.first()
            val triggerPkg = settings.widgetTriggerApps.entries
                .firstOrNull { it.key in triggerHabitNames }?.value
            val candidate = triggerHabitNames.firstOrNull { it in settings.widgetAutoStartHabits }
            // Decided on the main thread against the LIVE state, so a config
            // read racing a re-purposed or re-hidden bubble starts nothing.
            handler.post autoStart@{
                if (generation != startGeneration || bubbleView == null) return@autoStart
                if (candidate == null || triggerPkg == null) return@autoStart
                if (triggerPkg in settings.bubbleFullScreenApps) return@autoStart
                if (triggerHabitNames.any { WidgetTimerStore.isTimerRunning(this@FloatingBubbleService, it) }) return@autoStart
                if (multiModeLive()) return@autoStart
                startTimerForHabit(candidate)
            }
        }
    }

    /**
     * Arms a multi-timer group for [habits]: every member is linked, the
     * first one's clock runs. Tapping the timer chip switches the running
     * clock between members; tapping the bubble stops and records all.
     */
    private fun startMultiTimerGroup(habits: List<String>) {
        if (habits.size < 2) return
        val active = habits.first()
        WidgetTimerStore.startMultiGroup(this, habits, active)
        triggerHabitName = active
        setBubbleRunningVisuals(running = true)
        hideTimerChip()
        showTimerChip()
    }

    /**
     * Switches the group's running clock to the next member (round-robin in
     * trigger-habit order): the outgoing member's elapsed time is banked and
     * the incoming member resumes on top of its own bank. Bound to a tap on
     * the multi-timer chip — the whole box acts as the switch control.
     */
    private fun switchMultiTimer() {
        val members = WidgetTimerStore.multiMembers(this)
            .filter { it in triggerHabitNames }
        if (members.size < 2) return
        val active = members.firstOrNull { WidgetTimerStore.isTimerRunning(this, it) }
            ?: return
        val next = members[(members.indexOf(active) + 1) % members.size]
        switchMultiTimerTo(next)
    }

    /**
     * Switches the group's running clock to [target] directly — the
     * outgoing member's elapsed time is banked, [target] resumes
     * on top of its own bank, and the member-selector chip is rebuilt with
     * the new selection highlighted.
     */
    private fun switchMultiTimerTo(target: String) {
        val members = WidgetTimerStore.multiMembers(this)
            .filter { it in triggerHabitNames }
        val active = members.firstOrNull { WidgetTimerStore.isTimerRunning(this, it) }
            ?: return
        if (target == active || target !in members) return
        WidgetTimerStore.switchMultiActive(this, active, target)
        triggerHabitName = target
        // Rebuild the chip so the selection highlight + frozen totals move.
        hideTimerChip()
        showTimerChip()
    }

    /**
     * Stops every member of the live multi-timer group and records each
     * one's banked + running minutes (members under a rounded minute are
     * skipped). One bubble tap — or the trigger app leaving — ends the whole
     * group at once.
     */
    private fun stopMultiGroupAndRecord(onFinished: (() -> Unit)? = null) {
        val minutesByHabit = WidgetTimerStore.stopMultiGroupAndComputeMinutes(this)
        hideTimerChip()
        setBubbleRunningVisuals(running = false)
        val recordable = minutesByHabit.entries.filter { it.value > 0 }
        if (recordable.isEmpty()) {
            Toast.makeText(
                this, "Multi-timer stopped — under a minute, nothing recorded",
                Toast.LENGTH_SHORT
            ).show()
            onFinished?.invoke()
            return
        }
        recordable.forEachIndexed { index, entry ->
            writeMinutesToHabit(
                entry.key, entry.value,
                if (index == recordable.lastIndex) onFinished else null
            )
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    //  V3 survival gate panel (Puzzle Rush Survival control under the bubble)
    // ──────────────────────────────────────────────────────────────────────

    /**
     * Restores the survival panel after a service restart: an ARMED session
     * re-shows the ▶ START panel (the pending record survives in the v3
     * store). A RUNNING run cannot be restored mid-flight (the run timing
     * is monotonic and the run must be contiguous) — it is treated as
     * armed-again from zero.
     */
    private fun maybeRestoreSurvivalPanel() {
        val pending = ChessReadinessV3Store.loadPendingSurvival(this) ?: return
        survivalSessionStartedAt = pending.sessionStartedAt
        survivalTarget = pending.target
        survivalVariant = pending.variant
        survivalReflex = ChessReadinessV3Engine.ReflexSummary(
            lapses = pending.reflexLapses,
            falseStarts = pending.reflexFalseStarts,
            meanRtMs = pending.reflexMeanRtMs,
            passed = true
        )
        showSurvivalPanel(armed = true)
    }

    /** Called by the v3 overlay's hand-off: shows the ▶ START panel. */
    fun armSurvivalPanel() {
        val pending = ChessReadinessV3Store.loadPendingSurvival(this) ?: return
        survivalSessionStartedAt = pending.sessionStartedAt
        survivalTarget = pending.target
        survivalVariant = pending.variant
        survivalReflex = ChessReadinessV3Engine.ReflexSummary(
            lapses = pending.reflexLapses,
            falseStarts = pending.reflexFalseStarts,
            meanRtMs = pending.reflexMeanRtMs,
            passed = true
        )
        showSurvivalPanel(armed = true)
    }

    /** Live tick: per-puzzle stopwatch + total timer + 5-minute cap check. */
    private val survivalTickRunnable = object : Runnable {
        override fun run() {
            if (survivalFreePlay) {
                val now = android.os.SystemClock.elapsedRealtime()
                // Free-play timer = gate run duration (base) + this free-play
                // session, i.e. the user's TOTAL time in survival mode.
                survivalStopwatchText?.text = formatSurvivalStopwatch(
                    survivalFreePlayBaseMs + (now - survivalFreePlayStartMs)
                )
                handler.postDelayed(this, 100)
                return
            }
            if (!survivalRunning) return
            val now = android.os.SystemClock.elapsedRealtime()
            val total = now - survivalRunStartMs
            survivalStopwatchText?.text = formatSurvivalStopwatch(now - survivalPuzzleStartMs)
            survivalTotalText?.text = formatSurvivalClock(total) + " / 5:00"
            if (ChessReadinessV3Engine.timedOut(total)) {
                // Timeout ends the run, but a score already at/above the
                // personal P70 bar still passes (never below the floor).
                finishSurvivalRun(
                    if (survivalPassAt > 0 && survivalPassed >= survivalPassAt)
                        ChessReadinessV3Engine.Verdict.PASS
                    else ChessReadinessV3Engine.Verdict.FAIL_TIMEOUT
                )
            } else {
                handler.postDelayed(this, 100)
            }
        }
    }

    private fun formatSurvivalClock(ms: Long): String {
        val s = (ms / 1000).toInt().coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun formatSurvivalStopwatch(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        val s = clamped / 1000
        val tenth = (clamped % 1000) / 100
        return "%02d:%02d.%d".format(s / 60, s % 60, tenth)
    }

    /**
     * Shows the survival panel next to the bubble.
     *  - armed: small vertical card with "SURVIVAL GATE — N puzzles" + one
     *    ▶ START button (the user navigates to the chess.com survival drill
     *    first, then taps ▶);
     *  - running: a LONG HORIZONTAL BANNER to the right of the bubble —
     *    counter, percentile indicator, stopwatch, total timer and the
     *    ✓ PASS / ✕ FAIL buttons all in one row, so it can be dragged
     *    somewhere that does not cover the board.
     */
    private fun showSurvivalPanel(armed: Boolean) {
        hideSurvivalPanel()
        survivalArmed = armed
        survivalRunning = !armed

        val density = resources.displayMetrics.density
        fun Int.dp(): Int = (this * density).toInt()

        val panel = LinearLayout(this).apply {
            // VERTICAL in BOTH modes — a narrow tall card next to the bubble
            // can never be clipped off the screen edge the way a wide
            // horizontal banner was.
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(0xEE161616.toInt())
                cornerRadius = 12f * density
                setStroke(1, 0xFF334455.toInt())
            }
            setPadding(10.dp(), 8.dp(), 10.dp(), 8.dp())
        }

        fun panelButton(label: String, bg: Int, fg: Int, onClick: () -> Unit) =
            TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(fg)
                setPadding(10.dp(), 10.dp(), 10.dp(), 10.dp())
                background = GradientDrawable().apply {
                    setColor(bg)
                    cornerRadius = 10f * density
                }
                setOnClickListener { onClick() }
            }

        if (armed) {
            panel.addView(TextView(this).apply {
                text = "♟ SURVIVAL GATE"
                setTextColor(0xFF66CCFF.toInt())
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
            })
            panel.addView(TextView(this).apply {
                text = "Target: $survivalTarget puzzles" +
                    (survivalVariant?.let { " ($it)" } ?: "") +
                    " · 0 strikes · 5:00 cap"
                setTextColor(Color.WHITE)
                textSize = 11f
                gravity = Gravity.CENTER
                setPadding(0, 2.dp(), 0, 4.dp())
            })
            panel.addView(
                panelButton("▶  START SURVIVAL", 0xFF1E5631.toInt(), 0xFF88FF88.toInt()) {
                    startSurvivalRun()
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            panel.addView(TextView(this).apply {
                text = "Open the chess.com survival drill, then tap START"
                setTextColor(0xFF999999.toInt())
                textSize = 10f
                gravity = Gravity.CENTER
                setPadding(0, 4.dp(), 0, 0)
            })
        } else {
            fun vMargin(top: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = top.dp(); bottomMargin = bottom.dp() }

            // TOTAL timer (small, on top) counting up to the 5:00 cap — no
            // per-puzzle stopwatch (no per-puzzle limit exists; per-puzzle
            // latency is still recorded silently as telemetry on each PASS).
            survivalTotalText = TextView(this).apply {
                text = "0:00 / 5:00"
                setTextColor(0xFF999999.toInt())
                textSize = 11f
                gravity = Gravity.CENTER
            }
            panel.addView(survivalTotalText, vMargin())

            // Puzzle counter BELOW the timer.
            survivalCounterText = TextView(this).apply {
                text = "%02d / %d".format(survivalPassed + 1, survivalTarget)
                setTextColor(0xFF66CCFF.toInt())
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
            }
            panel.addView(survivalCounterText, vMargin(top = 2))

            survivalPctText = TextView(this).apply {
                text = pctBannerLabel()
                setTextColor(if (survivalPctWon) 0xFF88FF88.toInt() else 0xFFAAAAAA.toInt())
                textSize = 9f
                gravity = Gravity.CENTER
            }
            panel.addView(survivalPctText, vMargin())

            // GATE-SECURED override (replaces the pass caption once the
            // guaranteed target is reached) + ■ FINISH & SAVE — the run
            // CONTINUES to the 5:00 cap for data, but the user may bank the
            // pass and start playing right away.
            survivalFinishButton = TextView(this).apply {
                text = "■  FINISH & SAVE (gate secured — keep going or bank it)"
                gravity = Gravity.CENTER
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFF88FF88.toInt())
                setPadding(8.dp(), 8.dp(), 8.dp(), 8.dp())
                background = GradientDrawable().apply {
                    setColor(0xFF1E5631.toInt())
                    cornerRadius = 10f * density
                }
                setOnClickListener { finishSurvivalRun(ChessReadinessV3Engine.Verdict.PASS) }
                visibility = if (survivalGatePassed) View.VISIBLE else View.GONE
            }
            panel.addView(survivalFinishButton, vMargin(top = 4))

            // Caption ABOVE the buttons; the buttons carry only the ✓ / ✕
            // glyph but are LARGE (52×48 dp) so they are easy to hit mid-drill.
            val caption = TextView(this).apply {
                text = "✓ pass · ✕ fail"
                setTextColor(0xFFAAAAAA.toInt())
                textSize = 9f
                gravity = Gravity.CENTER
            }
            panel.addView(caption, vMargin(top = 4, bottom = 2))

            val buttonRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            fun bigButton(label: String, bg: Int, fg: Int, onClick: () -> Unit) =
                panelButton(label, bg, fg, onClick).apply {
                    textSize = 20f
                    minWidth = 52.dp()
                    minHeight = 48.dp()
                }
            buttonRow.addView(
                bigButton("✓", 0xFF1E5631.toInt(), 0xFF88FF88.toInt()) {
                    onSurvivalPass()
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 8.dp() }
            )
            buttonRow.addView(
                bigButton("✕", 0xFF7F1D1D.toInt(), 0xFFEF9A9A.toInt()) {
                    onSurvivalFail()
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            panel.addView(
                buttonRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        survivalPanelView = panel
        // ATTACHED to the bubble's own window (right of it) — not a separate
        // floating window, so it can never drift apart from the bubble.
        attachSurvivalBanner(panel)
        if (survivalRunning) {
            handler.removeCallbacks(survivalTickRunnable)
            handler.postDelayed(survivalTickRunnable, 100)
        }
    }

    /** Percentile indicator label for the running banner. */
    private fun pctBannerLabel(): String {
        val t = survivalPctTarget
        return when {
            survivalPctWon -> "P70 ✓ secured"
            t != null -> "P70 win at $t"
            else -> "P70 needs history"
        }
    }

    /** ▶ tapped: the drill begins — timers start, PASS/FAIL go live. */
    private fun startSurvivalRun() {
        survivalRunStartMs = android.os.SystemClock.elapsedRealtime()
        survivalPuzzleStartMs = survivalRunStartMs
        survivalPassed = 0
        survivalPctWon = false
        survivalGatePassed = false
        survivalTargetReachedMs = 0L
        val past = ChessReadinessV3Store.loadResults(this).map { it.puzzlesPassed }
        survivalPctTarget = ChessReadinessV3Engine.percentileTarget(past)
        survivalPassAt = ChessReadinessV3Engine.effectivePassTarget(survivalTarget, past)
        // V4-armed gates use the FULL target as the pass bar — no
        // percentile discount (user rule 2026-10-24: 5 easy puzzles proved
        // meaningless, so the battery is longer AND the bar is strict:
        // every puzzle, zero strikes).
        if (ChessReadinessV4Store.loadPending(this) != null) {
            survivalPassAt = survivalTarget
        }
        showSurvivalPanel(armed = false)
    }

    /**
     * Immediate tactile + visual confirmation of a PASS/FAIL tap: a short
     * vibration (a longer, sharper double-buzz for FAIL) and a brief
     * green/red flash of the survival banner background, so the press is
     * unmistakably registered even mid-drill.
     */
    private fun feedbackSurvivalPress(pass: Boolean) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager)
                ?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Vibrator::class.java)
        }
        try {
            val effect = if (pass) {
                VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE)
            } else {
                VibrationEffect.createWaveform(longArrayOf(0, 60, 70, 120), -1)
            }
            vibrator?.vibrate(effect)
        } catch (_: Exception) {
        }
        val panel = survivalPanelView ?: return
        val bg = panel.background?.mutate() as? GradientDrawable ?: return
        bg.setColor(if (pass) 0xCC1E5631.toInt() else 0xCC7F1D1D.toInt())
        panel.invalidate()
        handler.postDelayed({
            bg.setColor(0xEE161616.toInt())
            panel.invalidate()
        }, 180)
    }

    private fun onSurvivalPass() {
        if (!survivalRunning) return
        feedbackSurvivalPress(pass = true)
        val now = android.os.SystemClock.elapsedRealtime()
        val duration = (now - survivalPuzzleStartMs).coerceAtLeast(0L)
        ChessReadinessV3Store.appendEvent(
            this,
            ChessReadinessV3Store.SurvivalEventRecord(
                sessionId = survivalSessionStartedAt,
                puzzleIndex = survivalPassed + 1,
                puzzleDurationMs = duration,
                timestamp = System.currentTimeMillis(),
                verdict = ChessReadinessV3Engine.Verdict.PASS.name
            )
        )
        val passed = survivalPassed
        survivalPassed = passed + 1
        // The guaranteed target SECURES the gate but does NOT end the run —
        // the run keeps going to the full 5:00 cap so the extra puzzles feed
        // the readiness dataset (accuracy + time-to-target are both logged).
        // The user can bank the pass early with ■ FINISH & SAVE.
        // !survivalGatePassed: time-to-target must latch at the FIRST pass
        // that reaches the target — the run continues past it to 5:00, and
        // every later pass would otherwise overwrite this readiness
        // datapoint with a later and later timestamp.
        if (!survivalGatePassed &&
            ChessReadinessV3Engine.onPass(passed, survivalTarget)
        ) {
            survivalGatePassed = true
            survivalTargetReachedMs =
                (now - survivalRunStartMs).coerceAtLeast(0L)
            survivalFinishButton?.visibility = View.VISIBLE
            survivalCounterText?.text = "$survivalPassed / $survivalTarget ✓ — keep going"
            Toast.makeText(
                this,
                "♟ Gate secured at ${formatSurvivalClock(survivalTargetReachedMs)} — " +
                    "run continues to 5:00 (FINISH & SAVE to bank the pass)",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            // Percentile win: secured but NOT terminal — the run continues.
            if (!survivalPctWon &&
                ChessReadinessV3Engine.percentileReached(survivalPassed, survivalPctTarget)
            ) {
                survivalPctWon = true
                survivalPctText?.apply {
                    text = pctBannerLabel()
                    setTextColor(0xFF88FF88.toInt())
                }
                Toast.makeText(
                    this,
                    "♟ 70th-percentile win secured — continue to the absolute target ($survivalTarget)",
                    Toast.LENGTH_SHORT
                ).show()
            }
            // Post-gate the counter keeps the SOLVED-count convention set at
            // the gate-secured moment ("20 / 19 ✓ — keep going"). Pre-gate it
            // shows the puzzle you're ON ("07 / 19"). Using solved+1 after the
            // gate skipped the 20/19 display (jumped straight to 21/19).
            survivalCounterText?.text = if (survivalGatePassed)
                "$survivalPassed / $survivalTarget ✓ — keep going"
            else
                "%02d / %d".format(survivalPassed + 1, survivalTarget)
        }
        survivalPuzzleStartMs = now
    }

    private fun onSurvivalFail() {
        if (!survivalRunning) return
        feedbackSurvivalPress(pass = false)
        val now = android.os.SystemClock.elapsedRealtime()
        ChessReadinessV3Store.appendEvent(
            this,
            ChessReadinessV3Store.SurvivalEventRecord(
                sessionId = survivalSessionStartedAt,
                puzzleIndex = survivalPassed + 1,
                puzzleDurationMs = (now - survivalPuzzleStartMs).coerceAtLeast(0L),
                timestamp = System.currentTimeMillis(),
                verdict = ChessReadinessV3Engine.Verdict.FAIL_STRIKE.name
            )
        )
        // A strike ends the run, but a score already at/above the personal
        // P70 bar (which is never below the hard floor) still passes —
        // e.g. failing puzzle 20 of 20 with 19 solved and P70 = 19.
        finishSurvivalRun(
            if (survivalPassAt > 0 && survivalPassed >= survivalPassAt)
                ChessReadinessV3Engine.Verdict.PASS
            else ChessReadinessV3Engine.Verdict.FAIL_STRIKE
        )
    }

    private fun finishSurvivalRun(verdict: ChessReadinessV3Engine.Verdict) {
        handler.removeCallbacks(survivalTickRunnable)
        // V4 Green Light: if the armed gate belonged to the v4 flow, its
        // calibration event is filed from the v4 store's pending context
        // (the shared v1 history entry below is written either way).
        val v4Pending = ChessReadinessV4Store.loadPending(this)
        val elapsed = if (survivalRunStartMs > 0)
            android.os.SystemClock.elapsedRealtime() - survivalRunStartMs else 0L
        // Seed the free-play timer with the gate run's duration so the banner
        // shows the TOTAL survival time (gate + free play) — matching what the
        // linked habit is credited (gate minutes here, free-play minutes on
        // STOP & SAVE).
        survivalFreePlayBaseMs = elapsed
        survivalRunning = false
        survivalArmed = false
        ChessReadinessV3Store.clearPendingSurvival(this)
        ChessReadinessV3Recorder.record(
            context = this,
            sessionStartedAt = survivalSessionStartedAt,
            verdict = verdict,
            target = survivalTarget,
            puzzlesPassed = survivalPassed,
            survivalDurationMs = elapsed,
            reflex = survivalReflex,
            variant = survivalVariant,
            targetReachedMs = survivalTargetReachedMs,
            // The P70-adjusted bar actually enforced this run — drives the
            // solved-count ratio that decides YELLOW vs RED on a failure.
            enforcedBar = survivalPassAt
        )
        if (v4Pending != null) {
            try {
                ChessReadinessV4Recorder.recordSurvivalOutcome(
                    context = this,
                    concern = v4Pending.concern,
                    signalsJson = v4Pending.signalsJson,
                    category = "Blitz",
                    passed = verdict == ChessReadinessV3Engine.Verdict.PASS
                )
                ChessReadinessV4Store.clearPending(this)
            } catch (_: Exception) { /* calibration log only */ }
        }
        // Verdict POPUP: tells the user the outcome and — unless the run put
        // them in RED (kicked out of chess entirely) — offers continuing the
        // survival drill as free play from the attached banner. RED is
        // decided by the solved-count ratio at failure (engine rule), not by
        // the failure mode: a strike and a timeout with the same count land
        // in the same zone. Reflex failure is always RED.
        val red = verdict == ChessReadinessV3Engine.Verdict.FAIL_REFLEX ||
            (verdict != ChessReadinessV3Engine.Verdict.PASS &&
                survivalPassed * 2 < survivalPassAt)
        hideSurvivalPanel()
        // The verdict popup is the ONLY route to the free-play timer, so a
        // silent window-add failure would end the run with no feedback at
        // all (the pass is already recorded at this point). runCatching +
        // the isShowing() check detect that; the fallback below still tells
        // the user the outcome and starts the free-play banner directly.
        val popupShown = runCatching {
        val popup = ChessOverlayDialog(this)
        survivalResultPopup = popup
        popup.show()
        // Full run summary (mirrors the v2 result screen): passive Garmin
        // metrics, the reflex test result and the survival gate outcome.
        val todayKey = LocalDate.now().toString()
        val cached = try {
            GarminRepository(this).loadAllCachedData()
        } catch (_: Exception) { emptyMap<GarminType, Map<String, Int>>() }
        // Cached Garmin values are Ints — a "%f" conversion on an Int throws
        // IllegalFormatConversionException, which used to abort the content
        // build half-way and orphan the popup window on screen.
        fun garmin(type: GarminType): String =
            cached[type]?.get(todayKey)?.toString() ?: "—"
        val reflex = survivalReflex
        popup.setContent("♟ Survival Gate", "Run complete — summary") {
            when {
                verdict == ChessReadinessV3Engine.Verdict.PASS ->
                    stateLabel("GATE PASSED", "#66BB6A")
                red ->
                    stateLabel("GATE FAILED — RED", "#EF4444")
                verdict == ChessReadinessV3Engine.Verdict.FAIL_STRIKE ->
                    stateLabel("GATE FAILED — STRIKE · NEAR MISS", "#F5B040")
                else ->
                    stateLabel("GATE FAILED — TIMEOUT · NEAR MISS", "#F5B040")
            }
            spacer(8)

            // ── Passive (overnight Garmin) ───────────────────────────────
            body("Passive — overnight (Garmin)", color = 0xFF66CCFF.toInt(), size = 13, bold = true)
            keyValue("Sleep score", garmin(GarminType.SLEEP_SCORE))
            keyValue("HRV (RMSSD, last night)", garmin(GarminType.HRV_LAST_NIGHT).let { if (it == "—") it else "$it ms" })
            keyValue("Resting HR", garmin(GarminType.RESTING_HR).let { if (it == "—") it else "$it bpm" })
            keyValue("Stress level", garmin(GarminType.STRESS_LEVEL))
            spacer(6)

            // ── Step 1: reflex test ─────────────────────────────────────
            body("Step 1 · Reflex test (PVT-B)", color = 0xFF66CCFF.toInt(), size = 13, bold = true)
            if (reflex != null) {
                keyValue("Verdict", if (reflex.passed) "PASS ✓" else "FAIL ✕")
                keyValue("Lapses (≥355 ms)", "${reflex.lapses}")
                keyValue("False starts (<100 ms)", "${reflex.falseStarts}")
                reflex.meanRtMs?.let { rt ->
                    keyValue("Average response", "%.0f ms".format(rt))
                    keyValue("Speed score (1000/RT)", "%.2f".format(1000.0 / rt))
                }
            } else {
                keyValue("Verdict", "—")
            }
            spacer(6)

            // ── Step 2: survival gate ───────────────────────────────────
            body("Step 2 · Survival gate", color = 0xFF66CCFF.toInt(), size = 13, bold = true)
            keyValue(
                "Puzzles passed",
                if (survivalPassAt in 1 until survivalTarget)
                    "$survivalPassed — pass bar $survivalPassAt (your P70; guaranteed $survivalTarget)"
                else
                    "$survivalPassed / $survivalTarget"
            )
            keyValue("Run time", formatSurvivalClock(elapsed) + " / 5:00 cap")
            // How long the guaranteed target took — the readiness-model
            // datapoint (to be paired with reflex + passive metrics later).
            if (survivalGatePassed) {
                keyValue(
                    "Time to gate target",
                    formatSurvivalClock(survivalTargetReachedMs) + " ($survivalTarget puzzles)"
                )
            }
            if (survivalPctWon) keyValue("Percentile win", "P70 ✓ secured")
            spacer(6)
            when {
                verdict == ChessReadinessV3Engine.Verdict.PASS ->
                    body("Rated play unlocked. You can also keep drilling survival puzzles as free play — the banner timer counts this free-play session's time.")
                !red ->
                    body("Rated play locked (yellow). You can still continue the survival drill as free play — the banner timer counts this free-play session's time.")
                else ->
                    body("Red mode — chess is locked entirely. Leave chess and rest; the gate can be re-tested after the rest period.", color = 0xFFFFAAAA.toInt())
            }
            if (!red) {
                primaryButton("▶  Continue survival (free play)") {
                    survivalResultPopup = null
                    popup.dismiss()
                    showSurvivalFreePlayPanel()
                }
                textButton("Done — close banner") {
                    survivalResultPopup = null
                    popup.dismiss()
                    hideSurvivalPanel()
                }
            } else {
                primaryButton("Close", danger = true) {
                    survivalResultPopup = null
                    popup.dismiss()
                    hideSurvivalPanel()
                }
            }
        }
        }.isSuccess && survivalResultPopup?.isShowing() == true
        if (!popupShown) {
            // The window may already be on screen with half-built content
            // (setContent threw mid-build) — dismiss it BEFORE dropping the
            // reference, otherwise an unclosable overlay stays stuck on top.
            runCatching { survivalResultPopup?.dismiss() }
            survivalResultPopup = null
            val label = when (verdict) {
                ChessReadinessV3Engine.Verdict.PASS ->
                    "GATE PASSED ✓ — rated play unlocked"
                ChessReadinessV3Engine.Verdict.FAIL_STRIKE ->
                    "GATE FAILED — STRIKE (yellow)"
                else -> "GATE FAILED — RED (rest required)"
            }
            Toast.makeText(this, "♟ Survival Gate: $label", Toast.LENGTH_LONG).show()
            if (!red) showSurvivalFreePlayPanel()
        }
    }

    /**
     * Post-gate free play: the same draggable side banner, reduced to a
     * label + an ever-increasing timer + a STOP & SAVE button. No targets,
     * no strikes, no cap — pure habit-credit drilling time.
     */
    private fun showSurvivalFreePlayPanel() {
        hideSurvivalPanel()
        survivalFreePlay = true
        survivalFreePlayStartMs = android.os.SystemClock.elapsedRealtime()
        // The free-play timer starts from the gate run's duration (seeded in
        // finishSurvivalRun), so it displays the TOTAL survival time. STOP &
        // SAVE still credits ONLY the free-play portion — the gate minutes
        // were already credited when the run was recorded.

        val density = resources.displayMetrics.density
        fun Int.dp(): Int = (this * density).toInt()
        fun bannerMargin(): LinearLayout.LayoutParams =
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = 8.dp(); marginEnd = 8.dp() }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(0xEE161616.toInt())
                cornerRadius = 12f * density
                setStroke(1, 0xFF334455.toInt())
            }
            setPadding(10.dp(), 8.dp(), 10.dp(), 8.dp())
        }

        val label = TextView(this).apply {
            text = "♟ SURVIVAL\nfree play · session"
            setTextColor(0xFF66CCFF.toInt())
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        panel.addView(label, bannerMargin())

        survivalStopwatchText = TextView(this).apply {
            text = formatSurvivalStopwatch(survivalFreePlayBaseMs)
            setTextColor(Color.WHITE)
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        panel.addView(survivalStopwatchText, bannerMargin())

        panel.addView(
            TextView(this).apply {
                // Stop GLYPH only — the full "■ STOP & SAVE" label wrapped
                // onto multiple lines in the narrow banner and looked broken.
                text = "■"
                contentDescription = "Stop & save"
                gravity = Gravity.CENTER
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFFEF9A9A.toInt())
                setPadding(12.dp(), 12.dp(), 12.dp(), 12.dp())
                background = GradientDrawable().apply {
                    setColor(0xFF7F1D1D.toInt())
                    cornerRadius = 8f * density
                }
                setOnClickListener { stopSurvivalFreePlay() }
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        survivalPanelView = panel
        // ATTACHED to the bubble's own window (right of it) — same composite
        // as the gate banner, never a separate floating window.
        attachSurvivalBanner(panel)
        handler.removeCallbacks(survivalTickRunnable)
        handler.postDelayed(survivalTickRunnable, 100)
    }

    /** STOP & SAVE: credits the free-play minutes to the linked habit. */
    private fun stopSurvivalFreePlay() {
        if (!survivalFreePlay) return
        val elapsed = android.os.SystemClock.elapsedRealtime() - survivalFreePlayStartMs
        val habit = ChessReadinessV3Store.linkedSurvivalHabit(this)
        survivalFreePlay = false
        hideSurvivalPanel()
        if (habit != null && elapsed > 0) {
            val minutes = kotlin.math.round(elapsed / 60000.0).toInt().coerceAtLeast(1)
            ChessHabitCredit.grant(this, habit, minutes, 1)
            Toast.makeText(this, "♟ +$minutes min → $habit", Toast.LENGTH_SHORT).show()
        }
    }

    /** Removes the survival panel (and stops its tick loop). */
    private fun hideSurvivalPanel() {
        handler.removeCallbacks(survivalTickRunnable)
        survivalRunning = false
        survivalArmed = false
        survivalFreePlay = false
        survivalPanelView = null
        // The banner lives INSIDE the bubble window — detaching = clearing
        // the slot, then re-clamping the (now narrow) window on screen.
        survivalSlot?.apply {
            removeAllViews()
            visibility = View.GONE
        }
        clampBubbleOnScreen()
        survivalCounterText = null
        survivalStopwatchText = null
        survivalTotalText = null
        survivalPctText = null
        survivalFinishButton = null
    }

    /** Current on-screen width of the bubble window (bubble + banner). */
    private fun bubbleWindowWidth(): Int =
        bubbleView?.takeIf { it.measuredWidth > 0 }?.measuredWidth ?: bubbleSize

    /**
     * Attaches the survival banner INSIDE the bubble's window, in the slot to
     * the right of the round bubble — one composite window, so the banner is
     * glued to the bubble (drag / snap / clamp all move them together).
     */
    private fun attachSurvivalBanner(view: View) {
        val slot = survivalSlot ?: return
        slot.removeAllViews()
        slot.addView(
            view,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        slot.visibility = View.VISIBLE
        clampBubbleOnScreen()
    }

    /**
     * Keeps the whole composite window (bubble + attached banner) on screen —
     * called whenever the banner is attached/detached so a wide banner never
     * pushes content off the right edge.
     */
    private fun clampBubbleOnScreen() {
        val root = bubbleView ?: return
        root.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val width = root.measuredWidth.coerceAtLeast(bubbleSize)
        val height = root.measuredHeight.coerceAtLeast(bubbleSize)
        val maxX = (Resources.getSystem().displayMetrics.widthPixels - width).coerceAtLeast(0)
        val maxY = (Resources.getSystem().displayMetrics.heightPixels - height).coerceAtLeast(0)
        bubbleParams.x = bubbleParams.x.coerceIn(0, maxX)
        bubbleParams.y = bubbleParams.y.coerceIn(0, maxY)
        try {
            windowManager.updateViewLayout(root, bubbleParams)
        } catch (e: Exception) { /* view removed */ }
    }

    /**
     * Legacy anchor call from the drag / snap paths — the banner is now part
     * of the bubble window, so "positioning" it just means re-clamping the
     * composite window after the bubble moved.
     */
    private fun positionSurvivalPanel() {
        clampBubbleOnScreen()
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Habit picker menu (several habits share one trigger app)
    // ──────────────────────────────────────────────────────────────────────

    /**
     * Shows a small menu anchored next to the bubble listing every habit that
     * shares the current trigger app. Tapping an item starts that habit's
     * timer immediately; tapping anywhere outside dismisses the menu.
     */
    private fun showHabitPickerMenu() {
        if (habitMenuView != null) return
        val habits = triggerHabitNames
        // Trust-window gate: WITHOUT a live YELLOW/GREEN window (no test
        // taken, failed, or stale) the non-readiness habits are not offered
        // — the menu shows the readiness test only. With a window (or with
        // enforcement off, which counts as unrestricted) everything shows.
        val trustWindowLive = ChessEnforcementPolicy.hasLiveTrustWindow(this)
        val offeredHabits = if (chessReadinessActive && !trustWindowLive) {
            emptyList()
        } else {
            habits
        }
        // Show the menu when several habits share the trigger app, when a
        // habit is offered, or when the Chess Readiness option is available
        // (even with 0 or 1 habits).
        if (offeredHabits.size < 2 && !chessReadinessActive) return

        val density = resources.displayMetrics.density
        fun Int.dp(): Int = (this * density).toInt()

        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xEE161616.toInt())
                cornerRadius = 12f * density
                setStroke(1, 0xFF334455.toInt())
            }
            setPadding(8.dp(), 8.dp(), 8.dp(), 8.dp())
        }

        // Chess entries (shown when the bubble is over the Chess Readiness
        // app). Listed FIRST so they stay prominent. Exactly ONE of the two
        // is ever offered:
        //  - rated play authorized (Phase 1 green light inside its 60-minute
        //    window, no Yellow/Red audit since) → "Chess Status" popup
        //    (games are audited by sharing them to Tail, not via a form).
        //  - otherwise → "Chess Readiness" (the Phase 1 test), shown again
        //    once the window expired or rated play was revoked.
        if (chessReadinessActive) {
            if (ChessPhase2Store.ratedPlayAuthorized(this)) {
                val statusItem = TextView(this).apply {
                    text = "♟ Chess Status"
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                    background = GradientDrawable().apply {
                        setColor(0xFF1A2A3A.toInt())
                        cornerRadius = 8f * density
                        setStroke(1, 0xFF5588AA.toInt())
                    }
                    setOnClickListener {
                        hideHabitPickerMenu()
                        openChessStatus()
                    }
                }
                menu.addView(statusItem, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = 6.dp()
                })
            } else {
                // Show a "resume" hint when a step-by-step test is in progress
                val resuming = ChessReadinessStore.loadSession(this) != null
                val chessItem = TextView(this).apply {
                    text = if (resuming) "♟ Chess Readiness ▸ resume" else "♟ Chess Readiness"
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                    background = GradientDrawable().apply {
                        setColor(0xFF2A1A3A.toInt())
                        cornerRadius = 8f * density
                        setStroke(1, 0xFF8866CC.toInt())
                    }
                    setOnClickListener {
                        hideHabitPickerMenu()
                        openChessReadiness()
                    }
                }
                menu.addView(chessItem, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = 6.dp()
                })

                // Weekly freeplay — offered only when a credit is banked:
                // spend one to go GREEN without taking the readiness test.
                // User rule (2026-09-24): hidden while a POST-GAME audit has
                // the session downgraded to YELLOW (PIVOT_TO_DRILLS after
                // the latest test); a YELLOW from the PRE-GAME test does
                // NOT hide it. Settlement runs throttled on a background
                // worker — the synchronous log parse OOM'd the main thread
                // here. Throwable (not Exception): an Error thrown in here
                // must degrade to "no freeplay item", never take down the
                // menu (and with it the whole bubble) — 2026-09-22.
                val freeplayCredits = try {
                    ChessFreeplayStore.settleExpiredAsync(this)
                    ChessFreeplayStore.available(this)
                } catch (_: Throwable) { 0 }
                val postGameYellow = try {
                    ChessEnforcementPolicy.freeplayBlockedByPostGameYellow(this)
                } catch (_: Throwable) { false }
                // Pending settlements exist even when the derived balance is
                // 0 — the async settle above has not landed yet. Showing
                // NOTHING in that state made a pending refund look like a
                // stolen ticket ("won but my freeplay is gone", 2026-09-28);
                // the settle actually landed seconds after the menu rendered.
                val freeplayPending = try {
                    ChessFreeplayStore.pendingSettlementCount(this)
                } catch (_: Throwable) { 0 }
                if (freeplayCredits == 0 && freeplayPending > 0) {
                    val settlingItem = TextView(this).apply {
                        text = "🎟 Freeplay settling… ($freeplayPending refund pending)"
                        textSize = 14f
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                        background = GradientDrawable().apply {
                            setColor(0xFF3A2A10.toInt())
                            cornerRadius = 8f * density
                            setStroke(1, 0xFFCCAA44.toInt())
                        }
                    }
                    menu.addView(settlingItem, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = 6.dp()
                    })
                }
                if (freeplayCredits > 0) {
                    // Show provisional (unsettled) spends so a refunded-later
                    // credit is never mistaken for a permanently spent one
                    // (2026-09-24 confusion report). A POST-GAME Yellow no
                    // longer HIDES the item — the spend stays blocked (user
                    // rule 2026-09-24) but a banked ticket must stay visible,
                    // otherwise it reads as stolen (2026-09-28 report).
                    val pending = freeplayPending
                    val freeplayItem = TextView(this).apply {
                        text = when {
                            postGameYellow -> "🎟 Freeplay ($freeplayCredits · blocked)"
                            pending > 0 ->
                                "🎟 Use Freeplay ($freeplayCredits left · $pending settling)"
                            else ->
                                "🎟 Use Freeplay ($freeplayCredits left)"
                        }
                        textSize = 15f
                        setTextColor(Color.WHITE)
                        gravity = Gravity.CENTER
                        setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                        background = GradientDrawable().apply {
                            setColor(0xFF3A2A10.toInt())
                            cornerRadius = 8f * density
                            setStroke(1, 0xFFCCAA44.toInt())
                        }
                        setOnClickListener {
                            hideHabitPickerMenu()
                            openChessFreeplay()
                        }
                    }
                    menu.addView(freeplayItem, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = 6.dp()
                    })
                }
            }

        }

        // Multi-timer entry (opt-in per trigger app): arms ALL offered
        // habits as one linked group — one clock runs at a time, chip taps
        // switch it, bubble taps stop and record everything.
        multiTimerOfferedHabits(offeredHabits)?.let { members ->
            val multiItem = TextView(this).apply {
                text = "⏱ Multi: ${members.joinToString(" + ")}"
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                background = GradientDrawable().apply {
                    setColor(0xFF2A3A1A.toInt())
                    cornerRadius = 8f * density
                    setStroke(1, 0xFF88AA66.toInt())
                }
                setOnClickListener {
                    hideHabitPickerMenu()
                    startMultiTimerGroup(members)
                }
            }
            menu.addView(multiItem, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 6.dp()
            })
        }

        offeredHabits.forEachIndexed { index, habit ->
            val item = TextView(this).apply {
                text = habit
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                background = GradientDrawable().apply {
                    setColor(0xFF1A2A3A.toInt())
                    cornerRadius = 8f * density
                }
                setOnClickListener {
                    hideHabitPickerMenu()
                    startTimerForHabit(habit)
                }
            }
            menu.addView(item, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = if (index == offeredHabits.lastIndex) 0 else 6.dp()
            })
        }

        // Dismiss when the user taps anywhere outside the menu
        menu.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                hideHabitPickerMenu()
                true
            } else false
        }

        // Measure so the menu can be anchored beside the bubble
        menu.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val menuWidth = menu.measuredWidth
        val menuHeight = menu.measuredHeight

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val gap = 8.dp()
            val screenW = Resources.getSystem().displayMetrics.widthPixels
            val screenH = Resources.getSystem().displayMetrics.heightPixels
            // Open on the side of the bubble with more room
            val bubbleCenterX = bubbleParams.x + bubbleSize / 2f
            x = if (bubbleCenterX > screenW / 2f) {
                (bubbleParams.x - menuWidth - gap).coerceAtLeast(gap)
            } else {
                (bubbleParams.x + bubbleSize + gap).coerceAtMost(screenW - menuWidth - gap)
            }
            y = (bubbleParams.y + bubbleSize / 2f - menuHeight / 2f).toInt()
                .coerceIn(gap, (screenH - menuHeight - gap).coerceAtLeast(gap))
        }

        try {
            windowManager.addView(menu, params)
            habitMenuView = menu
        } catch (e: Exception) { /* overlay failed */ }
    }

    /** Removes the habit picker menu overlay. */
    private fun hideHabitPickerMenu() {
        habitMenuView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) { /* already removed */ }
        }
        habitMenuView = null
    }

    // Full-screen menu overlay (opt-in subsetting).

    /**
     * Opt-in subsetting ("Full-screen menu on bubble open"): when the bubble
     * starts a fresh stint over a trigger app with NO timer running, show a
     * full-screen overlay offering the same options as the bubble's picker
     * menu — one start button per habit plus the Chess entries when the
     * trigger app is the Chess Readiness app — styled like the chess entry
     * warnings. The point is friction-aware nudging: the prompt appears the
     * moment the timed app opens, but a plain "Not now" dismisses it, so
     * stints that are not meant to be timed cost one tap. OFF by default.
     */
    private fun maybeShowFullScreenMenu() {
        if (!fullScreenMenuWouldOfferChoice()) return
        // Never fight a timer that is already going, a wizard that owns the
        // bubble, or a due puzzle-rush report.
        if (triggerHabitNames.any { WidgetTimerStore.isTimerRunning(this, it) }) return
        if (multiModeLive()) return
        if (chessReadinessActive && ChessReadinessStore.loadSession(this) != null) return
        if (ChessPuzzleRushStore.loadPending(this) != null) return
        serviceScope.launch {
            val settings = settingsRepo.settingsFlow.first()
            // Per-trigger-app opt-in: the overlay only appears over apps the
            // user explicitly enabled (shared by all habits on that app).
            val triggerPkg = settings.widgetTriggerApps.entries
                .firstOrNull { it.key in triggerHabitNames }?.value
            if (triggerPkg == null || triggerPkg !in settings.bubbleFullScreenApps) return@launch
            // Fresh config for the sync menu builder (multi-timer entry).
            multiTimerAppsCache = settings.bubbleMultiTimerApps
            triggerAppsCache = settings.widgetTriggerApps
            handler.post { showFullScreenMenu() }
        }
    }

    /**
     * The overlay must have something to offer: at least one trigger habit
     * to time, or a Chess option (readiness app). Unlike [showHabitPickerMenu]
     * there is NO 2+ habit requirement — the per-app toggle IS the opt-in,
     * and a single-habit app is the primary use case ("did I start the
     * timer yet?").
     */
    private fun fullScreenMenuWouldOfferChoice(): Boolean {
        if (triggerHabitNames.isNotEmpty()) return true
        val trustWindowLive = ChessEnforcementPolicy.hasLiveTrustWindow(this)
        return chessReadinessActive && trustWindowLive
    }

    /** Builds and shows the full-screen overlay window. No-op when up. */
    private fun showFullScreenMenu() {
        if (fullScreenMenuView != null) return
        val density = resources.displayMetrics.density
        fun Int.fsdp(): Int = (this * density).toInt()
        val pad = 24.fsdp()

        val title = TextView(this).apply {
            text = "🫧 Start a session?"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        val message = TextView(this).apply {
            text = "This app is one of your trigger apps.\n" +
                "Pick what you are here to do — or carry on untimed."
            textSize = 15f
            setTextColor(Color.parseColor("#E5E7EB"))
            gravity = Gravity.CENTER
            setPadding(0, pad / 2, 0, 0)
        }

        val optionBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, pad, 0, 0)
        }
        fun addOption(text: String, bg: Int, stroke: Int, onClick: () -> Unit) {
            val item = TextView(this).apply {
                this.text = text
                textSize = 16f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(14.fsdp(), 12.fsdp(), 14.fsdp(), 12.fsdp())
                background = GradientDrawable().apply {
                    setColor(bg)
                    cornerRadius = 10f * density
                    if (stroke != 0) setStroke(1, stroke)
                }
                setOnClickListener {
                    hideFullScreenMenu()
                    onClick()
                }
            }
            optionBox.addView(item, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8.fsdp() })
        }

        // Exactly the bubble picker menu's options, full-screen edition:
        // chess entries first (prominent), then one button per habit.
        if (chessReadinessActive) {
            if (ChessPhase2Store.ratedPlayAuthorized(this)) {
                addOption("♟ Chess Status", 0xFF1A2A3A.toInt(), 0xFF5588AA.toInt()) {
                    openChessStatus()
                }
            } else {
                val resuming = ChessReadinessStore.loadSession(this) != null
                addOption(
                    if (resuming) "♟ Chess Readiness ▸ resume" else "♟ Chess Readiness",
                    0xFF2A1A3A.toInt(), 0xFF8866CC.toInt()
                ) {
                    openChessReadiness()
                }
                // Weekly freeplay — same gating as the picker menu.
                // User rule (2026-09-24): hidden while a POST-GAME audit has
                // the session downgraded to YELLOW (PIVOT_TO_DRILLS after
                // the latest test); a YELLOW from the PRE-GAME test does
                // NOT hide it. Settlement runs throttled on a background
                // worker. Throwable (not Exception) — same rationale as the
                // picker menu: an Error here must only drop the freeplay
                // item, never kill the full-screen overlay (2026-09-22).
                val freeplayCredits = try {
                    ChessFreeplayStore.settleExpiredAsync(this)
                    ChessFreeplayStore.available(this)
                } catch (_: Throwable) { 0 }
                val postGameYellow = try {
                    ChessEnforcementPolicy.freeplayBlockedByPostGameYellow(this)
                } catch (_: Throwable) { false }
                // Same zero-balance visibility fix as the picker menu
                // (2026-09-28): a pending settlement must never render as
                // "no tickets" — the refund is still landing in the back.
                val freeplayPending = try {
                    ChessFreeplayStore.pendingSettlementCount(this)
                } catch (_: Throwable) { 0 }
                if (freeplayCredits == 0 && freeplayPending > 0) {
                    addOption(
                        "🎟 Freeplay settling… ($freeplayPending refund pending)",
                        0xFF3A2A10.toInt(), 0xFFCCAA44.toInt()
                    ) { /* informational — settlement lands in the background */ }
                }
                if (freeplayCredits > 0) {
                    // Same as the picker menu: a banked ticket stays VISIBLE
                    // even under a post-game-YELLOW block — the overlay
                    // explains the block; the spend itself stays refused.
                    val pending = freeplayPending
                    val label = when {
                        postGameYellow -> "🎟 Freeplay ($freeplayCredits · blocked)"
                        pending > 0 ->
                            "🎟 Use Freeplay ($freeplayCredits left · $pending settling)"
                        else ->
                            "🎟 Use Freeplay ($freeplayCredits left)"
                    }
                    addOption(
                        label,
                        0xFF3A2A10.toInt(), 0xFFCCAA44.toInt()
                    ) {
                        openChessFreeplay()
                    }
                }
            }
        }
        val trustWindowLive = ChessEnforcementPolicy.hasLiveTrustWindow(this)
        val offeredHabits = if (chessReadinessActive && !trustWindowLive) {
            emptyList()
        } else {
            triggerHabitNames
        }
        // Multi-timer entry (opt-in per trigger app), full-screen edition.
        multiTimerOfferedHabits(offeredHabits)?.let { members ->
            addOption(
                "⏱ Multi-timer: ${members.joinToString(" + ")}",
                0xFF2A3A1A.toInt(), 0xFF88AA66.toInt()
            ) {
                startMultiTimerGroup(members)
            }
        }
        offeredHabits.forEach { habit ->
            addOption("▶ $habit", 0xFF1A2A3A.toInt(), 0) {
                startTimerForHabit(habit)
            }
        }

        val dismiss = Button(this).apply {
            text = "✕ Not now"
            setOnClickListener { hideFullScreenMenu() }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F1101018"))
            setPadding(pad, pad, pad, pad)
            addView(title, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(message, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(optionBox, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(dismiss, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad / 2; gravity = Gravity.CENTER_HORIZONTAL })
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER }

        try {
            windowManager.addView(root, params)
            fullScreenMenuView = root
        } catch (_: Exception) { /* overlay failed */ }
    }

    /** Removes the full-screen menu overlay. */
    private fun hideFullScreenMenu() {
        fullScreenMenuView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) { /* already removed */ }
        }
        fullScreenMenuView = null
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Chess Readiness overlay dialogs
    // ──────────────────────────────────────────────────────────────────────

    // Shown directly through the WindowManager ON TOP of the chess app — no
    // activity is started, so the chess app stays the focused, dominant app;
    // closing a dialog hands focus straight back to it.
    private var chessReadinessV3Overlay: ChessReadinessV3Overlay? = null
    private var chessReadinessV4Overlay: ChessReadinessV4Overlay? = null
    private var chessStatusOverlay: ChessStatusOverlay? = null
    private var chessPuzzleRushOverlay: ChessPuzzleRushOverlay? = null
    private var chessFreeplayOverlay: ChessFreeplayOverlay? = null

    /**
     * Shows the Phase 1 readiness wizard as a floating overlay dialog.
     * Branches on the settings toggle: v1 keeps the original diagnostic,
     * v2 opens the neurobiological gate wizard (HRV/RHR Z-scores, PVT-B,
     * ACWR). Both record into the same shared history.
     */
    private fun openChessReadiness() {
        try {
            chessStatusOverlay?.dismiss()
            chessStatusOverlay = null
            chessReadinessV3Overlay?.dismiss()
            chessReadinessV3Overlay = null
            chessReadinessV4Overlay?.dismiss()
            chessReadinessV4Overlay = null
            if (ChessReadinessV2Store.isV4(this)) {
                // V4 Green Light: instant green unless validated signals stack.
                chessReadinessV4Overlay = ChessReadinessV4Overlay(this) {
                    armSurvivalPanel()
                }.also { it.show() }
            } else {
                chessReadinessV3Overlay = ChessReadinessV3Overlay(this) {
                    armSurvivalPanel()
                }.also { it.show() }
            }
        } catch (e: Exception) { /* never crash the bubble */ }
    }

    /** Shows the chess status popup as a floating overlay dialog. */
    private fun openChessStatus() {
        try {
            chessReadinessV3Overlay?.dismiss()
            chessReadinessV3Overlay = null
            chessStatusOverlay?.dismiss()
            chessStatusOverlay = ChessStatusOverlay(this).also { it.show() }
        } catch (e: Exception) { /* never crash the bubble */ }
    }

    /** Shows the Puzzle Rush end-of-session report overlay dialog. */
    private fun openPuzzleRushReport() {
        try {
            chessReadinessV3Overlay?.dismiss()
            chessReadinessV3Overlay = null
            chessStatusOverlay?.dismiss()
            chessStatusOverlay = null
            chessPuzzleRushOverlay?.dismiss()
            chessPuzzleRushOverlay = ChessPuzzleRushOverlay(this).also { it.show() }
        } catch (e: Exception) { /* never crash the bubble */ }
    }

    /** Opens the weekly-freeplay confirm/celebrate overlay dialog. */
    private fun openChessFreeplay() {
        try {
            chessReadinessV3Overlay?.dismiss()
            chessReadinessV3Overlay = null
            chessStatusOverlay?.dismiss()
            chessStatusOverlay = null
            chessFreeplayOverlay?.dismiss()
            chessFreeplayOverlay = ChessFreeplayOverlay(this).also { it.show() }
        } catch (e: Exception) { /* never crash the bubble */ }
    }

    /** Removes any open chess overlay dialog (e.g. when the service dies). */
    private fun dismissChessOverlays() {
        try { chessReadinessV3Overlay?.dismiss() } catch (_: Exception) {}
        try { chessReadinessV4Overlay?.dismiss() } catch (_: Exception) {}
        try { chessStatusOverlay?.dismiss() } catch (_: Exception) {}
        try { chessPuzzleRushOverlay?.dismiss() } catch (_: Exception) {}
        try { chessFreeplayOverlay?.dismiss() } catch (_: Exception) {}
        chessReadinessV3Overlay = null
        chessReadinessV4Overlay = null
        chessStatusOverlay = null
        chessPuzzleRushOverlay = null
        chessFreeplayOverlay = null
    }

    /** Starts the timer for [habit] and updates the bubble visuals. */
    private fun startTimerForHabit(habit: String) {
        triggerHabitName = habit
        WidgetTimerStore.startTimer(this, habit)
        setBubbleRunningVisuals(running = true)
        showTimerChip()
    }

    /**
     * Arms a countdown for [habit]: a wall-clock end, the callback that records the full length at zero, and its screen-off wake-up.
     * [endAtMillis] > 0 re-arms a recorded run (a revive after a process kill) instead of starting from now.
     */
    private fun startCountdown(habit: String, lengthSeconds: Int, endAtMillis: Long = 0L) {
        clearCountdown()
        val run = if (endAtMillis > 0L) HabitCountdownRun(habit, lengthSeconds, endAtMillis)
            else HabitCountdownRun.starting(habit, lengthSeconds, System.currentTimeMillis()) ?: return
        countdown = run
        handler.postDelayed(countdownFinishRunnable, run.remainingMillis(System.currentTimeMillis()) + 50L)
        CountdownAlarm.schedule(this, run.endAtMillis)
    }

    /** Forgets the live countdown, its pending finish and its wake-up (stopped, replaced or finished). */
    private fun clearCountdown() {
        handler.removeCallbacks(countdownFinishRunnable)
        if (countdown != null) CountdownAlarm.cancel(this)
        countdown = null
    }

    /**
     * Countdown reached zero: records the FULL length (rounded to whole minutes like every
     * stopwatch stop) through the same verified write as every bubble stop ([writeMinutesToHabit]
     * → writeTimerSession), posts the completion notification, plays the end sound and lets the
     * bubble linger out its flash. [onTime] false = completed on a revive well after the end,
     * when a sudden alarm would be out of place: no sound then.
     */
    private fun finishCountdown(onTime: Boolean = true) {
        val run = countdown ?: return
        clearCountdown()
        HabitTimerBubbleKeeper.forget(this) // the clock is about to stop — nothing revives this bubble
        WidgetTimerStore.stopTimerAndComputeMinutes(this, run.habit) // clock off — the length is recorded, not the elapsed time
        hideTimerChip()
        setBubbleRunningVisuals(running = false)
        notifyCountdownCompleted(applicationContext, run)
        if (onTime) playCountdownFinishSound(run.habit, run.lengthSeconds)
        writeMinutesToHabit(run.habit, countdownRecordedMinutes(run.lengthSeconds), 1) {
            handler.post { scheduleLingerStop() }
        }
    }

    /** Plays the habit's end alert (edit-mode, under "⏲ Habit Timer"): DEFAULT, NONE or a length-scaled MP3. */
    private fun playCountdownFinishSound(habit: String, lengthSeconds: Int) {
        serviceScope.launch {
            val settings = try {
                settingsRepo.settingsFlow.first()
            } catch (e: Exception) {
                return@launch
            }
            CountdownFinishSound.play(
                applicationContext,
                CountdownEndAlert.fromName(settings.habitCountdownAlerts[habit]),
                settings.habitCountdownMp3Uris[habit],
                lengthSeconds
            )
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Increment flash message
    // ──────────────────────────────────────────────────────────────────────

    /**
     * Shows a brief flash banner at the top of the screen summarising what
     * the finished timer session recorded in Tail: habit name, minutes added
     * and the day's new minute total, and the session added / new total.
     */
    private fun showIncrementFlash(
        habit: String,
        addedMinutes: Int,
        totalMinutes: Int,
        addedSessions: Int,
        totalSessions: Int
    ) {
        hideIncrementFlash()

        val density = resources.displayMetrics.density
        fun Int.dp(): Int = (this * density).toInt()

        val title = TextView(this).apply {
            text = "✓ $habit"
            textSize = 15f
            setTextColor(0xFF88FF88.toInt())
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        val minutesLine = TextView(this).apply {
            text = "⏱ +$addedMinutes min → $totalMinutes min today"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        val sessionsLine = TextView(this).apply {
            text = "● +$addedSessions session → $totalSessions today"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        val flash = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18.dp(), 12.dp(), 18.dp(), 14.dp())
            background = GradientDrawable().apply {
                setColor(0xEE161616.toInt())
                cornerRadius = 16f * density
                setStroke(1, 0xFF334455.toInt())
            }
            addView(title, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            addView(minutesLine, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            addView(sessionsLine, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        flash.alpha = 0f

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 64.dp() // below the status bar
        }

        flashView = flash
        try {
            windowManager.addView(flash, params)
            flash.animate().alpha(1f).setDuration(150).start()
            handler.postDelayed(flashDismissRunnable, 3000L)
        } catch (e: Exception) {
            flashView = null
        }
    }

    /** Fades out and removes the increment flash banner, if showing. */
    private fun hideIncrementFlash() {
        handler.removeCallbacks(flashDismissRunnable)
        flashView?.let { v ->
            v.animate()
                .alpha(0f)
                .setDuration(200)
                .withEndAction {
                    try {
                        windowManager.removeView(v)
                    } catch (e: Exception) { /* already removed */ }
                }
                .start()
        }
        flashView = null
    }

    /**
     * Stops the habit's timer, hides the live display and — if at least a
     * (rounded) minute elapsed — writes the minutes to the habit's "minutes"
     * secondary value (`secondary_value:<habit>` in habitsdb.txt).
     *
     * When the habit is the linked Puzzle Rush habit, the timer is an
     * official Puzzle Rush run: the session's times are parked as a due
     * report and the result prompt opens on top of the chess app.
     */
    private fun stopTimerAndRecord(habit: String, onFinished: (() -> Unit)? = null) {
        // Captured BEFORE the stop clears the persisted start timestamp.
        val rushStartMillis = WidgetTimerStore.timerStartMillis(this, habit)
        val minutes = WidgetTimerStore.stopTimerAndComputeMinutes(this, habit)
        clearCountdown()
        hideTimerChip()
        setBubbleRunningVisuals(running = false)
        if (minutes > 0) {
            maybePromptPuzzleRush(habit, rushStartMillis)
            writeMinutesToHabit(habit, minutes, onFinished)
        } else {
            Toast.makeText(
                this, "Timer stopped — under a minute, nothing recorded", Toast.LENGTH_SHORT
            ).show()
            onFinished?.invoke()
        }
    }

    /**
     * Parks a due Puzzle Rush report and opens the result prompt when the
     * timer that just stopped belonged to the linked Puzzle Rush habit.
     * Best-effort: any failure here must never break the minutes write.
     */
    private fun maybePromptPuzzleRush(habit: String, startedAt: Long) {
        try {
            if (startedAt <= 0L) return
            val rushHabit = ChessReadinessStore.linkedRushHabit(this).trim()
            if (rushHabit.isEmpty() || habit != rushHabit) return
            ChessPuzzleRushStore.savePending(this, startedAt, System.currentTimeMillis())
            openPuzzleRushReport()
        } catch (_: Exception) { /* never crash the timer stop */ }
    }

    /**
     * The trigger app left the foreground (closed or switched away from).
     * Any still-running timer of the bubble's trigger habits is stopped and
     * recorded — exactly as if the user had tapped the bubble — and then the
     * bubble hides itself. The self-stop is DELAYED past the increment flash:
     * [onDestroy] tears the flash down, and stopping immediately would
     * swallow the "session recorded" confirmation.
     */
    private fun handleTriggerAppLeft() {
        val runningHabit = triggerHabitNames.firstOrNull {
            WidgetTimerStore.isTimerRunning(this, it)
        }
        if (habitTimerMode && runningHabit != null) {
            // A user-facing stop of a habit-timer bubble (drag to ✕ / "Remove
            // Bubble") ends it exactly like a tap: stop, then the review dialog.
            stopHabitTimerAndFinish(runningHabit)
            return
        }
        // A live multi-timer group is stopped and recorded as a whole —
        // exactly like a bubble tap — before the bubble hides itself.
        if (multiModeLive()) {
            stopMultiGroupAndRecord { scheduleLingerStop() }
            return
        }
        if (runningHabit == null) {
            stopSelf()
            return
        }
        // Record first, then stop the service once the write has landed —
        // stopSelf() cancels serviceScope in onDestroy, killing an in-flight
        // write (and with it the recorded minutes).
        stopTimerAndRecord(runningHabit) { scheduleLingerStop() }
    }

    /**
     * Stops the service once the increment flash has finished showing
     * (skipped if the bubble was re-started in the meantime).
     */
    private fun scheduleLingerStop() {
        lingerStopGeneration = startGeneration
        handler.removeCallbacks(delayedStopRunnable)
        handler.postDelayed(delayedStopRunnable, LINGER_STOP_DELAY_MS)
    }

   /**
    * Ends a habit-timer session ([habit]) opened by a USER tap/long-press:
    * stops the clock and opens the timer-session REVIEW dialog
    * ([TimerSessionDialogActivity]) prefilled with the timer's result
    * (elapsed minutes + stop time). The user adjusts either value or just
    * hits Save — the dialog performs the verified write through the shared
    * [writeTimerSession] path (the same write the automatic stop below
    * still does for non-interactive stops).
    *
    * Text-input habits keep their own flow: their session comes from the
    * input window instead (the minutes ride along through it).
    *
    * A COUNTDOWN ("Habit Timer" bubble) stopped before zero lands here too,
    * prefilled with its elapsed minutes — stop means "record the elapsed".
    */
    private fun stopHabitTimerAndFinish(habit: String) {
        HabitTimerBubbleKeeper.forget(this) // user stop — nothing revives this bubble
        val minutes = WidgetTimerStore.stopTimerAndComputeMinutes(this, habit)
        clearCountdown()
        hideTimerChip()
        setBubbleRunningVisuals(running = false)
        persistenceScope.launch {
            val isTextHabit = try {
                habit in settingsRepo.settingsFlow.first().textInputHabits
            } catch (_: Exception) { false }
            if (isTextHabit) {
                // Text habits: minutes-only write (sessions = 0 — the input
                // window's confirm performs the session increment), then the
                // input window, as before.
                if (minutes > 0) {
                    writeMinutesToHabit(habit, minutes, 0) {
                        handler.post { scheduleLingerStop() }
                    }
                } else {
                    handler.post { scheduleLingerStop() }
                }
                try {
                    startActivity(
                        Intent(this@FloatingBubbleService, WidgetInputActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            .putExtra(WidgetInputActivity.EXTRA_HABIT_NAME, habit)
                    )
                } catch (e: Exception) {
                    Log.w("FloatingBubbleService", "Input window failed: ${e.message}")
                    openTailApp()
                }
                return@launch
            }
            // Plain timer habits: the review dialog owns the write now.
            handler.post {
                if (minutes <= 0) {
                    Toast.makeText(
                        this@FloatingBubbleService,
                        "Timer stopped — under a minute, nothing recorded",
                        Toast.LENGTH_SHORT
                    ).show()
                    scheduleLingerStop()
                    return@post
                }
                val opened = openTimerSessionReview(habit, minutes)
                if (!opened) {
                    // Fallback: the review dialog could not be launched —
                    // record the session directly so it is never lost.
                    writeMinutesToHabit(habit, minutes, 1) {
                        handler.post { scheduleLingerStop() }
                    }
                } else {
                    scheduleLingerStop()
                }
            }
        }
    }

    /**
     * Opens the timer-session review dialog prefilled with the just-stopped
     * timer's result. Returns false when the launch failed (caller falls
     * back to a direct write so the session is never lost).
     */
    private fun openTimerSessionReview(habit: String, minutes: Int): Boolean {
        return try {
            val now = java.time.LocalTime.now()
            startActivity(
                Intent(this, TimerSessionDialogActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(TimerSessionDialogActivity.EXTRA_HABIT_NAME, habit)
                    .putExtra(TimerSessionDialogActivity.EXTRA_MINUTES, minutes)
                    .putExtra(
                        TimerSessionDialogActivity.EXTRA_END_TIME,
                        String.format(java.util.Locale.US, "%02d:%02d", now.hour, now.minute)
                    )
            )
            true
        } catch (e: Exception) {
            Log.w("FloatingBubbleService", "Timer session review failed: ${e.message}")
            false
        }
    }

    private fun writeMinutesToHabit(habit: String, minutes: Int, onFinished: (() -> Unit)? = null) {
        writeMinutesToHabit(habit, minutes, 1, onFinished)
    }

    private fun writeMinutesToHabit(
        habit: String,
        minutes: Int,
        sessions: Int,
        onFinished: (() -> Unit)?
    ) {
        // persistenceScope (NOT serviceScope): the write must survive a
        // stopSelf() that lands while it is still in flight.
        persistenceScope.launch {
            try {
                val today = LocalDate.now()
                val now = HabitTimestampRepository.nowTime()
                // Shared verified write (journal + feeds + stamp annotation) —
                // see TimerSessionWriter.writeTimerSession, the one persist
                // path for every timer-session write in the app.
                val db = writeTimerSession(
                    applicationContext,
                    TimerSession(habitName = habit, minutes = minutes, date = today, endTime = now),
                    sessions = sessions
                )
                if (db == null) {
                    Toast.makeText(
                        this@FloatingBubbleService,
                        "No habits file configured — minutes not saved",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                // The save HAS landed here. Everything below is UI refresh:
                // if the service is being torn down concurrently (bubble
                // dismissed, trigger app left), these may fail — and that
                // must NOT surface as "Failed to save minutes".
                try {
                    HabitListWidgetProvider.refreshAll(applicationContext)

                    // Day totals straight from the just-saved state
                    val todayStr = dateString(LocalDate.now())
                    val totalMinutes = db[secondaryValueKey(habit)]?.get(todayStr) ?: minutes
                    val totalSessions = db[habit]?.get(todayStr) ?: sessions
                    showIncrementFlash(habit, minutes, totalMinutes, sessions, totalSessions)
                } catch (e: Exception) { /* UI-only — save already succeeded */ }
            } catch (e: Exception) {
                Toast.makeText(this@FloatingBubbleService, "Failed to save minutes: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                onFinished?.invoke()
            }
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Cleanup
    // ──────────────────────────────────────────────────────────────────────

    private fun removeBubble() {
        bubbleView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) { /* already removed */ }
        }
        bubbleView = null
        bubbleRingView = null
        // Closing the bubble also removes the timer chip
        hideTimerChip()
    }

    private fun removeDismissZone() {
        dismissZoneView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) { /* already removed */ }
        }
        dismissZoneView = null
    }
}
