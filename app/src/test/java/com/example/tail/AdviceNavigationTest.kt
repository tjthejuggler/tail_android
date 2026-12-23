package com.example.tail

import com.example.tail.data.AdviceItem
import com.example.tail.ui.advice.AdviceUiState
import com.example.tail.ui.advice.stepAdvice
import com.example.tail.ui.advice.stepBackAdvice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AdviceNavigationTest {

    private val items = (1L..4L).map { AdviceItem(id = it, text = "advice $it") }

    @Test
    fun `swipe back with empty history still moves to another advice`() {
        val start = AdviceUiState(items = items, currentIndex = 2, history = emptyList())

        val next = stepBackAdvice(start, random = 0.1f)

        assertTrue(next.currentIndex != start.currentIndex)
        assertEquals(listOf(2), next.history)
    }

    @Test
    fun `swipe back never dead-ends across many alternating swipes`() {
        var state = AdviceUiState(items = items, currentIndex = 0, history = emptyList())

        repeat(50) {
            var before = state.currentIndex
            state = stepBackAdvice(state, random = (it % 7) * 0.13f)
            assertTrue(state.currentIndex != before)
            before = state.currentIndex
            state = stepAdvice(state, random = (it % 5) * 0.17f)
            assertTrue(state.currentIndex != before)
        }
    }

    @Test
    fun `swipe back returns along the remembered history first`() {
        val state = AdviceUiState(items = items, currentIndex = 3, history = listOf(0, 3, 1))

        val next = stepBackAdvice(state, random = 0f)

        assertEquals(1, next.currentIndex)
        assertEquals(listOf(0, 3), next.history)
    }

    @Test
    fun `forward step moves and remembers the previous index`() {
        val state = AdviceUiState(items = items, currentIndex = 1, history = emptyList())

        val next = stepAdvice(state, random = 0.99f)

        assertTrue(next.currentIndex != 1)
        assertEquals(listOf(1), next.history)
    }

    @Test
    fun `history is capped`() {
        var state = AdviceUiState(items = items, currentIndex = 0)

        repeat(1200) { state = stepAdvice(state, random = (it % 11) * 0.08f) }

        assertTrue(state.history.size <= 500)
    }

    @Test
    fun `single or empty list does not change`() {
        val single = AdviceUiState(items = items.take(1), currentIndex = 0)
        assertSame(single, stepAdvice(single, 0.5f))
        assertSame(single, stepBackAdvice(single, 0.5f))

        val empty = AdviceUiState()
        assertSame(empty, stepBackAdvice(empty, 0.5f))
    }
}
