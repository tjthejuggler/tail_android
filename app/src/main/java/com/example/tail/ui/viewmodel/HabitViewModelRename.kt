package com.example.tail.ui.viewmodel

// Habit rename — persistence side. A rename is ONLY a name change: every
// store that is keyed by habit name is moved to the new name here. Split
// out of HabitViewModel.renameHabit (HabitViewModelScreens.kt) because that
// function sits close to the JVM's 64 KB method-size limit.
//
// Settings live in [com.example.tail.data.HabitRename.settings] (pure, unit
// tested); this file persists them and moves the internal stores.

import android.util.Log
import com.example.tail.data.SettingsRepository
import com.example.tail.data.AppSettings
import com.example.tail.data.AppHooks
import com.example.tail.data.PillDoseRepository
import com.example.tail.data.EpisodeDataRepository
import com.example.tail.data.TextInputRepository
import com.example.tail.data.suggest.SuggestionFeedback
import com.example.tail.notify.HabitAlarmReceiver
import com.example.tail.notify.HabitNotifier
import com.example.tail.widget.WidgetPreferences
import com.example.tail.widget.WidgetTimerStore
import kotlinx.coroutines.flow.first

private const val TAG = "HabitVM"

/** Persists every setting [com.example.tail.data.HabitRename.settings] touched. */
internal suspend fun saveRenamedSettings(repo: SettingsRepository, s: AppSettings) {
    // Layout
    repo.saveHabitOrder(s.habitOrder)
    repo.saveHabitScreens(s.habitScreens)
    repo.saveMapMainHabit(s.mapMainHabit)
    // Types & input modes
    repo.saveCustomInputHabits(s.customInputHabits)
    repo.saveTextInputHabits(s.textInputHabits)
    repo.saveTextInputOptionsHabits(s.textInputOptionsHabits)
    repo.saveTextInputCharacteristicsHabits(s.textInputCharacteristicsHabits)
    repo.saveTextInputCharacteristics(s.textInputCharacteristics)
    repo.saveTextInputOptionCharacteristics(s.textInputOptionCharacteristics)
    repo.saveSharableTextHabits(s.sharableTextHabits)
    repo.saveInuitTextHabits(s.inuitTextHabits)
    repo.saveComboInputHabits(s.comboInputHabits)
    repo.saveComboHabitMembers(s.comboHabitMembers)
    repo.saveDatedEntryHabits(s.datedEntryHabits)
    repo.saveSubtypedHabits(s.subtypedHabits)
    repo.saveSleepHabits(s.sleepHabits)
    repo.saveTimedHabits(s.timedHabits)
    repo.saveTimelessHabits(s.timelessHabits)
    repo.saveMealHabits(s.mealHabits)
    repo.saveWeightsHabits(s.weightsHabits)
    repo.saveCameraHabits(s.cameraHabits)
    repo.saveMediaHabits(s.mediaHabits)
    repo.saveBloodTestHabits(s.bloodTestHabits)
    repo.savePillLogHabits(s.pillLogHabits)
    repo.saveWaterHabits(s.waterHabits)
    repo.saveEpisodeHabits(s.episodeHabits)
    repo.saveSickEpisodeHabits(s.sickEpisodeHabits)
    repo.saveSecondaryValueHabits(s.secondaryValueHabits)
    repo.saveSecondaryValueFallbackHabits(s.secondaryValueFallbackHabits)
    repo.saveMinutesEnabledHabits(s.minutesEnabledHabits)
    repo.saveWidgetTimerMinutesPrimary(s.widgetTimerMinutesPrimary)
    repo.saveWidgetPersistentTimerHabits(s.widgetPersistentTimerHabits)
    repo.saveWidgetAutoStartHabits(s.widgetAutoStartHabits)
    repo.saveHabitTimerHabits(s.habitTimerHabits)
    repo.saveHabitCountdownHabits(s.habitCountdownHabits)
    repo.saveVoiceTriggerHabits(s.voiceTriggerHabits)
    repo.saveVoiceSubtypeHabits(s.voiceSubtypeHabits)
    repo.saveCustomPointRangesHabits(s.customPointRangesHabits)
    repo.saveMapStatsHabits(s.mapStatsHabits)
    repo.saveMapStatsShowTextHabits(s.mapStatsShowTextHabits)
    repo.saveMaxOneHabits(s.maxOneHabits)
    repo.saveInvertedBinaryHabits(s.invertedBinaryHabits)
    repo.saveNoPointsHabits(s.noPointsHabits)
    repo.saveDisabledHabits(s.disabledHabits)
    repo.saveRollForwardHabits(s.rollForwardHabits)
    repo.saveConditionalHabits(s.conditionalHabits)
    repo.saveConditionalFeedMaxOneHabits(s.conditionalFeedMaxOneHabits)
    repo.saveConditionalFeedPointsHabits(s.conditionalFeedPointsHabits)
    // Per-habit values
    repo.saveTextInputFileUris(s.textInputFileUris)
    repo.saveTextInputOptionDescriptions(s.textInputOptionDescriptions)
    repo.saveTextInputHiddenGroupings(s.textInputHiddenGroupings)
    repo.saveDatedEntryFileUris(s.datedEntryFileUris)
    repo.saveDatedEntryFileSizes(s.datedEntryFileSizes)
    repo.saveSubtypeDataFileUris(s.subtypeDataFileUris)
    repo.saveTimedDataFileUris(s.timedDataFileUris)
    repo.saveEpisodeFileUris(s.episodeFileUris)
    repo.saveHabitDividers(s.habitDividers)
    repo.saveHabitSubtypes(s.habitSubtypes)
    repo.saveSleepHabitVariants(s.sleepHabitVariants)
    repo.saveCustomInputAmounts(s.customInputAmounts)
    repo.saveCustomInputRecentAmounts(s.customInputRecentAmounts)
    repo.saveCustomPointRanges(s.customPointRanges)
    repo.saveVoiceTriggerWords(s.voiceTriggerWords)
    repo.saveVoiceTriggerIncrements(s.voiceTriggerIncrements)
    repo.saveHabitCountdownSeconds(s.habitCountdownSeconds)
    repo.saveHabitCountdownAlerts(s.habitCountdownAlerts)
    repo.saveHabitCountdownMp3Uris(s.habitCountdownMp3Uris)
    repo.saveMinutesPrimaryFallbacks(s.minutesPrimaryFallbacks)
    repo.saveWaterDailyGoals(s.waterDailyGoals)
    repo.saveRollForwardManualDates(s.rollForwardManualDates)
    repo.saveHabitNotes(s.habitNotes)
    repo.saveValueDisplayLabels(s.valueDisplayLabels)
    repo.saveGraphValueModeHabits(s.graphValueModeHabits)
    repo.saveGraphMetricSelection(s.graphMetricSelection)
    repo.saveGraphInterpolateZeroMetrics(s.graphInterpolateZeroMetrics)
    repo.saveWeightsRecentExercises(s.weightsRecentExercises)
    repo.saveWeightsExerciseDefaults(s.weightsExerciseDefaults)
    // Conditional links
    repo.saveConditionalLinkedHabits(s.conditionalLinkedHabits)
    repo.saveConditionalLinkValues(s.conditionalLinkValues)
    repo.saveConditionalLinkAmounts(s.conditionalLinkAmounts)
    repo.saveConditionalLinkFeedMinutes(s.conditionalLinkFeedMinutes)
    // Integrations & associations
    repo.saveGarminHabitLinks(s.garminHabitLinks)
    repo.saveChessComHabitLinks(s.chessComHabitLinks)
    repo.saveEnvironmentHabitMetrics(s.environmentHabitMetrics)
    repo.savePhoneUsageHabitMetrics(s.phoneUsageHabitMetrics)
    repo.saveGithubRepoUrls(s.githubRepoUrls)
    repo.saveGithubMetrics(s.githubMetrics)
    repo.saveBridgeMovieHabits(s.bridgeMovieHabits)
    repo.savePcWidgetHabits(s.pcWidgetHabits)
    repo.saveMediaHabits(s.mediaHabits)
    repo.saveMediaApps(s.mediaApps)
    repo.saveWidgetTriggerHabits(s.widgetTriggerHabits)
    repo.saveWidgetTriggerApps(s.widgetTriggerApps)
    repo.saveHabitAppAssociations(s.habitAppAssociations)
    repo.saveHabitLinkAssociations(s.habitLinkAssociations)
    repo.saveHabitLongPressActions(s.habitLongPressActions)
    repo.saveHabitLongPressUrls(s.habitLongPressUrls)
    repo.saveHabitLongPressUrlApps(s.habitLongPressUrlApps)
    // Appearance
    repo.saveHabitIcons(s.habitIcons)
    repo.saveHabitIconScales(s.habitIconScales)
    // Notifications
    repo.saveRecordNotifHabits(s.recordNotifHabits)
    repo.saveSuggestionExcludedHabits(s.suggestionExcludedHabits)
    repo.saveHabitScheduleTimes(s.habitScheduleTimes)
    repo.saveMissedReminderDays(s.missedReminderDays)
    repo.savePillMissedReminderDays(s.pillMissedReminderDays)
    repo.saveDeadlineTimes(s.deadlineTimes)
    repo.savePillDeadlineTimes(s.pillDeadlineTimes)
    // Visibility / sharing filters
    repo.saveLockWidgetExcludedHabits(s.lockWidgetExcludedHabits)
    repo.saveTimelineExcludedHabits(s.timelineExcludedHabits)
    repo.saveCompanionReadHabits(s.companionReadHabits)
}

