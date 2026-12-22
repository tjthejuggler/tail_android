package com.example.tail.ui.viewmodel

// Split out of HabitViewModel.kt (2026-08-29) to keep individual
// Kotlin source files small enough for IR lowering on this machine.

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.tail.data.APP_LINK_PREFIX
import com.example.tail.data.AiIcon
import com.example.tail.data.AiIconGeneratorService
import com.example.tail.data.AiIconRepository
import com.example.tail.data.AppSettings
import com.example.tail.data.BridgeClient
import com.example.tail.data.movie.BridgeMovie
import com.example.tail.data.chess.ChessComRepository
import com.example.tail.data.chess.ChessComType
import com.example.tail.data.chess.DailyStatsMap
import com.example.tail.data.DatedEntryRepository
import com.example.tail.data.DayStats
import com.example.tail.data.GRAPH_METRIC_CALORIES
import com.example.tail.data.GRAPH_METRIC_CARBS
import com.example.tail.data.GRAPH_METRIC_FAT
import com.example.tail.data.GRAPH_METRIC_GITHUB_ADDITIONS
import com.example.tail.data.GRAPH_METRIC_GITHUB_COMMITS
import com.example.tail.data.GRAPH_METRIC_GITHUB_DELETIONS
import com.example.tail.data.GRAPH_METRIC_GITHUB_LINES
import com.example.tail.data.GRAPH_METRIC_IMDB
import com.example.tail.data.GRAPH_METRIC_JUGCOACH_CATCHES
import com.example.tail.data.GRAPH_METRIC_JUGCOACH_CATCHES_CATCH
import com.example.tail.data.GRAPH_METRIC_JUGCOACH_CATCHES_DROP
import com.example.tail.data.GRAPH_METRIC_JUGCOACH_TIME
import com.example.tail.data.GRAPH_METRIC_JUGCOACH_TIME_CATCH
import com.example.tail.data.GRAPH_METRIC_JUGCOACH_TIME_DROP
import com.example.tail.data.GRAPH_METRIC_MINUTES
import com.example.tail.data.GRAPH_METRIC_POINTS
import com.example.tail.data.GRAPH_METRIC_PROTEIN
import com.example.tail.data.GRAPH_METRIC_RUNTIME
import com.example.tail.data.GRAPH_METRIC_VALUE1
import com.example.tail.data.GRAPH_METRIC_VALUE2
import com.example.tail.data.GRAPH_METRIC_VALUE3
import com.example.tail.data.GRAPH_METRIC_WEIGHTS_FREE_REPS
import com.example.tail.data.GRAPH_METRIC_WEIGHTS_FREE_WEIGHT
import com.example.tail.data.GRAPH_METRIC_WEIGHTS_MACHINE_REPS
import com.example.tail.data.GRAPH_METRIC_WEIGHTS_MACHINE_WEIGHT
import com.example.tail.data.health.GarminRepository
import com.example.tail.data.health.GarminType
import com.example.tail.data.GitHubApiException
import com.example.tail.data.GitHubMetric
import com.example.tail.data.GitHubRateLimitException
import com.example.tail.data.GitHubRepository
import com.example.tail.data.GraphMetricOption
import com.example.tail.data.HABIT_ORDER
import com.example.tail.data.Habit
import com.example.tail.data.HabitIncrementBus
import com.example.tail.data.HabitNotification
import com.example.tail.data.HabitScreen
import com.example.tail.data.HabitSearchResult
import com.example.tail.data.HabitSearcher
import com.example.tail.data.HabitTimestampRepository
import com.example.tail.data.HabitsDatabase
import com.example.tail.data.RECORD_CHANNEL_TOTAL
import com.example.tail.data.RecordEntry
import com.example.tail.data.RecordFlashEvent
import com.example.tail.data.RecordTier
import com.example.tail.data.RecordTierBeat
import com.example.tail.data.recordMaxDayTotal
import com.example.tail.data.recordStoodDays
import com.example.tail.data.HabitsRepository
import com.example.tail.data.movie.ImdbRatingCache
import com.example.tail.data.health.ImportResult
import com.example.tail.data.location.LocationRepository
import com.example.tail.data.movie.MovieBridgeService
import com.example.tail.data.movie.MovieCacheStore
import com.example.tail.data.NotificationStore
import com.example.tail.data.movie.OmdbOutcome
import com.example.tail.data.movie.OmdbService
import com.example.tail.data.movie.ParsedTitle
import com.example.tail.data.PcEventQueueProcessor
import com.example.tail.data.SearchStateStore
import com.example.tail.data.SearchableHabitInfo
import com.example.tail.data.location.SecondaryLocation
import com.example.tail.data.SettingsRepository
import com.example.tail.data.SubtypeDataRepository
import com.example.tail.data.SubtypeTimedMigrator
import com.example.tail.data.TextInputRepository
import com.example.tail.data.TimedDataRepository
import com.example.tail.data.WallpaperMetric
import com.example.tail.data.WallpaperTarget
import com.example.tail.data.WEIGHT_UNIT_KG
import com.example.tail.data.WeightsDayValues
import com.example.tail.data.appLinkKey
import com.example.tail.data.appLinkPackageName
import com.example.tail.data.appPackageNameOf
import com.example.tail.data.applyDivider
import com.example.tail.data.backup.BackupManager
import com.example.tail.data.backup.BackupResult
import com.example.tail.data.backup.HabitRestorePreview
import com.example.tail.data.bridge.bridgeConnectionFrom
import com.example.tail.data.conditionalCappedFeedAmount
import com.example.tail.data.conditionalLinkStorageKey
import com.example.tail.data.conditionalSyncFeedAmount
import com.example.tail.data.dateString
import com.example.tail.data.effectiveConditionalLinkValueKey
import com.example.tail.data.effectiveMinutesEnabled
import com.example.tail.data.expandEntriesToCalendarDaysPublic
import com.example.tail.data.gramsToDisplayTenths
import com.example.tail.data.isAppLink
import com.example.tail.data.isInternalValueKey
import com.example.tail.data.isSecondaryValueKey
import com.example.tail.data.minutesHabitName
import com.example.tail.data.minutesKey
import com.example.tail.data.parseDate
import com.example.tail.data.positiveSyncDayDeltas
import com.example.tail.data.secondaryValue2Key
import com.example.tail.data.secondaryValueKey
import com.example.tail.data.secondaryValueSlotKey
import com.example.tail.ui.common.HabitsDataChangedBus
import com.example.tail.widget.ChessDeferredGameReconciler
import com.example.tail.widget.ChessReadinessLogStore
import com.example.tail.widget.HabitListWidgetProvider
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Persist-verify retry for setHabitCountForDate — mirrors incrementHabit's
// INCREMENT_PERSIST_* constants (HabitViewModelData.kt).
private const val TAG = "HabitVM"
private const val COUNT_SET_PERSIST_ATTEMPTS = 3
private const val COUNT_SET_PERSIST_BACKOFF_MS = 500L

/**
 * Translates a raw manual input value into the value that should be STORED for
 * [habitName]. For habits with custom point ranges enabled, the stored value is
 * the points tier (the index of the first range containing the raw value) — the
 * same contract used by [applyGarminData] and [recalculateHabitPointsForCustomRanges].
 * Returns null when the habit does not use custom point ranges.
 */
internal fun HabitViewModel.customRangePointsForInput(habitName: String, rawValue: Int): Int? {
    if (habitName !in _settings.value.customPointRangesHabits) return null
    val ranges = _settings.value.customPointRanges[habitName] ?: return null
    return com.example.tail.data.calculatePointsFromRanges(rawValue, ranges)
}

/**
 * Writes the RAW ("true") value of a custom-point-range habit into its
 * `secondary_value:<habitName>` slot on [dateStr], returning the updated DB.
 * The primary key keeps only the computed points tier; the true value is
 * preserved in the secondary slot (same storage contract as divide-by habits),
 * so toggling ranges off can always restore the original history.
 */
internal fun HabitViewModel.writeCustomRangeTrueValue(
    db: Map<String, Map<String, Int>>,
    habitName: String,
    dateStr: String,
    trueValue: Int
): Map<String, Map<String, Int>> {
    val secKey = com.example.tail.data.secondaryValueKey(habitName)
    val secEntries = db[secKey]?.toMutableMap() ?: mutableMapOf()
    secEntries[dateStr] = trueValue
    val updated = db.toMutableMap()
    updated[secKey] = secEntries.toSortedMap()
    return updated
}

/**
 * Sets the count for [habitName] on the currently selected date to an absolute [newCount].
 * [newCount] is the raw value to store. Clamps to >= 0. Persists to the DB file.
 * For habits with custom point ranges enabled, [newCount] is treated as the raw input
 * ("true value") and the calculated points tier is stored instead — matching the
 * Garmin-linked write path.
 */


/**
 * Sets the count for [habitName] on the currently selected date to an absolute [newCount].
 * [newCount] is the raw value to store. Clamps to >= 0. Persists to the DB file.
 * For habits with custom point ranges enabled, [newCount] is treated as the raw input
 * ("true value") and the calculated points tier is stored instead — matching the
 * Garmin-linked write path.
 */
fun HabitViewModel.setHabitCount(habitName: String, newCount: Int) {
    setHabitCountForDate(habitName, newCount, _selectedDate.value)
}

/**
 * Date-aware variant of [setHabitCount]: writes [date]'s count regardless of
 * which day is being viewed (the instant row flip only fires when [date] IS
 * the viewed day). Used by the timestamp editor's move-to-day action, which
 * adjusts BOTH the source and the destination day in one gesture.
 */
fun HabitViewModel.setHabitCountForDate(habitName: String, newCount: Int, date: LocalDate) {
    val uriString = _settings.value.fileUri
    if (uriString.isEmpty()) {
        _errorMessage.value = "No file selected. Please pick a file in Settings."
        return
    }
    val clamped = newCount.coerceAtLeast(0)
    val divider = _settings.value.habitDividers[habitName] ?: 1
    val rangePoints = customRangePointsForInput(habitName, clamped)
    val storedValue = rangePoints ?: clamped

    val affectsVisibleDate = date == _selectedDate.value

    // Step 1: instant targeted UI update (only when the edited day is visible)
    // Garmin-linked habits store BAKED points — show the stored value as-is.
    if (affectsVisibleDate) {
        val isGarmin = habitName in _settings.value.garminHabitLinks
        _habits.value = _habits.value.map { h ->
            if (h.name == habitName) h.copy(
                todayCount = rangePoints ?: if (isGarmin) {
                    clamped
                } else if (habitName in _settings.value.invertedBinaryHabits) {
                    com.example.tail.data.invertedBinaryPoints(clamped)
                } else applyDivider(clamped, divider),
                rawTodayCount = storedValue
            ) else h
        }
        // Keep per-screen cache in sync
        screenHabitCache[Pair(_activeScreenIndex.value, _selectedDate.value)] = _habits.value
    }

    // Step 2: update in-memory cache — compute delta from current stored value
    val dateStr = com.example.tail.data.dateString(date)
    val currentEntries = cachedPhoneDb[habitName] ?: emptyMap()
    val currentCount = currentEntries[dateStr] ?: 0
    val delta = storedValue - currentCount

    // For roll forward habits, find the next manually set date BEFORE applying the change
    val nextManualDate = if (habitName in _settings.value.rollForwardHabits && delta != 0) {
        val manualDates = _settings.value.rollForwardManualDates[habitName] ?: emptySet()
        manualDates.mapNotNull { dateStr ->
            com.example.tail.data.parseDate(dateStr)
        }.sorted()
        .firstOrNull { it > date }
    } else null

    var updatedDb = if (delta != 0) {
        habitsRepo.applyIncrementToDb(cachedPhoneDb, habitName, delta, date)
    } else {
        cachedPhoneDb
    }

    // Step 2.5: Track this date as manually set for roll forward habits
    if (habitName in _settings.value.rollForwardHabits && delta != 0) {
        val currentManualDates = _settings.value.rollForwardManualDates[habitName]?.toMutableSet() ?: mutableSetOf()
        currentManualDates.add(dateStr)
        val updatedManualDates = _settings.value.rollForwardManualDates.toMutableMap()
        updatedManualDates[habitName] = currentManualDates
        viewModelScope.launch {
            settingsRepo.saveRollForwardManualDates(updatedManualDates)
            _settings.value = _settings.value.copy(rollForwardManualDates = updatedManualDates)
        }
    }

    // Step 2.6: Roll forward logic - fill subsequent days for roll forward habits
    if (habitName in _settings.value.rollForwardHabits && delta != 0) {
        val habitEntries = updatedDb[habitName]?.toMutableMap() ?: mutableMapOf()
        val today = java.time.LocalDate.now()

        // Fill all dates from the edited date to nextManualDate (exclusive) or today (inclusive)
        var currentDate = date.plusDays(1)
        val endDate = nextManualDate?.minusDays(1) ?: today

        while (currentDate <= endDate) {
            val currentDateStr = com.example.tail.data.dateString(currentDate)
            habitEntries[currentDateStr] = storedValue
            currentDate = currentDate.plusDays(1)
        }

        // A roll-forward day with 0 points must carry no text: when the count
        // is zeroed, the rolled-forward text entries (noon keys) on the edited
        // day and every rolled day are removed (corruption guard).
        if (storedValue == 0 && habitName in _settings.value.textInputHabits) {
            val textUri = TextInputRepository.textUriOrNull(_settings.value.textInputFileUris[habitName])
            viewModelScope.launch {
                try {
                    val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                    val keys = mutableListOf<String>()
                    var d = date
                    while (!d.isAfter(endDate)) {
                        keys.add(java.time.LocalDateTime.of(d, java.time.LocalTime.NOON).format(fmt))
                        d = d.plusDays(1)
                    }
                    textInputRepo.deleteTextEntries(textUri, context, keys, habitName = habitName)
                } catch (e: Exception) {
                    _errorMessage.value = "Failed to clear rolled-forward text: ${e.message}"
                }
            }
        }

        // Update the database with the filled entries
        updatedDb = updatedDb.toMutableMap()
        updatedDb[habitName] = habitEntries
    }

    // Custom point ranges: also persist the RAW input as the day's true value
    // in the secondary slot (the points tier stays in the primary key).
    updatedDb = if (rangePoints != null) {
        writeCustomRangeTrueValue(updatedDb, habitName, dateStr, clamped)
    } else updatedDb

    cachedPhoneDb = updatedDb

    // Persist direction for verification (mirrors incrementHabit): after a
    // verified write, a CONCURRENT legitimate change in our own direction
    // (e.g. an external increment landing between write and re-read) must
    // not fail the check and trigger a clobbering retry.
    val directionUp = storedValue >= currentCount

    // Step 3: full rebuild + VERIFIED disk write in background. A plain
    // fire-and-forget persist (the old code) could fail silently — a busy
    // SAF provider can swallow a write without throwing — leaving the cache
    // and UI at the new value while the file kept the old one. Every later
    // increment then computed from the stale cache: the "habit fails to
    // increment / amount not saved" reports.
    viewModelScope.launch {
        rebuildHabitList()
        val uri = Uri.parse(uriString)
        var persisted = false
        var lastPersistError: Throwable? = null
        for (attempt in 1..COUNT_SET_PERSIST_ATTEMPTS) {
            // LOST-TAP FIX: retries merge the edit snapshot into the CURRENT
            // cache (pointwise max, but our edited habit taken WHOLESALE so a
            // legitimate lower set-value isn't maxed back up) instead of
            // re-persisting the frozen edit-time state, which clobbered
            // sibling rapid taps on disk (see incrementHabit Step-3 fix).
            val dbToWrite = if (attempt == 1) updatedDb
                else mergeIncrementSnapshots(updatedDb, cachedPhoneDb, forceHabits = setOf(habitName))
            try {
                var landed = false
                habitsRepo.withFileLock {
                    habitsRepo.persistDatabase(uri, context, dbToWrite)
                    val reread = habitsRepo.loadDatabase(uri, context)
                    val rereadVal = reread[habitName]?.get(dateStr)
                    landed = if (directionUp) (rereadVal ?: 0) >= storedValue
                             else (rereadVal ?: Int.MAX_VALUE) <= storedValue
                    // Custom-range habits: the raw true value lives in the
                    // secondary slot — verify it landed too.
                    if (landed && rangePoints != null) {
                        landed = reread[secondaryValueKey(habitName)]?.get(dateStr) == clamped
                    }
                }
                if (landed) {
                    persisted = true
                    break
                }
                Log.e(TAG, "Count-set verify failed (attempt $attempt) for '$habitName' — write did not land")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastPersistError = e
                Log.e(TAG, "Failed to persist count for '$habitName' (attempt $attempt): ${e.message}", e)
            }
            if (attempt < COUNT_SET_PERSIST_ATTEMPTS) {
                delay(COUNT_SET_PERSIST_BACKOFF_MS shl (attempt - 1))
            }
        }
        if (!persisted) {
            _errorMessage.value =
                "Failed to save count for '$habitName'" +
                    (lastPersistError?.message?.let { ": $it" } ?: " — write did not land")
            // Resync the optimistic cache with the file and rebuild so the
            // UI shows the disk truth — a stale-high cache would make every
            // later increment bail out early ("does not increment").
            try {
                cachedPhoneDb = habitsRepo.loadDatabase(uri, context)
                dbEpoch++
            } catch (e2: Exception) {
                Log.w(TAG, "Cache resync after failed count-set persist failed too: ${e2.message}")
            }
            rebuildHabitList()
            return@launch
        }
        HabitsDataChangedBus.emit()
    }
}

