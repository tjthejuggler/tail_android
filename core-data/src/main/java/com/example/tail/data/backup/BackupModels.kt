package com.example.tail.data.backup

/**
 * On-disk JSON schema for a complete Tail backup.
 *
 * IMPORTANT: This file is the canonical wire format. Adding new fields is fine —
 * they will be ignored by older readers. Removing or renaming fields requires
 * bumping [BackupBundle.schemaVersion] and writing a migration in
 * [BackupManager].
 *
 * Every property is nullable / has a default so a partial / forward-compatible
 * backup can still be parsed.
 */
data class BackupBundle(
    /** Wire-format version. Bumped on incompatible changes. */
    val schemaVersion: Int = SCHEMA_VERSION,

    /** Human readable app version label (best-effort, may be empty). */
    val appVersion: String = "",

    /** ISO-8601 UTC timestamp of when this backup file was written. */
    val exportedAt: String = "",

    /** Marker so we can validate this is actually a Tail backup file. */
    val magic: String = MAGIC,

    /** All DataStore-backed app settings — see [com.example.tail.data.AppSettings]. */
    val settings: SettingsSection = SettingsSection(),

    /** Advice banner items (incl. notes). */
    val advice: List<AdviceBackupItem> = emptyList(),

    /** Location data: per-day labels, per-day coordinates, ignored country list. */
    val locations: LocationsSection = LocationsSection(),

    /** Debug-mode persistent state (saved notes etc.). */
    val debug: DebugSection = DebugSection(),

    /**
     * Full content of `habitsdb.txt` (the unified habit database). Map of
     * habit name → date string → raw count. May be empty if the user has not
     * picked a habits-DB file yet, in which case nothing was loaded.
     */
    val habitsDb: Map<String, Map<String, Int>> = emptyMap(),

    /**
     * Full content of `files/habit_timestamps.json` — per-habit per-date
     * timestamp lists. Internal storage; always available.
     */
    val habitTimestamps: Map<String, Map<String, List<String>>> = emptyMap(),

    /**
     * Full content of `files/habit_timestamp_minutes.json` — per-timestamp
     * minute amounts (2026-10-05: previously missing from every backup).
     */
    val habitTimestampMinutes: Map<String, Map<String, Map<String, Int>>> = emptyMap(),

    /**
     * Catch-all (2026-10-05 "backup everything" audit): raw text of every
     * *.json file directly under filesDir that is not already covered by a
     * dedicated section (sleep_data, media_library, records, chess readiness
     * log, vision memory, weights, …). Future internal files are picked up
     * automatically. Keyed by file name.
     */
    val internalFiles: Map<String, String> = emptyMap(),

    /** AI-generated icon library: metadata index + base64-encoded PNG bytes. */
    val aiIcons: AiIconsSection = AiIconsSection(),

    /**
     * Content of the per-habit external files (text-input logs, dated-entry
     * sources, subtype JSONs, timed JSONs). Keyed by habit name so they can
     * be re-written to new SAF URIs the user picks after import.
     */
    val perHabitFiles: PerHabitFilesSection = PerHabitFilesSection(),

    /** Full markdown text of the voice-note dictation file (or null). */
    val voiceNoteMarkdown: String? = null,

    /** Meal-habit logs + captured meal photos (base64 JPEG). */
    val meal: MealSection = MealSection(),

    /** Raw content of `files/vision_queue.json` (pending vision captures), or null. */
    val visionQueueJson: String? = null,

    /**
     * Additional SharedPreferences stores that hold user data but are not part
     * of AppSettings (chess readiness history, chess phase-2 audits, …).
     * Keyed by prefs file name.
     */
    val extraPrefs: Map<String, List<PrefEntryBackup>> = emptyMap()
) {
    companion object {
        const val SCHEMA_VERSION = 1
        const val MAGIC = "tail-backup"
    }
}

