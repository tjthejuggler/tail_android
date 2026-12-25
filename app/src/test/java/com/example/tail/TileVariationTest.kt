package com.example.tail

import com.example.tail.ui.grid.TileVariation
import com.example.tail.ui.grid.cropDetail
import com.example.tail.ui.grid.grainSamples
import com.example.tail.ui.grid.grainVariationFor
import com.example.tail.ui.grid.texturedTileVariation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** The per-habit placement of the habit square's background texture. */
class TileVariationTest {

    private val names = (1..400).map { "Habit $it" }

    /** Smooth diagonal light/dark bands, like the brushed Glass tile. */
    private val banded: (Float, Float) -> Float = { u, v ->
        val d = (u * 0.6f + v * 0.8f) * 4f
        (0.5f + 0.5f * sin((d - floor(d.toDouble()).toFloat()) * Math.PI * 2).toFloat() * 0.8f + 0.1f * sin(u * 90f))
    }

    @Test
    fun `the same habit always gets the same variation`() {
        names.take(20).forEach {
            assertEquals(texturedTileVariation(it, banded), texturedTileVariation(it, banded))
        }
    }

    @Test
    fun `the scaled tile always covers the square after rotation`() {
        names.forEach {
            val v = texturedTileVariation(it, banded)
            assertTrue(v.coverScale() >= 0.999f)
            assertTrue(v.offsetX in -1f..1f && v.offsetY in -1f..1f)
        }
    }

    @Test
    fun `zoom stays modest so the design is not magnified into one flat band`() {
        names.forEach { assertTrue(texturedTileVariation(it, banded).zoom <= 1.25f) }
    }

    @Test
    fun `every crop keeps visible texture, never a solid patch`() {
        names.forEach {
            val v = texturedTileVariation(it, banded)
            assertTrue("$it is too flat (${v.cropDetail(banded)})", v.cropDetail(banded) >= 0.035f)
        }
    }

    @Test
    fun `most habits are zoomed and the rest are clean quarter turns`() {
        val variations = names.map { texturedTileVariation(it, banded) }
        assertTrue(variations.count { it.zoom > 1f } > names.size * 0.6f)
        variations.filter { it.zoom == 1f }.forEach {
            assertEquals(0f, it.rotationDeg % 90f, 0.001f)
            assertEquals(0f, it.offsetX, 0f)
            assertEquals(0f, it.offsetY, 0f)
        }
    }

    @Test
    fun `habits do not all share one look`() {
        val looks = names.map { texturedTileVariation(it, banded).copy(alpha = 0f) }.toSet()
        assertTrue("${looks.size} distinct looks", looks.size > names.size / 2)
    }

    @Test
    fun `the grain is a fine even spread centred on mid grey`() {
        names.take(60).forEach {
            val g = grainSamples(it)
            val mean = g.average()
            var sq = 0.0
            g.forEach { sq += (it - mean) * (it - mean) }
            val sd = kotlin.math.sqrt(sq / g.size)
            assertEquals("$it mean", 0.5, mean, 0.02)
            assertEquals("$it spread", 0.17, sd, 0.035)
            assertTrue(g.all { v -> v in 0f..1f })
            // Deterministic.
            assertTrue(g.contentEquals(grainSamples(it)))
        }
    }

    @Test
    fun `each habit has its own grain and placement`() {
        val artwork = TileVariation(1.1f, 15f, 0f, 0f, false, false, 0.85f)
        val looks = names.take(150).map { grainVariationFor(it, artwork).copy(alpha = 0f) }.toSet()
        assertEquals(150, looks.size)
        assertTrue(grainSamples("Pushups").toList() != grainSamples("Squats").toList())
        names.take(50).forEach {
            val g = grainVariationFor(it, artwork)
            assertTrue(g.coverScale() >= 0.999f)
            assertTrue(g.alpha in 0.42f..0.73f)
        }
    }

    @Test
    fun `a crop's tile mapping is the inverse of what the grid draws`() {
        val v = texturedTileVariation("Pushups", banded)
        val s = v.coverScale()
        // The square's centre: shifted, un-rotated, un-zoomed, un-mirrored.
        val (sx, sy) = v.centreShift(1f, 1f)
        val r = Math.toRadians(v.rotationDeg.toDouble())
        val cr = cos(r).toFloat()
        val sr = sin(r).toFloat()
        val fx = if (v.flipX) -1f else 1f
        val fy = if (v.flipY) -1f else 1f
        val (u, w) = v.tilePoint(0.5f, 0.5f)
        assertEquals(0.5f + fx * (-sx * cr + -sy * sr) / s, u, 0.001f)
        assertEquals(0.5f + fy * (sx * sr + -sy * cr) / s, w, 0.001f)
    }

