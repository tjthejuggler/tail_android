package com.example.tail.widget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.example.tail.data.SettingsRepository
import com.example.tail.widget.bubble.HabitTimerBubbleKeeper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Foreground service that monitors the foreground app and automatically
 * shows/hides the [FloatingBubbleService] based on per-habit "Use Widget"
 * trigger settings. It ALSO polls media sessions every tick to drive
 * automatic media listening-time tracking ([MediaPlaybackTracker]) for
 * habits with the "Media" type enabled (podcasts, Spotify, any audio app).
 *
 * The service polls [UsageStatsManager.queryEvents] every [POLL_INTERVAL_MS]
 * ms to detect which app is currently in the foreground (the package of the
 * most recent ACTIVITY_RESUMED event). When a watched package (one that a
 * habit has configured as its widget trigger app) comes to the foreground,
 * the floating bubble is started. When it leaves, the bubble is stopped and
 * any still-running habit timer is stopped and recorded.
 *
 * Media tracking is independent of the bubble: it runs whenever any habit
 * has a media app configured, and requires notification-listener access
 * (see [MediaPlaybackTracker]) rather than usage access.
 *
 * Requires the user to grant "Usage access" permission
 * ([Settings.ACTION_USAGE_ACCESS_SETTINGS]). Without the permission the
 * usage queries simply return empty results — the service runs harmlessly
 * and starts working as soon as the permission is granted.
 */
class WidgetTriggerService : Service() {

