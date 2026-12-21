package com.example.tail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.example.tail.ui.grid.GRID_COLUMNS
import com.example.tail.ui.grid.TOTAL_CELLS
import com.example.tail.ui.grid.appendWithinGrid
import com.example.tail.ui.grid.gridCellCount
import com.example.tail.ui.grid.movedWithinGrid
import com.example.tail.ui.grid.shiftAsideFor
import com.example.tail.ui.grid.trimTrailingPlaceholders
import com.example.tail.ui.grid.vacateInsertPreview
import com.example.tail.ui.grid.vacateMovePreview

/**
 * Unit tests for the habit grid's cell-list helpers ([HabitCellList.kt]):
 * every operation on a screen's names must stay inside the 8-column sheet
 * of TOTAL_CELLS cells, so the grid can never end in a ragged partial row
 * (the 83-name screens that drew a bottom row with only 3 spots). The sheet
 * is 8×11 = 88 cells since 2026-12-21; nothing here hardcodes the number.
 */
class HabitCellListTest {

    /** `h0..h{n-1}` — n fully occupied cells. */
    private fun full(n: Int) = (0 until n).map { "h$it" }

    private fun sheetWithGapAt(vararg gaps: Int): MutableList<String> =
        full(TOTAL_CELLS).toMutableList().also { list -> gaps.forEach { list[it] = "" } }

    // ── gridCellCount ─────────────────────────────────────────────────────────

    @Test
    fun `every habit count lays out whole rows, at least the full sheet`() {
        assertEquals(TOTAL_CELLS, gridCellCount(0))
        assertEquals(TOTAL_CELLS, gridCellCount(50))
        assertEquals(TOTAL_CELLS, gridCellCount(TOTAL_CELLS))
        // The reported screens: 83 names used to leave 3 cells on a last row.
        assertEquals(TOTAL_CELLS + GRID_COLUMNS, gridCellCount(TOTAL_CELLS + 1))
        assertEquals(TOTAL_CELLS + GRID_COLUMNS, gridCellCount(TOTAL_CELLS + 3))
        assertEquals(TOTAL_CELLS + 2 * GRID_COLUMNS, gridCellCount(TOTAL_CELLS + GRID_COLUMNS + 1))
        for (count in 0..200) {
            assertEquals("row remainder for $count habits", 0, gridCellCount(count) % GRID_COLUMNS)
        }
    }

    // ── trimTrailingPlaceholders ──────────────────────────────────────────────

    @Test
    fun `only trailing placeholders are dropped — embedded ones keep squares in place`() {
        assertEquals(listOf("a", "", "b"), trimTrailingPlaceholders(listOf("a", "", "b", "", "")))
        assertEquals(emptyList<String>(), trimTrailingPlaceholders(listOf("", "")))
    }

    // ── appendWithinGrid ──────────────────────────────────────────────────────

    @Test
    fun `append lands behind the last square, not behind leftover trailing placeholders`() {
        // Every cell but one holds a square, then three leftover placeholders
        // (how the Fit and Juggle screens reached 83 names on the 80-cell sheet).
        val names = full(TOTAL_CELLS - 1) + listOf("", "", "")
        val out = appendWithinGrid(names, "new")
        assertEquals(TOTAL_CELLS, out.size)
        assertEquals("new", out[TOTAL_CELLS - 1])
    }

    @Test
    fun `append takes the first placeholder once every cell of the sheet is used`() {
        val sheet = sheetWithGapAt(5, 40)
        val out = appendWithinGrid(sheet, "new")
        assertEquals(TOTAL_CELLS, out.size)
        assertEquals("new", out[5])
        assertEquals("", out[40])
    }

    @Test
    fun `append never drops the habit on a screen without a single free cell`() {
        val out = appendWithinGrid(full(TOTAL_CELLS), "new")
        assertEquals(TOTAL_CELLS + 1, out.size)
        assertEquals("new", out.last())
    }

    // ── shiftAsideFor ─────────────────────────────────────────────────────────

    @Test
    fun `shifts right into the first placeholder at or after the target`() {
        val out = shiftAsideFor(listOf("a", "b", "c", "d", "", "e"), 1)!!
        assertEquals(listOf("a", "", "b", "c", "d", "e"), out)
    }

    @Test
    fun `may extend a short list into the sheet's unused cells`() {
        val out = shiftAsideFor(full(60), 59)!!
        assertEquals(61, out.size)
        assertEquals("", out[59])
        assertEquals("h59", out[60])
    }

    @Test
    fun `a run that reaches the last cell slides left into the gap instead of off the grid`() {
        val vacated = sheetWithGapAt(10) // the caller vacated the source (10) already
        val out = shiftAsideFor(vacated, 78)!!
        assertEquals(TOTAL_CELLS, out.size)
        assertEquals("", out[78])
        assertEquals("h11", out[10])
        assertEquals("h78", out[77])
        assertEquals("h79", out[79])
    }

    @Test
    fun `the left slide uses the NEAREST placeholder before the target`() {
        val vacated = sheetWithGapAt(10, 50)
        val out = shiftAsideFor(vacated, 78)!!
        assertEquals("h51", out[50])
        assertEquals("h78", out[77])
        assertEquals("", out[10]) // untouched — the gap at 50 was nearer
    }