/**
 * Returns the SECONDARY value (e.g. timer minutes, stored under
 * `secondary_value:<habitName>`) for [habitName] on the currently
 * selected date. Returns 0 if the habit has no secondary value.
 */


/**
 * Returns the SECONDARY value (e.g. timer minutes, stored under
 * `secondary_value:<habitName>`) for [habitName] on the currently
 * selected date. Returns 0 if the habit has no secondary value.
 */
fun HabitViewModel.getSecondaryTodayCount(habitName: String): Int {
    val dateStr = com.example.tail.data.dateString(_selectedDate.value)
    return cachedPhoneDb[com.example.tail.data.secondaryValueKey(habitName)]?.get(dateStr) ?: 0
}

/**
 * Sets the SECONDARY value (e.g. timer minutes, stored under
 * `secondary_value:<habitName>`) for [habitName] on the currently
 * selected date to an absolute [newCount]. Clamps to >= 0 and persists
 * to the DB file. Used by the edit-mode value picker for timer habits.
 */


/**
 * Sets the SECONDARY value (e.g. timer minutes, stored under
 * `secondary_value:<habitName>`) for [habitName] on the currently
 * selected date to an absolute [newCount]. Clamps to >= 0 and persists
 * to the DB file. Used by the edit-mode value picker for timer habits.
 */
fun HabitViewModel.setHabitSecondaryCount(habitName: String, newCount: Int) {
    val uriString = _settings.value.fileUri
    if (uriString.isEmpty()) {
        _errorMessage.value = "No file selected. Please pick a file in Settings."
        return
    }
    val clamped = newCount.coerceAtLeast(0)
    val secKey = com.example.tail.data.secondaryValueKey(habitName)
    val dateStr = com.example.tail.data.dateString(_selectedDate.value)

    // Step 1: instant in-memory cache update
    val secEntries = cachedPhoneDb[secKey]?.toMutableMap() ?: mutableMapOf()
    secEntries[dateStr] = clamped
    val updatedDb = cachedPhoneDb.toMutableMap()
    updatedDb[secKey] = secEntries.toSortedMap()
    cachedPhoneDb = updatedDb

    // Step 2: rebuild (minutes drive points for minutes-primary habits)
    // + disk write in background
    viewModelScope.launch {
        rebuildHabitList()
        try {
            habitsRepo.persistDatabase(Uri.parse(uriString), context, updatedDb)
            HabitsDataChangedBus.emit()
        } catch (e: Exception) {
            _errorMessage.value = "Failed to save: ${e.message}"
        }
    }
}

/**
 * Sets the count for [habitName] on the currently selected date to an absolute [newCount]
 * with roll forward to a specified end date.
 * This is used when the user confirms the roll forward dialog for count changes.
 */


/**
 * Sets the count for [habitName] on the currently selected date to an absolute [newCount]
 * with roll forward to a specified end date.
 * This is used when the user confirms the roll forward dialog for count changes.
 */
fun HabitViewModel.setHabitCountWithRollForward(
    habitName: String,
    newCount: Int,
    customEndDate: LocalDate,
    onComplete: () -> Unit = {}
) {
    val uriString = _settings.value.fileUri
    if (uriString.isEmpty()) {
        _errorMessage.value = "No file selected. Please pick a file in Settings."
        onComplete()
        return
    }
    val clamped = newCount.coerceAtLeast(0)
    val divider = _settings.value.habitDividers[habitName] ?: 1
    val rangePoints = customRangePointsForInput(habitName, clamped)
    val storedValue = rangePoints ?: clamped

    // Step 1: instant targeted UI update
    // Garmin-linked habits store BAKED points — show the stored value as-is.
    val isGarmin = habitName in _settings.value.garminHabitLinks
    _habits.value = _habits.value.map { h ->
        if (h.name == habitName) h.copy(
            todayCount = rangePoints ?: if (isGarmin) {
                clamped
            } else if (habitName in _settings.value.invertedBinaryHabits) {
                com.example.tail.data.invertedBinaryPoints(clamped)
            } else applyDivider(clamped, divider),
            rawTodayCount = storedValue
        ) else h
    }
    // Keep per-screen cache in sync
    screenHabitCache[Pair(_activeScreenIndex.value, _selectedDate.value)] = _habits.value

    // Step 2: update in-memory cache — compute delta from current stored value
    val dateStr = com.example.tail.data.dateString(_selectedDate.value)
    val currentEntries = cachedPhoneDb[habitName] ?: emptyMap()
    val currentCount = currentEntries[dateStr] ?: 0
    val delta = storedValue - currentCount
    
    var updatedDb = if (delta != 0) {
        habitsRepo.applyIncrementToDb(cachedPhoneDb, habitName, delta, _selectedDate.value)
    } else {
        cachedPhoneDb
    }
    
    // Step 2.5: Track this date as manually set for roll forward habits
    if (habitName in _settings.value.rollForwardHabits && delta != 0) {
        val currentManualDates = _settings.value.rollForwardManualDates[habitName]?.toMutableSet() ?: mutableSetOf()
        currentManualDates.add(dateStr)
        val updatedManualDates = _settings.value.rollForwardManualDates.toMutableMap()
        updatedManualDates[habitName] = currentManualDates
        viewModelScope.launch {
            settingsRepo.saveRollForwardManualDates(updatedManualDates)
            _settings.value = _settings.value.copy(rollForwardManualDates = updatedManualDates)
        }
    }

    // Step 2.6: Roll forward logic - fill subsequent days for roll forward habits
    if (habitName in _settings.value.rollForwardHabits && delta != 0) {
        val habitEntries = updatedDb[habitName]?.toMutableMap() ?: mutableMapOf()
        val selectedDate = _selectedDate.value
        
        // Fill all dates from selectedDate+1 to customEndDate (inclusive)
        var currentDate = selectedDate.plusDays(1)
        val endDate = customEndDate
        
        while (currentDate <= endDate) {
            val currentDateStr = com.example.tail.data.dateString(currentDate)
            habitEntries[currentDateStr] = storedValue
            currentDate = currentDate.plusDays(1)
        }
        
        // A roll-forward day with 0 points must carry no text: when the count
        // is rolled down to 0, the rolled-forward text entries (noon keys) on
        // the selected day and every rolled day are removed (corruption guard —
        // the "points 1→0 but text kept rolling forward" bug).
        if (storedValue == 0 && habitName in _settings.value.textInputHabits) {
            val textUri = TextInputRepository.textUriOrNull(_settings.value.textInputFileUris[habitName])
            viewModelScope.launch {
                try {
                    val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                    val keys = mutableListOf<String>()
                    var d = selectedDate
                    while (!d.isAfter(customEndDate)) {
                        keys.add(java.time.LocalDateTime.of(d, java.time.LocalTime.NOON).format(fmt))
                        d = d.plusDays(1)
                    }
                    textInputRepo.deleteTextEntries(textUri, context, keys, habitName = habitName)
                } catch (e: Exception) {
                    _errorMessage.value = "Failed to clear rolled-forward text: ${e.message}"
                }
            }
        }

        // Update the database with the filled entries
        updatedDb = updatedDb.toMutableMap()
        updatedDb[habitName] = habitEntries
    }
    
    // Custom point ranges: also persist the RAW input as the day's true value
    // in the secondary slot (the points tier stays in the primary key).
    updatedDb = if (rangePoints != null) {
        writeCustomRangeTrueValue(updatedDb, habitName, dateStr, clamped)
    } else updatedDb

    cachedPhoneDb = updatedDb

    // Step 3: full rebuild + disk write in background
    viewModelScope.launch {
        rebuildHabitList()
        try {
            val uri = Uri.parse(uriString)
            habitsRepo.persistDatabase(uri, context, updatedDb)
            HabitsDataChangedBus.emit()
        } catch (e: Exception) {
            _errorMessage.value = "Failed to save: ${e.message}"
        }
        onComplete()
    }
}

/**
 * Toggles the "1 max" cap on/off for [habitName].
 * When enabled, the habit's daily count can never exceed 1 (binary done/not-done).
 */


/**
 * Toggles the "1 max" cap on/off for [habitName].
 * When enabled, the habit's daily count can never exceed 1 (binary done/not-done).
 */
fun HabitViewModel.toggleMaxOne(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.maxOneHabits.toMutableSet()
        val wasMaxOne = habitName in current
        if (habitName in current) current.remove(habitName) else current.add(habitName)
        settingsRepo.saveMaxOneHabits(current)
        // Enabling max-1 turns minutes OFF: a binary done/not-done habit
        // has no duration, so the minutes slot, minutes-primary role and
        // a minutes-sourced points fallback all stop making sense.
        var newSettings = _settings.value.copy(maxOneHabits = current)
        if (!wasMaxOne && habitName in current) {
            var primary = newSettings.widgetTimerMinutesPrimary
            var fallback = newSettings.secondaryValueFallbackHabits
            var minutes = newSettings.minutesEnabledHabits
            if (habitName in primary) primary = primary - habitName
            if (habitName in minutes) minutes = minutes - habitName
            // Only drop the fallback flag when its source is the minutes
            // slot (a legacy secondary_value: fallback keeps working).
            val legacyFallbackSource = habitName in newSettings.secondaryValueHabits ||
                !cachedPhoneDb[secondaryValueKey(habitName)].isNullOrEmpty()
            if (habitName in fallback && !legacyFallbackSource) fallback = fallback - habitName
            if (primary != newSettings.widgetTimerMinutesPrimary) {
                settingsRepo.saveWidgetTimerMinutesPrimary(primary)
            }
            if (fallback != newSettings.secondaryValueFallbackHabits) {
                settingsRepo.saveSecondaryValueFallbackHabits(fallback)
            }
            if (minutes != newSettings.minutesEnabledHabits) {
                settingsRepo.saveMinutesEnabledHabits(minutes)
            }
            newSettings = newSettings.copy(
                widgetTimerMinutesPrimary = primary,
                secondaryValueFallbackHabits = fallback,
                minutesEnabledHabits = minutes
            )
        }
        _settings.value = newSettings
    }
}

/**
 * Toggles the "inverted binary" type on/off for [habitName].
 * When enabled, points and streaks are inverted: a day with no taps earns
 * 1 point and extends the streak; a day with one or more taps earns 0
 * points and breaks the streak (antistreak).
 */


/**
 * Toggles the "inverted binary" type on/off for [habitName].
 * When enabled, points and streaks are inverted: a day with no taps earns
 * 1 point and extends the streak; a day with one or more taps earns 0
 * points and breaks the streak (antistreak).
 */
fun HabitViewModel.toggleInvertedBinary(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.invertedBinaryHabits.toMutableSet()
        if (habitName in current) current.remove(habitName) else current.add(habitName)
        settingsRepo.saveInvertedBinaryHabits(current)
        _settings.value = _settings.value.copy(invertedBinaryHabits = current)
        // Rebuild so streaks/points immediately reflect the new semantics
        rebuildHabitList()
        // The PC widget config carries the inverted_binary flag — refresh
        // it when a PC-widget habit's type changes.
        if (habitName in _settings.value.pcWidgetHabits) {
            pushPcWidgetConfig()
        }
    }
}

/**
 * Returns the number of historical days for [habitName] whose stored count exceeds 1
 * — i.e. the days that would be capped if "1 max" were applied retroactively.
 * Used to preview the impact before committing.
 */


/**
 * Returns the number of historical days for [habitName] whose stored count exceeds 1
 * — i.e. the days that would be capped if "1 max" were applied retroactively.
 * Used to preview the impact before committing.
 */
fun HabitViewModel.previewMaxOneAffectedDays(habitName: String): Int {
    val entries = cachedPhoneDb[habitName] ?: return 0
    return entries.values.count { it > 1 }
}

/**
 * Caps every historical entry for [habitName] to a maximum of 1.
 * Called after enabling "1 max" when the user chooses to update past totals.
 * Days already at 0 or 1 are left untouched; only counts > 1 are reduced.
 */


/**
 * Caps every historical entry for [habitName] to a maximum of 1.
 * Called after enabling "1 max" when the user chooses to update past totals.
 * Days already at 0 or 1 are left untouched; only counts > 1 are reduced.
 */
fun HabitViewModel.applyMaxOneToHistory(habitName: String) {
    val uri = _settings.value.fileUri
    if (uri.isEmpty()) return
    viewModelScope.launch {
        val loadResult = habitsRepo.loadDatabaseResult(
            android.net.Uri.parse(uri),
            context
        )
        if (loadResult !is com.example.tail.data.HabitsLoadResult.Success) return@launch

        val db = loadResult.db.toMutableMap()
        val habitEntries = db[habitName]?.toMutableMap() ?: return@launch

        var changed = false
        for ((dateStr, rawCount) in habitEntries) {
            if (rawCount > 1) {
                habitEntries[dateStr] = 1
                changed = true
            }
        }
        if (!changed) return@launch

        db[habitName] = habitEntries.toSortedMap()

        habitsRepo.saveDatabase(
            android.net.Uri.parse(uri),
            context,
            db
        )

        cachedPhoneDb = db
        rebuildHabitList()
    }
}

/**
 * Returns the number of past days for [habitName] whose stored count is lower
 * than the number of recorded timestamps for that day — i.e. days that were
 * capped by "1 max" but whose true increment count is preserved in the
 * timestamp log. Used to preview the restoration impact before committing.
 */


/**
 * Returns the number of past days for [habitName] whose stored count is lower
 * than the number of recorded timestamps for that day — i.e. days that were
 * capped by "1 max" but whose true increment count is preserved in the
 * timestamp log. Used to preview the restoration impact before committing.
 */
fun HabitViewModel.previewMaxOneRestorableDays(habitName: String): Int {
    val entries = cachedPhoneDb[habitName] ?: return 0
    val tsCounts = timestampRepo.getTimestampCountsForHabitSync(habitName)
    var count = 0
    for ((dateStr, rawCount) in entries) {
        val tsCount = tsCounts[dateStr] ?: 0
        if (tsCount > rawCount) count++
    }
    return count
}

/**
 * Restores the true increment count for every past day of [habitName] using
 * the recorded timestamps. Called after disabling "1 max" when the user
 * chooses to make past entries count fully toward totals again.
 *
 * Only days where the timestamp count exceeds the current (capped) stored
 * count are updated; all other days are left untouched.
 */


/**
 * Restores the true increment count for every past day of [habitName] using
 * the recorded timestamps. Called after disabling "1 max" when the user
 * chooses to make past entries count fully toward totals again.
 *
 * Only days where the timestamp count exceeds the current (capped) stored
 * count are updated; all other days are left untouched.
 */
fun HabitViewModel.restoreMaxOneFromTimestamps(habitName: String) {
    val uri = _settings.value.fileUri
    if (uri.isEmpty()) return
    viewModelScope.launch {
        val loadResult = habitsRepo.loadDatabaseResult(
            android.net.Uri.parse(uri),
            context
        )
        if (loadResult !is com.example.tail.data.HabitsLoadResult.Success) return@launch

        val db = loadResult.db.toMutableMap()
        val habitEntries = db[habitName]?.toMutableMap() ?: return@launch

        val tsCounts = timestampRepo.getTimestampCountsForHabitSync(habitName)

        var changed = false
        for ((dateStr, rawCount) in habitEntries) {
            val tsCount = tsCounts[dateStr] ?: 0
            if (tsCount > rawCount) {
                habitEntries[dateStr] = tsCount
                changed = true
            }
        }
        if (!changed) return@launch

        db[habitName] = habitEntries.toSortedMap()

        habitsRepo.saveDatabase(
            android.net.Uri.parse(uri),
            context,
            db
        )

        cachedPhoneDb = db
        rebuildHabitList()
    }
}


fun HabitViewModel.toggleCustomInput(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.customInputHabits.toMutableSet()
        if (habitName in current) current.remove(habitName) else current.add(habitName)
        settingsRepo.saveCustomInputHabits(current)
        _habits.value = _habits.value.map { habit ->
            habit.copy(useCustomInput = habit.name in current)
        }
    }
}

/**
 * Timer-session dialog submission (the "minutes + end time" review popup
 * every timer habit uses): records ONE session of [minutes] ending at
 * [endTime] ("HH:mm:ss") on [date] — the currently VIEWED day, today
 * included. One submission = one session:
 *
 *  - +1 on the habit's own count (the session/fallback value),
 *  - +N on the first-class `minutes:<habit>` slot,
 *  - the stamp at [endTime] annotated with its minutes (timestamp editor /
 *    daily schedule show them),
 *
 * exactly the layout the bubble-timer stop and combo-input paths persist.
 * Feeds and every other increment side effect come from the regular
 * [incrementHabit] pipeline; the minutes slot rides in the SAME atomic
 * snapshot write (the weights-entry pattern — see [incrementCustomAmount]).
 */
