package com.example.tail.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import java.time.LocalDate

/**
 * ═══════════════════════════════════════════════════════════════════════
 * WATER HABIT — depletion glass for the combined-scene widget.
 * ═══════════════════════════════════════════════════════════════════════
 *
 * A water-type habit ([com.example.tail.data.AppSettings.waterHabits])
 * carries a daily millilitre goal. Progress toward that goal is drawn on
 * the widget as a tall drinking glass on the LEFT side of the scene:
 *
 *   - level = 1 − intake/goal, so the glass starts FULL every morning
 *     (nothing drunk yet) and drains smoothly as the day's total grows,
 *   - once intake ≥ goal the glass is EMPTY and stays there (frozen for
 *     the rest of the day) — extra drinking never refills it,
 *   - no water-type habit configured (or goal ≤ 0) → no glass at all.
 *
 * RENDERING (art-true, direct pixel compositing):
 *   The glass art's ALPHA channel is probed once to derive, per row, the
 *   wall bounds (leftmost/rightmost opaque pixel) — the interior is the
 *   see-through span BETWEEN the walls. The water body is composed in
 *   ART pixel space: a seamless texture (plus a luminous surface band)
 *   written ONLY into interior pixels below the surface line and ABOVE
 *   the art's solid glass base (the thick foot holds no water — the
 *   water column is capped just above it), then the finished layer is
 *   scaled into the glass rect and the glass art draws ON TOP. The water
 *   therefore follows the glass's exact tapered silhouette — nothing can
 *   spill outside the crystal.
 */
object WaterGlass {

    /** Fill quantization steps — keeps depletion visually butter-smooth. */
    private const val FILL_STEPS = 400

    /** Glass height as a fraction of scene height (≈ 3/4, per spec). */
    const val GLASS_HEIGHT_FRAC = 0.74f

    /**
     * Horizontal floor reserved for the glass, as a fraction of scene
     * HEIGHT (the glass is height-driven). Callers shift other left-side
     * figures past this so nothing stands inside the glass.
     */
    const val RESERVED_WIDTH_PER_H = 0.38f

    /** Bottom margin above the scene's bottom edge (fraction of height). */
    private const val GLASS_BOTTOM_PAD_FRAC = 0.03f

    /** Left margin (fraction of width) so the glass hugs the left edge. */
    private const val GLASS_LEFT_PAD_FRAC = 0.015f

    /** Art pixels more opaque than this are walls/highlights → no water. */
    private const val WALL_ALPHA = 160

    /**
     * Water body opacity — slightly translucent like real water, while
     * staying clearly visible through the crystal.
     */
    private const val WATER_ALPHA = 200

    /**
     * Fraction of the interior span (bottom-up) occupied by the art's
     * SOLID glass base. Measured from the asset's alpha profile: the
     * interior turns milky-opaque at ≈80% down the art (rows ≈1134–1397
     * of 1417), so the base is ~19% of the interior. The flat floor line
     * sits INSIDE the base's top ellipse (rows ≈1189) so the domed floor
     * below fills the oval hollow down there; the milky art draws OVER
     * the water, keeping the foot solid.
     */
    private const val BASE_FRAC = 0.15f

    /**
     * Core thickness of the 3-day average ring, as a fraction of art
     * height. Deliberately thinner than the meniscus band (0.010) so the
     * mark reads as a hairline etched around the glass rather than a
     * second surface. A feathered halo extends ~this far beyond the core.
     */
    private const val AVG_BAND_THICK_FRAC = 0.006f

    /**
     * Peak opacity of the 3-day average ring (0..255). Mostly clear — the
     * ring is a faint tinted mark on the crystal, never a solid bar. It is
     * composited source-over whatever lies beneath (bare crystal OR the
     * live water body), so a submerged ring still reads as a tint through
     * the water instead of vanishing under it. The glass art then draws on
     * top of it, adding its own veiling.
     */
    private const val AVG_BAND_ALPHA = 150

    /**
     * Depth of the surface dome, as a fraction of art height. The free
     * surface projects as an ellipse with the same perspective as the
     * art's rim opening: highest at the glass centre, meeting the walls
     * at the flat level line. ≈3% keeps the bow subtle but readable.
     */
    private const val SURFACE_BOW_FRAC = 0.030f

    /**
     * Depth of the floor dome, as a fraction of art height. Bottom
     * ellipses open WIDER than top ones when a cylinder is viewed from
     * slightly above, so the water's floor dips deeper at the centre —
     * mirroring the oval hollow of the art's base ring.
     */
    private const val BOTTOM_BOW_FRAC = 0.045f