    companion object {
        private const val TAG = "WidgetTriggerService"
        private const val CHANNEL_ID = "tail_widget_trigger"
        private const val NOTIFICATION_ID = 9912

        /** How often (ms) to poll the foreground app while the screen is on. */
        private const val POLL_INTERVAL_MS = 2000L

        /**
         * Poll cadence (ms) while the screen is OFF. The bubble is invisible
         * and the usage poll finds nothing new, so burning the 2 s loop
         * overnight made the monitor FGS one of Tail's top battery items
         * (2026-11-19 battery report: FGS CPU 7m04s of a 10m screen-off
         * window). 15 s keeps media listening-minute attribution exact to
         * ±15 s and reacts to the next screen-on within one tick; the
         * screen-on switch back is immediate (see [registerScreenStateReceiver]).
         */
        private const val SCREEN_OFF_POLL_INTERVAL_MS = 15_000L

        /**
         * How far back (ms) to look when querying usage events.
         * Must comfortably exceed the poll interval: apps sitting idle emit NO
         * new ACTIVITY_RESUMED events, so the window is how long we "remember"
         * the last foreground app. 60 s covers idle reading/lesson screens.
         */
        private const val EVENT_WINDOW_MS = 60_000L

        /**
         * Look-back used for the FIRST poll after the service starts: if the
         * monitor was just revived (watchdog / boot) while the user is deep
         * inside a watched app, the last ACTIVITY_RESUMED may be several
         * minutes old — 15 min ensures the bubble comes back without the
         * user having to leave and re-enter the app.
         */
        private const val FIRST_EVENT_WINDOW_MS = 15L * 60_000

        /**
         * True while this service is alive — checked by
         * [WidgetWatchdogReceiver] so a killed monitor is revived.
         */
        @Volatile
        var isRunning = false
            private set

        /** Action to tell the service to re-read its trigger-app configuration. */
        const val ACTION_REFRESH = "com.example.tail.widget.REFRESH_TRIGGERS"

        /**
         * Returns true if the user has granted "Usage access" permission.
         */
        fun hasUsageAccess(context: Context): Boolean {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
            // unsafeCheckOpNoThrow requires API 29+; fall back to deprecated checkOpNoThrow
            @Suppress("DEPRECATION")
            val mode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(),
                    context.packageName
                )
            } else {
                appOps.checkOpNoThrow(
                    android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(),
                    context.packageName
                )
            }
            return mode == android.app.AppOpsManager.MODE_ALLOWED
        }

        /**
         * Convenience: starts the monitoring service if there are habits with
         * widget triggers configured, or stops it if there are none.
         *
         * The service is started regardless of usage-access state — without the
         * permission the usage queries return empty and the service simply does
         * nothing until the user grants it (no restart needed).
         *
         * The start intent ALWAYS carries ACTION_REFRESH: for an ALREADY-RUNNING
         * service a plain start intent is a no-op, so without the refresh the
         * monitor would keep watching the stale package list from when it first
         * started and never notice newly added (or removed) trigger apps.
         */
        fun updateServiceState(context: Context, triggerAppCount: Int) {
            val intent = Intent(context, WidgetTriggerService::class.java).apply {
                action = ACTION_REFRESH
            }
            if (triggerAppCount > 0) {
                WidgetWatchdogReceiver.setMonitorShouldRun(context, true)
                WidgetWatchdogReceiver.schedule(context)
                try {
                    context.startForegroundService(intent)
                    Log.d(TAG, "Monitor started ($triggerAppCount trigger app(s) configured)")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to start monitor service", e)
                }
            } else {
                // Deliberate stop — stand the watchdog down too.
                WidgetWatchdogReceiver.setMonitorShouldRun(context, false)
                WidgetWatchdogReceiver.cancel(context)
                context.stopService(intent)
                Log.d(TAG, "Monitor stopped (no trigger apps configured)")
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())

    private val settingsRepo by lazy { SettingsRepository(applicationContext) }

    /** Package names that should trigger the bubble. */
    private var watchedPackages: Set<String> = emptySet()

    /** Reverse of the trigger-app setting: package → habit names
     *  (several habits can share one trigger app). */
    private var habitsByPackage: Map<String, List<String>> = emptyMap()

    /**
     * Habits with the "Persistent Timer" sub-option of Use Widget enabled.
     * A still-running timer for one of these habits is NOT stopped when the
     * trigger app is left — it keeps running (across app switches and
     * screen-off) and the bubble reappears over the trigger app or over the
     * Tail app itself (tail mode) until the user stops it.
     */
    @Volatile
    private var persistentHabits: Set<String> = emptySet()

    /** Package of the Chess Readiness app (null when feature is off/unset). */
    private var chessReadinessPackage: String? = null

    /** Receives ACTION_SCREEN_OFF/ON (timer finalisation + poll cadence). */
    private var screenReceiver: BroadcastReceiver? = null

    /**
     * Reverse of the media-app setting: package → media habit names.
     * Habits here get AUTOMATIC listening-time tracking via
     * [MediaPlaybackTracker] (media-session playback detection), which is
     * polled alongside the foreground-app check. Independent of the bubble:
     * the bubble only appears over an app when it is a widget TRIGGER app,
     * but media minute tracking runs whenever a media app is configured.
     */
    @Volatile
    private var mediaHabitsByPackage: Map<String, List<String>> = emptyMap()

    /** The package that is currently in the foreground (or null). */
    private var currentForegroundPackage: String? = null

    /** Settings.Secure key holding the current navigation mode. */
    private val KEY_NAV_MODE = "navigation_mode"

    /** Last seen navigation mode (rebind detector). */
    private var lastNavMode: String? = null

    /** True while a nav-switch repaint is waiting for the launcher to resume. */
    @Volatile
    private var repaintPending = false

    /** Whether the bubble is currently shown. */
    private var bubbleActive = false

    /** True while the bubble is showing over Tail in "tail mode"
     *  (displaying a persistent timer started in another app). */
    private var bubbleTailMode = false

    /** True after a guard-bypass warning fired for the CURRENT chess
     *  session (reset when the chess app leaves the foreground). */
    private var guardBypassWarned = false

    /** Whether the polling loop is currently scheduled. */
    private var isPolling = false

    /** True until the first poll runs — the first query uses a wider event
     *  window so a freshly (re)started monitor picks up the app that is
     *  ALREADY in the foreground without waiting for a new resume event. */
    private var firstPoll = true

    // ──────────────────────────────────────────────────────────────────────
    //  Service lifecycle
    // ──────────────────────────────────────────────────────────────────────

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        Log.d(TAG, "Service created")
        // Arm the watchdog so that if THIS service is ever killed without a
        // matching stop (process death, install-time kill, crash), the alarm
        // receiver brings it back — quickly (2-min beats) in the warmup
        // window right after arming, then at a battery-friendly 15-min
        // steady cadence (see WidgetWatchdogReceiver).
        WidgetWatchdogReceiver.setMonitorShouldRun(this, true)
        WidgetWatchdogReceiver.schedule(this)
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        // Screen transitions end app-scoped timer sessions that the
        // usage-event poll can miss entirely (a locked screen emits no
        // ACTIVITY_RESUMED, so the poll's "no events → unchanged" rule
        // would leave a running timer invisible overnight).
        registerScreenStateReceiver()
        // Baseline for the nav-mode rebind detector: never repaint on the
        // first poll after (re)start — only on real CHANGES.
        lastNavMode = try {
            Settings.Secure.getString(contentResolver, KEY_NAV_MODE)
        } catch (_: Exception) { null }
        loadWatchedPackages()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand action=${intent?.action}")
        when (intent?.action) {
            ACTION_REFRESH -> loadWatchedPackages()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        Log.d(TAG, "Service destroyed")
        stopPolling()
        unregisterScreenStateReceiver()
        // Ensure the bubble is removed when the service stops
        stopBubble()
        serviceScope.cancel()
    }

    /**
     * Listens for screen off/on so timer sessions can be finalised the
     * moment the display turns off: any non-persistent running timer or
     * live multi-timer group is stopped and recorded right there — it
     * cannot survive into a lock-screen overnight freeze.
     */
    private fun registerScreenStateReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        Log.d(TAG, "Screen off — finalising non-persistent timer sessions")
                        screenOff = true
                        endOrphanedTimerSessions()
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        // Back to the fast cadence immediately; the next
                        // poll tick catches the fresh foreground app.
                        screenOff = false
                    }
                    else -> Unit
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
        }
        screenReceiver = receiver
        try {
            // System screen broadcasts cannot target O+ receivers by
            // exception; they are exempt (protected system broadcasts).
            registerReceiver(receiver, filter)
        } catch (e: Exception) {
            Log.w(TAG, "Screen-off receiver registration failed: ${e.message}")
            screenReceiver = null
        }
    }

    private fun unregisterScreenStateReceiver() {
        screenReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (e: Exception) { /* not registered */ }
        }
        screenReceiver = null
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Configuration loading
    // ──────────────────────────────────────────────────────────────────────

    private fun loadWatchedPackages() {
        serviceScope.launch {
            val settings = settingsRepo.settingsFlow.first()
            // groupBy (not associate!) so habits sharing one trigger app are
            // ALL kept — associate would silently drop all but the last one.
            val newByPackage = settings.widgetTriggerApps.entries
                .filter { it.value.isNotBlank() }
                .groupBy({ it.value }, { it.key })
            val newChessPkg = if (settings.chessReadinessEnabled &&
                settings.chessReadinessApp.isNotBlank()
            ) settings.chessReadinessApp else null
            // Mirror the chess package (and its enabled-ness) into the
            // synchronous prefs store — the Chess Guard accessibility
            // service reads it from there on its callback path.
            ChessReadinessStore.saveChessPackage(applicationContext, newChessPkg ?: "")
            val newPackages = newByPackage.keys + listOfNotNull(newChessPkg)

            // Media habits: package → habits for automatic listening-time
            // tracking. Only entries whose habit still has the media type
            // enabled are honored (stale app entries are ignored).
            val newMediaByPackage = settings.mediaApps.entries
                .filter { it.value.isNotBlank() && it.key in settings.mediaHabits }
                .groupBy({ it.value }, { it.key })

            watchedPackages = newPackages
            habitsByPackage = newByPackage
            chessReadinessPackage = newChessPkg
            mediaHabitsByPackage = newMediaByPackage
            // Only meaningful for habits that still have the widget feature
            // enabled (stale entries are ignored).
            persistentHabits = settings.widgetPersistentTimerHabits intersect
                settings.widgetTriggerHabits
            Log.d(
                TAG,
                "Watched packages loaded: $newPackages (chess readiness: $newChessPkg, " +
                    "media apps: ${newMediaByPackage.keys})"
            )

            if (newPackages.isEmpty() && newMediaByPackage.isEmpty()) {
                // No trigger apps and no media apps configured — stop everything
                stopBubble()
                stopPolling()
            } else {
                startPolling()
            }
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Foreground-app polling
    // ──────────────────────────────────────────────────────────────────────

    private val pollRunnable = object : Runnable {
        override fun run() {
            try {
                checkForegroundApp()
            } catch (e: Exception) {
                Log.e(TAG, "Poll error", e)
            }
            // Automatic media listening-time tracking runs on the same tick
            // as the foreground check (off the main thread — it does file I/O
            // when a listening block finishes).
            val mediaMap = mediaHabitsByPackage
            if (mediaMap.isNotEmpty()) {
                serviceScope.launch {
                    try {
                        MediaPlaybackTracker.update(applicationContext, mediaMap)
                    } catch (e: Exception) {
                        Log.e(TAG, "Media playback tracking error", e)
                    }
                }
            }
            if (isPolling) {
                handler.postDelayed(this, currentPollInterval())
            }
        }
    }

    /** True while the display is off (drives the slow poll cadence). */
    @Volatile
    private var screenOff = false

    /** Poll cadence right now: fast while the screen is on, slow when off. */
    private fun currentPollInterval(): Long =
        if (screenOff) SCREEN_OFF_POLL_INTERVAL_MS else POLL_INTERVAL_MS

    private fun startPolling() {
        if (isPolling) return
        isPolling = true
        Log.d(TAG, "Polling started")
        handler.post(pollRunnable)
    }

    private fun stopPolling() {
        isPolling = false
        handler.removeCallbacks(pollRunnable)
    }

    private fun checkForegroundApp() {
        if (watchedPackages.isEmpty()) return

        // ── Self-heal: revive a bubble that died unexpectedly ──────────
        // If we believe the bubble is up but its service is gone (process
        // kill, crash, overlay failure), bring it straight back — the
        // widget must never stay gone while a watched app is in use.
        if (bubbleActive && !FloatingBubbleService.isRunning) {
            if (FloatingBubbleService.stoppedByUser) {
                // The user (or this monitor) dismissed it deliberately.
                bubbleActive = false
            } else if (currentForegroundPackage in watchedPackages) {
                Log.d(TAG, "Bubble died unexpectedly — reviving")
                startBubble(
                    habitsByPackage[currentForegroundPackage].orEmpty(),
                    chessReadiness = currentForegroundPackage == chessReadinessPackage
                )
            } else {
                bubbleActive = false
            }
        }

        val foregroundPkg = getForegroundPackage()

        // No ACTIVITY_RESUMED events in the window — the foreground app is
        // UNCHANGED (an app sitting idle emits no events; the last resume is
        // simply older than the window). Keep the previous state; otherwise a
        // still-open trigger app would be "forgotten" and the bubble hidden.
        if (foregroundPkg == null) return

        // ── Widget rebind self-heal (nav-mode switches) ──────────────────
        // A Modes & Routines navigation-type switch rebinds widget hosts
        // and (on AIO Launcher) leaves third-party widget slots stuck.
        // The providers' own delayed repaints never fire here: the routine
        // usually fires while Tail is backgrounded and Samsung's Freecess
        // freezer suspends the process, killing scheduled handlers. THIS
        // service is a foreground service — exempt from freezing — so the
        // detector lives on its 2 s poll instead. First read after boot is
        // the baseline (no repaint storm on service start).
        try {
            val navMode = Settings.Secure.getString(contentResolver, KEY_NAV_MODE)
            val last = lastNavMode
            if (last != null && navMode != null && navMode != last) {
                Log.i(TAG, "Navigation mode changed $last → $navMode — scheduling widget repaints")
                scheduleWidgetRepaints()
            }
            if (navMode != null) lastNavMode = navMode
        } catch (e: Exception) {
            Log.w(TAG, "Nav-mode check failed: ${e.message}")
        }

        // ── Chess Guard backstop ────────────────────────────────────────
        // The accessibility gate reacts instantly, but OEM launchers do
        // not always deliver TYPE_WINDOW_STATE_CHANGED for an app brought
        // back to the front via the recents switcher — this poll sees
        // EVERY real foreground transition within one interval, so the
        // YELLOW casual-only warning / RED lock wall can never be
        // silently skipped. Idempotent: duplicate reports are no-ops.
        val chessPkg = chessReadinessPackage
        if (chessPkg != null &&
            ChessReadinessStore.enforcementEnabledAt(applicationContext) > 0L
        ) {
            // While one of OUR chess overlays is up, never report a stint
            // END: the overlay's own focus grabs can surface foreign
            // ACTIVITY_RESUMED events (IME, SystemUI) that would dismiss
            // the overlay — the flashing-loop bug (2026-10-23).
            val inChess = foregroundPkg == chessPkg
            if (inChess || !ChessOverlayPresence.isActive()) {
                ChessGuardReactions.noteChessForeground(applicationContext, inChess)
            }
        }

        // Our own app coming to the foreground: WITHOUT a running persistent
        // timer the bubble simply hides (previous behaviour). WITH one, the
        // bubble shows (or flips to) "tail mode" — it appears over Tail with
        // the timed habit's icon and live elapsed time so the timer can be
        // seen and stopped from inside Tail too.
        if (foregroundPkg == packageName) {
            val tailHabit = findRunningPersistentHabit()
            if (tailHabit != null) {
                if (!bubbleActive || !bubbleTailMode) {
                    Log.d(TAG, "Tail is foreground — showing bubble in tail mode for '$tailHabit'")
                    startTailModeBubble(tailHabit)
                }
            } else {
                // No persistent timer is running: Tail is not a trigger app,
                // so any non-persistent session must end NOW — even when the
                // bubble was already dismissed or died (backstop against
                // invisible timers).
                endOrphanedTimerSessions()
                if (bubbleActive) {
                    Log.d(TAG, "Tail is foreground — hiding bubble")
                    stopBubble(stopRunningTimer = true)
                }
            }
            currentForegroundPackage = null
            return
        }

        if (foregroundPkg != currentForegroundPackage) {
            Log.d(TAG, "Foreground changed: $currentForegroundPackage → $foregroundPkg")
            val previousForegroundPackage = currentForegroundPackage
            currentForegroundPackage = foregroundPkg

            // Repaint pending after a nav-mode switch? AIO Launcher only
            // re-reads widget content when its ACTIVITY resumes — pushes
            // made while it was backgrounded update the service-side cache
            // but the on-screen slot stays stuck. Fire the repaint ~2 s
            // after the launcher comes back to the front (past the resume
            // transition), when its host listener is live again.
            if (repaintPending &&
                foregroundPkg?.startsWith("ru.execbit.aiolauncher") == true
            ) {
                repaintPending = false
                Log.i(TAG, "Launcher resumed after nav switch — repainting widgets")
                handler.postDelayed({ repaintWidgetsNow() }, 2_000L)
            }

            if (foregroundPkg in watchedPackages) {
                // Chess Guard bypass check: the chess app is open while the
                // enforcement policy says blocked, but the accessibility
                // gate is NOT enabled — the user disabled it (or never set
                // it up). Surface that immediately instead of silently
                // letting the block be bypassed.
                if (foregroundPkg == chessReadinessPackage &&
                    ChessReadinessStore.enforcementEnabledAt(applicationContext) > 0 &&
                    !ChessGuardService.isEnabled(applicationContext)
                ) {
                    val decision = ChessEnforcementPolicy.evaluateNow(applicationContext)
                    if (decision is ChessEnforcementPolicy.Decision.Block) {
                        warnGuardBypassed()
                    }
                }
                if (!bubbleActive || bubbleTailMode) {
                    Log.d(TAG, "Trigger app detected ($foregroundPkg) — showing bubble")
                    startBubble(
                        habitsByPackage[foregroundPkg].orEmpty(),
                        chessReadiness = foregroundPkg == chessReadinessPackage
                    )
                }
            } else {
                // ── Persistent Timer: the bubble STAYS on screen ─────────
                // While a persistent habit's timer runs, the bubble remains
                // visible over EVERY app (launcher, other apps, Tail) until
                // the user stops it — it is never hidden on app switches.
                val persistentHabit = findRunningPersistentHabit()
                if (persistentHabit != null) {
                    if (!bubbleActive && !FloatingBubbleService.stoppedByUser) {
                        // Dismissed earlier (or service restarted): bring the
                        // bubble back — the timer is still going. A DELIBERATE
                        // user dismissal (drag to X) is respected; re-entering
                        // the trigger app always restores the bubble.
                        Log.d(TAG, "Persistent timer running — showing bubble for '$persistentHabit'")
                        startTailModeBubble(persistentHabit)
                    }
                } else {
                    // No persistent timer: leaving a trigger app ends every
                    // non-persistent session — EVEN when the bubble is
                    // already gone (dismissed by the user, dead from a
                    // crash, or the monitor simply believed otherwise).
                    // The old bubbleActive-only guard let timers run
                    // invisibly forever in exactly that case.
                    endOrphanedTimerSessions()
                    if (bubbleActive) {
                        Log.d(TAG, "Trigger app left — hiding bubble, timers finalised")
                        stopBubble(stopRunningTimer = true)
                    }
                }
                // Leaving the chess app ends the "bypass session" — a
                // later re-entry may warn again.
                if (previousForegroundPackage == chessReadinessPackage) {
                    guardBypassWarned = false
                }
            }
        }
    }

    /**
     * Posts (at most once per chess session) a warning that the Chess Guard
     * accessibility gate is disabled while enforcement is active — the
     * block is being bypassed right now.
     */
    private fun warnGuardBypassed() {
        if (guardBypassWarned) return
        guardBypassWarned = true
        Log.w(TAG, "Chess Guard bypassed: accessibility service disabled while blocked")
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                "chess_guard",
                "Chess Guard",
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(channel)
            nm.notify(
                9914,
                Notification.Builder(this, "chess_guard")
                    .setSmallIcon(android.R.drawable.ic_lock_lock)
                    .setContentTitle("Chess Guard is disabled")
                    .setContentText(
                        "The chess app is blocked right now, but the guard service " +
                            "is turned off. Re-enable it: Settings → Accessibility → Tail."
                    )
                    .setAutoCancel(true)
                    .build()
            )
        } catch (e: Exception) {
            Log.w(TAG, "Guard bypass warning failed: ${e.message}")
        }
    }

    /**
     * Queries [UsageStatsManager] for the package name of the app currently
     * in the foreground, using the event stream (more reliable than
     * queryUsageStats for real-time detection, especially on Samsung One UI).
     *
     * Walks the events in chronological order; the package of the most recent
     * ACTIVITY_RESUMED (MOVE_TO_FOREGROUND) event is the foreground app.
     * Returns null if no events are available (e.g. permission not granted
     * yet, or no activity in the window).
     */
    private fun getForegroundPackage(): String? {
        val usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        // First poll after (re)start looks further back so an in-progress
        // chess session is detected immediately instead of being missed
        // because its resume event predates the normal short window.
        val windowMs = if (firstPoll) FIRST_EVENT_WINDOW_MS else EVENT_WINDOW_MS
        firstPoll = false
        val events = usageStatsManager.queryEvents(now - windowMs, now)

        val event = UsageEvents.Event()
        var lastForegroundPackage: String? = null

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                lastForegroundPackage = event.packageName
            }
        }
        return lastForegroundPackage
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Bubble start / stop
    // ──────────────────────────────────────────────────────────────────────

    /**
     * Called when a navigation-mode switch is detected. Marks a pending
     * repaint and starts timed fallbacks. The PRIMARY cure fires when the
     * launcher's ACTIVITY resumes (AIO only re-reads widget content on
     * resume — pushes made while it is backgrounded update only the
     * service-side cache; see the foreground-change hook).
     */
    private fun scheduleWidgetRepaints() {
        repaintPending = true
        for (delayMs in longArrayOf(3_000L, 10_000L, 25_000L)) {
            handler.postDelayed({ repaintWidgetsNow() }, delayMs)
        }
        // Fallback: if the resume hook never fired (service restart in the
        // middle, launcher stayed front the whole time), do one late pass.
        handler.postDelayed({
            if (repaintPending) {
                repaintPending = false
                repaintWidgetsNow()
            }
        }, 40_000L)
    }

    /** Pushes fresh RemoteViews for both Tail widgets. */
    private fun repaintWidgetsNow() {
        try {
            HabitListWidgetProvider.refreshAll(applicationContext)
            val mgr = getSystemService(APPWIDGET_SERVICE) as android.appwidget.AppWidgetManager
            val tierIds = mgr.getAppWidgetIds(
                android.content.ComponentName(applicationContext, TierBarWidgetProvider::class.java)
            )
            if (tierIds.isNotEmpty()) {
                sendBroadcast(
                    Intent(applicationContext, TierBarWidgetProvider::class.java).apply {
                        action = android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE
                        putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_IDS, tierIds)
                    }
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Widget repaint failed: ${e.message}")
        }
    }

    private fun startBubble(triggerHabits: List<String>, chessReadiness: Boolean = false) {
        // A live Habit Stopwatch / countdown bubble owns the one bubble window
        // until its clock is stopped — nothing of the trigger-app kind is
        // started over it, so nothing of ours later hides it either.
        if (HabitTimerBubbleKeeper.wantedHabit(this) != null) {
            Log.d(TAG, "Trigger app detected — bubble stays with the running habit timer")
            bubbleActive = false
            bubbleTailMode = false
            return
        }
        val intent = Intent(this, FloatingBubbleService::class.java).apply {
            if (triggerHabits.isNotEmpty()) {
                putStringArrayListExtra(FloatingBubbleService.EXTRA_HABIT_NAMES, ArrayList(triggerHabits))
            }
            putExtra(FloatingBubbleService.EXTRA_CHESS_READINESS, chessReadiness)
            // Persistent habits keep the bubble visible over ALL apps while
            // their timer runs (and attempt to draw over the lock screen).
            putExtra(
                FloatingBubbleService.EXTRA_PERSISTENT_MODE,
                triggerHabits.any { it in persistentHabits }
            )
        }
        try {
            startForegroundService(intent)
            bubbleActive = true
            bubbleTailMode = false
        } catch (e: Exception) {
            // Blocked (e.g. background FGS restriction). Clear the cached
            // foreground package so the next poll re-evaluates and retries
            // instead of wedging.
            Log.e(TAG, "Failed to start bubble — will retry", e)
            bubbleActive = false
            currentForegroundPackage = null
        }
    }

    /**
     * Starts (or re-purposes) the bubble in "tail mode": Tail itself is the
     * foreground app (or a persistent timer was revived after an app
     * switch) and a persistent timer is still running. The bubble shows with
     * the timed habit's icon, the live elapsed time and tap-to-stop — and
     * stays visible over EVERY app until the timer is stopped.
     */
    private fun startTailModeBubble(habit: String) {
        // The habit-timer bubble keeps the window (see [startBubble]).
        if (HabitTimerBubbleKeeper.wantedHabit(this) != null) {
            bubbleActive = false
            bubbleTailMode = false
            return
        }
        val intent = Intent(this, FloatingBubbleService::class.java).apply {
            action = FloatingBubbleService.ACTION_TAIL_MODE
            putExtra(FloatingBubbleService.EXTRA_HABIT_NAME, habit)
            putExtra(FloatingBubbleService.EXTRA_PERSISTENT_MODE, habit in persistentHabits)
        }
        try {
            startForegroundService(intent)
            bubbleActive = true
            bubbleTailMode = true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start tail-mode bubble — will retry", e)
            bubbleTailMode = false
        }
    }

    /**
     * Returns the first habit that currently has a RUNNING timer AND the
     * "Persistent Timer" sub-option enabled — a timer that must survive app
     * switches and be shown over Tail. Null when none qualifies.
     */
    private fun findRunningPersistentHabit(): String? =
        persistentHabits.firstOrNull { WidgetTimerStore.isTimerRunning(this, it) }

    /**
     * Finalises every NON-persistent timed session that is still running:
     * single timers of trigger-app habits are stopped and recorded, and a
     * live multi-timer group is ended as a whole — UNLESS any of its
     * members is a persistent habit (a persistent session survives app
     * switches and screen-off BY DESIGN, and its group travels with it).
     *
     * The work happens in [FloatingBubbleService] via
     * [FloatingBubbleService.ACTION_STOP_TIMERS] — a headless, idempotent
     * record-and-stop. Called when the screen turns off and whenever a
     * trigger app (or Tail) is entered/left while no persistent session is
     * running — closing the gap where a timer kept counting invisibly
     * overnight with no bubble on screen.
     */
    private fun endOrphanedTimerSessions() {
        val persistent = persistentHabits
        // The Habit Stopwatch / countdown clock belongs to the user alone — it
        // is stopped from its bubble, never swept as an "orphaned" session.
        val habitTimerHabit = HabitTimerBubbleKeeper.wantedHabit(this)
        val members = WidgetTimerStore.multiMembers(this)
        val endMulti = members.isNotEmpty() && members.none { it in persistent || it == habitTimerHabit }
        val sweep = habitsByPackage.values.flatten()
            .distinct()
            .filter {
                it !in persistent && it != habitTimerHabit && WidgetTimerStore.isTimerRunning(this, it)
            }
        if (!endMulti && sweep.isEmpty()) return
        Log.d(TAG, "Finalising orphaned timer sessions: habits=$sweep, multi=$endMulti")
        val intent = Intent(this, FloatingBubbleService::class.java).apply {
            action = FloatingBubbleService.ACTION_STOP_TIMERS
            if (sweep.isNotEmpty()) {
                putStringArrayListExtra(FloatingBubbleService.EXTRA_STOP_HABITS, ArrayList(sweep))
            }
            putExtra(FloatingBubbleService.EXTRA_END_MULTI, endMulti)
        }
        try {
            startForegroundService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to finalise orphaned timers", e)
        }
    }

    /**
     * Tells the bubble service to hide itself. When [stopRunningTimer] is
     * true (the trigger app left the foreground) a still-running habit timer
     * is stopped and recorded first (the sweep runs BEFORE this call);
     * false (monitor shutdown / trigger apps deconfigured) leaves any timer
     * running so it can resume if the bubble comes back.
     */
    private fun stopBubble(stopRunningTimer: Boolean = false) {
        if (!bubbleActive) return
        bubbleTailMode = false
        // When stopRunningTimer is true the timer sweeps have ALREADY run
        // (endOrphanedTimerSessions) or the record-and-stop happens inside
        // the bubble via ACTION_TRIGGER_APP_LEFT; the hide request itself
        // never needs to touch timers. Plain hides (monitor shutdown /
        // deconfig) use ACTION_CANCEL_BUBBLE, which leaves timers running
        // so they can resume when the bubble returns.
        val stopAction = if (stopRunningTimer) {
            FloatingBubbleService.ACTION_TRIGGER_APP_LEFT
        } else {
            FloatingBubbleService.ACTION_CANCEL_BUBBLE
        }
        val intent = Intent(this, FloatingBubbleService::class.java)
            .apply { action = stopAction }
        try {
            startService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop bubble service", e)
        }
        bubbleActive = false
    }

    // ──────────────────────────────────────────────────────────────────────
    //  Notification (required for foreground service)
    // ──────────────────────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Widget Trigger Monitor",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Monitors for trigger apps to show/hide the floating bubble"
            setShowBadge(false)
        }
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Tail Widget Monitor")
            .setContentText("Monitoring for trigger apps")
            .setSmallIcon(com.example.tail.R.drawable.ic_stat_tail)
            .setOngoing(true)
            .build()
    }
}