    @Test
    fun `no room at all is reported, never guessed`() {
        assertNull(shiftAsideFor(full(TOTAL_CELLS), 40))
        assertNull(shiftAsideFor(full(60), TOTAL_CELLS)) // a cell the list doesn't reach
        assertNull(shiftAsideFor(full(60), -1))
    }

    @Test
    fun `a list that already outgrew the sheet never grows further`() {
        val long = full(TOTAL_CELLS + 2).toMutableList().also { it[3] = "" }
        val out = shiftAsideFor(long, TOTAL_CELLS + 1)!!
        assertEquals(TOTAL_CELLS + 2, out.size)
        assertEquals("", out[TOTAL_CELLS + 1])
        assertEquals("h${TOTAL_CELLS + 1}", out[TOTAL_CELLS])
        assertEquals("h4", out[3])
    }

    // ── movedWithinGrid ────────────────────────────────────────────────────────

    @Test
    fun `onto a placeholder is a plain place`() {
        assertEquals(listOf("", "b", "a", "d"), movedWithinGrid(listOf("a", "b", "", "d"), 0, 2))
    }

    @Test
    fun `onto a square, the run between shifts right into the first gap`() {
        val out = movedWithinGrid(listOf("a", "b", "c", "d", "", "e"), 0, 2)!!
        assertEquals(listOf("", "b", "a", "c", "d", "e"), out)
    }

    @Test
    fun `onto the bottom-right corner never pushes a square off the grid`() {
        val names = full(TOTAL_CELLS) // e.g. the Fit screen's occupied last row
        val out = movedWithinGrid(names, 20, TOTAL_CELLS - 1)!!
        assertEquals(TOTAL_CELLS, out.size)
        assertEquals("h20", out[TOTAL_CELLS - 1])
        assertEquals("h21", out[20]) // the vacated source is the gap the run slid into
        assertEquals("h${TOTAL_CELLS - 1}", out[TOTAL_CELLS - 2])
        assertEquals(names.sorted(), out.sorted())
    }

    @Test
    fun `the old phantom-row sequence now stays inside the sheet`() {
        // How the Fit and Juggle screens grew to 83 names: dropping a
        // placeholder onto an occupied last cell appended a cell past the
        // grid, and moving that pushed square back left the placeholder
        // behind — three times over. Every step must now stay at 80 cells.
        var names = sheetWithGapAt(30).toList()
        val original = names.filter { it.isNotEmpty() }.sorted()
        repeat(3) {
            names = movedWithinGrid(names, names.indexOf(""), TOTAL_CELLS - 1)!!
            assertEquals(TOTAL_CELLS, names.size)
            // The square that made room is now one cell left of the target.
            names = movedWithinGrid(names, TOTAL_CELLS - 2, names.indexOf(""))!!
            assertEquals(TOTAL_CELLS, names.size)
        }
        assertEquals(original, names.filter { it.isNotEmpty() }.sorted())
    }

    @Test
    fun `a full sheet still takes a same-screen move - the vacated square is the gap`() {
        val out = movedWithinGrid(full(TOTAL_CELLS), 4, 40)!!
        assertEquals("h4", out[40])
        assertEquals("h5", out[4])
        assertEquals("h40", out[39])
        assertEquals(TOTAL_CELLS, out.size)
    }

    @Test
    fun `a move to a cell outside the screen is refused`() {
        assertNull(movedWithinGrid(listOf("a", "b"), 0, TOTAL_CELLS))
        assertNull(movedWithinGrid(listOf("a", "b"), 5, 1))
    }

    // ── drag previews ─────────────────────────────────────────────────────────

    @Test
    fun `move preview is the commit with only the landing cell left for the overlay`() {
        val names = sheetWithGapAt(20).toList()
        val commit = movedWithinGrid(names, 10, TOTAL_CELLS - 1)!!
        assertEquals(
            commit.mapIndexed { i, name -> if (i == TOTAL_CELLS - 1) "" else name },
            vacateMovePreview(names, 10, TOTAL_CELLS - 1)
        )
        // Past the end of a short list the preview pads up to the landing cell.
        val padded = vacateMovePreview(full(60), 5, 70)
        assertEquals(71, padded.size)
        assertEquals("", padded[5])
        assertEquals("", padded[70])
        // A refused move shows no preview at all.
        assertEquals(full(60), vacateMovePreview(full(60), 5, TOTAL_CELLS))
    }

    @Test
    fun `insert preview shifts aside like the drop, or shows nothing when the screen is full`() {
        val names = sheetWithGapAt(20).toList()
        val preview = vacateInsertPreview(names, TOTAL_CELLS - 1)
        assertEquals(TOTAL_CELLS, preview.size)
        assertEquals("h21", preview[20])
        assertEquals("", preview[TOTAL_CELLS - 1])
        assertEquals(full(TOTAL_CELLS), vacateInsertPreview(full(TOTAL_CELLS), 40))
        assertEquals(full(60), vacateInsertPreview(full(60), TOTAL_CELLS)) // not a cell of this screen
    }
}
