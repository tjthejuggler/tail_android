package com.example.tail.ui.map

import androidx.compose.ui.geometry.Offset

/**
 * Horizontal wrap-around for the world map.
 *
 * The canvas transform is `screen = map * scale + offset`, so the world's left
 * edge (map x = 0) sits at screen x = [offsetX]. Because the map is a cylinder,
 * offset X and offset X + k * worldWidth show the same thing; folding the
 * offset into `[0, worldWidth)` keeps it from growing without bound while
 * panning and makes the other side of the world come around with no seam.
 */
internal fun wrapOffsetX(offsetX: Float, worldWidth: Float): Float {
    if (worldWidth <= 0f || offsetX.isFinite().not()) return 0f
    return ((offsetX % worldWidth) + worldWidth) % worldWidth
}

/**
 * Canvas X shifts (in screen px) of the world copies that can be seen when the
 * folded offset is [offsetX]: the copy at `offsetX` itself and its neighbours
 * one world width to either side.
 */
internal fun visibleMapShifts(offsetX: Float, worldWidth: Float, viewWidth: Float): List<Float> =
    listOf(-worldWidth, 0f, worldWidth).filter {
        offsetX + it < viewWidth && offsetX + it + worldWidth > 0f
    }

/**
 * Zoom level the map opens at. At 1× the whole world is exactly one screen
 * wide, so nothing can be centred; at 2× any point of the world can be put
 * in the middle of the screen.
 */
internal const val OPEN_MAP_ZOOM = 2f

/**
 * Pan offset that puts the map point ([mapX], [mapY]) in the centre of a
 * [viewWidth] × [viewHeight] view at [scale]. X wraps like the map itself;
 * Y is clamped so the view never leaves the map (the point is centred
 * vertically where the map is tall enough, otherwise the nearest edge is
 * shown).
 */
internal fun centredMapOffset(
    mapX: Float,
    mapY: Float,
    scale: Float,
    mapWidth: Float,
    mapHeight: Float,
    viewWidth: Float,
    viewHeight: Float
): Offset {
    val worldHeight = mapHeight * scale
    val freeY = (worldHeight - viewHeight).coerceAtLeast(0f)
    val y = (viewHeight / 2f - mapY * scale).coerceIn(-freeY, 0f)
    return Offset(
        wrapOffsetX(viewWidth / 2f - mapX * scale, mapWidth * scale),
        y
    )
}

/**
 * New pan offset for a drag of ([dx], [dy]) screen px. The map wraps
 * horizontally at every zoom level (the other side comes around), so X is
 * always applied and folded; Y only moves once zoomed in, where there is
 * something to pan to.
 */
internal fun panMapOffset(
    current: Offset,
    dx: Float,
    dy: Float,
    scale: Float,
    mapWidth: Float
): Offset = Offset(
    wrapOffsetX(current.x + dx, mapWidth * scale),
    if (scale > 1f) current.y + dy else current.y
)