/**
 * Mirror of [com.example.tail.data.AppSettings] as plain JSON. We use a
 * dedicated copy (instead of serialising AppSettings directly) so future
 * field renames in AppSettings do not silently break older backups.
 */
data class SettingsSection(
    val fileUri: String = "",
    val screensRelayFileUri: String = "",
    val pcWidgetHabits: List<String> = emptyList(),
    val customInputHabits: List<String> = emptyList(),
    val recordNotifHabits: List<String> = emptyList(),
    val habitOrder: List<String> = emptyList(),
    val habitScreens: List<HabitScreenBackup> = emptyList(),
    val activeScreenIndex: Int = 0,
    val maxOneHabits: List<String> = emptyList(),
    val invertedBinaryHabits: List<String> = emptyList(),
    val minutesEnabledHabits: List<String> = emptyList(),
    val minutesPrimaryFallbacks: Map<String, String> = emptyMap(),
    val textInputHabits: List<String> = emptyList(),
    val textInputOptionsHabits: List<String> = emptyList(),
    val textInputFileUris: Map<String, String> = emptyMap(),
    val textInputOptionDescriptions: Map<String, Map<String, String>> = emptyMap(),
    val textInputHiddenGroupings: Map<String, List<String>> = emptyMap(),
    val habitIcons: Map<String, String> = emptyMap(),
    val habitIconScales: Map<String, Int> = emptyMap(),
    val datedEntryHabits: List<String> = emptyList(),
    val datedEntryFileUris: Map<String, String> = emptyMap(),
    val datedEntryFileSizes: Map<String, Long> = emptyMap(),
    val habitDividers: Map<String, Int> = emptyMap(),
    val conditionalHabits: List<String> = emptyList(),
    val conditionalLinkedHabits: Map<String, List<String>> = emptyMap(),
    val conditionalLinkValues: Map<String, Map<String, String>> = emptyMap(),
    val conditionalLinkAmounts: Map<String, Map<String, Int>> = emptyMap(),
    val conditionalFeedMaxOneHabits: List<String> = emptyList(),
    val conditionalFeedPointsHabits: List<String> = emptyList(),
    val subtypedHabits: List<String> = emptyList(),
    val habitSubtypes: Map<String, List<String>> = emptyMap(),
    val subtypeDataFileUris: Map<String, String> = emptyMap(),
    val sleepHabits: List<String> = emptyList(),
    val sleepHabitVariants: Map<String, String> = emptyMap(),
    val timedHabits: List<String> = emptyList(),
    val timedDataFileUris: Map<String, String> = emptyMap(),
    val timelessHabits: List<String> = emptyList(),
    val hiddenScreens: List<String> = emptyList(),
    val disabledHabits: List<String> = emptyList(),
    val noPointsHabits: List<String> = emptyList(),
    val aiIconsEnabled: Boolean = false,
    val aiIconsApiKey: String = "",
    val aiIconsBaseUrl: String = "",
    val aiIconsEndpoint: String = "",
    val aiIconsModel: String = "",
    val aiIconsQuality: String = "",
    val chessComEnabled: Boolean = false,
    val chessComUsername: String = "",
    val chessComHabitLinks: Map<String, String> = emptyMap(),
    val voiceTriggerEnabled: Boolean = false,
    val voiceTriggerHabits: List<String> = emptyList(),
    val voiceTriggerWords: Map<String, List<String>> = emptyMap(),
    val voiceTriggerIncrements: Map<String, Int> = emptyMap(),
    val voiceSubtypeHabits: List<String> = emptyList(),
    val voiceNoteEnabled: Boolean = false,
    val voiceNoteFileUri: String = "",

    // ── Fields added in the 2026-08 completeness audit ───────────────────
    val sharableTextHabits: List<String> = emptyList(),
    val inuitIntegrationEnabled: Boolean = false,
    val inuitTextHabits: List<String> = emptyList(),
    val secondaryValueHabits: List<String> = emptyList(),
    val secondaryValueFallbackHabits: List<String> = emptyList(),
    val valueDisplayLabels: Map<String, Map<String, String>> = emptyMap(),
    val customInputAmounts: Map<String, List<Int>> = emptyMap(),
    val customInputRecentAmounts: Map<String, List<Int>> = emptyMap(),
    val autoBackupFolderUri: String = "",
    val mapStatsHabits: List<String> = emptyList(),
    val mapStatsShowTextHabits: List<String> = emptyList(),
    /** Environment metric links (habitName -> metricKey). Must survive restores,
     *  otherwise a restore's noPointsHabits list can no longer match the
     *  environment habits the sync keeps writing to. */
    val environmentHabitMetrics: Map<String, String> = emptyMap(),
    /** Phone-usage metric links (habitName -> metricKey); same restore-criticality
     *  rationale as environmentHabitMetrics. */
    val phoneUsageHabitMetrics: Map<String, String> = emptyMap(),
    val mapMainHabit: String? = null,
    val mapHideZeroDays: Boolean = false,
    val mapBeginDate: String = "",
    val garminEnabled: Boolean = false,
    val garminProxyUrl: String = "",
    val garminAppToken: String = "",
    val garminDateOfBirth: String = "",
    val garminHabitLinks: Map<String, String> = emptyMap(),
    val githubEnabled: Boolean = false,
    val githubToken: String = "",
    val githubRepoUrls: Map<String, String> = emptyMap(),
    val githubMetrics: Map<String, String> = emptyMap(),
    val bridgeEnabled: Boolean = false,
    val bridgeUrl: String = "",
    val bridgeToken: String = "",
    val bridgeMovieHabits: List<String> = emptyList(),
    val omdbApiKey: String = "",
    val customPointRangesHabits: List<String> = emptyList(),
    val customPointRanges: Map<String, List<PointRangeBackup>> = emptyMap(),
    val graphValueModeHabits: Map<String, Int> = emptyMap(),
    val graphMetricSelection: Map<String, List<String>> = emptyMap(),
    val graphInterpolateZeroMetrics: Map<String, List<String>> = emptyMap(),
    val habitNotes: Map<String, String> = emptyMap(),
    val rollForwardHabits: List<String> = emptyList(),
    val rollForwardManualDates: Map<String, List<String>> = emptyMap(),
    val mealEnabled: Boolean = false,
    val mealBaseUrl: String = "",
    val mealApiKey: String = "",
    val mealModel: String = "",
    val mealSystemPrompt: String = "",
    val mealHabits: List<String> = emptyList(),
    val weightsHabits: List<String> = emptyList(),
    val weightsRecentExercises: Map<String, List<String>> = emptyMap(),
    val weightsExerciseDefaults: Map<String, Map<String, String>> = emptyMap(),
    val cameraHabits: List<String> = emptyList(),
    val appLinks: Map<String, String> = emptyMap(),
    val habitAppAssociations: Map<String, List<String>> = emptyMap(),
    val habitLinkAssociations: Map<String, List<String>> = emptyMap(),
    val habitLongPressActions: Map<String, String> = emptyMap(),
    val habitLongPressUrls: Map<String, String> = emptyMap(),
    val habitLongPressUrlApps: Map<String, String> = emptyMap(),
    val widgetTriggerHabits: List<String> = emptyList(),
    val widgetTriggerApps: Map<String, String> = emptyMap(),
    val widgetTimerMinutesPrimary: List<String> = emptyList(),
    val widgetPersistentTimerHabits: List<String> = emptyList(),
    val chessReadinessEnabled: Boolean = false,
    val chessReadinessApp: String = "",
    val gdriveAutoEnabled: Boolean = false,
    val gdriveAccountName: String = "",

    // Points-driven wallpaper (enum names persisted as strings)
    val wallpaperEnabled: Boolean = false,
    val wallpaperDirUri: String = "",
    val wallpaperTarget: String = "SYSTEM",
    val wallpaperMetric: String = "TODAY",

    // ── Fields added in the 2026-10 completeness audit ───────────────────
    // Quick Capture user-defined actions (Settings → Quick Capture → Actions)
    val quickCaptureActionTypes: List<QuickCaptureActionTypeBackup> = emptyList(),
    // AI Assistant settings
    val aiAssistantBaseUrl: String = "",
    val aiAssistantApiKey: String = "",
    val aiAssistantModel: String = "",
    // Emergency backup LLM (used only when a feature's primary endpoint fails)
    val llmFallbackEnabled: Boolean = true,
    val llmFallbackBaseUrl: String = "",
    val llmFallbackApiKey: String = "",
    val llmFallbackModel: String = "",
    // Stats overlay / floating bubble service settings
    val statsOverlayEnabled: Boolean = false,
    val bubbleFullScreenApps: List<String> = emptyList(),
    val bubbleMultiTimerApps: List<String> = emptyList(),
    // App-stats notification + suggestion flash settings
    val appStatsRecordNotificationsEnabled: Boolean = true,
    val suggestionFlashEnabled: Boolean = true,
    val suggestionExcludedHabits: List<String> = emptyList(),
    // Combo habits
    val comboHabitMembers: Map<String, List<String>> = emptyMap(),
    val comboInputHabits: List<String> = emptyList(),
    val comboHabitEndMode: Boolean = false,
    // Companion IPC
    val companionApiEnabled: Boolean = true,
    val companionReadHabits: List<String> = emptyList(),
    // Conditional link minute-feeding
    val conditionalLinkFeedMinutes: Map<String, Map<String, Int>> = emptyMap(),
    // Environment integration
    val environmentEnabled: Boolean = false,
    val environmentWaterMemoryEnabled: Boolean = true,
    val environmentTemperatureUnit: String = "C",
    // Backup bookkeeping dates (restored so the UI reads the same after import)
    val autoBackupLastDate: String = "",
    val gdriveLastBackupDate: String = "",
    // Graphs / timeline
    val graphWeightUnit: String = "kg",
    val timelineExcludedHabits: List<String> = emptyList(),
    // Scheduled asks (daily notification prompts)
    val habitScheduleTimes: Map<String, String> = emptyMap(),
    // Missed-habit reminders (nag after N days without)
    val missedReminderDays: Map<String, Int> = emptyMap(),
    val pillMissedReminderDays: Map<String, Map<String, Int>> = emptyMap(),
    val missedReminderTime: String = "20:00",
    // Not-done-by-this-time reminders
    val deadlineTimes: Map<String, String> = emptyMap(),
    val pillDeadlineTimes: Map<String, Map<String, String>> = emptyMap(),
    // Habit stopwatches (legacy field name from before the rename)
    val habitTimerHabits: List<String> = emptyList(),
    // Per-habit "Habit Timer" countdown type: habits with it enabled + remembered length (seconds)
    val habitCountdownHabits: List<String> = emptyList(),
    val habitCountdownSeconds: Map<String, Int> = emptyMap(),
    // Lock-widget exclusion list
    val lockWidgetExcludedHabits: List<String> = emptyList(),
    // Media habits (playback tracking) + per-habit media app overrides
    val mediaHabits: List<String> = emptyList(),
    val mediaApps: Map<String, String> = emptyMap()
)

