package com.example.tail.ui.grid

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.example.tail.data.GitHubMetric
import com.example.tail.ui.viewmodel.invertHabit
import com.example.tail.ui.viewmodel.setComboHabitMembers
import com.example.tail.ui.viewmodel.renameHabit
import com.example.tail.ui.viewmodel.togglePillLog
import com.example.tail.ui.viewmodel.toggleWaterHabit
import com.example.tail.ui.viewmodel.setWaterDailyGoal
import com.example.tail.ui.viewmodel.toggleBloodTest
import com.example.tail.ui.viewmodel.loadBloodTestEntriesForDate
import com.example.tail.ui.viewmodel.openNotificationListenerSettings
import com.example.tail.ui.settings.TextInputOptionsEditorDialog
import com.example.tail.ui.settings.TextInputCharacteristicsEditorDialog
import com.example.tail.ui.viewmodel.HabitViewModel
import com.example.tail.ui.viewmodel.addHabitLinkAssociations
import com.example.tail.ui.viewmodel.deleteScreen
import com.example.tail.ui.viewmodel.deleteWeightsDay
import com.example.tail.ui.viewmodel.getInvertPreview
import com.example.tail.ui.viewmodel.getMinutesTodayCount
import com.example.tail.ui.viewmodel.getWeightsDayValues
import com.example.tail.ui.viewmodel.hasNotificationListenerAccess
import com.example.tail.ui.viewmodel.hideTextOptionGrouping
import com.example.tail.ui.viewmodel.isMinutesEnabled
import com.example.tail.ui.viewmodel.isMinutesForcedByWidget
import com.example.tail.ui.viewmodel.loadMediaTodayShows
import com.example.tail.ui.viewmodel.loadTextOptionInventory
import com.example.tail.ui.viewmodel.moveHabitAppAssociation
import com.example.tail.ui.viewmodel.moveHabitLinkAssociation
import com.example.tail.ui.viewmodel.openUsageAccessSettings
import com.example.tail.ui.viewmodel.reapplyGarminHistoryForHabit
import com.example.tail.ui.viewmodel.removeHabitAppAssociation
import com.example.tail.ui.viewmodel.removeHabitLinkAssociation
import com.example.tail.ui.viewmodel.setEnvironmentHabitMetric
import com.example.tail.ui.viewmodel.setPhoneUsageHabitMetric
import com.example.tail.ui.viewmodel.removeMediaShowFromToday
import com.example.tail.ui.viewmodel.generateOptionDescriptionFromCamera
import com.example.tail.ui.viewmodel.renameTextOption
import com.example.tail.ui.viewmodel.toggleTextInputCharacteristics
import com.example.tail.ui.viewmodel.setTextInputCharacteristics
import com.example.tail.ui.viewmodel.applyTextOptionCharacteristics
import com.example.tail.ui.viewmodel.screenIndexForHabit
import com.example.tail.ui.viewmodel.setBubbleFullScreenMenu
import com.example.tail.ui.viewmodel.setBubbleMultiTimer
import com.example.tail.ui.viewmodel.setCustomInputAmounts
import com.example.tail.ui.viewmodel.setCustomPointRanges
import com.example.tail.ui.viewmodel.setHabitCount
import com.example.tail.ui.viewmodel.setHabitCountWithRollForward
import com.example.tail.ui.viewmodel.setHabitDivider
import com.example.tail.ui.viewmodel.setHabitLongPressAction
import com.example.tail.ui.viewmodel.setHabitLongPressUrl
import com.example.tail.ui.viewmodel.setHabitLongPressUrlApp
import com.example.tail.ui.viewmodel.setHabitMinutesCount
import com.example.tail.ui.viewmodel.setHabitNote
import com.example.tail.ui.viewmodel.setHabitSubtypes
import com.example.tail.ui.viewmodel.setMinutesPrimaryFallback
import com.example.tail.ui.viewmodel.setSleepVariant
import com.example.tail.ui.viewmodel.setTextOptionDescription
import com.example.tail.ui.viewmodel.setValueDisplayLabel
import com.example.tail.ui.viewmodel.setVoiceTriggerIncrement
import com.example.tail.ui.viewmodel.setVoiceTriggerWords
import com.example.tail.ui.viewmodel.setWeightsDayValues
import com.example.tail.ui.viewmodel.saveWeightsEntry
import com.example.tail.ui.viewmodel.updateWeightsSet
import com.example.tail.ui.viewmodel.deleteWeightsSet
import com.example.tail.ui.viewmodel.setWidgetTimerPrimaryValue
import com.example.tail.ui.viewmodel.toggleBridgeMovieHabit
import com.example.tail.ui.viewmodel.toggleCameraHabit
import com.example.tail.ui.viewmodel.toggleComboInputHabit
import com.example.tail.ui.viewmodel.toggleConditional
import com.example.tail.ui.viewmodel.toggleCustomInput
import com.example.tail.ui.viewmodel.toggleRecordNotif
import com.example.tail.ui.viewmodel.toggleCustomPointRanges
import com.example.tail.ui.viewmodel.toggleDisabledHabit
import com.example.tail.ui.viewmodel.toggleHabitStopwatch
import com.example.tail.ui.viewmodel.setHabitCountdownAlert
import com.example.tail.ui.viewmodel.setHabitCountdownMp3
import com.example.tail.ui.viewmodel.toggleHabitCountdown
import com.example.tail.ui.viewmodel.setHabitCountdownLength
import com.example.tail.ui.viewmodel.toggleInvertedBinary
import com.example.tail.ui.viewmodel.toggleLockWidgetHabit
import com.example.tail.ui.viewmodel.toggleMealHabit
import com.example.tail.ui.viewmodel.toggleMediaHabit
import com.example.tail.ui.viewmodel.toggleMinutesEnabled
import com.example.tail.ui.viewmodel.toggleMinutesFallbackHabit
import com.example.tail.ui.viewmodel.toggleNoPointsHabit
import com.example.tail.ui.viewmodel.togglePcWidgetHabit
import com.example.tail.ui.viewmodel.toggleRollForward
import com.example.tail.ui.viewmodel.toggleScreenHidden
import com.example.tail.ui.viewmodel.toggleSecondaryValueFallbackHabit
import com.example.tail.ui.viewmodel.toggleSecondaryValueHabit
import com.example.tail.ui.viewmodel.toggleSharableText
import com.example.tail.ui.viewmodel.toggleSubtyped
import com.example.tail.ui.viewmodel.toggleEpisodeHabit
import com.example.tail.ui.viewmodel.toggleSickEpisodeHabit
import com.example.tail.ui.viewmodel.toggleTextInput
import com.example.tail.ui.viewmodel.toggleTextInputOptions
import com.example.tail.ui.viewmodel.toggleTimeless
import com.example.tail.ui.viewmodel.toggleTimelineExcluded
import com.example.tail.ui.viewmodel.toggleVoiceSubtype
import com.example.tail.ui.viewmodel.toggleVoiceTrigger
import com.example.tail.ui.viewmodel.toggleWeightsHabit
import com.example.tail.ui.viewmodel.toggleWidgetPersistentTimer
import com.example.tail.ui.viewmodel.toggleWidgetAutoStart
import com.example.tail.ui.viewmodel.toggleWidgetTrigger
import com.example.tail.ui.viewmodel.unhideTextOptionGrouping
import com.example.tail.ui.viewmodel.hasUsageAccess
import kotlinx.coroutines.launch

