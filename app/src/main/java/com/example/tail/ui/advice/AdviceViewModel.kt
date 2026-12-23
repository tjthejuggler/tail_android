package com.example.tail.ui.advice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.tail.data.AdviceItem
import com.example.tail.data.AdviceRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

data class AdviceUiState(
    /** All advice items. */
    val items: List<AdviceItem> = emptyList(),
    /** Current index for the banner display. */
    val currentIndex: Int = 0,
    /** History of shown indices (for swipe-back). */
    val history: List<Int> = emptyList()
)

class AdviceViewModel(private val repo: AdviceRepository) : ViewModel() {

    private val _state = MutableStateFlow(AdviceUiState())
    val state: StateFlow<AdviceUiState> = _state

    init {
        viewModelScope.launch {
            repo.observeAll().collect { list ->
                _state.update { old ->
                    val idx = old.currentIndex
                    val newIdx = if (list.isEmpty()) 0 else idx.coerceIn(0, list.size - 1)
                    old.copy(items = list, currentIndex = newIdx)
                }
            }
        }
    }

    /** Called on screen entry – picks a fresh random index. */
    fun randomizeOnEntry() {
        _state.update { old ->
            if (old.items.isEmpty()) return@update old
            val newIdx = (0 until old.items.size).random()
            old.copy(currentIndex = newIdx)
        }
    }

    /** Swipe right → show next random advice (not the same as current). */
    fun nextRandom() {
        _state.update { old -> stepAdvice(old, random = Random.nextFloat()) }
    }

    /**
     * Swipe left → go back to previously shown advice. With no history left
     * (fresh entry, or swiped back to the start) it falls through to a
     * random advice instead of doing nothing, so the banner never dead-ends.
     */
    fun previous() {
        _state.update { old -> stepBackAdvice(old, random = Random.nextFloat()) }
    }

    // ── Settings dialog operations ────────────────────────────────────────────

    fun addAdvice(text: String) {
        if (text.isBlank()) return
        viewModelScope.launch { repo.add(text.trim()) }
    }

    fun updateAdvice(entity: AdviceItem, newText: String) {
        if (newText.isBlank()) return
        viewModelScope.launch { repo.update(entity.copy(text = newText.trim())) }
    }

    fun deleteAdvice(id: Long) {
        viewModelScope.launch { repo.delete(id) }
    }

    // ── Notes operations ──────────────────────────────────────────────────────

    /** Save notes for a specific advice item. Empty/blank → null. */
    fun saveNotes(adviceId: Long, notes: String) {
        val trimmed = notes.trim().ifBlank { null }
        viewModelScope.launch { repo.updateNotes(adviceId, trimmed) }
    }
}

/** Upper bound on remembered history so it can never grow without limit. */
private const val ADVICE_HISTORY_MAX = 500

/**
 * Pure step forward for the advice banner: lands on a different item when
 * one exists, remembering where we came from. [random] is a float in [0, 1).
 */
internal fun stepAdvice(state: AdviceUiState, random: Float): AdviceUiState {
    if (state.items.size <= 1) return state
    val newIdx = pickOtherIndex(state.items.size, state.currentIndex, random)
    return state.copy(
        currentIndex = newIdx,
        history = (state.history + state.currentIndex).takeLast(ADVICE_HISTORY_MAX)
    )
}

/**
 * Pure step back for the advice banner: returns to the last remembered
 * item, or — once the history is used up — jumps to a different item so
 * both swipe directions always do something.
 */
internal fun stepBackAdvice(state: AdviceUiState, random: Float): AdviceUiState {
    if (state.items.size <= 1) return state
    val prevIdx = state.history.lastOrNull()
        ?: return stepAdvice(state, random)
    return state.copy(
        currentIndex = prevIdx,
        history = state.history.dropLast(1)
    )
}

/** An index in [0, size) that is not [current], chosen by [random]. */
private fun pickOtherIndex(size: Int, current: Int, random: Float): Int {
    // "Exclude current" is just a shifted random draw over the others.
    val offset = ((random.coerceIn(0f, 0.999999f)) * (size - 1)).toInt()
    return if (offset >= current) offset + 1 else offset
}

class AdviceViewModelFactory(private val repo: AdviceRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return AdviceViewModel(repo) as T
    }
}