fun HabitViewModel.saveTimerSession(
    habitName: String,
    minutes: Int,
    endTime: String,
    date: LocalDate = _selectedDate.value
) {
    if (minutes <= 0) return
    val uriString = _settings.value.fileUri
    if (uriString.isEmpty()) {
        _errorMessage.value = "No file selected. Please pick a file in Settings."
        return
    }

    val dateStr = dateString(date)

    // Minutes-slot write FIRST (the weights-entry pattern): incrementHabit
    // snapshots cachedPhoneDb and persists that snapshot, so the slot must
    // already be in it for the single atomic write to carry both.
    val countBefore = cachedPhoneDb[habitName]?.get(dateStr) ?: 0
    cachedPhoneDb = habitsRepo.applyIncrementToDb(
        cachedPhoneDb, minutesKey(habitName), minutes, date
    )

    // One submission = one session of N minutes, stamped at the END time
    // (past days get the exact stamp too — it is the session's record).
    incrementHabit(
        habitName, 1,
        recordTimestamp = true,
        date = date,
        stampTime = endTime
    )

    // incrementHabit early-returns WITHOUT persisting when the session count
    // cannot change (max-1 already at 1, unchanged point tier) — persist the
    // minutes slot ourselves in that case so it is not lost.
    val countAfter = cachedPhoneDb[habitName]?.get(dateStr) ?: 0
    if (countAfter == countBefore) {
        viewModelScope.launch {
            rebuildHabitList()
            try {
                habitsRepo.persistDatabase(Uri.parse(uriString), context, cachedPhoneDb)
                HabitsDataChangedBus.emit()
            } catch (e: Exception) {
                _errorMessage.value = "Failed to save minutes for '$habitName': ${e.message}"
            }
        }
    }

    // Annotate the session's stamp with its minutes (timestamp editor shows
    // per-entry minutes for minutes-primary habits).
    viewModelScope.launch {
        try {
            timestampRepo.addMinutesAtTime(habitName, date, endTime, minutes)
        } catch (e: Exception) {
            Log.w("TimerSession", "Failed to annotate minutes at time for '$habitName': ${e.message}")
        }
    }
}

/**
 * Custom-input dialog submission. For ordinary habits the entered amount is
 * the increment on the habit's own count (the previous behaviour).
 *
 * MINUTES-PRIMARY habits ([AppSettings.widgetTimerMinutesPrimary] — the
 * "Primary value: Minutes" setting): the entered amount is MINUTES, not
 * points. The submission mirrors one manual timer session of N minutes:
 * +1 on the habit's own count (the session/fallback value, timestamped),
 * +N on the first-class `minutes:<habit>` slot, and the stamp annotated
 * with its minutes so the timestamp editor shows "N" for the entry — the
 * exact layout the bubble timer / combo-input paths persist.
 */
fun HabitViewModel.incrementCustomAmount(
    habitName: String,
    amount: Int,
    recordTimestamp: Boolean = true
) {
    if (amount <= 0) return
    if (habitName !in _settings.value.widgetTimerMinutesPrimary) {
        incrementHabit(habitName, amount, recordTimestamp = recordTimestamp)
        return
    }

    val uriString = _settings.value.fileUri
    if (uriString.isEmpty()) {
        _errorMessage.value = "No file selected. Please pick a file in Settings."
        return
    }
    val date = _selectedDate.value
    val dateStr = dateString(date)

    // Minutes-slot write FIRST (the weights-entry pattern): incrementHabit
    // snapshots cachedPhoneDb and persists that snapshot, so the slot must
    // already be in it for the single atomic write to carry both.
    val countBefore = cachedPhoneDb[habitName]?.get(dateStr) ?: 0
    cachedPhoneDb = habitsRepo.applyIncrementToDb(
        cachedPhoneDb, minutesKey(habitName), amount, date
    )

    // One submission = one session of N minutes. A shared stamp time keeps
    // the timestamp store and the per-timestamp minutes annotation aligned.
    val stamp = if (recordTimestamp && date == LocalDate.now() &&
        habitName !in _settings.value.timelessHabits
    ) {
        com.example.tail.data.HabitTimestampRepository.nowTime()
    } else null
    incrementHabit(
        habitName, 1,
        recordTimestamp = recordTimestamp,
        date = date,
        stampTime = stamp
    )

    // incrementHabit early-returns WITHOUT persisting when the session count
    // cannot change (max-1 already at 1, unchanged point tier) — persist the
    // minutes slot ourselves in that case so it is not lost.
    val countAfter = cachedPhoneDb[habitName]?.get(dateStr) ?: 0
    if (countAfter == countBefore) {
        viewModelScope.launch {
            rebuildHabitList()
            try {
                habitsRepo.persistDatabase(Uri.parse(uriString), context, cachedPhoneDb)
                HabitsDataChangedBus.emit()
            } catch (e: Exception) {
                _errorMessage.value = "Failed to save minutes for '$habitName': ${e.message}"
            }
        }
    }

    // Annotate the session's stamp with its minutes (timestamp editor shows
    // per-entry minutes for minutes-primary habits). Skipped when no stamp
    // was recorded (past-day view / timeless).
    if (stamp != null) {
        viewModelScope.launch {
            try {
                timestampRepo.addMinutesAtTime(habitName, date, stamp, amount)
            } catch (e: Exception) {
                Log.w("CustomInput", "Failed to annotate minutes at time for '$habitName': ${e.message}")
            }
        }
    }
}

/**
 * Saves a custom list of quick-increment button amounts for [habitName].
 * Pass an empty list to revert to the default amounts.
 */


/**
 * Saves a custom list of quick-increment button amounts for [habitName].
 * Pass an empty list to revert to the default amounts.
 */
fun HabitViewModel.setCustomInputAmounts(habitName: String, amounts: List<Int>) {
    viewModelScope.launch {
        val current = _settings.value.customInputAmounts.toMutableMap()
        if (amounts.isEmpty()) {
            current.remove(habitName)
        } else {
            current[habitName] = amounts
        }
        settingsRepo.saveCustomInputAmounts(current)
        _settings.value = _settings.value.copy(customInputAmounts = current)
    }
}

/**
 * Records [amount] as the most recently used increment for [habitName].
 * Keeps up to 3 unique recent amounts, most recent first.
 */


/**
 * Records [amount] as the most recently used increment for [habitName].
 * Keeps up to 3 unique recent amounts, most recent first.
 */
fun HabitViewModel.recordRecentIncrementAmount(
    habitName: String,
    amount: Int,
    /** True when the increment was stamped "now" (today) — also feeds the exact amount log. */
    recordExact: Boolean = true
) {
    viewModelScope.launch {
        if (recordExact) amountLogRepo.record(habitName, amount)
        val current = _settings.value.customInputRecentAmounts.toMutableMap()
        val existing = current[habitName]?.toMutableList() ?: mutableListOf()
        existing.remove(amount)          // remove duplicate if present
        existing.add(0, amount)          // prepend as most recent
        if (existing.size > 3) existing.subList(3, existing.size).clear()
        current[habitName] = existing
        settingsRepo.saveCustomInputRecentAmounts(current)
        _settings.value = _settings.value.copy(customInputRecentAmounts = current)
    }
}

/**
 * Sets (or clears) the divider for [habitName].
 * [divisor] must be >= 2 to enable division; pass 1 (or 0) to disable.
 * When changed, the habit list is rebuilt so the displayed count updates immediately.
 */


/**
 * Sets (or clears) the divider for [habitName].
 * [divisor] must be >= 2 to enable division; pass 1 (or 0) to disable.
 * When changed, the habit list is rebuilt so the displayed count updates immediately.
 *
 * Garmin-linked habits: the divider is baked into the stored points at sync
 * time, so changing it does NOT retroactively change history. When [divisor]
 * actually differs from the previous value AND the habit is Garmin-linked,
 * [onGarminHistoryPrompt] fires so the UI can ask the user whether to
 * recalculate all historical points from the cached Garmin data.
 */
fun HabitViewModel.setHabitDivider(
    habitName: String,
    divisor: Int,
    onGarminHistoryPrompt: (() -> Unit)? = null
) {
    viewModelScope.launch {
        val s = _settings.value
        val previousDivisor = s.habitDividers[habitName] ?: 1
        val current = s.habitDividers.toMutableMap()
        if (divisor <= 1) {
            current.remove(habitName)
        } else {
            current[habitName] = divisor
        }
        settingsRepo.saveHabitDividers(current)
        _settings.value = s.copy(habitDividers = current)
        rebuildHabitList()
        // The PC widget config carries the divider — refresh it when a
        // PC-widget habit's divider changes, or the PC keeps scoring with
        // the stale one (raw minutes shown as points).
        if (habitName in _settings.value.pcWidgetHabits) {
            pushPcWidgetConfig()
        }
        // Divider actually changed on a Garmin-linked habit → offer the
        // retroactive history recalculation (the prompt itself lives in the
        // edit bar UI; the recalc runs in reapplyGarminHistoryForHabit).
        if (divisor != previousDivisor &&
            habitName in _settings.value.garminHabitLinks &&
            onGarminHistoryPrompt != null
        ) {
            onGarminHistoryPrompt()
        }
    }
}


/**
 * Toggles the "conditional" type on/off for [habitName].
 * When enabled, tapping this habit also auto-increments all habits in its linked set.
 * When disabled, the linked set is removed as well — otherwise the orphaned entry
 * keeps showing up as a phantom "Fed by" source on the habits it used to link to.
 */
fun HabitViewModel.toggleConditional(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.conditionalHabits.toMutableSet()
        val links = _settings.value.conditionalLinkedHabits.toMutableMap()
        val values = _settings.value.conditionalLinkValues.toMutableMap()
        val amounts = _settings.value.conditionalLinkAmounts.toMutableMap()
        val feedMaxOne = _settings.value.conditionalFeedMaxOneHabits.toMutableSet()
        val feedPoints = _settings.value.conditionalFeedPointsHabits.toMutableSet()
        var linksChanged = false
        if (habitName in current) {
            current.remove(habitName)
            if (links.remove(habitName) != null) linksChanged = true
            if (values.remove(habitName) != null) linksChanged = true
            if (amounts.remove(habitName) != null) linksChanged = true
            if (feedMaxOne.remove(habitName)) linksChanged = true
            if (feedPoints.remove(habitName)) linksChanged = true
        } else {
            current.add(habitName)
        }
        settingsRepo.saveConditionalHabits(current)
        if (linksChanged) {
            settingsRepo.saveConditionalLinkedHabits(links)
            settingsRepo.saveConditionalLinkValues(values)
            settingsRepo.saveConditionalLinkAmounts(amounts)
            settingsRepo.saveConditionalFeedMaxOneHabits(feedMaxOne)
            settingsRepo.saveConditionalFeedPointsHabits(feedPoints)
            _settings.value = _settings.value.copy(
                conditionalHabits = current,
                conditionalLinkedHabits = links,
                conditionalLinkValues = values,
                conditionalLinkAmounts = amounts,
                conditionalFeedMaxOneHabits = feedMaxOne,
                conditionalFeedPointsHabits = feedPoints
            )
        } else {
            _settings.value = _settings.value.copy(conditionalHabits = current)
        }
    }
}

/**
 * Sets the linked habits for a conditional habit.
 * [linkedNames] is the full replacement set of habit names to auto-increment.
 * Pass an empty set to clear all links (but keep the conditional type enabled).
 */


/**
 * Performs a complete conditional backfill for [habitName].
 *
 * Overwrites [habitName]'s entire history so that, for every day, its stored count
 * equals the sum of the counts of every source habit (conditional habits that link
 * to it) on that day. This destroys any manually-entered data for [habitName] and
 * persists the recomputed values to the habits file.
 */
fun HabitViewModel.performConditionalBackfill(habitName: String) {
    val uriString = _settings.value.fileUri
    if (uriString.isEmpty()) {
        _errorMessage.value = "No file selected. Please pick a file in Settings."
        return
    }
    val slots = conditionalBackfillSlots(habitName)
    if (slots.isEmpty()) {
        _errorMessage.value = "No habits feed into \"$habitName\"."
        return
    }
    val isMaxOne = habitName in _settings.value.maxOneHabits

    // Recompute each fed slot independently: for every day, the slot's stored
    // value equals the sum of the counts of the source habits feeding it.
    // (The max-1 cap only applies to the primary count slot.)
    val updatedDb = cachedPhoneDb.toMutableMap()
    var totalApplied = 0
    var daysTouched = 0
    for ((slotKey, slotSources) in slots) {
        val capped = slotKey == habitName && isMaxOne
        val dates = mutableSetOf<String>()
        for (src in slotSources) {
            dates.addAll(cachedPhoneDb[src]?.keys ?: emptySet())
        }
        val newEntries = sortedMapOf<String, Int>()
        for (d in dates.sorted()) {
            var sum = 0
            for (src in slotSources) {
                val c = cachedPhoneDb[src]?.get(d) ?: 0
                // Per-link feed-amount multiplier (default 1)
                val mult = _settings.value.conditionalLinkAmounts[src]?.get(habitName) ?: 1
                val scaled = c * mult.coerceAtLeast(1)
                sum += if (slotKey == habitName && src in _settings.value.conditionalFeedMaxOneHabits) {
                    scaled.coerceAtMost(1)
                } else scaled
            }
            val stored = if (capped) sum.coerceAtMost(1) else sum
            if (stored > 0) {
                newEntries[d] = stored
                totalApplied += stored
            }
        }
        daysTouched = maxOf(daysTouched, newEntries.size)
        updatedDb[slotKey] = newEntries
    }
    cachedPhoneDb = updatedDb

    viewModelScope.launch {
        rebuildHabitList()
        try {
            val uri = Uri.parse(uriString)
            habitsRepo.persistDatabase(uri, context, updatedDb)
            HabitsDataChangedBus.emit()
            _errorMessage.value =
                "Backfilled \"$habitName\": $totalApplied increments across $daysTouched day(s), ${slots.size} value slot(s)."
        } catch (e: Exception) {
            _errorMessage.value = "Backfill save failed: ${e.message}"
        }
    }
}

// ── Subtyped habit methods ──────────────────────────────────────────────

/** Toggles the "subtyped" type on/off for [habitName]. */


/** Toggles the "subtyped" type on/off for [habitName]. */
fun HabitViewModel.toggleSubtyped(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.subtypedHabits.toMutableSet()
        if (habitName in current) current.remove(habitName) else current.add(habitName)
        settingsRepo.saveSubtypedHabits(current)
        _settings.value = _settings.value.copy(subtypedHabits = current)
    }
}

/** Sets the ordered list of subtype names for [habitName]. */


/** Sets the ordered list of subtype names for [habitName]. */
fun HabitViewModel.setHabitSubtypes(habitName: String, subtypes: List<String>) {
    viewModelScope.launch {
        val current = _settings.value.habitSubtypes.toMutableMap()
        if (subtypes.isEmpty()) current.remove(habitName) else current[habitName] = subtypes
        settingsRepo.saveHabitSubtypes(current)
        _settings.value = _settings.value.copy(habitSubtypes = current)
    }
}

/**
 * Loads today's subtype breakdown for [habitName], then calls [onLoaded] with the result.
 * Returns empty map if no data exists for today.
 */


/**
 * Loads today's subtype breakdown for [habitName], then calls [onLoaded] with the result.
 * Returns empty map if no data exists for today.
 */
fun HabitViewModel.loadSubtypeBreakdown(habitName: String, onLoaded: (Map<String, Int>) -> Unit) {
    viewModelScope.launch {
        val dateStr = com.example.tail.data.dateString(_selectedDate.value)
        val breakdown = subtypeDataRepo.getBreakdownForDate(habitName, dateStr)
        onLoaded(breakdown)
    }
}

/**
 * Loads everything the GRAPH selected-point tooltip needs for a subtyped
 * habit on an arbitrary date: the per-SESSION subtype labels
 * ("HH:mm:ss" → "chinups ×5 · wide ×5") and the day-level subtype totals
 * (subtype → count). Non-subtyped habits call back with empty maps.
 */
fun HabitViewModel.loadSubtypeSessionInfoForGraph(
    habitName: String,
    date: java.time.LocalDate,
    onLoaded: (sessions: List<Pair<String, String>>, dayTotals: Map<String, Int>) -> Unit
) {
    if (habitName !in _settings.value.subtypedHabits) {
        onLoaded(emptyList(), emptyMap())
        return
    }
    viewModelScope.launch {
        val dateStr = com.example.tail.data.dateString(date)
        val dayTotals = subtypeDataRepo.getBreakdownForDate(habitName, dateStr)
        val timestamps = timestampRepo.getTimestampsForDay(habitName, date)
        loadSubtypeTimestampLabels(habitName, date, timestamps) { labels ->
            onLoaded(labels.entries.sortedBy { it.key }.map { it.key to it.value }, dayTotals)
        }
    }
}

/**
 * Builds the per-timestamp SUBTYPE labels shown in the timestamp editor for a
 * subtyped habit (e.g. Pullups): "HH:mm:ss" → "chinups ×5 · wide ×3".
 *
 * Source of truth is the timed-session store ([TimedDataRepository]) — every
 * subtyped increment records one entry per subtype there, stamped at its own
 * moment (same-second entries get a ".N" key suffix that is folded back into
 * the base time-of-day). The timed stamp can lag the increment's own timestamp
 * by a second or two (two separate "now" reads), so each entry is matched to
 * the day's increment timestamp list: exact second first, else the nearest
 * within 60s. Non-subtyped habits and days without timed data get an empty
 * map (no labels shown).
 */