/**
 * Host wrapper for the [EditModeControlBar] call — the ~150-argument invocation
 * inside HabitGridScreen's Scaffold content lambda. Extracted verbatim so that
 * lambda stays under the JVM 64KB method-size limit (the sleep-suite additions
 * pushed it over; this codebase has hit the same limit before and extracted
 * sub-composables each time).
 *
 * Only the state that is OWNED by HabitGridScreen (dialog-open flags, SAF
 * launchers, timestamp-editor state) is passed through as callbacks; everything
 * derivable from [viewModel]/[settings] is read here directly. Behaviour is
 * identical to the original inline call.
 */
@Composable
internal fun EditBarHost(
    viewModel: HabitViewModel,
    settings: com.example.tail.data.AppSettings,
    selectedEditIndex: Int,
    selectedHabitName: String?,
    selectedHabitRawTodayCount: Int,
    selectedHabitTodayCount: Int,
    isPlaceholderSelected: Boolean,
    habitScreens: List<com.example.tail.data.HabitScreen>,
    activeScreenIndex: Int,
    selectedDate: java.time.LocalDate,
    selectedHabitTimestampCount: Int,
    editModeTextEntries: List<Pair<String, String>>,
    weightsDayExerciseNames: Map<String, String>,
    // ── state setters / launchers owned by HabitGridScreen ──
    onAddHabit: () -> Unit,
    onAddAppLink: () -> Unit,
    onShowAddScreen: () -> Unit,
    onToggleMaxOne: (String) -> Unit,
    onPickTextInputFile: (String) -> Unit,
    onCreateTextInputFile: (String) -> Unit,
    onPickDatedEntryFile: (String) -> Unit,
    onDeleteHabit: (String) -> Unit,
    onChangeIcon: (String) -> Unit,
    onSetConditionalLinks: (String) -> Unit,
    onBackfillConditional: (String) -> Unit,
    onOpenMealDetails: (String) -> Unit,
    onPickLongPressUrlApp: (String) -> Unit,
    onPickAppAssociation: (String) -> Unit,
    onPickWidgetTriggerApp: (String) -> Unit,
    onPickMediaApp: (String) -> Unit,
    onRestoreFromBackup: () -> Unit,
    onShowRollForward: (RollForwardDialogState) -> Unit,
    setEditModeTextEntries: (List<Pair<String, String>>) -> Unit,
    setTimestampHabit: (String?) -> Unit,
    setTimestampList: (List<String>) -> Unit,
    setTimestampMinutes: (Map<String, Int>) -> Unit,
    setTimestampSubtypes: (Map<String, String>) -> Unit
) {
    val garminMonthlyData by viewModel.garminMonthlyData.collectAsState()
    val githubSyncStatus by viewModel.githubSyncStatus.collectAsState()
    val timestampScope = rememberCoroutineScope()

    // ── Text-input options editor popup state ─────────────────────────────
    // Lives in [TextEditorsState] (see its note on the JVM method-size limit).
    val editors = remember { TextEditorsState(viewModel) }

    EditModeControlBar(
        selectedIndex = selectedEditIndex,
        selectedHabitName = selectedHabitName,
        selectedHabitRawTodayCount = selectedHabitRawTodayCount,
        selectedHabitTodayCount = selectedHabitTodayCount,
        isPlaceholderSelected = isPlaceholderSelected,
        habitScreens = habitScreens,
        activeScreenIndex = activeScreenIndex,
        selectedHabitScreenIndex = if (selectedHabitName != null)
            viewModel.screenIndexForHabit(selectedHabitName) else -1,
        maxOneHabits = settings.maxOneHabits,
        invertedBinaryHabits = settings.invertedBinaryHabits,
        customInputHabits = settings.customInputHabits,
        customInputAmounts = settings.customInputAmounts,
        recordNotifHabits = settings.recordNotifHabits,
        comboInputHabits = settings.comboInputHabits,
        comboHabitMembers = settings.comboHabitMembers,
        textInputHabits = settings.textInputHabits,
        textInputOptionsHabits = settings.textInputOptionsHabits,
        textInputCharacteristicsHabits = settings.textInputCharacteristicsHabits,
        textInputCharacteristics = settings.textInputCharacteristics,
        sharableTextHabits = settings.sharableTextHabits,
        textInputFileUris = settings.textInputFileUris,
        datedEntryHabits = settings.datedEntryHabits,
        datedEntryFileUris = settings.datedEntryFileUris,
        habitDividers = settings.habitDividers,
        conditionalHabits = settings.conditionalHabits,
        conditionalLinkedHabits = settings.conditionalLinkedHabits,
        conditionalLinkValues = settings.conditionalLinkValues,
        conditionalLinkAmounts = settings.conditionalLinkAmounts,
        conditionalFeedMaxOneHabits = settings.conditionalFeedMaxOneHabits,
        conditionalFeedPointsHabits = settings.conditionalFeedPointsHabits,
        subtypedHabits = settings.subtypedHabits,
        habitSubtypes = settings.habitSubtypes,
        pillLogHabits = settings.pillLogHabits,
        onTogglePillLog = { name -> viewModel.togglePillLog(name) },
        waterHabits = settings.waterHabits,
        waterDailyGoals = settings.waterDailyGoals,
        onToggleWater = { name -> viewModel.toggleWaterHabit(name) },
        onSetWaterGoal = { name, goal -> viewModel.setWaterDailyGoal(name, goal) },
        bloodTestHabits = settings.bloodTestHabits,
        onToggleBloodTest = { name -> viewModel.toggleBloodTest(name) },
        onLoadBloodTestResults = { name, date, cb ->
            viewModel.loadBloodTestEntriesForDate(name, date, cb)
        },
        allHabitNames = viewModel.getAllHabitNames(),
        rollForwardHabits = settings.rollForwardHabits,
        rollForwardManualDates = settings.rollForwardManualDates,
        onAddHabit = onAddHabit,
        onAddAppLink = onAddAppLink,
        onAddScreen = onShowAddScreen,
        onDeleteScreen = { viewModel.deleteScreen(activeScreenIndex) },
        onToggleMaxOne = onToggleMaxOne,
        onToggleInvertedBinary = { name -> viewModel.toggleInvertedBinary(name) },
        onToggleCustomInput = { name -> viewModel.toggleCustomInput(name) },
        onSetCustomInputAmounts = { name, amounts -> viewModel.setCustomInputAmounts(name, amounts) },
        onToggleRecordNotif = { name -> viewModel.toggleRecordNotif(name) },
        onToggleComboInput = { name -> viewModel.toggleComboInputHabit(name) },
        onSetComboMembers = { name, members -> viewModel.setComboHabitMembers(name, members) },
        onToggleTextInput = { name -> viewModel.toggleTextInput(name) },
        onToggleTextInputOptions = { name -> viewModel.toggleTextInputOptions(name) },
        onEditTextInputOptions = { name -> editors.editOptions(name) },
        onToggleTextInputCharacteristics = { name -> viewModel.toggleTextInputCharacteristics(name) },
        onEditTextInputCharacteristics = { name -> editors.editCharacteristics(name) },
        onToggleSharableText = { name -> viewModel.toggleSharableText(name) },
        onPickTextInputFile = onPickTextInputFile,
        onCreateTextInputFile = onCreateTextInputFile,
        onToggleDatedEntry = { name -> viewModel.toggleDatedEntry(name) },
        onPickDatedEntryFile = onPickDatedEntryFile,
        onRefreshDatedEntry = { name -> viewModel.previewDatedEntryRefresh(name) },
        onDeleteHabit = onDeleteHabit,
        onChangeIcon = onChangeIcon,
        onSetCount = { name, count -> viewModel.setHabitCount(name, count) },
        onSetCountWithRollForward = { name, count, endDate -> viewModel.setHabitCountWithRollForward(name, count, endDate) },
        onSetMinutesCount = { name, count -> viewModel.setHabitMinutesCount(name, count) },
        selectedHabitMinutesTodayCount = selectedHabitName?.let {
            viewModel.getMinutesTodayCount(it)
        } ?: 0,
        minutesFallbackHabits = settings.secondaryValueFallbackHabits,
        onToggleMinutesFallback = { name -> viewModel.toggleMinutesFallbackHabit(name) },
        minutesPrimaryFallbacks = settings.minutesPrimaryFallbacks,
        onSetMinutesPrimaryFallback = { name, source ->
            viewModel.setMinutesPrimaryFallback(name, source)
        },
        onSetDivider = { name, divisor, onGarminHistoryPrompt ->
            viewModel.setHabitDivider(name, divisor, onGarminHistoryPrompt)
        },
        onRecalculateGarminHistory = { name ->
            viewModel.reapplyGarminHistoryForHabit(name)
        },
        onToggleConditional = { name -> viewModel.toggleConditional(name) },
        onToggleConditionalFeedMaxOne = { name -> viewModel.toggleConditionalFeedMaxOne(name) },
        onToggleConditionalFeedPoints = { name -> viewModel.toggleConditionalFeedPoints(name) },
        onSetConditionalLinks = onSetConditionalLinks,
        onBackfillConditional = onBackfillConditional,
        onToggleSubtyped = { name -> viewModel.toggleSubtyped(name) },
        onSetSubtypes = { name, types -> viewModel.setHabitSubtypes(name, types) },
        episodeHabits = settings.episodeHabits,
        onToggleEpisode = { name -> viewModel.toggleEpisodeHabit(name) },
        sickEpisodeHabits = settings.sickEpisodeHabits,
        onToggleSickEpisode = { name -> viewModel.toggleSickEpisodeHabit(name) },
        sleepHabits = settings.sleepHabits,
        sleepHabitVariants = settings.sleepHabitVariants,
        onSetSleepVariant = { name, variant -> viewModel.setSleepVariant(name, variant) },
        mealHabits = settings.mealHabits,
        onToggleMeal = { name -> viewModel.toggleMealHabit(name) },
        weightsHabits = settings.weightsHabits,
        onToggleWeights = { name -> viewModel.toggleWeightsHabit(name) },
        weightsDayValues = selectedHabitName
            ?.takeIf { it in settings.weightsHabits }
            ?.let { viewModel.getWeightsDayValues(it) },
        weightsSetEdit = selectedHabitName
            ?.takeIf { it in settings.weightsHabits }
            ?.let { name ->
                WeightsSetEditHandles(
                    daySets = viewModel.getWeightsDaySets(name),
                    exerciseDefaults = settings.weightsExerciseDefaults[name] ?: emptyMap(),
                    onAddSet = { grams, reps, machine, exercise, unit ->
                        viewModel.saveWeightsEntry(name, grams, reps, machine, exercise, unit)
                    },
                    onUpdateSet = { time, set, unit ->
                        viewModel.updateWeightsSet(name, time, set, unit)
                    },
                    onDeleteSet = { time ->
                        viewModel.deleteWeightsSet(name, time)
                    }
                )
            } ?: WeightsSetEditHandles(),
        weightsUnit = settings.graphWeightUnit,
        onSetWeightsDayValues = { name, values, exerciseName ->
            viewModel.setWeightsDayValues(name, values, exerciseName)
        },
        weightsRecentExercises = selectedHabitName
            ?.let { settings.weightsRecentExercises[it] } ?: emptyList(),
        weightsDayExerciseNames = weightsDayExerciseNames,
        onDeleteWeightsDay = { name -> viewModel.deleteWeightsDay(name) },
        onOpenMealDetails = onOpenMealDetails,
        timelineExcludedHabits = settings.timelineExcludedHabits,
        onToggleTimelineExcluded = { name -> viewModel.toggleTimelineExcluded(name) },
        cameraHabits = settings.cameraHabits,
        onToggleCamera = { name -> viewModel.toggleCameraHabit(name) },
        habitLongPressActions = settings.habitLongPressActions,
        onSetLongPressAction = { name, action ->
            viewModel.setHabitLongPressAction(name, action)
        },
        habitLongPressUrls = settings.habitLongPressUrls,
        onSetLongPressUrl = { name, url ->
            viewModel.setHabitLongPressUrl(name, url)
        },
        habitLongPressUrlApps = settings.habitLongPressUrlApps,
        onPickLongPressUrlApp = onPickLongPressUrlApp,
        onClearLongPressUrlApp = { name -> viewModel.setHabitLongPressUrlApp(name, null) },
        hiddenScreenIds = settings.hiddenScreens,
        onToggleScreenHidden = { viewModel.toggleScreenHidden(activeScreenIndex) },
        disabledHabits = settings.disabledHabits,
        onToggleDisabled = { name -> viewModel.toggleDisabledHabit(name) },
        noPointsHabits = settings.noPointsHabits,
        onToggleNoPoints = { name -> viewModel.toggleNoPointsHabit(name) },
        secondaryValueSettings = SecondaryValueSettings(
            habits = settings.secondaryValueHabits,
            onToggleSecondaryValue = { name -> viewModel.toggleSecondaryValueHabit(name) },
            fallbackHabits = settings.secondaryValueFallbackHabits,
            onToggleSecondaryValueFallback = { name -> viewModel.toggleSecondaryValueFallbackHabit(name) }
        ),
        valueDisplayLabels = settings.valueDisplayLabels,
        onSetValueDisplayLabel = { name, key, label ->
            viewModel.setValueDisplayLabel(name, key, label)
        },
        chessComEnabled = settings.chessComEnabled,
        chessComHabitLinks = settings.chessComHabitLinks,
        onSetChessComLink = { name, type -> viewModel.setChessComHabitLink(name, type) },
        garminEnabled = settings.garminEnabled,
        garminHabitLinks = settings.garminHabitLinks,
        onSetGarminLink = { name, type -> viewModel.setGarminHabitLink(name, type) },
        environmentCaptureEnabled = settings.environmentEnabled,
        environmentHabitMetrics = settings.environmentHabitMetrics,
        environmentUseFahrenheit = settings.environmentTemperatureUnit == "F",
        onSetEnvironmentMetric = { name, metric -> viewModel.setEnvironmentHabitMetric(name, metric) },
        phoneUsageEnabled = settings.phoneUsageEnabled,
        phoneUsageHabitMetrics = settings.phoneUsageHabitMetrics,
        phoneUsageHasAccess = viewModel.phoneUsageHasAccess,
        onSetPhoneUsageMetric = { name, metric -> viewModel.setPhoneUsageHabitMetric(name, metric) },
        garminDateOfBirth = settings.garminDateOfBirth,
        githubContent = {
            if (settings.githubEnabled && selectedHabitName != null) {
                GitHubLinkToggleSection(
                    habitName = selectedHabitName,
                    repoUrls = settings.githubRepoUrls,
                    metrics = settings.githubMetrics,
                    syncStatus = githubSyncStatus,
                    onSetRepoUrl = { url -> viewModel.setGithubRepoUrl(selectedHabitName, url) },
                    onSetMetric = { metric -> viewModel.setGithubMetric(selectedHabitName, GitHubMetric.fromKey(metric)) },
                    onRefetch = { viewModel.fetchGithubBacklog(selectedHabitName) }
                )
            }
        },
        movieBridgeContent = {
            if (settings.bridgeEnabled && selectedHabitName != null &&
                selectedHabitName in settings.textInputHabits
            ) {
                MovieBridgeToggleSection(
                    isMovieLinked = selectedHabitName in settings.bridgeMovieHabits,
                    onToggle = { viewModel.toggleBridgeMovieHabit(selectedHabitName) }
                )
            }
        },
        pcWidgetContent = {
            if (selectedHabitName != null) {
                androidx.compose.foundation.layout.Column {
                    PcWidgetToggleSection(
                        isOnPcWidget = selectedHabitName in settings.pcWidgetHabits,
                        syncConfigured = settings.garminProxyUrl.isNotEmpty(),
                        onToggle = { viewModel.togglePcWidgetHabit(selectedHabitName) }
                    )
                    LockWidgetToggleSection(
                        isIncluded = selectedHabitName !in settings.lockWidgetExcludedHabits,
                        onToggle = { viewModel.toggleLockWidgetHabit(selectedHabitName) }
                    )
                }
            }
        },
        garminMonthlyData = garminMonthlyData,
        selectedDate = selectedDate,
        voiceTriggerEnabled = settings.voiceTriggerEnabled,
        voiceTriggerHabits = settings.voiceTriggerHabits,
        voiceTriggerWords = settings.voiceTriggerWords,
        voiceTriggerIncrements = settings.voiceTriggerIncrements,
        onToggleVoiceTrigger = { name -> viewModel.toggleVoiceTrigger(name) },
        onSetVoiceTriggerWords = { name, words -> viewModel.setVoiceTriggerWords(name, words) },
        onSetVoiceTriggerIncrement = { name, amount -> viewModel.setVoiceTriggerIncrement(name, amount) },
        voiceSubtypeHabits = settings.voiceSubtypeHabits,
        onToggleVoiceSubtype = { name -> viewModel.toggleVoiceSubtype(name) },
        timelessHabits = settings.timelessHabits,
        onToggleTimeless = { name -> viewModel.toggleTimeless(name) },
        customPointRangesHabits = settings.customPointRangesHabits,
        customPointRanges = settings.customPointRanges,
        onToggleCustomPointRanges = { name -> viewModel.toggleCustomPointRanges(name) },
        onSetCustomPointRanges = { name, ranges -> viewModel.setCustomPointRanges(name, ranges) },
        selectedHabitTimestampCount = selectedHabitTimestampCount,
        onShowTimestamps = { name ->
            showTimestampsForHabit(
                name = name,
                viewModel = viewModel,
                selectedDate = selectedDate,
                settings = settings,
                scope = timestampScope,
                setList = setTimestampList,
                setMinutes = setTimestampMinutes,
                setSubtypes = setTimestampSubtypes,
                setHabitName = setTimestampHabit,
                setTextEntries = setEditModeTextEntries
            )
        },
        todayTextEntries = editModeTextEntries,
        onLoadTextEntries = { name, onResult ->
            viewModel.loadTextEntriesWithTimestamps(name, selectedDate, onResult)
        },
        onEditTextEntry = { name, timestamp, newText ->
            editModeEditEntry(
                name = name,
                timestamp = timestamp,
                newText = newText,
                viewModel = viewModel,
                settings = settings,
                selectedDate = selectedDate,
                setTextEntries = setEditModeTextEntries,
                onShowRollForward = onShowRollForward
            )
        },
        onAddTextEntry = { name, newText ->
            editModeAddEntry(
                name = name,
                newText = newText,
                viewModel = viewModel,
                settings = settings,
                selectedDate = selectedDate,
                setTextEntries = setEditModeTextEntries,
                onShowRollForward = onShowRollForward
            )
        },
        onDeleteTextEntry = { name, timestamp ->
            editModeDeleteEntry(
                name = name,
                timestamp = timestamp,
                viewModel = viewModel,
                settings = settings,
                selectedDate = selectedDate,
                setTextEntries = setEditModeTextEntries,
                onShowRollForward = onShowRollForward
            )
        },
        habitNotes = settings.habitNotes,
        onSetHabitNote = { name, note -> viewModel.setHabitNote(name, note) },
        onToggleRollForward = { name -> viewModel.toggleRollForward(name) },
        habitScheduleTimes = settings.habitScheduleTimes,
        onSetHabitScheduleTime = { name, time ->
            viewModel.setHabitScheduleTime(name, time)
        },
        onRestoreFromBackup = onRestoreFromBackup,
        onRenameHabit = { oldName, newName -> viewModel.renameHabit(oldName, newName) },
        habitAppAssociations = settings.habitAppAssociations,
        onAddAppAssociation = onPickAppAssociation,
        onRemoveAppAssociation = { name, pkg -> viewModel.removeHabitAppAssociation(name, pkg) },
        onMoveAppAssociation = { name, from, to -> viewModel.moveHabitAppAssociation(name, from, to) },
        // Link association (edit panel) — built here as a content slot so
        // neither this call nor EditModeControlBar grows by four arguments.
        linkAssociationContent = {
            if (selectedHabitName != null) {
                LinkAssociationSection(
                    habitName = selectedHabitName,
                    links = settings.habitLinkAssociations[selectedHabitName].orEmpty(),
                    appCount = settings.habitAppAssociations[selectedHabitName].orEmpty().size,
                    onAdd = { name, urls -> viewModel.addHabitLinkAssociations(name, urls) },
                    onRemove = { name, url -> viewModel.removeHabitLinkAssociation(name, url) },
                    onMove = { name, from, to -> viewModel.moveHabitLinkAssociation(name, from, to) }
                )
            }
        },
        widgetTriggerHabits = settings.widgetTriggerHabits,
        // Missed reminder (edit panel) — a content slot like the link
        // association above, so EditModeControlBar gains one argument only.
        missedReminderContent = {
            if (selectedHabitName != null) {
                val isPillLog = selectedHabitName in settings.pillLogHabits
                MissedReminderSection(
                    habitName = selectedHabitName,
                    isPillLog = isPillLog,
                    days = settings.missedReminderDays[selectedHabitName],
                    pillDays = settings.pillMissedReminderDays[selectedHabitName].orEmpty(),
                    catalog = if (isPillLog) {
                        (com.example.tail.data.PillLogParser.DEFAULT_CATALOG.keys +
                            settings.pillCatalog.keys)
                            .filter { it !in com.example.tail.data.PillLogParser.LEGACY_REMOVED_CATALOG_KEYS }
                            .distinct()
                    } else emptyList(),
                    checkTime = settings.missedReminderTime,
                    onSetDays = { name, days -> viewModel.setMissedReminderDays(name, days) },
                    onSetPillDays = { name, pill, days ->
                        viewModel.setPillMissedReminderDays(name, pill, days)
                    },
                    onSetTime = { time -> viewModel.setMissedReminderTime(time) }
                )
                val pillCatalog = (com.example.tail.data.PillLogParser.DEFAULT_CATALOG.keys +
                    settings.pillCatalog.keys)
                    .filter { it !in com.example.tail.data.PillLogParser.LEGACY_REMOVED_CATALOG_KEYS }
                    .distinct()
                Spacer(modifier = Modifier.height(6.dp))
                DeadlineReminderSection(
                    habitName = selectedHabitName,
                    isPillLog = isPillLog,
                    time = settings.deadlineTimes[selectedHabitName],
                    pillTimes = settings.pillDeadlineTimes[selectedHabitName].orEmpty(),
                    catalog = if (isPillLog) pillCatalog else emptyList(),
                    onSetTime = { name, time -> viewModel.setDeadlineTime(name, time) },
                    onSetPillTime = { name, pill, time -> viewModel.setPillDeadlineTime(name, pill, time) }
                )
            }
        },
        widgetTriggerApps = settings.widgetTriggerApps,
        onToggleWidgetTrigger = { name -> viewModel.toggleWidgetTrigger(name) },
        onSetWidgetTriggerApp = onPickWidgetTriggerApp,
        widgetPersistentTimerHabits = settings.widgetPersistentTimerHabits,
        onTogglePersistentTimer = { name -> viewModel.toggleWidgetPersistentTimer(name) },
        // Auto Start toggle (Use Widget section) — a content slot like the
        // two above: EditBarHost is at the JVM method-size limit and cannot
        // take two more explicit arguments.
        autoStartContent = {
            if (selectedHabitName != null) {
                WidgetAutoStartToggle(
                    enabled = selectedHabitName in settings.widgetAutoStartHabits,
                    triggerPackage = settings.widgetTriggerApps[selectedHabitName],
                    onToggle = { viewModel.toggleWidgetAutoStart(selectedHabitName) }
                )
            }
        },
        bubbleFullScreenApps = settings.bubbleFullScreenApps,
        onToggleFullScreenMenu = { name, enabled ->
            viewModel.setBubbleFullScreenMenu(name, enabled)
        },
        bubbleMultiTimerApps = settings.bubbleMultiTimerApps,
        onToggleMultiTimer = { name, enabled ->
            viewModel.setBubbleMultiTimer(name, enabled)
        },
        hasUsageAccess = viewModel.hasUsageAccess(),
        onRequestUsageAccess = { viewModel.openUsageAccessSettings() },
        widgetTimerMinutesPrimary = settings.widgetTimerMinutesPrimary,
        onSetTimerPrimaryValue = { name, minutesPrimary ->
            viewModel.setWidgetTimerPrimaryValue(name, minutesPrimary)
        },
        habitTimerHabits = settings.habitTimerHabits,
        onToggleHabitStopwatch = { name -> viewModel.toggleHabitStopwatch(name) },
        habitCountdown = com.example.tail.ui.timer.HabitCountdownBinding(
            enabledHabits = settings.habitCountdownHabits,
            seconds = settings.habitCountdownSeconds,
            onToggle = { name -> viewModel.toggleHabitCountdown(name) },
            onSetLength = { name, seconds -> viewModel.setHabitCountdownLength(name, seconds) },
            alerts = settings.habitCountdownAlerts,
            mp3Uris = settings.habitCountdownMp3Uris,
            onSetAlert = { name, alert -> viewModel.setHabitCountdownAlert(name, alert) },
            onPickMp3 = { name, uri -> viewModel.setHabitCountdownMp3(name, uri) }
        ),
        minutesEnabled = selectedHabitName?.let {
            viewModel.isMinutesEnabled(it)
        } ?: false,
        minutesForcedByWidget = selectedHabitName?.let {
            viewModel.isMinutesForcedByWidget(it)
        } ?: false,
        onToggleMinutesEnabled = { name -> viewModel.toggleMinutesEnabled(name) },
        mediaHabits = settings.mediaHabits,
        mediaApps = settings.mediaApps,
        onToggleMedia = { name -> viewModel.toggleMediaHabit(name) },
        onSetMediaApp = onPickMediaApp,
        hasNotificationAccess = viewModel.hasNotificationListenerAccess(),
        onRequestNotificationAccess = { viewModel.openNotificationListenerSettings() },
        mediaTodayShows = viewModel.mediaTodayShows.collectAsState().value,
        onLoadMediaShows = { name -> viewModel.loadMediaTodayShows(name) },
        onRemoveMediaShow = { name, show -> viewModel.removeMediaShowFromToday(name, show) },
        onInvertHabit = { name -> viewModel.invertHabit(name) },
        onGetInvertPreview = { name -> viewModel.getInvertPreview(name) }
    )

    EditBarTextPopups(
        viewModel = viewModel,
        settings = settings,
        optionsEditorHabit = editors.optionsHabit,
        optionsEditorSingles = editors.optionsSingles,
        optionsEditorGroupings = editors.optionsGroupings,
        characteristicsEditorHabit = editors.characteristicsHabit,
        characteristicsEditorSingles = editors.characteristicsSingles,
        reloadOptionsEditor = { editors.reloadOptions(it) },
        onCloseOptionsEditor = { editors.optionsHabit = null },
        onCloseCharacteristicsEditor = { editors.characteristicsHabit = null }
    )
}

