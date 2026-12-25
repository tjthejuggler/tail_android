package com.example.tail.data

/**
 * Pure name-change helpers: a rename must be ONLY a rename. Every setting
 * keyed by — or holding — a habit name follows it to the new name, so no
 * history, type, association or notification is left pointing at a name
 * that no longer exists.
 *
 * [settings] is the single place that knows which [AppSettings] fields are
 * habit-keyed; [HabitRenameSettingsTest] pins the list against the data
 * class, so a field added later without being handled here fails the build's
 * tests instead of silently dropping a renamed habit's configuration.
 */
object HabitRename {

    /** Re-keys [map] from [oldName] to [newName] (same instance otherwise). */
    fun <V> key(map: Map<String, V>, oldName: String, newName: String): Map<String, V> {
        if (oldName !in map) return map
        val out = map.toMutableMap()
        val value: V = out.remove(oldName) ?: return map
        out[newName] = value
        return out
    }

    /** Replaces [oldName] with [newName] inside a set of habit names. */
    fun element(set: Set<String>, oldName: String, newName: String): Set<String> {
        if (oldName !in set) return set
        val out = set.toMutableSet()
        out.remove(oldName)
        out.add(newName)
        return out
    }

    private fun replaceIn(collection: Collection<String>, oldName: String, newName: String): List<String> =
        collection.map { if (it == oldName) newName else it }

    /** Renames inside every value set (e.g. combo habit → member habits). */
    fun <K> inValueSets(map: Map<K, Set<String>>, oldName: String, newName: String): Map<K, Set<String>> =
        map.mapValues { (_, set) -> replaceIn(set, oldName, newName).toSet() }

    /** Renames inside every value list (e.g. habit → associated app list). */
    fun <K> inValueLists(map: Map<K, List<String>>, oldName: String, newName: String): Map<K, List<String>> =
        map.mapValues { (_, list) -> replaceIn(list, oldName, newName) }

    /** Renames the outer keys AND the inner keys of a nested map. */
    fun <V> nestedKeys(map: Map<String, Map<String, V>>, oldName: String, newName: String): Map<String, Map<String, V>> =
        map.entries.associate { (k, inner) ->
            (if (k == oldName) newName else k) to key(inner, oldName, newName)
        }

    /** Renames as outer key and inside the value sets (conditional → linked habits). */
    fun keysAndValueSets(
        map: Map<String, Set<String>>,
        oldName: String,
        newName: String
    ): Map<String, Set<String>> =
        inValueSets(key(map, oldName, newName), oldName, newName)

