package com.example.tail.ui.grid

import android.graphics.Bitmap
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Per-habit placement of the background texture tile, so no two squares show
 * the exact same crop of the brushed-metal artwork. The tile is still the
 * tier's own artwork, just zoomed / turned / shifted / mirrored a little.
 *
 * @property zoom      extra zoom on top of what is needed to cover the square (1 = none).
 * @property rotationDeg  clockwise rotation in degrees.
 * @property offsetX    horizontal shift, as a fraction (-1..1) of the slack the zoom leaves.
 * @property offsetY    vertical shift, same units.
 * @property flipX      mirror left/right.
 * @property flipY      mirror top/bottom.
 * @property alpha      overlay opacity (0..1).
 */
data class TileVariation(
    val zoom: Float,
    val rotationDeg: Float,
    val offsetX: Float,
    val offsetY: Float,
    val flipX: Boolean,
    val flipY: Boolean,
    val alpha: Float
) {
    /**
     * Scale the tile needs to still fully cover a rect of shape [aspect]
     * (width / height, 1 = square) after rotation — a rotated wide, short
     * rect needs far more cover than a square does, or its corners open up.
     */
    fun coverScale(aspect: Float = 1f): Float {
        val rad = Math.toRadians(rotationDeg.toDouble())
        val c = abs(cos(rad)).toFloat()
        val sn = abs(sin(rad)).toFloat()
        val a = aspect.coerceAtLeast(0.05f)
        return zoom * maxOf(c + sn / a, sn * a + c)
    }

    /**
     * Centre shift (x, y, in px) of the tile over a rect of [width] ×
     * [height]: the offset fractions scaled to the largest shift that still
     * keeps every corner covered AFTER rotation. A tilted tile has far less
     * room than a straight one (none at all without zoom), so this is what
     * stops a corner opening up.
     */
    fun centreShift(width: Float, height: Float): Pair<Float, Float> {
        val rad = Math.toRadians(rotationDeg.toDouble())
        val c = abs(cos(rad)).toFloat()
        val sn = abs(sin(rad)).toFloat()
        val s = coverScale(width / height.coerceAtLeast(0.5f))
        // Room left inside the tile, in the tile's own (un-rotated) axes.
        val slackX = (s * width - (c * width + sn * height)) / 2f
        val slackY = (s * height - (sn * width + c * height)) / 2f
        // |c·tx| + |sn·ty| ≤ (c + sn)·m must stay within BOTH slacks.
        val m = minOf(slackX, slackY).coerceAtLeast(0f) / (c + sn).coerceAtLeast(1e-4f)
        return offsetX * m to offsetY * m
    }

    /**
     * Where crop point [u], [v] (0..1 across the rect, of shape [aspect])
     * lands on the tile. Inverse of the transform the grid draws: shift the
     * centre, un-rotate, un-zoom, un-mirror. Result may sit outside 0..1 on
     * overhang.
     */
    fun tilePoint(u: Float, v: Float, aspect: Float = 1f): Pair<Float, Float> {
        val a = aspect.coerceAtLeast(0.05f)
        val (sx, sy) = centreShift(a, 1f)
        val s = coverScale(a)
        val px = u - 0.5f - sx / a
        val py = v - 0.5f - sy
        val rad = Math.toRadians(rotationDeg.toDouble())
        val c = cos(rad).toFloat()
        val sn = sin(rad).toFloat()
        // Inverse (counter-clockwise) rotation
        val rx = (px * c + py * sn) / s
        val ry = (-px * sn + py * c) / s
        return (if (flipX) -rx else rx) + 0.5f to ((if (flipY) -ry else ry) + 0.5f)
    }
}

// Fold + avalanche the name (murmur3-style) so names that differ by one
// character or digit ("Push-ups 1", "Push-ups 2") still get unrelated seeds.
private fun seedFold(seed: String): Long {
    var h = -0x61c8864680b583ebL
    for (c in seed) {
        h = h xor c.code.toLong()
        h *= 0xff51afd7ed558ccduL.toLong()
        h = h xor (h ushr 33)
    }
    h *= -0xae502812aa7333L
    h = h xor (h ushr 33)
    h *= 0xc4ceb9fe1a85ec53uL.toLong()
    return h xor (h ushr 33)
}

/** The zoom above 1 a placement may use. Kept small: the tiles are 256 px and wide bands of tone, so a big zoom just shows one flat band. */
private const val MAX_EXTRA_ZOOM = 0.22f
private const val MAX_TILT_DEG = 32f
private const val CANDIDATES = 12
private const val DETAIL_GRID = 16