    /** Surface-band colour (luminous ice-blue meniscus). */
    private const val SURFACE_COLOR = 0xCCEFFBFF.toInt()

    /** Per-glass-art interior geometry, computed once. */
    private class Interior(
        /** Per row: exclusive-right bound of the interior span, or −1. */
        val rowEnd: IntArray,
        /** Per row: inclusive-left bound of the interior span, or −1. */
        val rowStart: IntArray,
        /** First row with an interior span. */
        val top: Int,
        /** Last row with an interior span. */
        val bottom: Int
    )

    private val interiorCache = HashMap<String, Interior>()

    /**
     * Today's water level for the scene: 1.0 (full, morning) → 0.0
     * (empty, goal met / frozen). Returns null when no water habit or no
     * valid goal is configured — the caller skips the glass entirely.
     *
     * [db] is the raw habits database; a water habit's daily value IS the
     * millilitre drunk so far (the "Water" habit has stored ml all along).
     */
    fun levelFor(
        db: Map<String, Map<String, Int>>,
        waterHabits: Set<String>,
        waterDailyGoals: Map<String, Int>,
        today: LocalDate = LocalDate.now()
    ): Float? {
        if (waterHabits.isEmpty()) return null
        val todayStr = today.toString()
        var best: Float? = null
        for (name in waterHabits) {
            val goal = (waterDailyGoals[name] ?: com.example.tail.data.DEFAULT_WATER_DAILY_GOAL)
            if (goal <= 0) continue
            val intake = db[name]?.get(todayStr) ?: 0
            // FULL in the morning (intake 0); drains to EMPTY at the goal;
            // over-drinking never refills (clamped at 0).
            val level = 1f - intake.toFloat() / goal.toFloat()
            val clamped = level.coerceIn(0f, 1f)
            best = minOf(best ?: clamped, clamped)
        }
        return best
    }

    /**
     * 3-day AVERAGE water level for the scene's average ring: the mean of
     * [levelFor]'s clamped daily level over the two days BEFORE [today]
     * plus [today] itself (so far). Same semantics as the live level — 1.0
     * means barely anything drunk across the window (ring near the brim),
     * 0.0 means the goal was met every day (ring near the floor). Returns
     * null when no water habit with a valid goal is configured — the ring
     * is simply not drawn.
     *
     * Each day is clamped to 0..1 BEFORE averaging (over-drinking on one
     * day cannot "buy" a lower ring for a bad day), and a day with no entry
     * counts as 0 intake = level 1.0 — exactly what [levelFor] would show
     * for that day. With several water habits the LOWEST per-habit average
     * wins (mirroring [levelFor]'s selection), so the ring sits where the
     * live glass actually settles rather than on a blended mean.
     */
    fun avgLevelFor(
        db: Map<String, Map<String, Int>>,
        waterHabits: Set<String>,
        waterDailyGoals: Map<String, Int>,
        today: LocalDate = LocalDate.now()
    ): Float? {
        if (waterHabits.isEmpty()) return null
        var best: Float? = null
        for (name in waterHabits) {
            val goal = (waterDailyGoals[name] ?: com.example.tail.data.DEFAULT_WATER_DAILY_GOAL)
            if (goal <= 0) continue
            var daySum = 0f
            // today, yesterday, the day before — all three count equally.
            for (offset in 0..2) {
                val day = today.minusDays(offset.toLong()).toString()
                val intake = db[name]?.get(day) ?: 0
                daySum += (1f - intake.toFloat() / goal.toFloat()).coerceIn(0f, 1f)
            }
            val habitAvg = daySum / 3f
            best = minOf(best ?: habitAvg, habitAvg)
        }
        return best
    }

    /**
     * The water habit the glass currently REPRESENTS — the one whose
     * clamped level is the lowest (mirrors [levelFor]'s selection) — or
     * null when no water habit with a valid goal is configured. The
     * combined-scene widget binds its glass tap zone to this habit, so a
     * tap opens the same habit the draining level is drawn from.
     */
    fun primaryHabitName(
        db: Map<String, Map<String, Int>>,
        waterHabits: Set<String>,
        waterDailyGoals: Map<String, Int>,
        today: LocalDate = LocalDate.now()
    ): String? {
        if (waterHabits.isEmpty()) return null
        val todayStr = today.toString()
        var bestName: String? = null
        var bestLevel: Float? = null
        for (name in waterHabits) {
            val goal = (waterDailyGoals[name] ?: com.example.tail.data.DEFAULT_WATER_DAILY_GOAL)
            if (goal <= 0) continue
            val intake = db[name]?.get(todayStr) ?: 0
            val level = (1f - intake.toFloat() / goal.toFloat()).coerceIn(0f, 1f)
            if (bestLevel == null || level < bestLevel) {
                bestLevel = level
                bestName = name
            }
        }
        return bestName
    }