/** Backup form of [com.example.tail.data.QuickCaptureActionType]. */
data class QuickCaptureActionTypeBackup(
    val id: String = "",
    val name: String = "",
    val description: String = ""
)

/** Backup form of [com.example.tail.data.PointRange]. */
data class PointRangeBackup(
    val min: Int = 0,
    val max: Int = 0
)

/** Backup form of [com.example.tail.data.HabitScreen]. */
data class HabitScreenBackup(
    val id: String = "",
    val name: String = "",
    val habitNames: List<String> = emptyList()
)

/** Backup form of [com.example.tail.data.AdviceItem] (id+text+notes+createdAt). */
data class AdviceBackupItem(
    val id: Long = 0L,
    val text: String = "",
    val notes: String? = null,
    val createdAt: Long = 0L
)

data class LocationsSection(
    /** date string ("YYYY-MM-DD") → "City, Region, Country" label. */
    val labels: Map<String, String> = emptyMap(),
    /** date string ("YYYY-MM-DD") → "lat,lon" string. */
    val coords: Map<String, String> = emptyMap(),
    /** Country / region names the user excludes from the country count. */
    val ignoredCountries: List<String> = emptyList(),
    /** Whether the one-time US-states seed has run. */
    val ignoredCountriesSeeded: Boolean = false
)