/**
 * State of the edit bar's two text-input editor popups (the options editor
 * and the characteristics editor), held in one object instead of five
 * `remember` blocks inside [EditBarHost] (2026-12-25): the next content
 * slot pushed that composable's body past the JVM's 64 KB method limit.
 *
 * Non-null `optionsHabit` / `characteristicsHabit` = that popup is open for
 * this habit. The options inventory holds the decomposed singles + groupings
 * with usage counts, reloaded after every rename/hide so the lists stay
 * accurate. Descriptions and hidden sets come live from settings (never
 * stale) where the popup reads them.
 */
private class TextEditorsState(private val viewModel: HabitViewModel) {
    var optionsHabit by mutableStateOf<String?>(null)
    var optionsSingles by mutableStateOf<List<Pair<String, Int>>>(emptyList())
    var optionsGroupings by mutableStateOf<List<Pair<String, Int>>>(emptyList())
    var characteristicsHabit by mutableStateOf<String?>(null)
    var characteristicsSingles by mutableStateOf<List<String>>(emptyList())

    fun editOptions(habitName: String) {
        optionsHabit = habitName
        reloadOptions(habitName)
    }

    fun reloadOptions(habitName: String) {
        viewModel.loadTextOptionInventory(habitName) { inventory ->
            optionsSingles = inventory.singles
            optionsGroupings = inventory.groupings
        }
    }