/**
 * Moves every habit-keyed INTERNAL store to the new name, then re-points
 * the things derived from the name: the daily-ask alarm, the system
 * notifications of pending asks, and the home-screen widgets.
 *
 * Each store is independent and wrapped on its own: one failing store must
 * not leave the later ones (or the settings save before it) half-done.
 */
internal suspend fun HabitViewModel.renameHabitInStores(
    oldName: String,
    newName: String,
    newSettings: AppSettings
) {
    suspend fun step(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "renameHabit: moving $what failed (rename continues)", e)
        }
    }

    // Time stamps, amounts, subtype/timed/sleep/record sidecars
    step("timestamps") { timestampRepo.renameHabit(oldName, newName) }
    step("amount log") { amountLogRepo.renameHabit(oldName, newName) }
    step("subtype data") { subtypeDataRepo.renameHabit(oldName, newName) }
    step("timed data") { timedDataRepo.renameHabit(oldName, newName) }
    step("record tracking") { recordTrackingRepo.renameHabit(oldName, newName) }
    step("sleep data") { sleepDataRepo.renameHabit(oldName, newName) }

    // Weights: exercise names, per-set records, all-time records
    step("weights exercise names") {
        weightsExerciseRepo.renameHabit(oldName, newName)
        _weightsExerciseNames.value = weightsExerciseRepo.loadAll()
    }
    step("weights sets") {
        weightsSetsRepo.renameHabit(oldName, newName)
        _weightsSets.value = weightsSetsRepo.loadAll()
    }
    step("weights records") { weightsRecordsRepo.renameHabit(oldName, newName) }

    // Integration-backed stores keyed by habit name
    step("pill dose sidecar") {
        PillDoseRepository().renameHabit(context, oldName, newName)
    }
    step("episode store") { EpisodeDataRepository.renameHabit(context, oldName, newName) }
    step("text-log internal backups") {
        textInputRepo.renameInternalBackup(context, oldName, newName)
    }
    step("meal logs") { mealLogRepo.renameHabit(oldName, newName) }
    step("blood tests") { bloodTestRepo.renameHabit(oldName, newName) }
    step("vision memory") { visionMemoryRepo.renameHabit(oldName, newName) }
    step("github cache") {
        githubRepo.renameHabit(oldName, newName)
        _githubDailyCache = com.example.tail.data.HabitRename.key(_githubDailyCache, oldName, newName)
        _githubCommitMessages =
            com.example.tail.data.HabitRename.key(_githubCommitMessages, oldName, newName)
    }
    step("suggestion feedback") { SuggestionFeedback.renameHabit(context, oldName, newName) }

    // Widgets: live timers and per-widget ordering
    step("widget timers") { WidgetTimerStore.renameHabit(context, oldName, newName) }
    step("widget order") { WidgetPreferences.renameHabit(context, oldName, newName) }

    // Pending asks (daily asks, missed reminders): the store is the source
    // of truth, so the system notifications follow it.
    step("pending notifications") {
        val moved = notificationStore.renameHabit(oldName, newName)
        for ((oldId, newId) in moved) {
            HabitNotifier.cancelAsk(context, oldId)
            notificationStore.get(newId)?.let { HabitNotifier.postAsk(context, it) }
        }
    }

    // The daily-ask alarm carries the habit name as an intent extra.
    step("daily-ask alarm") {
        HabitAlarmReceiver.cancel(context, oldName)
        newSettings.habitScheduleTimes[newName]?.let { HabitAlarmReceiver.schedule(context, newName, it) }
    }

    // Every not-done-by-this-time reminder has its own named alarm. The
    // old-name alarms are left to lapse: if one fires, fire() finds the
    // target unconfigured and does nothing.
    step("deadline alarms") {
        com.example.tail.notify.DeadlineReminderNotifier.rescheduleAll(context, newSettings)
    }

    step("widgets") { AppHooks.refreshWidgets?.invoke(context) }
}