    /**
     * Draws the depletion glass at the scene's LEFT edge, bottom-anchored
     * like the guest figures. [level] 1.0 = brimful, 0.0 = empty.
     * Returns without drawing when [level] is null (no water habit).
     */
    fun drawGlass(
        canvas: Canvas,
        context: Context,
        w: Int,
        h: Int,
        baseline: Float,
        level: Float?,
        paint: Paint,
        glassCache: HashMap<String, Bitmap?>,
        fillCache: HashMap<String, Bitmap?>,
        avgLevel: Float? = null
    ) {
        val lv = level ?: return
        val glass = cachedDrawable(context, "scene_water_glass", glassCache) ?: return
        val fill = cachedDrawable(context, "scene_water_fill", fillCache)

        val drawH = h * GLASS_HEIGHT_FRAC
        val drawW = drawH * (glass.width.toFloat() / glass.height)
        val left = (w * GLASS_LEFT_PAD_FRAC).coerceAtMost(w * 0.04f)
        val bottom = (h - h * GLASS_BOTTOM_PAD_FRAC).coerceAtMost(baseline + h * 0.06f)
        val top = bottom - drawH
        val glassRect = RectF(left, top, left + drawW, bottom)

        // The water layer is needed when there is water to draw OR a
        // 3-day average ring to etch (the ring lives in the same layer, so
        // it is masked to the glass's exact tapered interior for free).
        val wantBody = fill != null && lv > 0.001f
        val wantRing = avgLevel != null
        if (wantBody || wantRing) {
            val interior = interiorOf(glass)
            if (interior.bottom > interior.top) {
                val water = buildWaterLayer(glass, interior, lv, fill, avgLevel)
                if (water != null) {
                    canvas.drawBitmap(water, null, glassRect, paint)
                    water.recycle()
                }
            }
        }

        // GLASS — drawn ON TOP so its crystal walls/refractions veil the
        // water exactly like the artwork intends.
        canvas.drawBitmap(glass, null, glassRect, paint)
    }

