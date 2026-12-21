package com.example.tail.ui.grid

// Cell-list helpers for the habit grid's screens (2026-12-21).
//
// A screen's cell list is its ordered habit names, where "" is an embedded
// placeholder (an empty square that keeps the habits after it in place). The
// grid itself is a fixed GRID_COLUMNS × GRID_ROWS sheet of TOTAL_CELLS cells,
// so every list operation below is bounded by it: moves may slide squares
// around but can never push one past the sheet's last cell. Lists that did
// outgrow it rendered as extra ragged rows — on the former 8×10 sheet, 83
// names drew 10 full rows plus a bottom row with only 3 spots.

/** Drops trailing placeholders: cells past the end of a list are empty anyway. */
internal fun trimTrailingPlaceholders(names: List<String>): List<String> =
    names.dropLastWhile { it.isEmpty() }

/**
 * Number of cells the grid lays out for [habitCount] habits: the full 8×11
 * sheet at minimum, otherwise the habits rounded up to whole rows — so the
 * grid never ends in a partial row.
 */
internal fun gridCellCount(habitCount: Int): Int =
    maxOf(TOTAL_CELLS, (habitCount + GRID_COLUMNS - 1) / GRID_COLUMNS * GRID_COLUMNS)

/**
 * Puts [name] on the end of [names], inside the grid: trailing placeholders
 * are dropped first, and a list that already fills all [TOTAL_CELLS] cells
 * takes the habit in its first placeholder instead. Only a screen with no
 * free cell at all grows past the sheet (the habit is never dropped).
 */
internal fun appendWithinGrid(names: List<String>, name: String): List<String> {
    val base = trimTrailingPlaceholders(names)
    if (base.size < TOTAL_CELLS) return base + name
    val slot = base.indexOfFirst { it.isEmpty() }
    return if (slot < 0) base + name else base.toMutableList().also { it[slot] = name }
}

/**
 * Makes room at cell [toIdx] with the grid's shift-right semantics: the
 * square at [toIdx] and every following one slide one cell right until they
 * fill the first empty placeholder at or after [toIdx] — a cell past the end
 * of a short list counts, so a list may grow, but never past the sheet's
 * last cell. When that run already reaches the last cell, the run BEFORE
 * [toIdx] slides left into the nearest placeholder instead, so nothing is
 * pushed off the grid. A list that has already outgrown the sheet (a flat
 * order with more habits than it holds, or screens merged by deleteScreen)
 * gets the same rule over its own length, so it never grows further either.
 *
 * Pure: returns the new list with cell [toIdx] left empty, or null when
 * there is no room at all — the caller must then leave its screen untouched.
 */
internal fun shiftAsideFor(names: List<String>, toIdx: Int): List<String>? {
    if (toIdx < 0 || toIdx >= maxOf(names.size, TOTAL_CELLS)) return null
    val cur = names.toMutableList()
    // First empty cell at or after the target: inside the list, or past its
    // end while that is still inside the sheet.
    var emptySlot = -1
    for (i in toIdx until maxOf(cur.size, TOTAL_CELLS)) {
        if (i >= cur.size || cur[i].isEmpty()) {
            emptySlot = i
            break
        }
    }
    if (emptySlot >= 0) {
        while (cur.size <= emptySlot) cur.add("")
        for (i in emptySlot downTo toIdx + 1) cur[i] = cur[i - 1]
    } else {
        // No room on the right before the last cell: slide the run before
        // the target left, into the nearest placeholder.
        var gap = -1
        for (i in toIdx - 1 downTo 0) {
            if (cur[i].isEmpty()) {
                gap = i
                break
            }
        }
        if (gap < 0) return null
        for (i in gap until toIdx) cur[i] = cur[i + 1]
    }
    cur[toIdx] = ""
    return cur
}

/**
 * The cell list after moving the square at [fromIdx] onto [toIdx]: a free
 * target (placeholder, or past the end of a short list) simply takes it; an
 * occupied one is made room for with [shiftAsideFor]. Null when there is no
 * room at all — the screen must then stay as it is.
 */
internal fun movedWithinGrid(names: List<String>, fromIdx: Int, toIdx: Int): List<String>? {
    if (fromIdx !in names.indices || toIdx < 0 || toIdx >= maxOf(names.size, TOTAL_CELLS)) {
        return null
    }
    val current = names.toMutableList()
    val habitToMove = current[fromIdx]
    current[fromIdx] = ""  // vacate source — the gap the displaced squares fill
    if (toIdx in current.indices && current[toIdx].isNotEmpty()) {
        val shifted = shiftAsideFor(current, toIdx) ?: return null
        current.clear()
        current.addAll(shifted)
    }
    while (current.size <= toIdx) current.add("")
    current[toIdx] = habitToMove
    return current
}

/**
 * Live drag preview for a same-screen move: mirrors [movedWithinGrid] (the
 * commit) but leaves BOTH the vacated source cell and the target cell
 * empty — the dragged habit itself floats under the finger as an overlay.
 * A move with no room shows no preview; it is rejected all the same.
 */
internal fun vacateMovePreview(names: List<String>, fromIdx: Int, toIdx: Int): List<String> {
    if (fromIdx == toIdx || fromIdx !in names.indices) return names
    if (toIdx < 0 || toIdx >= maxOf(names.size, TOTAL_CELLS)) return names
    val cur = names.toMutableList()
    cur[fromIdx] = ""
    if (toIdx !in cur.indices || cur[toIdx].isEmpty()) {
        while (cur.size <= toIdx) cur.add("")
        return cur
    }
    return shiftAsideFor(cur, toIdx) ?: names
}

/**
 * Live drag preview for a cross-screen drop: the dragged habit (not in
 * [names] yet) will land at [toIdx]; displaced habits shift right and the
 * landing cell is left empty for the floating overlay. A target with no
 * free cell shows no preview — the drop is rejected all the same.
 */
internal fun vacateInsertPreview(names: List<String>, toIdx: Int): List<String> {
    if (toIdx < 0 || toIdx >= maxOf(names.size, TOTAL_CELLS)) return names
    val cur = names.toMutableList()
    while (cur.size <= toIdx) cur.add("")
    if (toIdx !in cur.indices || cur[toIdx].isEmpty()) return cur
    return shiftAsideFor(cur, toIdx) ?: names
}