fun HabitViewModel.loadSubtypeTimestampLabels(
    habitName: String,
    date: java.time.LocalDate,
    timestamps: List<String>,
    onLoaded: (Map<String, String>) -> Unit
) {
    if (habitName !in _settings.value.subtypedHabits) {
        onLoaded(emptyMap())
        return
    }
    viewModelScope.launch {
        val dateStr = com.example.tail.data.dateString(date)
        val prefix = "$dateStr "
        // Base time-of-day ("HH:mm:ss", ".N" suffix stripped) → subtype entries.
        val byTimeOfDay: Map<String, List<com.example.tail.data.TimedEntry>> =
            timedDataRepo.loadTimedData(habitName)
                .filterKeys { it.startsWith(prefix) }
                .entries
                .groupBy(
                    { (key, _) -> key.removePrefix(prefix).substringBefore('.') },
                    { (_, entry) -> entry }
                )
                .filterValues { entries -> entries.any { it.subtype != null } }

        if (byTimeOfDay.isEmpty()) {
            onLoaded(emptyMap())
            return@launch
        }

        fun toSeconds(t: String): Int? = runCatching {
            val p = t.split(':')
            if (p.size < 2) return@runCatching null
            p[0].toInt() * 3600 + p[1].toInt() * 60 +
                (p.getOrNull(2)?.toIntOrNull() ?: 0)
        }.getOrNull()

        val result = mutableMapOf<String, String>()
        for ((timeOfDay, entries) in byTimeOfDay) {
            val perSubtypeTotals: Map<String, Int> = entries
                .filter { it.subtype != null }
                .groupBy { key -> key.subtype!! }
                .mapValues { (_, list) -> list.sumOf { it.count } }
            val label: String = perSubtypeTotals.entries
                .joinToString(separator = " · ") { (subtype, n) ->
                    if (n > 1) "$subtype ×$n" else subtype
                }
            if (label.isEmpty()) continue
            if (timestamps.contains(timeOfDay)) {
                result[timeOfDay] = label
            } else {
                // Timed stamp drifted from the increment stamp: attach to the
                // nearest increment timestamp of the day (within 60 seconds).
                val target = toSeconds(timeOfDay) ?: continue
                val nearest = timestamps.distinct()
                    .mapNotNull { t -> toSeconds(t)?.let { t to it } }
                    .filter { (_, s) -> kotlin.math.abs(s - target) <= 60 }
                    .minByOrNull { (_, s) -> kotlin.math.abs(s - target) }
                    ?.first
                if (nearest != null) {
                    // Merge if that timestamp already carries a label.
                    result[nearest] = result[nearest]?.let { "$it · $label" } ?: label
                }
            }
        }
        onLoaded(result)
    }
}

/**
 * Saves a subtype increment: adds [increments] to the internal subtype store for today,
 * and increments the main habit count by the total.
 */


/**
 * Saves a subtype increment: adds [increments] to the internal subtype store for today,
 * and increments the main habit count by the total.
 */
fun HabitViewModel.saveSubtypeIncrement(habitName: String, increments: Map<String, Int>) {
    val total = increments.values.sum()
    if (total <= 0) return

    // Increment the main habit count
    incrementHabit(habitName, total)

    // New-record check AFTER the subtype write below resolves: each subtype
    // input is judged as part of its target day's POST-write total against
    // the standing all-time / rolling-30d / rolling-365d day-total records
    // (seeded from the full backlog on first check). The store write and
    // the check are chained in the same coroutine so the check always sees
    // the post-write state.
    viewModelScope.launch {
        val dateStr = dateString(_selectedDate.value)
        subtypeDataRepo.addToDate(habitName, dateStr, increments)
        checkRecordNotifications(habitName, increments, _selectedDate.value)
    }

    // If this is a timed habit OR a subtyped habit, also record timestamped
    // session entries. SUBTYPED habits need this even when they are not in
    // `timedHabits`: the per-timestamp subtype attribution (editor badges,
    // graph session breakdowns) lives in the timed store — gating on
    // timedHabits alone silently starved it (regression, 2026-09-28).
    if (habitName in _settings.value.timedHabits ||
        habitName in _settings.value.subtypedHabits
    ) {
        viewModelScope.launch {
            // Each subtype increment becomes a separate timed entry
            // (key type widened to String? since plain timed entries have no subtype)
            timedDataRepo.appendEntries(habitName, increments.mapKeys { (k, _) -> k as String? })
        }
    }
}

/**
 * Resolves the oldest pending conditional feed into [habitName]: the whole
 * feed amount goes to the subtype the user picked. Mirrors
 * [saveSubtypeIncrement] but honours the feed's original date.
 */
fun HabitViewModel.confirmPendingSubtypeFeed(habitName: String, subtype: String) {
    val queue = _pendingSubtypeFeeds.value
    val index = queue.indexOfFirst { it.habitName == habitName }
    if (index < 0) return
    val feed = queue[index]
    _pendingSubtypeFeeds.value = queue.filterIndexed { i, _ -> i != index }

    // Increment the main habit count on the feed's original date
    incrementHabit(habitName, feed.amount, date = feed.date)

    // Save subtype breakdown (internal store)
    viewModelScope.launch {
        val dateStr = com.example.tail.data.dateString(feed.date)
        subtypeDataRepo.addToDate(habitName, dateStr, mapOf(subtype to feed.amount))
    }

    // If this is a timed habit OR subtyped habit, also record a timestamped
    // session entry (same widened gate as saveSubtypeIncrement).
    if (habitName in _settings.value.timedHabits ||
        habitName in _settings.value.subtypedHabits
    ) {
        viewModelScope.launch {
            timedDataRepo.appendEntries(
                habitName, mapOf<String?, Int>(subtype to feed.amount)
            )
        }
    }
}

/**
 * Drops the oldest pending conditional feed without applying it — the
 * "Skip" button of the subtype-choice popup.
 */
fun HabitViewModel.skipPendingSubtypeFeed() {
    _pendingSubtypeFeeds.value = _pendingSubtypeFeeds.value.drop(1)
}

// ── New-record notifications (day-total records: all-time / 30d / 365d) ─

/**
 * Days whose habit timestamp list has exactly ONE distinct time — the whole
 * day's total was logged as a single input, so the day total IS that set's
 * size. Used to seed BEST_SET records from history (individual input
 * amounts are not persisted, so only single-input days are derivable —
 * deliberately conservative, never a false flash).
 */
internal fun singleInputDayTotals(
    series: Map<String, Int>,
    timestampsByDate: Map<String, List<String>>
): Map<String, Int> = series.filter { (d, v) ->
    v > 0 && (timestampsByDate[d]?.distinct()?.size ?: 0) == 1
}

/**
 * Seed: the standing records for a channel computed by scanning the ENTIRE
 * historical series STRICTLY BEFORE the evaluated day (best single-input
 * "set" from [setSeriesBefore] + all-time day max + best rolling 30/365-day
 * window sums). Marked seeded=true so the same-day suppression never
 * mistakes a back-filled record for a live one.
 */
private suspend fun HabitViewModel.recordSeedEntries(
    habitName: String,
    channel: String,
    seriesBefore: Map<String, Int>,
    setSeriesBefore: Map<String, Int> = emptyMap(),
    today: LocalDate
): Map<RecordTier, RecordEntry> {
    val (maxSet, maxSetDate) = recordMaxDayTotal(setSeriesBefore)
    val (maxDay, maxDayDate) = recordMaxDayTotal(seriesBefore)
    return mapOf(
        RecordTier.BEST_SET to RecordEntry(maxSet, maxSetDate, seeded = true),
        RecordTier.ALL_TIME to RecordEntry(maxDay, maxDayDate, seeded = true)
    )
}

/**
 * Shared tier evaluation for one channel: seeds the channel from
 * [seriesBefore] on first check, then compares the post-write candidates
 * (the evaluated day's total / the rolling window sums ending on it)
 * against the standing records. Persists every beat and returns the event
 * to flash, or null when nothing fell.
 *
 * MUST be called AFTER the input's writes have landed: [seriesFull]
 * includes the evaluated day's post-write total.
 */
private suspend fun HabitViewModel.evaluateDayTotalRecords(
    habitName: String,
    channel: String,
    channelLabel: String,
    isSubtype: Boolean,
    seriesBefore: Map<String, Int>,
    seriesFull: Map<String, Int>,
    date: LocalDate,
    dayTotalPostWrite: Int,
    /** The single input ("set") amount being judged; null skips the BEST_SET tier. */
    inputAmount: Int? = null,
    /** Day totals of historical single-input days, seeding BEST_SET. */
    setSeriesBefore: Map<String, Int> = emptyMap()
): RecordFlashEvent? {
    val dateStr = dateString(date)
    val existing = recordTrackingRepo.entriesFor(habitName, channel)
    var stored = existing
    if (existing.isEmpty()) {
        stored = recordSeedEntries(habitName, channel, seriesBefore, setSeriesBefore, date)
        for ((tier, entry) in stored) {
            recordTrackingRepo.put(habitName, channel, tier, entry)
        }
    }

    val beats = mutableListOf<RecordTierBeat>()
    val updates = mutableListOf<Pair<RecordTier, RecordEntry>>()
    for (tier in RecordTier.entries) {
        val standing = stored[tier] ?: RecordEntry()
        // Candidate: the input amount itself (best set) or the post-write
        // day total (best day). A record set earlier THE SAME DAY was
        // already stored at its celebrated value, so it only re-flashes
        // when the value climbs even higher.
        val candidate = when (tier) {
            RecordTier.BEST_SET -> inputAmount ?: continue
            RecordTier.ALL_TIME -> dayTotalPostWrite
        }
        if (candidate > standing.value) {
            beats.add(
                RecordTierBeat(
                    tier = tier,
                    oldValue = standing.value,
                    newValue = candidate,
                    stoodDays = recordStoodDays(standing.date, date)
                )
            )
            updates.add(tier to RecordEntry(candidate, dateStr, seeded = false))
        }
    }
    if (beats.isEmpty()) return null
    for ((tier, entry) in updates) {
        recordTrackingRepo.put(habitName, channel, tier, entry)
    }
    return RecordFlashEvent(
        habitName = habitName,
        channelLabel = channelLabel,
        isSubtype = isSubtype,
        beats = beats
    )
}

/**
 * Checks the just-input amounts of [habitName] against the standing
 * day-total records per channel and raises the "new record" popup when the
 * habit has [AppSettings.recordNotifHabits] enabled and a channel's record
 * was beaten — ALL-TIME (best day total ever), best ROLLING 30-day sum, or
 * best ROLLING 365-day sum.
 *
 * Day-total semantics: the popup fires when a channel's DAY total first
 * exceeds its standing value — several small inputs across a day can
 * jointly set a record. Same-day suppression: after a beat the standing
 * value is raised to the celebrated total, so further inputs the same day
 * only flash again when they push the total even higher.
 *
 * Standing records live in the sidecar; when a channel has none yet (first
 * check after enabling), it is seeded by scanning the ENTIRE historical
 * backlog strictly before the evaluated day — so years of past data are
 * honoured and a small input can never false-fire (the regression where an
 * early input flashed despite far higher historical day totals).
 *
 * MUST be called AFTER the input's writes have landed in the stores (the
 * evaluated day's post-write totals are read from them). Fire-and-forget:
 * never blocks or fails the increment path.
 */
internal fun HabitViewModel.checkRecordNotifications(
    habitName: String,
    increments: Map<String, Int>,
    date: LocalDate
) {
    if (habitName !in _settings.value.recordNotifHabits) return
    if (increments.isEmpty()) return
    viewModelScope.launch {
        val displayLabels = _settings.value.valueDisplayLabels[habitName] ?: emptyMap()
        val isSubtyped = habitName in _settings.value.subtypedHabits
        val dateStr = dateString(date)

        // Post-write subtype breakdowns, loaded once (date → subtype → count).
        val subtypeByDate = if (isSubtyped) subtypeDataRepo.loadSubtypeData(habitName) else emptyMap()

        // Per-day increment timestamps (no amounts) — used to recognise
        // historical single-input days for BEST_SET seeding.
        val tsByDate = try {
            timestampRepo.loadAll()[habitName] ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }

        for ((channel, input) in increments) {
            if (input <= 0) continue
            // Post-write day total for this channel on the evaluated day.
            val dayTotalPostWrite = if (channel == RECORD_CHANNEL_TOTAL) {
                cachedPhoneDb[habitName]?.get(dateStr) ?: 0
            } else {
                subtypeByDate[dateStr]?.get(channel) ?: 0
            }

            // Historical series strictly before the evaluated day (seed
            // baseline) and the full series including it (candidates).
            val before = mutableMapOf<String, Int>()
            val full = mutableMapOf<String, Int>()
            if (channel == RECORD_CHANNEL_TOTAL) {
                cachedPhoneDb[habitName]?.forEach { (d, v) ->
                    if (v > 0) {
                        full[d] = v
                        if (d != dateStr) before[d] = v
                    }
                }
            } else {
                for ((d, breakdown) in subtypeByDate) {
                    val v = breakdown[channel] ?: continue
                    if (v > 0) {
                        full[d] = v
                        if (d != dateStr) before[d] = v
                    }
                }
            }

            val event = evaluateDayTotalRecords(
                habitName = habitName,
                channel = channel,
                channelLabel = displayLabels[channel]?.takeIf { it.isNotBlank() }
                    ?: if (channel == RECORD_CHANNEL_TOTAL) habitName else channel,
                isSubtype = isSubtyped && channel != RECORD_CHANNEL_TOTAL,
                seriesBefore = before,
                seriesFull = full,
                date = date,
                dayTotalPostWrite = dayTotalPostWrite,
                inputAmount = input,
                setSeriesBefore = singleInputDayTotals(before, tsByDate)
            )
            if (event != null) _recordFlash.value = event
        }
    }
}

/**
 * New-record check for plain custom-input habits: routes the amount into
 * the habit-total channel of [checkRecordNotifications] on the selected
 * date.
 */
internal fun HabitViewModel.checkRecordNotificationTotal(habitName: String, amount: Int) {
    checkRecordNotifications(habitName, mapOf(RECORD_CHANNEL_TOTAL to amount), _selectedDate.value)
}

/**
 * Toggles the "New record" popup for [habitName]: when enabled, record
 * popups flash when an amount input beats the best single input ("set")
 * or a day-total record (best day / rolling 30d / 365d) for that habit —
 * or for the specific subtype option, on subtyped habits.
 */
fun HabitViewModel.toggleRecordNotif(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.recordNotifHabits.toMutableSet()
        if (habitName in current) {
            current.remove(habitName)
        } else {
            current.add(habitName)
            // Enabling (re)seeds the standing records from the ENTIRE
            // history so the feature never flashes on records the backlog
            // already beats.
            reseedHabitRecordChannels(habitName)
        }
        settingsRepo.saveRecordNotifHabits(current)
        _settings.value = _settings.value.copy(recordNotifHabits = current)
    }
}

/**
 * Recomputes the standing records of EVERY channel of [habitName] (habit
 * total, subtype options, and any weights-exercise channels already stored
 * in the sidecar) from the full historical series, raising any tier whose
 * historical best exceeds the stored one. Live-recorded entries are never
 * lowered — the historical scan is a superset, but max() keeps us safe.
 */