private fun Random.nextVariation(quarterTurn: Boolean) = TileVariation(
    zoom = if (quarterTurn) 1f else 1.02f + nextFloat() * MAX_EXTRA_ZOOM,
    rotationDeg = if (quarterTurn) 90f * nextInt(4) else (nextFloat() * 2f - 1f) * MAX_TILT_DEG,
    offsetX = if (quarterTurn) 0f else nextFloat() * 2f - 1f,
    offsetY = if (quarterTurn) 0f else nextFloat() * 2f - 1f,
    flipX = nextBoolean(),
    flipY = nextBoolean(),
    alpha = 0.80f + nextFloat() * 0.15f
)

/**
 * Spread of light and dark over the part of the tile this crop shows (0..1
 * luminance units; a flat band scores ~0, the full tiles score ~0.10–0.12).
 */
fun TileVariation.cropDetail(tile: (u: Float, v: Float) -> Float): Float {
    val n = 8
    var sum = 0f
    var sumSq = 0f
    for (j in 0 until n) for (i in 0 until n) {
        val (tu, tv) = tilePoint((i + 0.5f) / n, (j + 0.5f) / n)
        val x = tile(tu.coerceIn(0f, 1f), tv.coerceIn(0f, 1f))
        sum += x
        sumSq += x * x
    }
    val count = (n * n).toFloat()
    return sqrt(max(0f, sumSq / count - (sum / count) * (sum / count)))
}

/**
 * Deterministic variation for a habit that keeps the tile's texture visible:
 * the same name always yields the same look, and it survives restarts.
 *
 * Roughly a quarter of the habits get a clean quarter-turn with no zoom (the
 * artwork simply appears sideways, whole). The rest are zoomed at most ~1.2×,
 * tilted up to ±32°, shifted and sometimes mirrored. Candidates are drawn in
 * order and the first one whose crop shows enough light/dark spread wins, so
 * a square never ends up as a flat, solid-looking patch; the most detailed is
 * kept if none clears the bar.
 */
fun texturedTileVariation(seed: String, tile: (u: Float, v: Float) -> Float): TileVariation {
    val rnd = Random(seedFold(seed))
    var sum = 0f
    var sumSq = 0f
    for (j in 0 until DETAIL_GRID) for (i in 0 until DETAIL_GRID) {
        val x = tile((i + 0.5f) / DETAIL_GRID, (j + 0.5f) / DETAIL_GRID)
        sum += x
        sumSq += x * x
    }
    val count = (DETAIL_GRID * DETAIL_GRID).toFloat()
    val tileSpread = sqrt(max(0f, sumSq / count - (sum / count) * (sum / count)))
    val minDetail = max(0.035f, tileSpread * 0.6f)

    var best: TileVariation? = null
    var bestDetail = -1f
    repeat(CANDIDATES) {
        val v = rnd.nextVariation(quarterTurn = rnd.nextFloat() < 0.25f)
        val d = v.cropDetail(tile)
        if (d >= minDetail) return v
        if (d > bestDetail) { bestDetail = d; best = v }
    }
    return best!!
}

/** A 16×16 luminance grid of a grayscale tile, read once per process. */
private class TileDetailGrid(private val g: FloatArray) : (Float, Float) -> Float {
    override fun invoke(u: Float, v: Float): Float {
        val x = u.coerceIn(0f, 1f) * (DETAIL_GRID - 1)
        val y = v.coerceIn(0f, 1f) * (DETAIL_GRID - 1)
        val x0 = x.toInt().coerceAtMost(DETAIL_GRID - 2)
        val y0 = y.toInt().coerceAtMost(DETAIL_GRID - 2)
        val fx = x - x0
        val fy = y - y0
        fun at(i: Int, j: Int) = g[j * DETAIL_GRID + i]
        val top = at(x0, y0) * (1 - fx) + at(x0 + 1, y0) * fx
        val bottom = at(x0, y0 + 1) * (1 - fx) + at(x0 + 1, y0 + 1) * fx
        return top * (1 - fy) + bottom * fy
    }
}

private val detailGridCache = HashMap<Int, TileDetailGrid>()

/** Luminance sampler for a habit tile, cached per drawable resource. */
internal fun tileDetailSampler(res: Int, bitmap: ImageBitmap): (u: Float, v: Float) -> Float =
    synchronized(detailGridCache) {
        detailGridCache.getOrPut(res) {
            val px = bitmap.toPixelMap()
            val step = bitmap.width / DETAIL_GRID.toFloat()
            val g = FloatArray(DETAIL_GRID * DETAIL_GRID)
            for (j in 0 until DETAIL_GRID) for (i in 0 until DETAIL_GRID) {
                val c = px[((i + 0.5f) * step).toInt(), ((j + 0.5f) * step).toInt()]
                g[j * DETAIL_GRID + i] = (c.red + c.green + c.blue) / 3f * c.alpha
            }
            TileDetailGrid(g)
        }
    }