data class DebugSection(
    val debugModeEnabled: Boolean = false,
    val debugFileDirUri: String = "",
    /** The dev popup's items (bugs, features, replies) as the app stores them — see DevItemJson. */
    val devItemsJson: String? = null,
    /** Null in a backup made before the side-key switch existed; it was on by default then too. */
    val devSideKeyEnabled: Boolean? = null,
    /** Null in a backup made before jobs could run on the server; they were preferred then too. */
    val devJobsOnServer: Boolean? = null,
    val devIgnoredApps: List<String>? = null,
    /** Written until 2026-12 as the bubble's saved notes; read back since, as items. */
    val savedNotes: List<DebugSavedNoteBackup> = emptyList(),
    /** Raw content of `files/debug_tail.json` (submitted debug notes archive), or null. */
    val debugTailJson: String? = null
)

/** Backup form of [com.example.tail.data.debug.SavedNote]. */
data class DebugSavedNoteBackup(
    val id: String = "",
    val timestamp: String = "",
    val screenRoute: String = "",
    val screenLabel: String = "",
    val sourceFile: String = "",
    val sourceFunctions: String = "",
    val noteType: String = "",
    val noteText: String = ""
)

data class AiIconsSection(
    /** Metadata for every saved AI icon. */
    val index: List<AiIconBackup> = emptyList(),
    /**
     * Map of icon id → base64-encoded PNG bytes. We embed the PNGs directly so
     * the backup file is fully self-contained.
     */
    val files: Map<String, String> = emptyMap()
)