    fun editCharacteristics(habitName: String) {
        characteristicsHabit = habitName
        viewModel.loadTextOptionInventory(habitName) { inventory ->
            characteristicsSingles = inventory.singles.map { it.first }
        }
    }
}

/**
 * The edit bar's two text-input popups, split out of [EditBarHost] (2026-12-21):
 * the "Habit Timer" section's parameters pushed that composable's body past
 * the JVM's 64 KB method limit, so everything that is not the control bar
 * itself lives here.
 */
@Composable
private fun EditBarTextPopups(
    viewModel: HabitViewModel,
    settings: com.example.tail.data.AppSettings,
    optionsEditorHabit: String?,
    optionsEditorSingles: List<Pair<String, Int>>,
    optionsEditorGroupings: List<Pair<String, Int>>,
    characteristicsEditorHabit: String?,
    characteristicsEditorSingles: List<String>,
    reloadOptionsEditor: (String) -> Unit,
    onCloseOptionsEditor: () -> Unit,
    onCloseCharacteristicsEditor: () -> Unit
) {
    // ── Text-input options editor popup (large, retro-rename + descriptions) ──
    val editorHabit = optionsEditorHabit
    if (editorHabit != null) {
        TextInputOptionsEditorDialog(
            habitName = editorHabit,
            singles = optionsEditorSingles,
            groupings = optionsEditorGroupings,
            hiddenGroupings = settings.textInputHiddenGroupings[editorHabit]?.toList() ?: emptyList(),
            descriptions = settings.textInputOptionDescriptions[editorHabit] ?: emptyMap(),
            onRename = { oldText, newText ->
                viewModel.renameTextOption(editorHabit, oldText, newText) {
                    reloadOptionsEditor(editorHabit)
                }
            },
            onSetDescription = { optionText, description ->
                viewModel.setTextOptionDescription(editorHabit, optionText, description)
            },
            onGenerateDescription = { optionText, instruction, imageFile, onResult ->
                viewModel.generateOptionDescriptionFromCamera(
                    editorHabit, optionText, instruction, imageFile, onResult
                )
            },
            onHideGrouping = { grouping ->
                viewModel.hideTextOptionGrouping(editorHabit, grouping)
            },
            onUnhideGrouping = { grouping ->
                viewModel.unhideTextOptionGrouping(editorHabit, grouping)
            },
            onDismiss = onCloseOptionsEditor
        )
    }

    // ── Characteristics editor popup (definitions + per-option tagging) ──
    val charsHabit = characteristicsEditorHabit
    if (charsHabit != null) {
        TextInputCharacteristicsEditorDialog(
            habitName = charsHabit,
            initialCharacteristics = settings.textInputCharacteristics[charsHabit] ?: emptySet(),
            options = characteristicsEditorSingles,
            initialAssignments = settings.textInputOptionCharacteristics[charsHabit] ?: emptyMap(),
            onSaveDefinitions = { names -> viewModel.setTextInputCharacteristics(charsHabit, names) },
            onApplyAssignments = { assignments ->
                viewModel.applyTextOptionCharacteristics(charsHabit, assignments)
            },
            onDismiss = onCloseCharacteristicsEditor
        )
    }
}