/**
 * Draws [image] into the rect (left, top, width, height) the way a variation
 * describes: scaled to still cover the rect after rotation, rotated, shifted
 * within the slack the zoom leaves, and mirrored. The caller's clip trims the
 * overhang.
 */
fun DrawScope.drawTileCrop(
    image: ImageBitmap,
    variation: TileVariation,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    alpha: Float,
    blendMode: BlendMode = BlendMode.SrcOver,
    filterQuality: FilterQuality = FilterQuality.Low
) {
    val aspect = width / height.coerceAtLeast(0.5f)
    val s = variation.coverScale(aspect)
    val dw = width * s
    val dh = height * s
    val (sx, sy) = variation.centreShift(width, height)
    withTransform({
        translate(left + width / 2f + sx, top + height / 2f + sy)
        rotate(degrees = variation.rotationDeg)
        scale(
            scaleX = if (variation.flipX) -1f else 1f,
            scaleY = if (variation.flipY) -1f else 1f
        )
    }) {
        drawImage(
            image = image,
            dstOffset = IntOffset((-dw / 2f).toInt(), (-dh / 2f).toInt()),
            dstSize = IntSize(dw.toInt() + 1, dh.toInt() + 1),
            alpha = alpha,
            blendMode = blendMode,
            filterQuality = filterQuality
        )
    }
}

private const val GRAIN_SIZE = 96

/** Target spread of the grain (0..1 units). */
internal const val GRAIN_SPREAD = 0.17f

/**
 * Fine brushed-metal grain for one habit: thin horizontal streaks (a slow
 * wander along each line, a level per line, a little per-pixel jitter),
 * unique to the seed. Streak length, wobble and jitter also vary per seed.
 * Returned as GRAIN_SIZE² luminance samples centred on 0.5.
 */
internal fun grainSamples(seed: String): FloatArray {
    val rnd = Random(seedFold("grain:$seed"))
    val n = GRAIN_SIZE
    // Per-seed character: how far each streak wanders, and how much.
    val wander = 0.08f + rnd.nextFloat() * 0.3f
    val lineLevel = 0.015f + rnd.nextFloat() * 0.05f
    val jitter = 0.004f + rnd.nextFloat() * 0.03f
    val raw = FloatArray(n * n)
    for (y in 0 until n) {
        val level = (rnd.nextFloat() - 0.5f) * lineLevel
        var streak = 0f
        for (x in 0 until n) {
            streak += (rnd.nextFloat() - 0.5f) * wander - streak * wander
            raw[y * n + x] = level + streak + (rnd.nextFloat() - 0.5f) * jitter
        }
    }
    var mean = 0f
    raw.forEach { mean += it }
    mean /= raw.size
    var sq = 0f
    raw.forEach { sq += (it - mean) * (it - mean) }
    val k = GRAIN_SPREAD / sqrt(sq / raw.size).coerceAtLeast(1e-6f)
    return FloatArray(raw.size) { (0.5f + (raw[it] - mean) * k).coerceIn(0f, 1f) }
}

/** [grainSamples] as an opaque grayscale bitmap. */
internal fun grainBitmap(seed: String): ImageBitmap {
    val v = grainSamples(seed)
    val px = IntArray(v.size) { i ->
        val g = (v[i] * 255f).toInt()
        0xFF000000.toInt() or (g shl 16) or (g shl 8) or g
    }
    return Bitmap.createBitmap(px, GRAIN_SIZE, GRAIN_SIZE, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/**
 * Placement of the grain layer for a habit. The lines run along the artwork's
 * own rotation (a nudge off it, so the two never look stamped together), and
 * the grain is scaled 1.0–1.5× so the line thickness differs per habit.
 */
internal fun grainVariationFor(seed: String, artwork: TileVariation): TileVariation {
    val rnd = Random(seedFold("grainplace:$seed"))
    val zoom = 1f + rnd.nextFloat() * 0.5f
    return TileVariation(
        zoom = zoom,
        rotationDeg = artwork.rotationDeg + (rnd.nextFloat() * 2f - 1f) * 10f,
        offsetX = rnd.nextFloat() * 2f - 1f,
        offsetY = rnd.nextFloat() * 2f - 1f,
        flipX = rnd.nextBoolean(),
        flipY = rnd.nextBoolean(),
        alpha = 0.42f + rnd.nextFloat() * 0.3f
    )
}