data class AiIconBackup(
    val id: String = "",
    val prompt: String = "",
    val createdAt: String = ""
)

data class PerHabitFilesSection(
    /** habit name → text-log map ("YYYY-MM-DD HH:mm:ss" → text). */
    val textInput: Map<String, Map<String, String>> = emptyMap(),

    /** habit name → full plain-text content of the dated-entry source file. */
    val datedEntry: Map<String, String> = emptyMap(),

    /** habit name → subtype data map ("YYYY-MM-DD" → { subtype → count }). */
    val subtypeData: Map<String, Map<String, Map<String, Int>>> = emptyMap(),

    /**
     * habit name → timed data map ("YYYY-MM-DD HH:mm:ss" → { "subtype": ?, "count": N }).
     * Subtype value is stored as a String (or null) inside a generic map so we
     * don't have to drag the runtime [com.example.tail.data.TimedEntry] type
     * through Gson reflection.
     */
    val timedData: Map<String, Map<String, Map<String, Any?>>> = emptyMap()
)

/**
 * Meal-habit engine data from internal storage:
 *  - `files/meal_logs/<sanitised-habit>.json` — raw JSON text per file
 *  - `files/meal_images/<uuid>.jpg` — base64-encoded JPEG bytes per file
 */
data class MealSection(
    val logs: Map<String, String> = emptyMap(),
    val images: Map<String, String> = emptyMap()
)

/**
 * One typed SharedPreferences entry. The explicit type tag lets restore write
 * the value back with the correct putX() call (SharedPreferences stores values
 * per-type; writing an Int as Long would crash later getInt() readers).
 */
data class PrefEntryBackup(
    val key: String = "",
    val type: String = "",
    val boolValue: Boolean? = null,
    val intValue: Long? = null,
    val floatValue: Double? = null,
    val stringValue: String? = null,
    val stringSetValue: List<String> = emptyList()
)