internal suspend fun HabitViewModel.reseedHabitRecordChannels(habitName: String) {
    try {
        val today = _selectedDate.value
        val todayStr = dateString(today)
        val tsByDate = try {
            timestampRepo.loadAll()[habitName] ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
        val storedChannels = recordTrackingRepo.loadAll()[habitName] ?: emptyMap()

        val seriesByChannel = mutableMapOf<String, Map<String, Int>>()

        // Habit-total channel.
        cachedPhoneDb[habitName]?.let { totals ->
            val series = totals.filter { (_, v) -> v > 0 }
            if (series.isNotEmpty()) seriesByChannel[RECORD_CHANNEL_TOTAL] = series
        }

        // Subtype channels (declared options + any ever present in data).
        val subtypeByDate = try {
            subtypeDataRepo.loadSubtypeData(habitName)
        } catch (_: Exception) {
            emptyMap()
        }
        val subtypeKeys = mutableSetOf<String>()
        for ((_, breakdown) in subtypeByDate) subtypeKeys += breakdown.keys
        subtypeKeys += _settings.value.habitSubtypes[habitName].orEmpty()
        for (key in subtypeKeys) {
            val series = mutableMapOf<String, Int>()
            for ((d, breakdown) in subtypeByDate) {
                val v = breakdown[key] ?: continue
                if (v > 0) series[d] = v
            }
            if (series.isNotEmpty()) seriesByChannel[key] = series
        }

        // Weights-exercise channels already stored in the sidecar
        // ("machine\u0001name" keys) — rebuild their day-reps series.
        if (storedChannels.keys.any { it.contains('\u0001') }) {
            val namesByDate = try {
                weightsExerciseRepo.loadAll()[habitName] ?: emptyMap()
            } catch (_: Exception) {
                emptyMap()
            }
            for (channel in storedChannels.keys) {
                if (seriesByChannel.containsKey(channel)) continue
                val sep = channel.indexOf('\u0001')
                if (sep <= 0) continue
                val machine = channel.substring(0, sep) == "machine"
                val exercise = channel.substring(sep + 1)
                if (exercise.isBlank()) continue
                val typeKey = if (machine) com.example.tail.data.WeightsExerciseRepository.KEY_MACHINE
                              else com.example.tail.data.WeightsExerciseRepository.KEY_FREE
                val repsKey = if (machine) com.example.tail.data.secondaryValueSlotKey(habitName, 2)
                              else com.example.tail.data.secondaryValueSlotKey(habitName, 4)
                val repsByDate = cachedPhoneDb[repsKey] ?: emptyMap()
                val series = mutableMapOf<String, Int>()
                for ((d, reps) in repsByDate) {
                    if (reps <= 0) continue
                    val named = namesByDate[d]?.get(typeKey) ?: continue
                    if (!named.equals(exercise, ignoreCase = true)) continue
                    series[d] = reps
                }
                if (series.isNotEmpty()) seriesByChannel[channel] = series
            }
        }

        for ((channel, full) in seriesByChannel) {
            val before = full.filterKeys { it != todayStr }
            val setBefore = singleInputDayTotals(before, tsByDate)
            val seed = recordSeedEntries(habitName, channel, before, setBefore, today)
            for ((tier, entry) in seed) {
                val existing = storedChannels[channel]?.get(tier.name)
                if (existing == null || entry.value > existing.value) {
                    recordTrackingRepo.put(habitName, channel, tier, entry)
                }
            }
        }
    } catch (e: Exception) {
        android.util.Log.w("RecordReseed", "reseedHabitRecordChannels failed: ${e.message}")
    }
}

// ── Weights habit type (machine / free weight + reps logging) ─────────

/** Records an exercise/machine name for quick re-entry (most recent first, capped at 10). */


/** Records an exercise/machine name for quick re-entry (most recent first, capped at 10). */
internal fun HabitViewModel.recordRecentExercise(habitName: String, trimmedExercise: String) {
    if (trimmedExercise.isEmpty()) return
    viewModelScope.launch {
        val current = _settings.value.weightsRecentExercises.toMutableMap()
        val existing = current[habitName]?.toMutableList() ?: mutableListOf()
        existing.remove(trimmedExercise)          // move-to-front on re-use
        existing.add(0, trimmedExercise)
        if (existing.size > 10) existing.subList(10, existing.size).clear()
        current[habitName] = existing
        settingsRepo.saveWeightsRecentExercises(current)
        _settings.value = _settings.value.copy(weightsRecentExercises = current)
    }
}

/**
 * Remembers the unit ("kg"/"lb") and type (machine/free) toggles that were
 * last used with [exerciseName] on [habitName], so the weights popup can
 * restore them the next time that exercise is picked. Stored as a
 * "unit|machine" value in [AppSettings.weightsExerciseDefaults].
 */
internal fun HabitViewModel.recordWeightsExerciseDefaults(
    habitName: String,
    exerciseName: String,
    unit: String,
    machine: Boolean
) {
    val trimmedExercise = exerciseName.trim()
    if (trimmedExercise.isEmpty()) return
    val value = com.example.tail.data.encodeWeightsExerciseDefault(unit, machine)
    viewModelScope.launch {
        val current = _settings.value.weightsExerciseDefaults.toMutableMap()
        val perHabit = current[habitName]?.toMutableMap() ?: mutableMapOf()
        perHabit[trimmedExercise] = value
        current[habitName] = perHabit
        settingsRepo.saveWeightsExerciseDefaults(current)
        _settings.value = _settings.value.copy(weightsExerciseDefaults = current)
    }
}

/**
 * Saves a weights-habit log entry: the slot writes (weight max-merge +
 * reps accumulate) are applied to the in-memory DB FIRST, then the +1 on
 * the habit's own count is routed through the regular increment path —
 * whose single background persist then carries count + slots in ONE
 * atomic disk write. (The previous shape — incrementHabit's async
 * persist racing a separate disk load-modify-save for the slots — could
 * interleave and silently lose the +1 or the slots.)
 */


/**
 * Saves a weights-habit log entry: the slot writes (weight max-merge +
 * reps accumulate) are applied to the in-memory DB FIRST, then the +1 on
 * the habit's own count is routed through the regular increment path —
 * whose single background persist then carries count + slots in ONE
 * atomic disk write. (The previous shape — incrementHabit's async
 * persist racing a separate disk load-modify-save for the slots — could
 * interleave and silently lose the +1 or the slots.)
 */
fun HabitViewModel.saveWeightsEntry(
    habitName: String,
    weightGrams: Int,
    reps: Int,
    machine: Boolean,
    exerciseName: String = "",
    /** Unit the set was entered in ("kg"/"lb") — remembered per exercise. */
    unit: String = WEIGHT_UNIT_KG
) {
    if (weightGrams <= 0 && reps <= 0) return
    val uriString = _settings.value.fileUri
    if (uriString.isNullOrEmpty()) return

    // All-time PR check BEFORE the slot write: the PB below (per-set
    // records, with the pre-sidecar DB day-max as fallback) is the standing
    // historical record this set is judged against.
    val logDate = _selectedDate.value
    val trimmedExercise = exerciseName.trim()
    val prMeta = if (trimmedExercise.isNotBlank()) {
        val stats = getWeightsExerciseStats(habitName, trimmedExercise, machine)
        Triple(stats.pbWeightGrams, stats.pbDate, trimmedExercise)
    } else null

    // Slot writes FIRST: the increment path below snapshots
    // cachedPhoneDb (applyIncrementToDb) and persists that snapshot,
    // so the slots must already be in it.
    val dateStr = com.example.tail.data.dateString(logDate)
    val countBefore = cachedPhoneDb[habitName]?.get(dateStr) ?: 0
    cachedPhoneDb = habitsRepo.applyWeightsSlotsToDb(
        cachedPhoneDb, habitName, weightGrams, reps, machine, logDate
    )

    // One logged entry → +1 on the habit's own count (instant UI update,
    // timestamps, broadcast, conditional feeds; persists count + slots
    // together in one write).
    incrementHabit(habitName, 1)

    // Per-set record: every popup submission is ONE set, stored separately so
    // the edit UI can list/edit each set individually (the DB slots above stay
    // the day-aggregated source for graphs, PBs and the companion API). The
    // set is stamped "now"; it pairs with the increment's timestamp via the
    // nearest-second match used by the timestamp-editor labels.
    viewModelScope.launch {
        weightsSetsRepo.addSet(
            habitName, logDate,
            com.example.tail.data.WeightsSet(
                machine = machine,
                exercise = trimmedExercise,
                weightGrams = weightGrams,
                reps = reps,
                time = java.time.LocalTime.now()
                    .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
            )
        )
        loadWeightsSets()
    }

    // incrementHabit early-returns WITHOUT persisting when the count
    // cannot change (max-1 cap already at 1, unchanged point tier). In
    // that case persist the slot writes ourselves so they are not lost.
    val countAfter = cachedPhoneDb[habitName]?.get(dateStr) ?: 0
    if (countAfter == countBefore) {
        viewModelScope.launch {
            rebuildHabitList()
            try {
                habitsRepo.persistDatabase(Uri.parse(uriString), context, cachedPhoneDb)
                HabitsDataChangedBus.emit()
            } catch (e: Exception) {
                _errorMessage.value = "Failed to save weights entry: ${e.message}"
            }
        }
    }

    // Remember the exercise/machine name for quick re-entry (most recent first)
    recordRecentExercise(habitName, trimmedExercise)
    // Remember the unit + type toggles for this exercise so picking it again
    // restores the bubbles that were last used with it.
    recordWeightsExerciseDefaults(habitName, trimmedExercise, unit, machine)

    // Record WHICH exercise this day's slot belongs to (powers the PB display,
    // the graph's exercise filter and the edit-screen name readout). The
    // day-total volume record check is chained AFTER the name write + state
    // reload so the evaluated day's reps join to the exercise (an un-named
    // day is skipped by the join).
    if (trimmedExercise.isNotBlank()) {
        viewModelScope.launch {
            weightsExerciseRepo.setExerciseName(habitName, logDate, machine, trimmedExercise)
            loadWeightsExerciseNames()
            checkWeightsVolumeRecords(habitName, machine, trimmedExercise, logDate)
        }
    }

    // All-time PR evaluation: compare the set against the standing records
    // (sidecar + pre-sidecar DB day-max) and update the sidecar on a beat.
    // The flash fires only when a record was actually broken.
    if (trimmedExercise.isNotBlank()) {
        viewModelScope.launch {
            val dayPbGrams = prMeta?.first ?: 0
            val locationLabel = try {
                locationRepo.getLocationForDate(logDate)
            } catch (_: Exception) {
                null
            }
            val check = weightsRecordsRepo.evaluateAndRecord(
                habitName, machine, trimmedExercise, weightGrams, reps,
                logDate, locationLabel, dayPbGrams
            )
            if (check.isPr) {
                // When the beaten WEIGHT record came from the DB join (logged
                // before the records sidecar existed), the sidecar has no date
                // for it — enrich the flash with the DB record's date.
                val dbPbDate = prMeta?.second
                val enriched = if (check.weightPr && check.old.bestWeightDate == null && dbPbDate != null) {
                    check.copy(old = check.old.copy(bestWeightDate = dbPbDate.toString()))
                } else check
                _weightsPrFlashMeta.value = trimmedExercise to machine
                _weightsPrFlash.value = enriched
            }
        }
    }
}

/**
 * Day-total volume records (all-time best day, best rolling 30-day sum,
 * best rolling 365-day sum) for one exercise of a weights habit, judged on
 * the day's accumulated REPS slot joined to the exercise-name records. The
 * reps slot ACCUMULATES across a day, so a day's total reps per exercise is
 * directly readable; the day series comes from the full DB backlog joined
 * with the per-day exercise names (pre-name days are skipped, same as the
 * single-set PB).
 *
 * Channel key matches [WeightsRecordsRepository.recordKey] so the records
 * live in the same per-habit channel namespace as subtype records.
 */
internal fun HabitViewModel.checkWeightsVolumeRecords(
    habitName: String,
    machine: Boolean,
    exerciseName: String,
    date: LocalDate
) {
    if (habitName !in _settings.value.recordNotifHabits) return
    if (exerciseName.isBlank()) return
    viewModelScope.launch {
        val typeKey = if (machine) com.example.tail.data.WeightsExerciseRepository.KEY_MACHINE
                      else com.example.tail.data.WeightsExerciseRepository.KEY_FREE
        val repsKey = if (machine) com.example.tail.data.secondaryValueSlotKey(habitName, 2)
                      else com.example.tail.data.secondaryValueSlotKey(habitName, 4)
        val repsByDate = cachedPhoneDb[repsKey] ?: emptyMap()
        val namesByDate = _weightsExerciseNames.value[habitName] ?: emptyMap()

        val dateStr = dateString(date)
        val before = mutableMapOf<String, Int>()
        val full = mutableMapOf<String, Int>()
        for ((d, reps) in repsByDate) {
            if (reps <= 0) continue
            val named = namesByDate[d]?.get(typeKey) ?: continue
            if (!named.equals(exerciseName, ignoreCase = true)) continue
            full[d] = reps
            if (d != dateStr) before[d] = reps
        }
        if (full.isEmpty()) return@launch

        // BEST_SET is skipped here (inputAmount null): the single-set
        // records for weights (heaviest weight / best reps per set) live in
        // the WeightsPrFlash sidecar, which already honours full history.
        val event = evaluateDayTotalRecords(
            habitName = habitName,
            channel = com.example.tail.data.WeightsRecordsRepository.recordKey(
                habitName, machine, exerciseName
            ),
            channelLabel = exerciseName,
            isSubtype = false,
            seriesBefore = before,
            seriesFull = full,
            date = date,
            dayTotalPostWrite = full[dateStr] ?: 0
        )
        if (event != null) _recordFlash.value = event
    }
}

/**
 * One exercise's best (heaviest) and most recent set for a weights habit.
 * Primary source is the per-set sidecar, so the PB pairs the heaviest
 * single-set weight with THAT set's reps. Dates are included so the popup
 * can show WHEN each happened.
 */
data class WeightsExerciseStats(
    /** Heaviest weight ever logged for this exercise, in grams (0 = none). */
    val pbWeightGrams: Int = 0,
    /** Reps done on the PB (heaviest) set. */
    val pbReps: Int = 0,
    /** Date the PB was set, or null when no PB exists. */
    val pbDate: LocalDate? = null,
    /** Weight of the most recent set, in grams (0 = none). */
    val lastWeightGrams: Int = 0,
    /** Reps of the most recent set. */
    val lastReps: Int = 0,
    /** Date of the most recent set, or null when never logged. */
    val lastDate: LocalDate? = null
)

/**
 * Personal best (heaviest set) and most recent set for [exerciseName] on a
 * weights habit.
 *
 * Primary source: the per-set sidecar ([_weightsSets]) — every popup
 * submission records ONE set, so the PB pairs the heaviest single-set
 * weight with THAT set's reps. The DB reps slot instead ACCUMULATES across
 * the day's sets, which is why it must not be joined onto the day-max
 * weight here (100×2 + 80×10 would read as "12 reps @ 100").
 *
 * Fallback: the habits-DB day slots joined with the per-day exercise names,
 * for days logged before the per-set sidecar existed. Those days only have
 * day-aggregated values (day-max weight × day-total reps) — the best
 * pairing available. Days covered by the sidecar are excluded from the
 * fallback so they are never double-counted.
 */
fun HabitViewModel.getWeightsExerciseStats(
    habitName: String,
    exerciseName: String,
    machine: Boolean
): WeightsExerciseStats {
    val needle = exerciseName.trim()
    if (needle.isEmpty()) return WeightsExerciseStats()

    // ── Primary: per-set records (true weight×reps pairing) ─────────────
    val setsByDate = _weightsSets.value[habitName] ?: emptyMap()
    var pbGrams = 0; var pbReps = 0; var pbDate: LocalDate? = null
    var lastGrams = 0; var lastReps = 0; var lastDateStr: String? = null
    for ((dateStr, daySets) in setsByDate) {
        val matching = daySets.filter {
            it.machine == machine &&
                it.exercise.trim().equals(needle, ignoreCase = true) &&
                (it.weightGrams > 0 || it.reps > 0)
        }
        if (matching.isEmpty()) continue
        if (lastDateStr == null || dateStr > lastDateStr) {
            val last = matching.last()
            lastGrams = last.weightGrams; lastReps = last.reps; lastDateStr = dateStr
        }
        for (set in matching) {
            // PB = heaviest set; on a weight tie the set with more reps
            // tells the better story. Weight-0 sets can only "tie" a 0 PB
            // (reps-only logging), so they never displace a weighted PB.
            if (set.weightGrams > pbGrams ||
                (set.weightGrams == pbGrams && set.reps > pbReps)
            ) {
                pbGrams = set.weightGrams; pbReps = set.reps; pbDate = parseDate(dateStr)
            }
        }
    }

    // ── Fallback: DB day slots, pre-sidecar days only ───────────────────
    val typeKey = if (machine) com.example.tail.data.WeightsExerciseRepository.KEY_MACHINE
                  else com.example.tail.data.WeightsExerciseRepository.KEY_FREE
    val weightKey = if (machine) com.example.tail.data.secondaryValueKey(habitName)
                    else com.example.tail.data.secondaryValueSlotKey(habitName, 3)
    val repsKey = if (machine) com.example.tail.data.secondaryValueSlotKey(habitName, 2)
                  else com.example.tail.data.secondaryValueSlotKey(habitName, 4)
    val weights = cachedPhoneDb[weightKey] ?: emptyMap()
    val repsByDate = cachedPhoneDb[repsKey] ?: emptyMap()
    val namesByDate = _weightsExerciseNames.value[habitName] ?: emptyMap()
    for ((dateStr, grams) in weights) {
        if (setsByDate.containsKey(dateStr)) continue // sidecar covers this day
        val named = namesByDate[dateStr]?.get(typeKey) ?: continue
        if (!named.equals(needle, ignoreCase = true)) continue
        val dayReps = repsByDate[dateStr] ?: 0
        if (grams <= 0 && dayReps <= 0) continue
        if (lastDateStr == null || dateStr > lastDateStr) {
            lastGrams = grams; lastReps = dayReps; lastDateStr = dateStr
        }
        if (grams > pbGrams) {
            pbGrams = grams; pbReps = dayReps; pbDate = parseDate(dateStr)
        }
    }
    return WeightsExerciseStats(
        pbGrams, pbReps, pbDate,
        lastGrams, lastReps, lastDateStr?.let { parseDate(it) }
    )
}



/** Returns the selected date's aggregated weights slots for a weights habit. */
fun HabitViewModel.getWeightsDayValues(habitName: String): WeightsDayValues {
    val dateStr = com.example.tail.data.dateString(_selectedDate.value)
    fun slot(key: String) = cachedPhoneDb[key]?.get(dateStr) ?: 0
    return WeightsDayValues(
        machineWeightGrams = slot(com.example.tail.data.secondaryValueKey(habitName)),
        machineReps = slot(com.example.tail.data.secondaryValueSlotKey(habitName, 2)),
        freeWeightGrams = slot(com.example.tail.data.secondaryValueSlotKey(habitName, 3)),
        freeReps = slot(com.example.tail.data.secondaryValueSlotKey(habitName, 4))
    )
}

/**
 * Overwrites the selected date's weights slots absolutely (edit-mode day
 * editor). Zero values clear the slot for the day. The habit's own count
 * (number of logged entries) is not touched.
 */


/**
 * Overwrites the selected date's weights slots absolutely (edit-mode day
 * editor). Zero values clear the slot for the day. The habit's own count
 * (number of logged entries) is not touched.
 */
fun HabitViewModel.setWeightsDayValues(
    habitName: String,
    values: WeightsDayValues,
    exerciseName: String = "",
    /** Unit the edited values were entered in ("kg"/"lb") — remembered per exercise. */
    unit: String = WEIGHT_UNIT_KG
) {
    val uriString = _settings.value.fileUri
    if (uriString.isEmpty()) {
        _errorMessage.value = "No file selected. Please pick a file in Settings."
        return
    }
    val dateStr = com.example.tail.data.dateString(_selectedDate.value)
    val updatedDb = cachedPhoneDb.toMutableMap()
    fun setSlot(key: String, value: Int) {
        val entries = updatedDb[key]?.toMutableMap() ?: mutableMapOf()
        if (value > 0) entries[dateStr] = value else entries.remove(dateStr)
        if (entries.isEmpty()) updatedDb.remove(key) else updatedDb[key] = entries.toSortedMap()
    }
    setSlot(com.example.tail.data.secondaryValueKey(habitName), values.machineWeightGrams.coerceAtLeast(0))
    setSlot(com.example.tail.data.secondaryValueSlotKey(habitName, 2), values.machineReps.coerceAtLeast(0))
    setSlot(com.example.tail.data.secondaryValueSlotKey(habitName, 3), values.freeWeightGrams.coerceAtLeast(0))
    setSlot(com.example.tail.data.secondaryValueSlotKey(habitName, 4), values.freeReps.coerceAtLeast(0))
    cachedPhoneDb = updatedDb
    viewModelScope.launch {
        rebuildHabitList()
        try {
            habitsRepo.persistDatabase(Uri.parse(uriString), context, updatedDb)
            HabitsDataChangedBus.emit()
        } catch (e: Exception) {
            _errorMessage.value = "Failed to save weights values: ${e.message}"
        }
    }

    // Keep the exercise quick-choices fresh when an edited entry names one
    recordRecentExercise(habitName, exerciseName.trim())
    // Remember the unit + type for this exercise. The editor applies one name
    // to whichever slot is populated, so the type is whichever has data
    // (machine wins ties, mirroring the editor's own initial toggle).
    if (exerciseName.isNotBlank()) {
        val machineHasData = values.machineWeightGrams > 0 || values.machineReps > 0
        val freeHasData = values.freeWeightGrams > 0 || values.freeReps > 0
        recordWeightsExerciseDefaults(
            habitName, exerciseName, unit, machine = machineHasData || !freeHasData
        )
    }

    // The editor writes the day's slots absolutely — record which exercise
    // each populated slot belongs to.
    viewModelScope.launch {
        if (exerciseName.isNotBlank()) {
            if (values.machineWeightGrams > 0 || values.machineReps > 0) {
                weightsExerciseRepo.setExerciseName(habitName, _selectedDate.value, true, exerciseName)
            }
            if (values.freeWeightGrams > 0 || values.freeReps > 0) {
                weightsExerciseRepo.setExerciseName(habitName, _selectedDate.value, false, exerciseName)
            }
        }
        // The aggregated overwrite REPLACES the day's per-set records — the
        // slots are now hand-set, not derived from a set list.
        weightsSetsRepo.removeDay(habitName, _selectedDate.value)
        loadWeightsExerciseNames()
        loadWeightsSets()
    }
}

/**
 * Removes ALL weights data for [habitName] on the selected date: the four
 * slots (machine/free weight + reps), the day's count (increment) and its
 * timestamps — the "totally remove it for a day" edit-screen action.
 */


/**
 * Removes ALL weights data for [habitName] on the selected date: the four
 * slots (machine/free weight + reps), the day's count (increment) and its
 * timestamps — the "totally remove it for a day" edit-screen action.
 */
fun HabitViewModel.deleteWeightsDay(habitName: String) {
    val uriString = _settings.value.fileUri
    if (uriString.isEmpty()) {
        _errorMessage.value = "No file selected. Please pick a file in Settings."
        return
    }
    val dateStr = com.example.tail.data.dateString(_selectedDate.value)
    val updatedDb = cachedPhoneDb.toMutableMap()

    // Clear the four weights slots for the day
    for (key in listOf(
        com.example.tail.data.secondaryValueKey(habitName),
        com.example.tail.data.secondaryValueSlotKey(habitName, 2),
        com.example.tail.data.secondaryValueSlotKey(habitName, 3),
        com.example.tail.data.secondaryValueSlotKey(habitName, 4)
    )) {
        val entries = updatedDb[key]?.toMutableMap() ?: continue
        entries.remove(dateStr)
        if (entries.isEmpty()) updatedDb.remove(key) else updatedDb[key] = entries
    }

    // Drop the day's exercise-name records AND per-set log too — the day no
    // longer exists.
    viewModelScope.launch {
        weightsExerciseRepo.removeDay(habitName, _selectedDate.value)
        weightsSetsRepo.removeDay(habitName, _selectedDate.value)
        loadWeightsExerciseNames()
        loadWeightsSets()
    }

    // Remove the day's increment (count)
    updatedDb[habitName]?.let { entries ->
        val mutable = entries.toMutableMap()
        mutable.remove(dateStr)
        if (mutable.isEmpty()) updatedDb.remove(habitName) else updatedDb[habitName] = mutable
    }

    cachedPhoneDb = updatedDb
    viewModelScope.launch {
        rebuildHabitList()
        // Also drop the day's timestamps (separate store, no DB race)
        timestampRepo.setTimestampsForDay(habitName, _selectedDate.value, emptyList())
        try {
            habitsRepo.persistDatabase(Uri.parse(uriString), context, updatedDb)
            HabitsDataChangedBus.emit()
        } catch (e: Exception) {
            _errorMessage.value = "Failed to delete weights day: ${e.message}"
        }
    }
}

// ── Per-set weights editing (weights_sets.json sidecar) ───────────────

/**
 * Rewrites the day's four aggregated DB slots from the current per-set list
 * (weight slots = the day's max, reps slots = the day's total — the same
 * shape applyWeightsSlotsToDb produces) and persists the DB. Must run AFTER
 * _weightsSets was refreshed from the sidecar.
 */
private fun HabitViewModel.recomputeWeightsSlotsFromSets(
    habitName: String,
    date: java.time.LocalDate
) {
    val uriString = _settings.value.fileUri
    if (uriString.isEmpty()) return
    val dateStr = com.example.tail.data.dateString(date)
    val sets = _weightsSets.value[habitName]?.get(dateStr) ?: emptyList()
    val machineSets = sets.filter { it.machine }
    val freeSets = sets.filter { !it.machine }
    val updatedDb = cachedPhoneDb.toMutableMap()
    fun setSlot(key: String, value: Int) {
        val entries = updatedDb[key]?.toMutableMap() ?: mutableMapOf()
        if (value > 0) entries[dateStr] = value else entries.remove(dateStr)
        if (entries.isEmpty()) updatedDb.remove(key) else updatedDb[key] = entries.toSortedMap()
    }
    setSlot(com.example.tail.data.secondaryValueKey(habitName), machineSets.maxOfOrNull { it.weightGrams } ?: 0)
    setSlot(com.example.tail.data.secondaryValueSlotKey(habitName, 2), machineSets.sumOf { it.reps })
    setSlot(com.example.tail.data.secondaryValueSlotKey(habitName, 3), freeSets.maxOfOrNull { it.weightGrams } ?: 0)
    setSlot(com.example.tail.data.secondaryValueSlotKey(habitName, 4), freeSets.sumOf { it.reps })
    cachedPhoneDb = updatedDb
    viewModelScope.launch {
        rebuildHabitList()
        try {
            habitsRepo.persistDatabase(Uri.parse(uriString), context, updatedDb)
            HabitsDataChangedBus.emit()
        } catch (e: Exception) {
            _errorMessage.value = "Failed to save weights set: ${e.message}"
        }
    }
}

/** Keeps the day's per-type exercise-name sidecar in step with the set list. */
private suspend fun HabitViewModel.syncWeightsDayNamesFromSets(
    habitName: String,
    date: java.time.LocalDate
) {
    val dateStr = com.example.tail.data.dateString(date)
    val sets = _weightsSets.value[habitName]?.get(dateStr) ?: emptyList()
    sets.lastOrNull { it.machine }?.exercise?.takeIf { it.isNotBlank() }?.let {
        weightsExerciseRepo.setExerciseName(habitName, date, true, it)
    }
    sets.lastOrNull { !it.machine }?.exercise?.takeIf { it.isNotBlank() }?.let {
        weightsExerciseRepo.setExerciseName(habitName, date, false, it)
    }
    loadWeightsExerciseNames()
    loadWeightsSets()
}

/**
 * Replaces the set stamped [time] (the selected date) with [newSet], then
 * recomputes the day's aggregated slots from the set list. The increment the
 * set belongs to is untouched (edits don't change the count).
 */
fun HabitViewModel.updateWeightsSet(
    habitName: String,
    time: String,
    newSet: com.example.tail.data.WeightsSet,
    /** Unit the edited set was entered in ("kg"/"lb") — remembered per exercise. */
    unit: String = WEIGHT_UNIT_KG
) {
    viewModelScope.launch {
        weightsSetsRepo.updateSet(habitName, _selectedDate.value, time, newSet.copy(time = time))
        _weightsSets.value = weightsSetsRepo.loadAll()
        recordRecentExercise(habitName, newSet.exercise.trim())
        recordWeightsExerciseDefaults(habitName, newSet.exercise.trim(), unit, newSet.machine)
        syncWeightsDayNamesFromSets(habitName, _selectedDate.value)
        recomputeWeightsSlotsFromSets(habitName, _selectedDate.value)
    }
}

/**
 * Deletes the set stamped [time] on the selected date: removes the set, its
 * increment (count −1) and its timestamp, then recomputes the day's slots
 * from the remaining sets.
 */
fun HabitViewModel.deleteWeightsSet(habitName: String, time: String) {
    val uriString = _settings.value.fileUri
    if (uriString.isEmpty()) return
    viewModelScope.launch {
        val removed = weightsSetsRepo.removeSet(habitName, _selectedDate.value, time)
        if (!removed) return@launch
        _weightsSets.value = weightsSetsRepo.loadAll()
        val dateStr = com.example.tail.data.dateString(_selectedDate.value)

        // Drop ONE timestamp at that exact time (the set's own increment)
        val stamps = timestampRepo.getTimestampsForDay(habitName, _selectedDate.value)
        if (stamps.contains(time)) {
            val remaining = stamps.toMutableList()
            remaining.remove(time)
            timestampRepo.setTimestampsForDay(habitName, _selectedDate.value, remaining)
        }

        // Count −1 for the removed increment, persisted together with the
        // recomputed slots below.
        val updatedDb = cachedPhoneDb.toMutableMap()
        updatedDb[habitName]?.let { entries ->
            val mutable = entries.toMutableMap()
            val c = (mutable[dateStr] ?: 0) - 1
            if (c > 0) mutable[dateStr] = c else mutable.remove(dateStr)
            if (mutable.isEmpty()) updatedDb.remove(habitName) else updatedDb[habitName] = mutable
        }
        cachedPhoneDb = updatedDb
        recomputeWeightsSlotsFromSets(habitName, _selectedDate.value)
        rebuildHabitList()
        syncWeightsDayNamesFromSets(habitName, _selectedDate.value)
    }
}

/**
 * Builds the per-timestamp WEIGHTS-SET labels for the timestamp editor
 * ("HH:mm:ss" → "Machine · 60 kg ×8 (Bench Press)"), matching each recorded
 * set to the day's increment timestamps: exact second first, else the
 * nearest within 60s (same strategy as the subtyped-habit labels — the set's
 * stamp and the increment's stamp come from two separate "now" reads).
 */
fun HabitViewModel.loadWeightsTimestampLabels(
    habitName: String,
    date: java.time.LocalDate,
    timestamps: List<String>,
    onLoaded: (Map<String, String>) -> Unit
) {
    viewModelScope.launch {
        val dateStr = com.example.tail.data.dateString(date)
        val sets = _weightsSets.value[habitName]?.get(dateStr) ?: emptyList()
        if (sets.isEmpty()) {
            onLoaded(emptyMap())
            return@launch
        }
        val unit = _settings.value.graphWeightUnit
        fun labelFor(set: com.example.tail.data.WeightsSet): String {
            val grams = set.weightGrams
            val w = if (grams > 0) {
                val tenths = com.example.tail.data.gramsToDisplayTenths(grams, unit)
                if (tenths % 10 == 0) "${tenths / 10} $unit"
                else com.example.tail.data.formatWeightTenths(tenths) + " $unit"
            } else ""
            val parts = listOf(w, "×${set.reps}").filter { it.isNotBlank() }
            val base = parts.joinToString(" ")
            val name = set.exercise.trim()
            val kind = if (set.machine) "Machine" else "Free"
            return if (name.isNotBlank()) "$kind · $base ($name)" else "$kind · $base"
        }

        fun toSeconds(t: String): Int? = runCatching {
            val p = t.split(':')
            if (p.size < 2) return@runCatching null
            p[0].toInt() * 3600 + p[1].toInt() * 60 + (p.getOrNull(2)?.toIntOrNull() ?: 0)
        }.getOrNull()

        val result = mutableMapOf<String, String>()
        val usedTimes = mutableSetOf<String>()
        for (set in sets) {
            val tod = set.time.substringBefore('.')
            val label = labelFor(set)
            if (timestamps.contains(tod) && tod !in usedTimes) {
                result[tod] = label
                usedTimes.add(tod)
            } else {
                val target = toSeconds(tod) ?: continue
                val nearest = timestamps.distinct()
                    .filter { it !in usedTimes }
                    .mapNotNull { t -> toSeconds(t)?.let { t to it } }
                    .filter { (_, s) -> kotlin.math.abs(s - target) <= 60 }
                    .minByOrNull { (_, s) -> kotlin.math.abs(s - target) }
                    ?.first
                if (nearest != null) {
                    result[nearest] = result[nearest]?.let { "$it · $label" } ?: label
                    usedTimes.add(nearest)
                }
            }
        }
        onLoaded(result)
    }
}

// ── Timed habit settings ──────────────────────────────────────────────

/** Toggles the "timed" feature on/off for [habitName]. */


/** Toggles the "timed" feature on/off for [habitName]. */
fun HabitViewModel.toggleTimed(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.timedHabits.toMutableSet()
        if (habitName in current) current.remove(habitName) else current.add(habitName)
        settingsRepo.saveTimedHabits(current)
        _settings.value = _settings.value.copy(timedHabits = current)
    }
}