    /**
     * [settings] with every reference to [oldName] replaced by [newName].
     *
     * @param habitIcons Icon overrides for the renamed habit, already
     *   re-keyed by the caller (it also materialises a default icon as an
     *   explicit override — UI-layer knowledge that does not belong here).
     */
    fun settings(
        settings: AppSettings,
        oldName: String,
        newName: String,
        habitIcons: Map<String, String> = settings.habitIcons
    ): AppSettings = settings.copy(
        // Layout
        habitOrder = replaceIn(settings.habitOrder, oldName, newName),
        habitScreens = settings.habitScreens.map { screen ->
            screen.copy(habitNames = replaceIn(screen.habitNames, oldName, newName))
        },
        mapMainHabit = if (settings.mapMainHabit == oldName) newName else settings.mapMainHabit,

        // Types & input modes
        customInputHabits = element(settings.customInputHabits, oldName, newName),
        textInputHabits = element(settings.textInputHabits, oldName, newName),
        textInputOptionsHabits = element(settings.textInputOptionsHabits, oldName, newName),
        textInputCharacteristicsHabits = element(settings.textInputCharacteristicsHabits, oldName, newName),
        textInputCharacteristics = key(settings.textInputCharacteristics, oldName, newName),
        textInputOptionCharacteristics = key(settings.textInputOptionCharacteristics, oldName, newName),
        sharableTextHabits = element(settings.sharableTextHabits, oldName, newName),
        inuitTextHabits = element(settings.inuitTextHabits, oldName, newName),
        comboInputHabits = element(settings.comboInputHabits, oldName, newName),
        comboHabitMembers = keysAndValueSets(settings.comboHabitMembers, oldName, newName),
        datedEntryHabits = element(settings.datedEntryHabits, oldName, newName),
        subtypedHabits = element(settings.subtypedHabits, oldName, newName),
        sleepHabits = element(settings.sleepHabits, oldName, newName),
        timedHabits = element(settings.timedHabits, oldName, newName),
        timelessHabits = element(settings.timelessHabits, oldName, newName),
        mealHabits = element(settings.mealHabits, oldName, newName),
        weightsHabits = element(settings.weightsHabits, oldName, newName),
        cameraHabits = element(settings.cameraHabits, oldName, newName),
        mediaHabits = element(settings.mediaHabits, oldName, newName),
        bloodTestHabits = element(settings.bloodTestHabits, oldName, newName),
        pillLogHabits = element(settings.pillLogHabits, oldName, newName),
        waterHabits = element(settings.waterHabits, oldName, newName),
        episodeHabits = element(settings.episodeHabits, oldName, newName),
        sickEpisodeHabits = element(settings.sickEpisodeHabits, oldName, newName),
        secondaryValueHabits = element(settings.secondaryValueHabits, oldName, newName),
        secondaryValueFallbackHabits = element(settings.secondaryValueFallbackHabits, oldName, newName),
        minutesEnabledHabits = element(settings.minutesEnabledHabits, oldName, newName),
        widgetTimerMinutesPrimary = element(settings.widgetTimerMinutesPrimary, oldName, newName),
        widgetPersistentTimerHabits = element(settings.widgetPersistentTimerHabits, oldName, newName),
        widgetAutoStartHabits = element(settings.widgetAutoStartHabits, oldName, newName),
        habitTimerHabits = element(settings.habitTimerHabits, oldName, newName),
        habitCountdownHabits = element(settings.habitCountdownHabits, oldName, newName),
        voiceTriggerHabits = element(settings.voiceTriggerHabits, oldName, newName),
        voiceSubtypeHabits = element(settings.voiceSubtypeHabits, oldName, newName),
        customPointRangesHabits = element(settings.customPointRangesHabits, oldName, newName),
        mapStatsHabits = element(settings.mapStatsHabits, oldName, newName),
        mapStatsShowTextHabits = element(settings.mapStatsShowTextHabits, oldName, newName),
        maxOneHabits = element(settings.maxOneHabits, oldName, newName),
        invertedBinaryHabits = element(settings.invertedBinaryHabits, oldName, newName),
        noPointsHabits = element(settings.noPointsHabits, oldName, newName),
        disabledHabits = element(settings.disabledHabits, oldName, newName),
        rollForwardHabits = element(settings.rollForwardHabits, oldName, newName),
        conditionalHabits = element(settings.conditionalHabits, oldName, newName),
        conditionalFeedMaxOneHabits = element(settings.conditionalFeedMaxOneHabits, oldName, newName),
        conditionalFeedPointsHabits = element(settings.conditionalFeedPointsHabits, oldName, newName),

        // Per-habit values
        textInputFileUris = key(settings.textInputFileUris, oldName, newName),
        textInputOptionDescriptions = key(settings.textInputOptionDescriptions, oldName, newName),
        textInputHiddenGroupings = key(settings.textInputHiddenGroupings, oldName, newName),
        datedEntryFileUris = key(settings.datedEntryFileUris, oldName, newName),
        datedEntryFileSizes = key(settings.datedEntryFileSizes, oldName, newName),
        subtypeDataFileUris = key(settings.subtypeDataFileUris, oldName, newName),
        timedDataFileUris = key(settings.timedDataFileUris, oldName, newName),
        episodeFileUris = key(settings.episodeFileUris, oldName, newName),
        habitDividers = key(settings.habitDividers, oldName, newName),
        habitSubtypes = key(settings.habitSubtypes, oldName, newName),
        sleepHabitVariants = key(settings.sleepHabitVariants, oldName, newName),
        customInputAmounts = key(settings.customInputAmounts, oldName, newName),
        customInputRecentAmounts = key(settings.customInputRecentAmounts, oldName, newName),
        customPointRanges = key(settings.customPointRanges, oldName, newName),
        voiceTriggerWords = key(settings.voiceTriggerWords, oldName, newName),
        voiceTriggerIncrements = key(settings.voiceTriggerIncrements, oldName, newName),
        habitCountdownSeconds = key(settings.habitCountdownSeconds, oldName, newName),
        habitCountdownAlerts = key(settings.habitCountdownAlerts, oldName, newName),
        habitCountdownMp3Uris = key(settings.habitCountdownMp3Uris, oldName, newName),
        minutesPrimaryFallbacks = key(settings.minutesPrimaryFallbacks, oldName, newName),
        waterDailyGoals = key(settings.waterDailyGoals, oldName, newName),
        rollForwardManualDates = key(settings.rollForwardManualDates, oldName, newName),
        habitNotes = key(settings.habitNotes, oldName, newName),
        valueDisplayLabels = key(settings.valueDisplayLabels, oldName, newName),
        graphValueModeHabits = key(settings.graphValueModeHabits, oldName, newName),
        graphMetricSelection = key(settings.graphMetricSelection, oldName, newName),
        graphInterpolateZeroMetrics = key(settings.graphInterpolateZeroMetrics, oldName, newName),
        weightsRecentExercises = key(settings.weightsRecentExercises, oldName, newName),
        weightsExerciseDefaults = key(settings.weightsExerciseDefaults, oldName, newName),

        // Conditional links
        conditionalLinkedHabits = keysAndValueSets(settings.conditionalLinkedHabits, oldName, newName),
        conditionalLinkValues = nestedKeys(settings.conditionalLinkValues, oldName, newName),
        conditionalLinkAmounts = nestedKeys(settings.conditionalLinkAmounts, oldName, newName),
        conditionalLinkFeedMinutes = nestedKeys(settings.conditionalLinkFeedMinutes, oldName, newName),

        // Integrations & associations
        garminHabitLinks = key(settings.garminHabitLinks, oldName, newName),
        chessComHabitLinks = key(settings.chessComHabitLinks, oldName, newName),
        environmentHabitMetrics = key(settings.environmentHabitMetrics, oldName, newName),
        phoneUsageHabitMetrics = key(settings.phoneUsageHabitMetrics, oldName, newName),
        githubRepoUrls = key(settings.githubRepoUrls, oldName, newName),
        githubMetrics = key(settings.githubMetrics, oldName, newName),
        bridgeMovieHabits = element(settings.bridgeMovieHabits, oldName, newName),
        pcWidgetHabits = element(settings.pcWidgetHabits, oldName, newName),
        mediaApps = key(settings.mediaApps, oldName, newName),
        widgetTriggerHabits = element(settings.widgetTriggerHabits, oldName, newName),
        widgetTriggerApps = key(settings.widgetTriggerApps, oldName, newName),
        habitAppAssociations = key(settings.habitAppAssociations, oldName, newName),
        habitLinkAssociations = key(settings.habitLinkAssociations, oldName, newName),
        habitLongPressActions = key(settings.habitLongPressActions, oldName, newName),
        habitLongPressUrls = key(settings.habitLongPressUrls, oldName, newName),
        habitLongPressUrlApps = key(settings.habitLongPressUrlApps, oldName, newName),

        // Appearance
        habitIcons = habitIcons,
        habitIconScales = key(settings.habitIconScales, oldName, newName),

        // Notifications
        recordNotifHabits = element(settings.recordNotifHabits, oldName, newName),
        suggestionExcludedHabits = element(settings.suggestionExcludedHabits, oldName, newName),
        habitScheduleTimes = key(settings.habitScheduleTimes, oldName, newName),
        missedReminderDays = key(settings.missedReminderDays, oldName, newName),
        pillMissedReminderDays = key(settings.pillMissedReminderDays, oldName, newName),
        deadlineTimes = key(settings.deadlineTimes, oldName, newName),
        pillDeadlineTimes = key(settings.pillDeadlineTimes, oldName, newName),

        // Visibility / sharing filters
        lockWidgetExcludedHabits = element(settings.lockWidgetExcludedHabits, oldName, newName),
        timelineExcludedHabits = element(settings.timelineExcludedHabits, oldName, newName),
        companionReadHabits = element(settings.companionReadHabits, oldName, newName)
    )

