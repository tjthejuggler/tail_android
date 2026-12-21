package com.example.tail.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.example.tail.data.LONG_PRESS_APP
import com.example.tail.data.LONG_PRESS_CAMERA
import com.example.tail.data.LONG_PRESS_DETAILS
import kotlinx.coroutines.launch

// ── Habit Link Association methods ─────────────────────────────────────
// The sibling of the app-association methods in HabitViewModelScreens.kt:
// an ordered list of links per habit (AppSettings.habitLinkAssociations).

/**
 * Appends [urls] to the links associated with [habitName]. Values are
 * normalized with [com.example.tail.data.normalizeLongPressUri] (bare domains
 * get an https:// prefix, pasted-but-unencoded characters are percent-encoded)
 * and links already associated are skipped.
 */
fun HabitViewModel.addHabitLinkAssociations(habitName: String, urls: List<String>) {
    val normalized = urls
        .map { com.example.tail.data.normalizeLongPressUri(it) }
        .filter { it.isNotEmpty() }
        .distinct()
    if (normalized.isEmpty()) return
    viewModelScope.launch {
        val associations = _settings.value.habitLinkAssociations.toMutableMap()
        val current = associations[habitName]?.toMutableList() ?: mutableListOf()
        var changed = false
        for (url in normalized) {
            if (url !in current) {
                current.add(url)
                changed = true
            }
        }
        if (changed) {
            associations[habitName] = current
            settingsRepo.saveHabitLinkAssociations(associations)
            _settings.value = _settings.value.copy(habitLinkAssociations = associations)
        }
        // Associating a link expresses "long-press opens this link" — reset a
        // stored meal action (details/camera) that would silently shadow it,
        // exactly like associating an app does. The explicit "url" action is
        // left alone.
        if (_settings.value.habitLongPressActions[habitName] in listOf(
                LONG_PRESS_DETAILS, LONG_PRESS_CAMERA
            )
        ) {
            setHabitLongPressAction(habitName, LONG_PRESS_APP)
        }
    }
}

/**
 * Removes a link association from [habitName]. If this was the last link,
 * the habit name key is removed entirely.
 */
fun HabitViewModel.removeHabitLinkAssociation(habitName: String, url: String) {
    viewModelScope.launch {
        val associations = _settings.value.habitLinkAssociations.toMutableMap()
        val current = associations[habitName]?.toMutableList() ?: return@launch
        current.remove(url)
        if (current.isEmpty()) {
            associations.remove(habitName)
        } else {
            associations[habitName] = current
        }
        settingsRepo.saveHabitLinkAssociations(associations)
        _settings.value = _settings.value.copy(habitLinkAssociations = associations)
    }
}

/**
 * Moves a link within [habitName]'s ordered list from [fromIndex] to
 * [toIndex]. Used for reordering via up/down arrows.
 */
fun HabitViewModel.moveHabitLinkAssociation(habitName: String, fromIndex: Int, toIndex: Int) {
    viewModelScope.launch {
        val associations = _settings.value.habitLinkAssociations.toMutableMap()
        val current = associations[habitName]?.toMutableList() ?: return@launch
        if (fromIndex !in current.indices || toIndex !in current.indices) return@launch
        val item = current.removeAt(fromIndex)
        current.add(toIndex, item)
        associations[habitName] = current
        settingsRepo.saveHabitLinkAssociations(associations)
        _settings.value = _settings.value.copy(habitLinkAssociations = associations)
    }
}