/** Toggles the "timeless" feature on/off for [habitName]. */


/** Toggles the "timeless" feature on/off for [habitName]. */
fun HabitViewModel.toggleTimeless(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.timelessHabits.toMutableSet()
        if (habitName in current) current.remove(habitName) else current.add(habitName)
        settingsRepo.saveTimelessHabits(current)
        _settings.value = _settings.value.copy(timelessHabits = current)
    }
}

/** Toggles the "roll forward" feature on/off for [habitName]. */


/** Toggles the "roll forward" feature on/off for [habitName]. */
fun HabitViewModel.toggleRollForward(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.rollForwardHabits.toMutableSet()
        if (habitName in current) {
            // Disabling: remove from set and clear manual dates
            current.remove(habitName)
            val updatedManualDates = _settings.value.rollForwardManualDates.toMutableMap()
            updatedManualDates.remove(habitName)
            settingsRepo.saveRollForwardManualDates(updatedManualDates)
            _settings.value = _settings.value.copy(
                rollForwardHabits = current,
                rollForwardManualDates = updatedManualDates
            )
        } else {
            // Enabling: just add to set
            current.add(habitName)
            settingsRepo.saveRollForwardHabits(current)
            _settings.value = _settings.value.copy(rollForwardHabits = current)
        }
    }
}

/** Toggles edit (tap-to-select reorder) mode on/off. Clears selection when turning off. */


/**
 * Toggles the "disabled" flag for [habitName].
 * A disabled habit shows a red ✕ overlay and is excluded from stats aggregates.
 */
fun HabitViewModel.toggleDisabledHabit(habitName: String) {
    val current = _settings.value.disabledHabits.toMutableSet()
    if (habitName in current) current.remove(habitName) else current.add(habitName)
    _settings.value = _settings.value.copy(disabledHabits = current)
    viewModelScope.launch { settingsRepo.saveDisabledHabits(current) }
}

/**
 * Toggles the "no points" flag for [habitName].
 * When enabled, the habit's points are NOT included in any totals.
 * This triggers a full recalculation of all historical data and external files.
 */


/**
 * Toggles the "no points" flag for [habitName].
 * When enabled, the habit's points are NOT included in any totals.
 * This triggers a full recalculation of all historical data and external files.
 */
fun HabitViewModel.toggleNoPointsHabit(habitName: String) {
    val current = _settings.value.noPointsHabits.toMutableSet()
    if (habitName in current) current.remove(habitName) else current.add(habitName)
    _settings.value = _settings.value.copy(noPointsHabits = current)
    viewModelScope.launch {
        settingsRepo.saveNoPointsHabits(current)
        // The PC widget config carries the no_points flag — refresh it
        // when a PC-widget habit's flag changes.
        if (habitName in _settings.value.pcWidgetHabits) {
            pushPcWidgetConfig()
        }
    }
}

/**
 * Toggles the "Secondary Value" feature for [habitName].
 * When enabled, the habit stores a second integer value per day (accessible
 * via the graph screen's "Value2" button). Secondary values are stored in
 * habitsdb.txt under the key "secondary_value:<habitName>".
 */


/**
 * Toggles the "Secondary Value" feature for [habitName].
 * When enabled, the habit stores a second integer value per day (accessible
 * via the graph screen's "Value2" button). Secondary values are stored in
 * habitsdb.txt under the key "secondary_value:<habitName>".
 */
fun HabitViewModel.toggleSecondaryValueHabit(habitName: String) {
    val current = _settings.value.secondaryValueHabits.toMutableSet()
    if (habitName in current) current.remove(habitName) else current.add(habitName)
    _settings.value = _settings.value.copy(secondaryValueHabits = current)
    viewModelScope.launch { settingsRepo.saveSecondaryValueHabits(current) }
}