    @Test
    fun `the texture covers every point of square, wide and tall squares - no gaps`() {
        val artwork = TileVariation(1.1f, 15f, 0f, 0f, false, false, 0.85f)
        val aspects = listOf(1f, 1.3f, 2f, 3.5f, 6f, 12f, 0.7f, 0.5f, 0.25f)
        names.take(120).forEach { habit ->
            val v = texturedTileVariation(habit, banded)
            val g = grainVariationFor(habit, v)
            aspects.forEach { a ->
                for (i in 0..10) for (j in 0..10) {
                    val (u, w) = v.tilePoint(i / 10f, j / 10f, a)
                    val (gu, gw) = g.tilePoint(i / 10f, j / 10f, a)
                    assertTrue("$habit aspect $a at ($i,$j): $u,$w", u in 0f..1.0001f && w in 0f..1.0001f)
                    assertTrue("$habit grain aspect $a at ($i,$j): $gu,$gw", gu in 0f..1.0001f && gw in 0f..1.0001f)
                }
            }
        }
    }

    /** The real artwork in res/drawable, when the test runs from the app module. */
    @Test
    fun `the real tiles give every habit a crop with texture`() {
        val dir = File("src/main/res/drawable")
        assumeTrue(dir.isDirectory)
        listOf("red", "orange", "green", "blue", "pink", "yellow", "glass").forEach { name ->
            val (w, h, px) = readGrayPng(File(dir, "habit_tile_$name.png"))
            val tile: (Float, Float) -> Float = { u, v -> px[(v * (h - 1)).toInt() * w + (u * (w - 1)).toInt()] }
            val whole = TileVariation(1f, 0f, 0f, 0f, false, false, 1f).cropDetail(tile)
            names.take(150).forEach { habit ->
                val d = texturedTileVariation(habit, tile).cropDetail(tile)
                assertTrue("$name/$habit is too flat ($d of $whole)", d >= maxOf(0.035f, whole * 0.55f))
            }
        }
    }
}

/** Minimal reader for a non-interlaced 8-bit grayscale PNG → width, height, samples 0..1. */
private fun readGrayPng(file: File): Triple<Int, Int, FloatArray> {
    val data = DataInputStream(file.readBytes().inputStream())
    val sig = ByteArray(8).also { data.readFully(it) }
    require(sig.contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))) { "not a PNG" }
    var w = 0
    var h = 0
    val idat = ByteArrayOutputStream()
    while (true) {
        val len = data.readInt()
        val type = ByteArray(4).also { data.readFully(it) }.decodeToString()
        val body = ByteArray(len).also { data.readFully(it) }
        data.readInt() // CRC
        when (type) {
            "IHDR" -> {
                w = readInt(body, 0)
                h = readInt(body, 4)
                require(body[8] == 8.toByte() && body[9] == 0.toByte() && body[12] == 0.toByte())
            }
            "IDAT" -> idat.write(body)
            "IEND" -> break
        }
    }
    val raw = Inflater().apply { setInput(idat.toByteArray()) }.let { inf ->
        val out = ByteArray((w + 1) * h)
        inf.inflate(out)
        out
    }
    val px = FloatArray(w * h)
    val prev = IntArray(w)
    val row = IntArray(w)
    for (y in 0 until h) {
        val filter = raw[y * (w + 1)].toInt() and 0xFF
        for (x in 0 until w) {
            val v = raw[y * (w + 1) + 1 + x].toInt() and 0xFF
            val a = if (x > 0) row[x - 1] else 0
            val b = prev[x]
            val c = if (x > 0) prev[x - 1] else 0
            row[x] = when (filter) {
                0 -> v
                1 -> v + a
                2 -> v + b
                3 -> v + (a + b) / 2
                else -> {
                    val p = a + b - c
                    val pa = abs(p - a)
                    val pb = abs(p - b)
                    val pc = abs(p - c)
                    v + (if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c)
                }
            } and 0xFF
            px[y * w + x] = row[x] / 255f
        }
        System.arraycopy(row, 0, prev, 0, w)
    }
    return Triple(w, h, px)
}

private fun readInt(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
    ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
