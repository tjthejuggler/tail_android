package com.example.tail.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.example.tail.data.CountdownEndAlert
import com.example.tail.ui.timer.COUNTDOWN_MAX_SECONDS
import com.example.tail.ui.timer.withCountdownType
import kotlinx.coroutines.launch

// Per-habit "Habit Timer" (countdown) type — ViewModel side. Split into its
// own small file (2026-12-21) instead of growing HabitViewModelScreens.kt
// further; the stopwatch twin it mirrors is [toggleHabitStopwatch] there.

/**
 * Toggles the per-habit "Habit Timer" (COUNTDOWN) type for [habitName]
 * (edit-mode toggle "⏲ Habit Timer"). When enabled, tapping the habit in the
 * grid starts the floating bubble in countdown mode: it counts down to a
 * wall-clock end and records the FULL length at zero (stopping it early
 * records the elapsed minutes instead).
 *
 * The two tap-timer types are mutually exclusive per habit: enabling this
 * turns the habit's Habit Stopwatch OFF ([toggleHabitStopwatch] does the
 * mirror). Like the stopwatch, enabling forces minutes ON and makes MINUTES
 * the primary value — the countdown feeds the minutes slot; turning the
 * minutes value OFF elsewhere clears this type too. Max-1 habits (no
 * duration) are refused. The remembered length is kept when the type is
 * turned off, so re-enabling starts with the same length again.
 */
fun HabitViewModel.toggleHabitCountdown(habitName: String) {
    viewModelScope.launch {
        val s = _settings.value
        if (habitName in s.maxOneHabits) return@launch
        val enabling = habitName !in s.habitCountdownHabits
        val types = withCountdownType(s.habitTimerHabits, s.habitCountdownHabits, habitName, enabling)
        var minutes = s.minutesEnabledHabits
        var primary = s.widgetTimerMinutesPrimary
        if (enabling) {
            if (habitName !in minutes) minutes = minutes + habitName
            if (habitName !in primary) primary = primary + habitName
        }
        settingsRepo.saveHabitCountdownHabits(types.countdown)
        if (types.stopwatch != s.habitTimerHabits) settingsRepo.saveHabitTimerHabits(types.stopwatch)
        if (minutes != s.minutesEnabledHabits) settingsRepo.saveMinutesEnabledHabits(minutes)
        if (primary != s.widgetTimerMinutesPrimary) settingsRepo.saveWidgetTimerMinutesPrimary(primary)
        _settings.value = s.copy(
            habitTimerHabits = types.stopwatch,
            habitCountdownHabits = types.countdown,
            minutesEnabledHabits = minutes,
            widgetTimerMinutesPrimary = primary
        )
        rebuildHabitList()
    }
}

/**
 * Remembers the "Habit Timer" countdown length for [habitName], in SECONDS —
 * called when a length is entered in the first-tap dialog and whenever the
 * hours / minutes / seconds fields change in the edit-mode section. The next
 * single tap on the habit then starts the countdown with this length
 * immediately. Values outside 1..[COUNTDOWN_MAX_SECONDS] are ignored.
 */
fun HabitViewModel.setHabitCountdownLength(habitName: String, seconds: Int) {
    if (seconds !in 1..COUNTDOWN_MAX_SECONDS) return
    viewModelScope.launch {
        val s = _settings.value
        if (s.habitCountdownSeconds[habitName] == seconds) return@launch
        val updated = s.habitCountdownSeconds + (habitName to seconds)
        settingsRepo.saveHabitCountdownSeconds(updated)
        _settings.value = s.copy(habitCountdownSeconds = updated)
    }
}

/**
 * Sets what plays when [habitName]'s "Habit Timer" countdown reaches zero
 * (edit-mode, under the "⏲ Habit Timer" switch);
 * [com.example.tail.data.CountdownEndAlert.NONE] silences it. Habits with no
 * entry use the default alert.
 */
fun HabitViewModel.setHabitCountdownAlert(habitName: String, alert: CountdownEndAlert) {
    viewModelScope.launch {
        val s = _settings.value
        if (s.habitCountdownAlerts[habitName] == alert.name) return@launch
        val updated = s.habitCountdownAlerts + (habitName to alert.name)
        settingsRepo.saveHabitCountdownAlerts(updated)
        _settings.value = s.copy(habitCountdownAlerts = updated)
    }
}

/**
 * Remembers the custom MP3 ([uri], a persisted content URI) for the MP3 alert
 * of [habitName]; null goes back to the bundled default MP3.
 */
fun HabitViewModel.setHabitCountdownMp3(habitName: String, uri: String?) {
    viewModelScope.launch {
        val s = _settings.value
        if (s.habitCountdownMp3Uris[habitName] == uri) return@launch
        val updated = if (uri == null) s.habitCountdownMp3Uris - habitName else s.habitCountdownMp3Uris + (habitName to uri)
        settingsRepo.saveHabitCountdownMp3Uris(updated)
        _settings.value = s.copy(habitCountdownMp3Uris = updated)
    }
}