/**
 * Toggles the "Secondary Value Fallback for Points" feature for [habitName].
 *
 * When enabled (and the habit also has Secondary Value enabled), days where
 * the primary value (Value1) is zero will fall back to the secondary value
 * (Value2) for points calculation. The fallback points equal the raw
 * secondary value (no divider applied).
 *
 * Requires the habit to also be in [secondaryValueHabits]. If the habit is
 * not in [secondaryValueHabits], enabling this will also enable Secondary Value.
 */


/**
 * Toggles the "Secondary Value Fallback for Points" feature for [habitName].
 *
 * When enabled (and the habit also has Secondary Value enabled), days where
 * the primary value (Value1) is zero will fall back to the secondary value
 * (Value2) for points calculation. The fallback points equal the raw
 * secondary value (no divider applied).
 *
 * Requires the habit to also be in [secondaryValueHabits]. If the habit is
 * not in [secondaryValueHabits], enabling this will also enable Secondary Value.
 */
fun HabitViewModel.toggleSecondaryValueFallbackHabit(habitName: String) {
    val current = _settings.value.secondaryValueFallbackHabits.toMutableSet()
    if (habitName in current) {
        current.remove(habitName)
    } else {
        current.add(habitName)
        // Auto-enable Secondary Value if not already enabled
        if (habitName !in _settings.value.secondaryValueHabits) {
            val secValHabits = _settings.value.secondaryValueHabits.toMutableSet()
            secValHabits.add(habitName)
            _settings.value = _settings.value.copy(secondaryValueHabits = secValHabits)
            viewModelScope.launch { settingsRepo.saveSecondaryValueHabits(secValHabits) }
        }
    }
    _settings.value = _settings.value.copy(secondaryValueFallbackHabits = current)
    viewModelScope.launch {
        settingsRepo.saveSecondaryValueFallbackHabits(current)
        rebuildHabitList()
    }
}

/** Returns true if [habitName] has the secondary value fallback feature enabled. */


/** Returns true if [habitName] has the secondary value fallback feature enabled. */
fun HabitViewModel.hasSecondaryValueFallback(habitName: String): Boolean {
    return habitName in _settings.value.secondaryValueFallbackHabits
}

// ── Display-only value/subtype label overrides ──────────────────────────

/**
 * Returns the display label for [habitName]'s [valueKey], using the custom
 * override if one exists, otherwise the default label.
 *
 * This is **display-only** — the underlying [valueKey] is never modified.
 */


/**
 * Returns the display label for [habitName]'s [valueKey], using the custom
 * override if one exists, otherwise the default label.
 *
 * This is **display-only** — the underlying [valueKey] is never modified.
 */
fun HabitViewModel.getValueDisplayLabel(habitName: String, valueKey: String): String {
    return com.example.tail.data.displayLabelForValue(
        habitName, valueKey, _settings.value.valueDisplayLabels
    )
}

/**
 * Sets a custom display label for [habitName]'s [valueKey].
 *
 * If [label] is blank the override is removed (falls back to default).
 * The backend [valueKey] (e.g. `"value2"` or a subtype name) is never changed.
 */


/**
 * Sets a custom display label for [habitName]'s [valueKey].
 *
 * If [label] is blank the override is removed (falls back to default).
 * The backend [valueKey] (e.g. `"value2"` or a subtype name) is never changed.
 */
fun HabitViewModel.setValueDisplayLabel(habitName: String, valueKey: String, label: String) {
    val current = _settings.value.valueDisplayLabels.toMutableMap()
    val inner = current[habitName]?.toMutableMap() ?: mutableMapOf()
    if (label.isBlank()) {
        inner.remove(valueKey)
    } else {
        inner[valueKey] = label
    }
    if (inner.isEmpty()) {
        current.remove(habitName)
    } else {
        current[habitName] = inner
    }
    _settings.value = _settings.value.copy(valueDisplayLabels = current)
    viewModelScope.launch { settingsRepo.saveValueDisplayLabels(current) }
}

/**
 * Computes the effective points for [habitName] on the given [dateStr],
 * applying the secondary-value fallback when enabled.
 */


/**
 * Computes the effective points for [habitName] on the given [dateStr],
 * applying the secondary-value fallback when enabled.
 */
internal fun HabitViewModel.effectivePointsForDate(habitName: String, rawCount: Int, dateStr: String): Int =
    // Delegates to the shared pure calculator so every consumer (in-app
    // spinner, launcher-icon tier switcher) computes identical numbers.
    com.example.tail.data.DailyPointsCalculator.effectivePointsForDate(
        habitName, rawCount, dateStr, cachedPhoneDb, _settings.value
    )

/**
 * Points earned by ONE schedule instance of [habitName] with [amount]
 * increment units (divider applied). Null when points are not
 * attributable per instance — no-points habits, inverted-binary habits
 * and minutes-primary habits all derive points from day-level values
 * the schedule timeline cannot split per block.
 */


/**
 * Points earned by ONE schedule instance of [habitName] with [amount]
 * increment units (divider applied). Null when points are not
 * attributable per instance — no-points habits, inverted-binary habits
 * and minutes-primary habits all derive points from day-level values
 * the schedule timeline cannot split per block.
 */
fun HabitViewModel.scheduleInstancePoints(habitName: String, amount: Int): Int? {
    val s = _settings.value
    if (habitName in s.noPointsHabits) return null
    if (habitName in s.invertedBinaryHabits) return null
    if (habitName in s.widgetTimerMinutesPrimary) return null
    val divider = s.habitDividers[habitName] ?: 1
    return applyDivider(amount, divider)
}

/**
 * Returns the selected date's minutes for [habitName] from the first-class
 * minutes slot (`minutes:<habit>`).
 */


/**
 * Returns the selected date's minutes for [habitName] from the first-class
 * minutes slot (`minutes:<habit>`).
 */
fun HabitViewModel.getMinutesTodayCount(habitName: String): Int {
    val dateStr = com.example.tail.data.dateString(_selectedDate.value)
    return cachedPhoneDb[minutesKey(habitName)]?.get(dateStr) ?: 0
}

/**
 * Returns the selected date's TRUE VALUE for [habitName] — the raw
 * measurement the habit's points are derived from. For custom-point-range
 * habits the true value lives in the `secondary_value:` slot (the primary
 * key holds only the computed points tier); for every other habit it is
 * the habit's own primary slot (the raw count). Null when no entry exists.
 */
fun HabitViewModel.getTrueValueToday(habitName: String): Int? {
    val s = _settings.value
    val dateStr = com.example.tail.data.dateString(_selectedDate.value)
    val key = if (habitName in s.customPointRangesHabits &&
        s.customPointRanges.containsKey(habitName)
    ) secondaryValueKey(habitName) else habitName
    return cachedPhoneDb[key]?.get(dateStr)
}

/**
 * Sets the selected date's minutes for [habitName] in the first-class
 * minutes slot (clamped to ≥ 0), then refreshes the habit list,
 * widgets and listeners.
 *
 * Mirrors [setHabitSecondaryCount]: the minutes slot is updated in the
 * in-memory cache synchronously and the full-file write happens in the
 * background. The previous implementation reloaded and re-parsed the
 * ENTIRE habits DB on every keystroke (plus a second full reload via
 * the HabitIncrementBus collector); concurrent multi-megabyte Gson
 * parses piled up on Dispatchers.IO and exhausted the heap — an
 * OutOfMemoryError crash when editing a media habit's minutes.
 */


/**
 * Sets the selected date's minutes for [habitName] in the first-class
 * minutes slot (clamped to ≥ 0), then refreshes the habit list,
 * widgets and listeners.
 *
 * Mirrors [setHabitSecondaryCount]: the minutes slot is updated in the
 * in-memory cache synchronously and the full-file write happens in the
 * background. The previous implementation reloaded and re-parsed the
 * ENTIRE habits DB on every keystroke (plus a second full reload via
 * the HabitIncrementBus collector); concurrent multi-megabyte Gson
 * parses piled up on Dispatchers.IO and exhausted the heap — an
 * OutOfMemoryError crash when editing a media habit's minutes.
 */
fun HabitViewModel.setHabitMinutesCount(habitName: String, newCount: Int) {
    setHabitMinutesCountForDate(habitName, newCount, _selectedDate.value)
}

/**
 * Date-aware variant of [setHabitMinutesCount]: writes [date]'s minutes-slot
 * total regardless of the viewed day. Used by the timestamp editor's
 * move-to-day action to adjust both days' minutes in one gesture.
 */
fun HabitViewModel.setHabitMinutesCountForDate(habitName: String, newCount: Int, date: LocalDate) {
    val uriString = _settings.value.fileUri
    if (uriString.isNullOrEmpty()) return
    val clamped = newCount.coerceAtLeast(0)
    val minKey = minutesKey(habitName)
    val dateStr = com.example.tail.data.dateString(date)

    // Step 1: instant in-memory cache update — no DB reload per keystroke.
    val updatedDb = cachedPhoneDb.toMutableMap()
    val entries = updatedDb[minKey]?.toMutableMap() ?: mutableMapOf()
    if (clamped > 0) entries[dateStr] = clamped else entries.remove(dateStr)
    if (entries.isEmpty()) updatedDb.remove(minKey) else updatedDb[minKey] = entries.toSortedMap()
    cachedPhoneDb = updatedDb

    // Step 2: rebuild + disk write in the background. Serialized so a
    // keystroke burst never overlaps full-file writes, and each write
    // persists the LATEST cached state (read inside the lock, not
    // captured), so a slow older write can never clobber a newer one.
    viewModelScope.launch {
        minutesWriteMutex.withLock {
            rebuildHabitList()
            try {
                habitsRepo.persistDatabase(Uri.parse(uriString), context, cachedPhoneDb)
                HabitsDataChangedBus.emit()
                HabitListWidgetProvider.refreshAll(context)
            } catch (e: Exception) {
                _errorMessage.value = "Failed to set minutes: ${e.message}"
            }
        }
    }
}

/** Serializes minutes-slot disk writes (see [setHabitMinutesCount]). */


/**
 * Toggles the "fall back to minutes" points fallback for a sessions-primary
 * habit. Writes the shared fallback set; the fallback SOURCE resolves to
 * the minutes slot unless the habit uses the legacy generic secondary value.
 */
fun HabitViewModel.toggleMinutesFallbackHabit(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.secondaryValueFallbackHabits
        val updated = if (habitName in current) current - habitName else current + habitName
        settingsRepo.saveSecondaryValueFallbackHabits(updated)
        _settings.value = _settings.value.copy(secondaryValueFallbackHabits = updated)
        rebuildHabitList()
    }
}

/** The fallback source a minutes-primary habit uses on 0-minute days. */


/** The fallback source a minutes-primary habit uses on 0-minute days. */
fun HabitViewModel.getMinutesPrimaryFallback(habitName: String): String =
    _settings.value.minutesPrimaryFallbacks[habitName]
        ?: com.example.tail.data.MINUTES_PRIMARY_FALLBACK_SESSIONS

/**
 * Sets which value covers points on 0-minute days for a MINUTES-PRIMARY
 * habit: none, the sessions value (the default), or the second value.
 * Only non-default choices are stored, so absent = sessions.
 */


/**
 * Sets which value covers points on 0-minute days for a MINUTES-PRIMARY
 * habit: none, the sessions value (the default), or the second value.
 * Only non-default choices are stored, so absent = sessions.
 */
fun HabitViewModel.setMinutesPrimaryFallback(habitName: String, source: String) {
    viewModelScope.launch {
        val current = _settings.value.minutesPrimaryFallbacks
        val updated = if (source == com.example.tail.data.MINUTES_PRIMARY_FALLBACK_SESSIONS) {
            current - habitName
        } else {
            current + (habitName to source)
        }
        if (updated == current) return@launch
        settingsRepo.saveMinutesPrimaryFallbacks(updated)
        _settings.value = _settings.value.copy(minutesPrimaryFallbacks = updated)
        rebuildHabitList()
    }
}

/**
 * The EFFECTIVE minutes-enabled state for [habitName]: the explicit
 * toggle OR any timer-widget connection (which forces minutes on),
 * minus max-1 habits (which force minutes off). See
 * [com.example.tail.data.effectiveMinutesEnabled].
 */


/**
 * The EFFECTIVE minutes-enabled state for [habitName]: the explicit
 * toggle OR any timer-widget connection (which forces minutes on),
 * minus max-1 habits (which force minutes off). See
 * [com.example.tail.data.effectiveMinutesEnabled].
 */
fun HabitViewModel.isMinutesEnabled(habitName: String): Boolean {
    val s = _settings.value
    return effectiveMinutesEnabled(
        habitName,
        s.minutesEnabledHabits,
        s.pcWidgetHabits,
        s.widgetTriggerHabits,
        s.mediaHabits,
        s.bridgeMovieHabits,
        s.widgetTimerMinutesPrimary,
        s.maxOneHabits,
        s.habitTimerHabits,
        s.habitCountdownHabits
    )
}

/**
 * True when minutes is forced ON by a timer-widget connection (PC
 * widget, phone bubble trigger), a media tracker, or the movie bridge —
 * the edit panel shows the minutes toggle as locked-on for these habits.
 */


/**
 * True when minutes is forced ON by a timer-widget connection (PC
 * widget, phone bubble trigger), a media tracker, or the movie bridge —
 * the edit panel shows the minutes toggle as locked-on for these habits.
 */
fun HabitViewModel.isMinutesForcedByWidget(habitName: String): Boolean {
    val s = _settings.value
    return habitName in s.pcWidgetHabits ||
        habitName in s.widgetTriggerHabits ||
        habitName in s.mediaHabits ||
        habitName in s.bridgeMovieHabits
}

/**
 * Toggles the per-habit minutes value on/off.
 *
 * Refuses to change habits whose minutes state is forced: max-1 habits
 * (never minutes) and timer-widget/media/movie-connected habits (always
 * minutes). Turning minutes OFF also clears the minutes-primary role,
 * its fallback choice and a minutes-sourced points fallback, since none
 * can work without the minutes value. Stored minutes DATA is never
 * deleted — only the feature flags change.
 */


/**
 * Toggles the per-habit minutes value on/off.
 *
 * Refuses to change habits whose minutes state is forced: max-1 habits
 * (never minutes) and timer-widget/media/movie-connected habits (always
 * minutes). Turning minutes OFF also clears the minutes-primary role,
 * its fallback choice and a minutes-sourced points fallback, since none
 * can work without the minutes value. Stored minutes DATA is never
 * deleted — only the feature flags change.
 */
fun HabitViewModel.toggleMinutesEnabled(habitName: String) {
    viewModelScope.launch {
        val s = _settings.value
        if (habitName in s.maxOneHabits) return@launch
        if (isMinutesForcedByWidget(habitName)) return@launch
        val enabling = habitName !in s.minutesEnabledHabits
        val minutes = if (enabling) s.minutesEnabledHabits + habitName else s.minutesEnabledHabits - habitName
        var primary = s.widgetTimerMinutesPrimary
        var fallback = s.secondaryValueFallbackHabits
        var mpFallbacks = s.minutesPrimaryFallbacks
        var timers = s.habitTimerHabits
        var countdowns = s.habitCountdownHabits
        if (!enabling) {
            if (habitName in primary) primary = primary - habitName
            if (habitName in mpFallbacks) mpFallbacks = mpFallbacks - habitName
            // Only drop the fallback flag when its source is the minutes
            // slot; a legacy secondary_value: fallback keeps working.
            val legacyFallbackSource = habitName in s.secondaryValueHabits ||
                !cachedPhoneDb[secondaryValueKey(habitName)].isNullOrEmpty()
            if (habitName in fallback && !legacyFallbackSource) fallback = fallback - habitName
            // Turning minutes OFF also turns the per-habit tap timers OFF —
            // the stopwatch bubble and the countdown bubble both feed the
            // minutes slot, so neither can work without the minutes value.
            if (habitName in timers) timers = timers - habitName
            if (habitName in countdowns) countdowns = countdowns - habitName
        }
        settingsRepo.saveMinutesEnabledHabits(minutes)
        if (primary != s.widgetTimerMinutesPrimary) {
            settingsRepo.saveWidgetTimerMinutesPrimary(primary)
        }
        if (fallback != s.secondaryValueFallbackHabits) {
            settingsRepo.saveSecondaryValueFallbackHabits(fallback)
        }
        if (mpFallbacks != s.minutesPrimaryFallbacks) {
            settingsRepo.saveMinutesPrimaryFallbacks(mpFallbacks)
        }
        if (timers != s.habitTimerHabits) {
            settingsRepo.saveHabitTimerHabits(timers)
        }
        if (countdowns != s.habitCountdownHabits) {
            settingsRepo.saveHabitCountdownHabits(countdowns)
        }
        _settings.value = s.copy(
            minutesEnabledHabits = minutes,
            widgetTimerMinutesPrimary = primary,
            secondaryValueFallbackHabits = fallback,
            minutesPrimaryFallbacks = mpFallbacks,
            habitTimerHabits = timers,
            habitCountdownHabits = countdowns
        )
        rebuildHabitList()
    }
}

/** True when minutes (not sessions) is the habit's primary value. */


/** True when minutes (not sessions) is the habit's primary value. */
fun HabitViewModel.isMinutesPrimaryHabit(habitName: String): Boolean =
    habitName in _settings.value.widgetTimerMinutesPrimary

/**
 * Resolves the user-facing display label for a habit's value key,
 * honouring custom labels ([AppSettings.valueDisplayLabels]).
 */


/**
 * Resolves the user-facing display label for a habit's value key,
 * honouring custom labels ([AppSettings.valueDisplayLabels]).
 */
