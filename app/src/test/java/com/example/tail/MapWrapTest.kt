package com.example.tail

import androidx.compose.ui.geometry.Offset
import com.example.tail.ui.map.OPEN_MAP_ZOOM
import com.example.tail.ui.map.centredMapOffset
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

    @Test
    fun `open puts the user dead centre and wraps the map around them`() {
        // User at the seam (far-east Russia / far-west America), map 2000 wide.
        val o = centredMapOffset(2000f, 500f, OPEN_MAP_ZOOM, 2000f, 1000f, 1000f, 500f)
        val world = 2000f * OPEN_MAP_ZOOM
        // Distance of the user from the screen centre, modulo the world width.
        fun offCentre(mapX: Float, offsetX: Float) = ((mapX * OPEN_MAP_ZOOM + offsetX - 500f) % world + world) % world
        assertEquals(0f, offCentre(2000f, o.x), 0.01f)
        // User in the middle of the world.
        val m = centredMapOffset(1000f, 500f, OPEN_MAP_ZOOM, 2000f, 1000f, 1000f, 500f)
        assertEquals(0f, offCentre(1000f, m.x), 0.01f)
        // User near the left edge of the flat map.
        val l = centredMapOffset(100f, 500f, OPEN_MAP_ZOOM, 2000f, 1000f, 1000f, 500f)
        assertEquals(0f, offCentre(100f, l.x), 0.01f)
        assertTrue(o.x >= 0f && o.x < world)
        assertTrue(m.x >= 0f && m.x < world)
        assertTrue(l.x >= 0f && l.x < 4000f)
    }

    @Test
    fun `vertical position is centred where possible and never leaves the map`() {
        // Map is 2× the view height: the middle is centred.
        assertEquals(-750f, centredMapOffset(0f, 500f, 2f, 2000f, 1000f, 1000f, 500f).y, 0.01f)
        // Near the top: clamped so the map's top edge stays on the screen's.
        assertEquals(0f, centredMapOffset(0f, 0f, 2f, 2000f, 1000f, 1000f, 500f).y, 0.01f)
        // Near the bottom: clamped at the map's bottom edge.
        assertEquals(-1500f, centredMapOffset(0f, 1000f, 2f, 2000f, 1000f, 1000f, 500f).y, 0.01f)
        // Map shorter than the view: top aligned, no overshoot.
        assertEquals(0f, centredMapOffset(0f, 500f, 1f, 2000f, 300f, 1000f, 500f).y, 0.01f)
    }
}