    /**
     * Composes the masked water body at ART resolution: the seamless
     * texture fills every interior-span pixel between the two ellipse
     * boundaries — a domed surface up top and a dipping floor over the
     * base hollow — with a luminous band hugging the surface curve. The
     * FULL span is watered (no alpha filter): the water slides UNDER the
     * wall glare strips, and the glass art drawn on top keeps its own
     * highlights while the tint shows through everywhere translucent.
     *
     * When [avgLevel] is non-null a thin 3-day average RING is etched into
     * the layer FIRST (see the block below), so the live water body and
     * the meniscus always paint over it. [fill] may be null when only the
     * ring is wanted (empty glass, goal met) — the body is simply skipped.
     */
    private fun buildWaterLayer(
        glass: Bitmap,
        interior: Interior,
        lv: Float,
        fill: Bitmap?,
        avgLevel: Float? = null
    ): Bitmap? {
        val gw = glass.width
        val gh = glass.height
        // Quantized fill fraction → sub-pixel-smooth depletion.
        val frac = (Math.round(lv * FILL_STEPS).toFloat() / FILL_STEPS)
            .coerceIn(0f, 1f)
        // The solid glass base holds no water — the flat floor line sits
        // just inside the base's top ellipse, then map the depletion
        // level onto the SHORTENED column so "full" = brim of the
        // water-bearing span, empty = its floor.
        val waterBottom = interior.bottom -
            ((interior.bottom - interior.top) * BASE_FRAC).toInt()
        val surfaceY = waterBottom -
            ((waterBottom - interior.top) * frac).toInt()

        // Perspective: both free boundaries are ellipse arcs — the
        // surface domes UP at the glass centre, the floor DIPS down into
        // the base's oval hollow; both meet the walls at their flat
        // level lines. The floor arc is deeper (bottom ellipses open
        // wider when viewed slightly from above).
        val bow = gh * SURFACE_BOW_FRAC
        val bowBot = gh * BOTTOM_BOW_FRAC
        /** Half-ellipse arc (0 at the walls, 1 at the centre). */
        fun arcAt(x: Int, xs: Int, xe: Int): Float {
            val halfW = ((xe - xs) / 2f).coerceAtLeast(1f)
            val dxN = (x - (xs + xe) / 2f) / halfW
            return if (dxN <= -1f || dxN >= 1f) 0f
            else Math.sqrt(1.0 - dxN.toDouble() * dxN).toFloat()
        }
        /** Domed-surface boundary at column [x] within this row's span. */
        fun surfaceBoundaryY(x: Int, xs: Int, xe: Int): Float =
            surfaceY - bow * arcAt(x, xs, xe)
        /** Dipping-floor boundary at column [x] within this row's span. */
        fun floorBoundaryY(x: Int, xs: Int, xe: Int): Float =
            waterBottom + bowBot * arcAt(x, xs, xe)

        val out = IntArray(gw * gh) // zero-initialised → transparent

        // ── LIVE WATER BODY ───────────────────────────────────────────────
        // Only when there is water to show (goal met → empty glass, the
        // ring alone remains as the faint etched mark on the crystal).
        if (fill != null && frac > 0.001f) {
            // Pre-fetch the water texture once for direct sampling.
            val fw = fill.width
            val fh = fill.height
            val fillPx = IntArray(fw * fh)
            fill.getPixels(fillPx, 0, fw, 0, 0, fw, fh)

            // Tile scale in art pixels (glass-width-proportional).
            val tile = (gw * 0.9f).toInt().coerceAtLeast(8)

            val bodyTop = (surfaceY - bow.toInt()).coerceAtLeast(interior.top)
            val bodyBot = (waterBottom + bowBot.toInt()).coerceAtMost(gh - 1)
            for (y in bodyTop..bodyBot) {
                val xs = interior.rowStart[y]
                val xe = interior.rowEnd[y]
                if (xs < 0) continue
                val ty = ((y % tile) * fh / tile)
                for (x in xs..xe) {
                    // Curved clip: between the domed surface above and the
                    // dipping floor below. No alpha filter — the FULL span
                    // is watered so the body reaches into the wall glare
                    // strips (the glass art on top re-adds its highlights).
                    if (y < surfaceBoundaryY(x, xs, xe)) continue
                    if (y > floorBoundaryY(x, xs, xe)) continue
                    val tx = ((x % tile) * fw / tile)
                    val c = fillPx[ty * fw + tx]
                    // Composite: water colour at WATER_ALPHA over the tile's
                    // own luminance modulation (keep tile RGB, set alpha).
                    out[y * gw + x] = (c and 0x00FFFFFF) or
                        (WATER_ALPHA shl 24)
                }
            }

            // Luminous meniscus band hugging the CURVED surface line (full
            // span like the body, capped at the flat floor line so a
            // near-empty glass never paints the band onto the solid foot).
            val bandThick = gh * 0.010f
            val bandTop = (surfaceY - bow.toInt()).coerceAtLeast(0)
            val bandBot = (surfaceY + bandThick.toInt())
                .coerceAtMost(waterBottom).coerceAtMost(gh - 1)
            for (y in bandTop..bandBot) {
                val xs = interior.rowStart[y]
                val xe = interior.rowEnd[y]
                if (xs < 0) continue
                for (x in xs..xe) {
                    val dy = y - surfaceBoundaryY(x, xs, xe)
                    if (dy < 0 || dy > bandThick) continue
                    out[y * gw + x] = SURFACE_COLOR
                }
            }
        }

        // ── 3-DAY AVERAGE RING ───────────────────────────────────────────
        // A hairline etched around the glass at the 3-day average level,
        // hugging the SAME domed ellipse the live surface uses so it reads
        // as a circular mark following the circumference (not a flat ruler
        // line). Mostly clear with a faint tint from the app's red→white
        // ladder: a HIGH mark (little drunk on average) is red, a LOW mark
        // (consistently hydrated) is white. Painted LAST and composited
        // source-over, so when the ring sits BELOW today's surface it still
        // shows as a tint THROUGH the water instead of hiding under it.
        // The exception is the luminous meniscus: the ring never paints on
        // top of it, so the live surface line stays the brightest feature.
        if (avgLevel != null) {
            val avgFrac = avgLevel.coerceIn(0f, 1f)
            val avgY = waterBottom -
                ((waterBottom - interior.top) * avgFrac).toInt()
            // Tint follows the badness ladder: high ring = red, low = white.
            val tint = com.example.tail.ui.common.PointTierColors
                .ladderArgbForBadness(avgFrac)
            val tr = (tint shr 16) and 0xFF
            val tg = (tint shr 8) and 0xFF
            val tb = tint and 0xFF
            val ringThick = gh * AVG_BAND_THICK_FRAC
            // Feathered extent: the halo fades out over one core-width on
            // either side so the mark reads as etched glass, not a step.
            val feather = ringThick
            val ringTop = (avgY - bow.toInt() - feather.toInt() - 1).coerceAtLeast(0)
            val ringBot = (avgY + ringThick.toInt() + feather.toInt() + 2)
                .coerceAtMost(waterBottom).coerceAtMost(gh - 1)
            for (y in ringTop..ringBot) {
                val xs = interior.rowStart[y]
                val xe = interior.rowEnd[y]
                if (xs < 0) continue
                for (x in xs..xe) {
                    // Signed distance from the domed ring centre line, in
                    // art pixels, positive downward.
                    val d = y - (avgY - bow * arcAt(x, xs, xe)) - ringThick * 0.5f
                    val ad = Math.abs(d)
                    // Core: full alpha. Halo: linear fade to 0 over `feather`.
                    val a = if (ad <= ringThick * 0.5f) 1f
                            else ((feather - (ad - ringThick * 0.5f)) / feather)
                                .coerceIn(0f, 1f)
                    if (a <= 0f) continue
                    val alpha = (AVG_BAND_ALPHA * a).toInt().coerceIn(0, 255)
                    val idx = y * gw + x
                    val dst = out[idx]
                    // Never paint over the luminous meniscus line.
                    if (dst == SURFACE_COLOR) continue
                    val da = (dst ushr 24) and 0xFF
                    if (da == 0) {
                        out[idx] = (tr shl 16) or (tg shl 8) or tb or (alpha shl 24)
                    } else {
                        // Source-over onto the water pixel (straight alpha).
                        val dr = (dst shr 16) and 0xFF
                        val dg = (dst shr 8) and 0xFF
                        val db = dst and 0xFF
                        val outA = alpha + (da * (255 - alpha)) / 255
                        if (outA <= 0) continue
                        fun mix(s: Int, dch: Int): Int =
                            ((s * alpha + dch * da * (255 - alpha) / 255) / outA)
                                .coerceIn(0, 255)
                        out[idx] = (mix(tr, dr) shl 16) or (mix(tg, dg) shl 8) or
                            mix(tb, db) or (outA shl 24)
                    }
                }
            }
        }

        val bmp = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, gw, 0, 0, gw, gh)
        return bmp
    }

    /** Interior geometry of the glass art (cached per name). */
    private fun interiorOf(glass: Bitmap): Interior {
        interiorCache["scene_water_glass"]?.let { return it }
        val gw = glass.width
        val gh = glass.height
        val rowStart = IntArray(gh) { -1 }
        val rowEnd = IntArray(gh) { -1 }
        val px = IntArray(gw)
        var first = -1
        var last = -1
        for (y in 0 until gh) {
            glass.getPixels(px, 0, gw, 0, y, gw, 1)
            var lo = -1
            var hi = -1
            for (x in 0 until gw) {
                if ((px[x] ushr 24) >= WALL_ALPHA) {
                    if (lo < 0) lo = x
                    hi = x
                }
            }
            if (lo >= 0 && hi > lo) {
                // Interior span strictly between the two wall pixels.
                rowStart[y] = lo + 1
                rowEnd[y] = hi - 1
                if (first < 0) first = y
                last = y
            }
        }
        val interior = Interior(
            rowEnd = rowEnd,
            rowStart = rowStart,
            top = first.coerceAtLeast(0),
            bottom = last
        )
        interiorCache["scene_water_glass"] = interior
        return interior
    }

    /** Decode + cache a drawable-nodpi bitmap by resource name. */
    private fun cachedDrawable(
        context: Context,
        name: String,
        cache: HashMap<String, Bitmap?>
    ): Bitmap? {
        cache[name]?.let { return it }
        val resId = context.resources.getIdentifier(
            name, "drawable", context.packageName
        )
        val bmp = if (resId != 0)
            BitmapFactory.decodeResource(context.resources, resId) else null
        cache[name] = bmp
        return bmp
    }
}