fun HabitViewModel.valueDisplayLabel(habitName: String, valueKey: String): String =
    com.example.tail.data.displayLabelForValue(
        habitName, valueKey, _settings.value.valueDisplayLabels
    )

/** The user's CUSTOM label for a value key, or null when none is set. */


/** The user's CUSTOM label for a value key, or null when none is set. */
fun HabitViewModel.customValueLabel(habitName: String, valueKey: String): String? =
    _settings.value.valueDisplayLabels[habitName]?.get(valueKey)?.takeIf { it.isNotBlank() }

/** True when the habit has the "1 max" daily cap enabled. */


/** True when the habit has the "1 max" daily cap enabled. */
fun HabitViewModel.isMaxOneHabit(habitName: String): Boolean =
    habitName in _settings.value.maxOneHabits

/**
 * Moves the currently selected habit to [targetScreenIndex].
 * Removes it from its current screen and appends it to the target screen.
 * Clears the selection after moving.
 */


/**
 * Toggles whether [habitName] appears on the day timeline (the
 * retrospective hour-by-hour view). Excluded habits are stored in a
 * set; every habit is shown by default.
 */
fun HabitViewModel.toggleTimelineExcluded(habitName: String) {
    viewModelScope.launch {
        val current = _settings.value.timelineExcludedHabits.toMutableSet()
        if (habitName in current) {
            current.remove(habitName)
        } else {
            current.add(habitName)
        }
        settingsRepo.saveTimelineExcludedHabits(current)
        _settings.value = _settings.value.copy(timelineExcludedHabits = current)
    }
}

/**
 * Toggles the "Camera" type on/off for a specific habit. Camera-enabled
 * habits are the only ones offered to the LLM as choices when a photo is
 * captured (see [com.example.tail.data.meal.VisionHabitExecutor]).
 */


/**
 * Toggles custom point ranges on/off for [habitName].
 * When enabled, the habit's points are calculated based on which range
 * the "true value" or "garmin value" falls into.
 *
 * NON-DESTRUCTIVE model (mirrors the divide-by contract): enabling ranges also
 * enables the Secondary Value feature, so the habit gets a "true value" input
 * alongside its points. The true values are preserved under
 * `secondary_value:<habitName>`; the primary key stores only the points tier.
 * Disabling ranges restores the true values back into the primary key.
 */
fun HabitViewModel.toggleCustomPointRanges(habitName: String) {
    val current = _settings.value.customPointRangesHabits.toMutableSet()
    if (habitName in current) {
        current.remove(habitName)
        val ranges = _settings.value.customPointRanges.toMutableMap()
        ranges.remove(habitName)
        _settings.value = _settings.value.copy(
            customPointRangesHabits = current,
            customPointRanges = ranges
        )
        viewModelScope.launch {
            settingsRepo.saveCustomPointRangesHabits(current)
            settingsRepo.saveCustomPointRanges(ranges)
            restoreHabitTrueValuesFromSecondary(habitName)
        }
    } else {
        current.add(habitName)
        val ranges = _settings.value.customPointRanges.toMutableMap()
        if (habitName !in ranges) {
            ranges[habitName] = List(7) { com.example.tail.data.PointRange() }
        }
        // Auto-enable Secondary Value so the habit gets a true-value input,
        // exactly like divide-by habits (the UI gate is secondaryValueHabits).
        val secValHabits = _settings.value.secondaryValueHabits.toMutableSet()
        val secValChanged = habitName !in secValHabits
        if (secValChanged) secValHabits.add(habitName)
        _settings.value = _settings.value.copy(
            customPointRangesHabits = current,
            customPointRanges = ranges,
            secondaryValueHabits = secValHabits
        )
        viewModelScope.launch {
            settingsRepo.saveCustomPointRangesHabits(current)
            settingsRepo.saveCustomPointRanges(ranges)
            if (secValChanged) settingsRepo.saveSecondaryValueHabits(secValHabits)
            recalculateHabitPointsForCustomRanges(habitName)
        }
    }
}

/**
 * Sets the custom point ranges for [habitName].
 * When ranges change, all historical entries for the habit are recalculated.
 */


/**
 * Sets the custom point ranges for [habitName].
 * When ranges change, all historical entries for the habit are recalculated.
 */
fun HabitViewModel.setCustomPointRanges(habitName: String, ranges: List<com.example.tail.data.PointRange>) {
    val rangesMap = _settings.value.customPointRanges.toMutableMap()
    rangesMap[habitName] = ranges
    _settings.value = _settings.value.copy(customPointRanges = rangesMap)
    viewModelScope.launch {
        settingsRepo.saveCustomPointRanges(rangesMap)
        // Ensure the habit is in the customPointRangesHabits set
        val currentHabits = _settings.value.customPointRangesHabits.toMutableSet()
        if (habitName !in currentHabits) {
            currentHabits.add(habitName)
            _settings.value = _settings.value.copy(customPointRangesHabits = currentHabits)
            settingsRepo.saveCustomPointRangesHabits(currentHabits)
        }
        recalculateHabitPointsForCustomRanges(habitName)
    }
}

/**
 * Recalculates all historical entries for [habitName] based on custom point ranges.
 * This is called when custom point ranges are enabled or modified.
 *
 * NON-DESTRUCTIVE: the true value source is (in priority order)
 * 1. the `secondary_value:<habitName>` slot (the canonical true-value store),
 * 2. the cached Garmin monthly data for Garmin-linked habits,
 * 3. the primary key itself (first-time migration: the pre-ranges history IS
 *    the true history).
 * The true values are always (re)written to the secondary slot before the
 * primary key is replaced with the computed points tier, so no information is
 * ever lost.
 */


/**
 * Recalculates all historical entries for [habitName] based on custom point ranges.
 * This is called when custom point ranges are enabled or modified.
 *
 * NON-DESTRUCTIVE: the true value source is (in priority order)
 * 1. the `secondary_value:<habitName>` slot (the canonical true-value store),
 * 2. the cached Garmin monthly data for Garmin-linked habits,
 * 3. the primary key itself (first-time migration: the pre-ranges history IS
 *    the true history).
 * The true values are always (re)written to the secondary slot before the
 * primary key is replaced with the computed points tier, so no information is
 * ever lost.
 */
internal suspend fun HabitViewModel.recalculateHabitPointsForCustomRanges(habitName: String) {
    val settings = _settings.value
    if (habitName !in settings.customPointRangesHabits) return

    val ranges = settings.customPointRanges[habitName] ?: return
    val uri = settings.fileUri
    if (uri.isEmpty()) return

    val loadResult = habitsRepo.loadDatabaseResult(
        android.net.Uri.parse(uri),
        context
    )
    if (loadResult !is com.example.tail.data.HabitsLoadResult.Success) return

    val db = loadResult.db.toMutableMap()
    val habitEntries = db[habitName]?.toMutableMap() ?: mutableMapOf()
    if (habitEntries.isEmpty()) return

    val secKey = com.example.tail.data.secondaryValueKey(habitName)
    val secEntries = db[secKey]?.toMutableMap() ?: mutableMapOf()
    val isGarminLinked = habitName in settings.garminHabitLinks

    for ((dateStr, rawCount) in habitEntries) {
        val trueValue: Int = when {
            secEntries.isNotEmpty() && secEntries.containsKey(dateStr) -> secEntries[dateStr]!!
            isGarminLinked -> {
                val garminType = com.example.tail.data.health.GarminType.fromKey(settings.garminHabitLinks[habitName]!!)
                val monthlyData = _garminMonthlyData.value[garminType]
                monthlyData?.get(dateStr) ?: rawCount
            }
            else -> rawCount
        }

        // Preserve the true value in the secondary slot…
        secEntries[dateStr] = trueValue
        // …and store only the points tier in the primary key.
        habitEntries[dateStr] = com.example.tail.data.calculatePointsFromRanges(trueValue, ranges)
    }

    db[habitName] = habitEntries.toSortedMap()
    db[secKey] = secEntries.toSortedMap()

    habitsRepo.saveDatabase(
        android.net.Uri.parse(uri),
        context,
        db
    )

    cachedPhoneDb = db
    rebuildHabitList()
}

/**
 * Restores a habit's primary history from its `secondary_value:<habitName>`
 * slot after custom point ranges are disabled. The secondary slot is then
 * removed (its data was duplicated back into the primary key), and the
 * auto-enabled Secondary Value membership is dropped. No-op when no secondary
 * slot exists.
 */
internal suspend fun HabitViewModel.restoreHabitTrueValuesFromSecondary(habitName: String) {
    val uri = _settings.value.fileUri
    if (uri.isEmpty()) return

    val loadResult = habitsRepo.loadDatabaseResult(
        android.net.Uri.parse(uri),
        context
    )
    if (loadResult !is com.example.tail.data.HabitsLoadResult.Success) return

    val db = loadResult.db.toMutableMap()
    val secKey = com.example.tail.data.secondaryValueKey(habitName)
    val secEntries = db[secKey] ?: return

    val habitEntries = db[habitName]?.toMutableMap() ?: mutableMapOf()
    for ((dateStr, trueValue) in secEntries) {
        habitEntries[dateStr] = trueValue
    }
    db[habitName] = habitEntries.toSortedMap()
    db.remove(secKey)

    habitsRepo.saveDatabase(
        android.net.Uri.parse(uri),
        context,
        db
    )

    cachedPhoneDb = db

    // Drop the Secondary Value membership that was auto-enabled with the
    // ranges toggle — but only if the secondary slot we just consumed was the
    // one we created (i.e. it existed). Leave it when the user enabled
    // Secondary Value independently (no slot consumed → early return above).
    val secValHabits = _settings.value.secondaryValueHabits.toMutableSet()
    if (habitName in secValHabits) {
        secValHabits.remove(habitName)
        settingsRepo.saveSecondaryValueHabits(secValHabits)
        _settings.value = _settings.value.copy(secondaryValueHabits = secValHabits)
    }

    rebuildHabitList()
}

// ════════════════════════════════════════════════════════════════════════
//  Meal Habit Engine Methods
// ════════════════════════════════════════════════════════════════════════

/** Saves all meal engine settings at once (called from Settings screen). */


/**
 * Sets the long-press action for a habit.
 * Pass [com.example.tail.data.LONG_PRESS_APP] to reset to default behaviour
 * (which removes the entry so the default kicks in).
 */
fun HabitViewModel.setHabitLongPressAction(habitName: String, action: String) {
    viewModelScope.launch {
        val current = _settings.value.habitLongPressActions.toMutableMap()
        if (action == com.example.tail.data.LONG_PRESS_APP) {
            current.remove(habitName)
        } else {
            current[habitName] = action
        }
        settingsRepo.saveHabitLongPressActions(current)
        _settings.value = _settings.value.copy(habitLongPressActions = current)
    }
}

/**
 * Sets the URI opened when long-pressing a habit whose action is
 * [com.example.tail.data.LONG_PRESS_URL]. Passing a blank [url]
 * removes the entry (long-press then falls back to app behaviour).
 *
 * The value is normalized via [com.example.tail.data.normalizeLongPressUri]:
 * any URI scheme is preserved (obsidian://, tel:, spotify:// …), bare
 * domains get an https:// prefix, and pasted-but-unencoded characters
 * (spaces in vault/file names etc.) are percent-encoded.
 */


/**
 * Sets the URI opened when long-pressing a habit whose action is
 * [com.example.tail.data.LONG_PRESS_URL]. Passing a blank [url]
 * removes the entry (long-press then falls back to app behaviour).
 *
 * The value is normalized via [com.example.tail.data.normalizeLongPressUri]:
 * any URI scheme is preserved (obsidian://, tel:, spotify:// …), bare
 * domains get an https:// prefix, and pasted-but-unencoded characters
 * (spaces in vault/file names etc.) are percent-encoded.
 */
fun HabitViewModel.setHabitLongPressUrl(habitName: String, url: String) {
    viewModelScope.launch {
        val current = _settings.value.habitLongPressUrls.toMutableMap()
        if (url.isBlank()) {
            current.remove(habitName)
        } else {
            current[habitName] = com.example.tail.data.normalizeLongPressUri(url)
        }
        settingsRepo.saveHabitLongPressUrls(current)
        _settings.value = _settings.value.copy(habitLongPressUrls = current)
    }
}

/**
 * Sets the app that should handle the long-press URL for a habit
 * (via Intent.setPackage). Pass a null/blank [packageName] to clear it,
 * which makes the URL open in the default browser again.
 */


/**
 * Sets the app that should handle the long-press URL for a habit
 * (via Intent.setPackage). Pass a null/blank [packageName] to clear it,
 * which makes the URL open in the default browser again.
 */
fun HabitViewModel.setHabitLongPressUrlApp(habitName: String, packageName: String?) {
    viewModelScope.launch {
        val current = _settings.value.habitLongPressUrlApps.toMutableMap()
        if (packageName.isNullOrBlank()) {
            current.remove(habitName)
        } else {
            current[habitName] = packageName
        }
        settingsRepo.saveHabitLongPressUrlApps(current)
        _settings.value = _settings.value.copy(habitLongPressUrlApps = current)
    }
}

/** Loads meal logs for a habit and updates the StateFlows. */


/**
 * Sets or clears the custom icon for [habitName].
 * [iconName] is the drawable resource name without extension (e.g. "bicycle"),
 * or null to clear the override and revert to the default icon.
 */
fun HabitViewModel.setHabitIcon(habitName: String, iconName: String?) {
    viewModelScope.launch {
        val current = _settings.value.habitIcons.toMutableMap()
        if (iconName == null) {
            current.remove(habitName)
        } else {
            current[habitName] = iconName
        }
        settingsRepo.saveHabitIcons(current)
        _settings.value = _settings.value.copy(habitIcons = current)
        // Choosing an installed-app icon implies the user wants that app
        // tied to the habit: auto-create the app association so long-press
        // launches it. Idempotent (no-op when already associated); the
        // user can remove it manually in edit mode's app settings.
        appPackageNameOf(iconName)?.let { pkg ->
            addHabitAppAssociation(habitName, pkg)
        }
        // Sync icon change to relay file so PC widget picks it up
        val relayUri = _settings.value.screensRelayFileUri
        if (relayUri.isNotEmpty()) {
            writeScreensRelayFile(_habitScreens.value, _activeScreenIndex.value, relayUri)
        }
        // The PC floating-widget config embeds icon overrides — refresh it
        // when an icon changes for a habit shown on the PC widget.
        if (habitName in _settings.value.pcWidgetHabits) {
            pushPcWidgetConfig()
        }
    }
}

/**
 * Sets or clears the icon SIZE override for [habitName]. [scalePercent]
 * is stored ×100 (100 = the default 20 dp icon, 150 = 1.5×, 60 = 0.6×);
 * null (or 100) clears the entry so the habit falls back to the default.
 * Applies to whichever icon source the habit uses — built-in drawable,
 * AI icon, installed-app icon, or text/emoji.
 */
fun HabitViewModel.setHabitIconScale(habitName: String, scalePercent: Int?) {
    viewModelScope.launch {
        val current = _settings.value.habitIconScales.toMutableMap()
        val normalized = scalePercent?.coerceIn(50, 200)
        if (normalized == null || normalized == 100) {
            current.remove(habitName)
        } else {
            current[habitName] = normalized
        }
        settingsRepo.saveHabitIconScales(current)
        _settings.value = _settings.value.copy(habitIconScales = current)
        // Keep the PC-widget relay in sync — it embeds icon overrides and
        // now also their sizes.
        val relayUri = _settings.value.screensRelayFileUri
        if (relayUri.isNotEmpty()) {
            writeScreensRelayFile(_habitScreens.value, _activeScreenIndex.value, relayUri)
        }
        if (habitName in _settings.value.pcWidgetHabits) {
            pushPcWidgetConfig()
        }
    }
}

/**
 * Sets or clears the note for [habitName].
 * [note] is the note text, or empty string to clear the note.
 */


/**
 * Sets or clears the note for [habitName].
 * [note] is the note text, or empty string to clear the note.
 */
fun HabitViewModel.setHabitNote(habitName: String, note: String) {
    viewModelScope.launch {
        val current = _settings.value.habitNotes.toMutableMap()
        if (note.isEmpty()) {
            current.remove(habitName)
        } else {
            current[habitName] = note
        }
        settingsRepo.saveHabitNotes(current)
        _settings.value = _settings.value.copy(habitNotes = current)
    }
}

// ── AI Icon Generation methods ───────────────────────────────────────────

/** Available models fetched from the API (or fallback). */


/** Returns true if [habitName] has the "Meal" type enabled. */
fun HabitViewModel.isMealHabit(habitName: String): Boolean {
    return habitName in _settings.value.mealHabits
}

/** Returns true if [habitName] has the "Weights" type enabled. */


/** Returns true if [habitName] has the "Weights" type enabled. */
fun HabitViewModel.isWeightsHabit(habitName: String): Boolean {
    return habitName in _settings.value.weightsHabits
}

/**
 * Returns the list of selectable graph metrics for [habitName], depending
 * on its type. All habits get Points + Value1. Secondary-value habits also
 * get Value2. Meal habits additionally get Calories, Protein, Carbs, Fat.
 */


/** Returns true if [habitName] has the secondary value feature enabled. */
fun HabitViewModel.hasSecondaryValue(habitName: String): Boolean {
    return habitName in _settings.value.secondaryValueHabits
}


/** Returns true if [habitName] is linked to a GitHub repository. */
fun HabitViewModel.isGithubHabit(habitName: String): Boolean {
    return habitName in _settings.value.githubRepoUrls
}

// ── Garmin Integration ────────────────────────────────────────────────────
