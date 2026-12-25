package com.example.tail

import androidx.compose.ui.geometry.Offset
import com.example.tail.ui.map.panMapOffset
import com.example.tail.ui.map.visibleMapShifts
import com.example.tail.ui.map.wrapOffsetX
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapWrapTest {

    @Test
    fun `offset is folded into one world width`() {
        assertEquals(0f, wrapOffsetX(0f, 1000f), 1e-4f)
        assertEquals(0f, wrapOffsetX(1000f, 1000f), 1e-4f)
        assertEquals(0f, wrapOffsetX(-1000f, 1000f), 1e-4f)
        assertEquals(250f, wrapOffsetX(1250f, 1000f), 1e-4f)
        // Panning left past the edge comes around the other side.
        assertEquals(750f, wrapOffsetX(-250f, 1000f), 1e-4f)
    }

    @Test
    fun `degenerate width is safe`() {
        assertEquals(0f, wrapOffsetX(50f, 0f), 1e-4f)
        assertEquals(0f, wrapOffsetX(Float.NaN, 100f), 1e-4f)
    }

    @Test
    fun `whole world on screen shows the centre copy only`() {
        assertEquals(listOf(0f), visibleMapShifts(0f, 1000f, 1000f))
    }

    @Test
    fun `a copy at the right edge shows its neighbour on the left`() {
        assertEquals(listOf(-2000f, 0f), visibleMapShifts(100f, 2000f, 1000f))
    }

    @Test
    fun `pan wraps x at every zoom and moves y only when zoomed`() {
        val panned = panMapOffset(Offset(10f, 40f), -30f, 25f, 1f, 1000f)
        assertEquals(980f, panned.x, 1e-4f)
        assertEquals(40f, panned.y, 1e-4f)

        val zoomed = panMapOffset(Offset(10f, 40f), 30f, 25f, 2f, 1000f)
        assertEquals(40f, zoomed.x, 1e-4f)
        assertEquals(65f, zoomed.y, 1e-4f)
        assertTrue(panned.x >= 0f && panned.x < 1000f)
    }
}