    /**
     * Every [AppSettings] property that is keyed by, or lists, habit names
     * — the contract [settings] fulfils. Used by the unit test to catch a
     * new habit-keyed field that nobody taught the rename about.
     */
    val HABIT_KEYED_SETTINGS: Set<String> = setOf(
        // Layout
        "habitOrder", "habitScreens", "mapMainHabit",
        // Types & input modes
        "customInputHabits", "textInputHabits", "textInputOptionsHabits",
        "textInputCharacteristicsHabits", "textInputCharacteristics",
        "textInputOptionCharacteristics", "sharableTextHabits", "inuitTextHabits",
        "comboInputHabits", "comboHabitMembers", "datedEntryHabits", "subtypedHabits",
        "sleepHabits", "timedHabits", "timelessHabits", "mealHabits", "weightsHabits",
        "cameraHabits", "mediaHabits", "bloodTestHabits", "pillLogHabits", "waterHabits",
        "episodeHabits", "sickEpisodeHabits", "secondaryValueHabits",
        "secondaryValueFallbackHabits", "minutesEnabledHabits", "widgetTimerMinutesPrimary",
        "widgetPersistentTimerHabits", "widgetAutoStartHabits", "habitTimerHabits", "habitCountdownHabits",
        "voiceTriggerHabits", "voiceSubtypeHabits", "customPointRangesHabits",
        "mapStatsHabits", "mapStatsShowTextHabits", "maxOneHabits", "invertedBinaryHabits",
        "noPointsHabits", "disabledHabits", "rollForwardHabits", "conditionalHabits",
        "conditionalFeedMaxOneHabits", "conditionalFeedPointsHabits",
        // Per-habit values
        "textInputFileUris", "textInputOptionDescriptions", "textInputHiddenGroupings",
        "datedEntryFileUris", "datedEntryFileSizes", "subtypeDataFileUris",
        "timedDataFileUris", "episodeFileUris", "habitDividers", "habitSubtypes",
        "sleepHabitVariants", "customInputAmounts", "customInputRecentAmounts",
        "customPointRanges", "voiceTriggerWords", "voiceTriggerIncrements",
        "habitCountdownSeconds", "habitCountdownAlerts", "habitCountdownMp3Uris",
        "minutesPrimaryFallbacks", "waterDailyGoals",
        "rollForwardManualDates", "habitNotes", "valueDisplayLabels", "graphValueModeHabits",
        "graphMetricSelection", "graphInterpolateZeroMetrics", "weightsRecentExercises",
        "weightsExerciseDefaults",
        // Conditional links
        "conditionalLinkedHabits", "conditionalLinkValues", "conditionalLinkAmounts",
        "conditionalLinkFeedMinutes",
        // Integrations & associations
        "garminHabitLinks", "chessComHabitLinks", "environmentHabitMetrics",
        "phoneUsageHabitMetrics", "githubRepoUrls", "githubMetrics", "bridgeMovieHabits",
        "pcWidgetHabits", "mediaApps", "widgetTriggerHabits", "widgetTriggerApps",
        "habitAppAssociations", "habitLinkAssociations", "habitLongPressActions",
        "habitLongPressUrls", "habitLongPressUrlApps",
        // Appearance
        "habitIcons", "habitIconScales",
        // Notifications
        "recordNotifHabits", "suggestionExcludedHabits", "habitScheduleTimes",
        "missedReminderDays", "pillMissedReminderDays", "deadlineTimes", "pillDeadlineTimes",
        // Visibility / sharing filters
        "lockWidgetExcludedHabits", "timelineExcludedHabits", "companionReadHabits"
    )

    /**
     * Settings properties that are NOT habit-keyed although their type could
     * hold habit names — each with the reason it is exempt.
     */
    val NOT_HABIT_KEYED: Map<String, String> = mapOf(
        "hiddenScreens" to "screen ids",
        "appLinks" to "app_link:<package> → label",
        "bubbleFullScreenApps" to "package names",
        "bubbleMultiTimerApps" to "package names",
        "pillCatalog" to "pill name → composition"
    )
}
