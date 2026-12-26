package com.kyant.backdrop.software

import com.kyant.backdrop.SoftwareBlur
import com.kyant.backdrop.SoftwareColorMatrix
import com.kyant.backdrop.SoftwareEffect
import com.kyant.backdrop.SoftwareRefraction
import com.kyant.backdrop.SoftwareRuntimeShaderEffect
import com.kyant.backdrop.SoftwareUniformProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * CPU implementation of the backdrop effect pipeline used below Android 13 (API 33).
 *
 * Every operation mirrors the original GPU implementation (RenderEffect chain + AGSL shaders) with the
 * same formulas, constants and uniform values:
 *
 *  - blur: Gaussian approximated with 3 box passes, sigma = radius * 0.57735 + 0.5 (Skia's
 *    Blur::convertRadiusToSigma, the exact conversion used by android.graphics.RenderEffect).
 *  - lens: the RoundedRectRefraction / RoundedRectRefractionWithDispersion AGSL shaders, ported line by line.
 *  - color filters: Android ColorMatrix (4x5) applied on straight colors, then premultiplied again.
 *  - custom runtime shader effects ("AlphaMask" progressive blur and "SdfShader"): line by line ports.
 *
 * Pixels are kept in the native Android RGBA_8888 memory layout packed into an Int:
 * bits 0..7 = R, 8..15 = G, 16..23 = B, 24..31 = A, all premultiplied.
 */
internal object SoftwarePixelPipeline {

    // ---------------------------------------------------------------------------------------------
    // Entry point
    // ---------------------------------------------------------------------------------------------

    /**
     * Applies [effects] to [src] (length = width * height) and returns the array holding the result.
     * [scratch] provides reusable second/third buffers to avoid per-frame allocations.
     */
    fun apply(
        src: IntArray,
        width: Int,
        height: Int,
        effects: List<SoftwareEffect>,
        scratch: Scratch
    ): IntArray {
        if (effects.isEmpty()) return src
        var cur = src
        var toggle = 1
        for (effect in effects) {
            val next = scratch.buffer(width, height, toggle)
            when (effect) {
                is SoftwareBlur -> blur(cur, next, width, height, effect, scratch)
                is SoftwareRefraction -> refraction(cur, next, width, height, effect)
                is SoftwareColorMatrix -> colorMatrix(cur, next, width * height, effect.values)
                is SoftwareRuntimeShaderEffect -> runtimeShader(cur, next, width, height, effect)
            }
            cur = next
            toggle = 3 - toggle
        }
        return cur
    }

    /**
     * Parallel row-range helper exposed for the Android software backdrop buffer (bilinear
     * upscale and anti-aliased shape mask passes). Same scheduler / thresholds as the effect
     * pipeline; a no-op split when the work is too small.
     */
    fun forEachRows(rows: Int, work: Long, task: (Int, Int) -> Unit) {
        Parallel.forEach(rows, work, task)
    }

    class Scratch {
        var a: IntArray = IntArray(0)
        var b: IntArray = IntArray(0)
        var c: IntArray = IntArray(0)

        fun buffer(width: Int, height: Int, index: Int): IntArray {
            val n = width * height
            return if (index == 1) {
                if (a.size < n) a = IntArray(n)
                a
            } else {
                if (b.size < n) b = IntArray(n)
                b
            }
        }

        fun temp(width: Int, height: Int): IntArray {
            val n = width * height
            if (c.size < n) c = IntArray(n)
            return c
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Parallel helper
    // ---------------------------------------------------------------------------------------------

    private object Parallel {
        private val threads = min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        private val pool =
            if (threads > 1) {
                Executors.newFixedThreadPool(threads) { r ->
                    Thread(r, "backdrop-software").apply { isDaemon = true }
                }
            } else null

        fun forEach(total: Int, work: Long, task: (Int, Int) -> Unit) {
            val count = threads
            if (pool == null || total < count * 2 || work < 24_000L) {
                task(0, total)
                return
            }
            val chunks = min(count, total)
            val latch = CountDownLatch(chunks)
            for (i in 0 until chunks) {
                val start = i * total / chunks
                val end = (i + 1) * total / chunks
                pool.execute {
                    try {
                        task(start, end)
                    } finally {
                        latch.countDown()
                    }
                }
            }
            latch.await()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Blur
    // ---------------------------------------------------------------------------------------------

    private fun convertRadiusToSigma(radius: Float): Float {
        return if (radius > 0f) 0.57735f * radius + 0.5f else 0f
    }

    private fun boxesForGauss(sigma: Float): IntArray {
        val n = 3
        val wIdeal = sqrt(12.0 * sigma * sigma / n + 1.0)
        var wl = floor(wIdeal).toInt()
        if (wl % 2 == 0) wl--
        if (wl < 1) wl = 1
        val wu = wl + 2
        val mIdeal = (12.0 * sigma * sigma - n * wl * wl - 4.0 * n * wl - 3.0 * n) / (-4.0 * wl - 4.0)
        val m = mIdeal.roundToInt()
        return IntArray(n) { i -> if (i < m) wl else wu }
    }

    private fun blur(src: IntArray, dst: IntArray, w: Int, h: Int, effect: SoftwareBlur, scratch: Scratch) {
        val sigma = convertRadiusToSigma(effect.radius)
        if (sigma <= 0f || w <= 0 || h <= 0) {
            System.arraycopy(src, 0, dst, 0, w * h)
            return
        }
        val sizes = boxesForGauss(sigma)
        val decal = effect.decal
        // Ping-pong between `dst` and a scratch buffer so that `src` is never modified.
        val tmp = scratch.temp(w, h)
        var input = src
        var pass = 0
        for (size in sizes) {
            val r = (size - 1) / 2
            if (r <= 0) continue
            boxBlurHorizontal(input, dst, w, h, r, decal)
            boxBlurVertical(dst, tmp, w, h, r, decal)
            input = tmp
            pass++
        }
        if (pass == 0) {
            System.arraycopy(src, 0, dst, 0, w * h)
        } else if (input !== dst) {
            System.arraycopy(input, 0, dst, 0, w * h)
        }
    }

    private fun boxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, decal: Boolean) {
        val div = 2 * r + 1
        // Exact division by a runtime constant through reciprocal multiplication:
        // floor((sum * ceil(2^32 / div) + 2^31) / 2^32) == round(sum / div) for all sums in range.
        val inv = ((1L shl 32) + div - 1) / div
        val round = 1L shl 31
        Parallel.forEach(h, w.toLong() * h) { y0, y1 ->
            for (y in y0 until y1) {
                val row = y * w
                var sr = 0
                var sg = 0
                var sb = 0
                var sa = 0
                if (decal) {
                    val v0 = src[row]
                    sr += v0 and 0xFF; sg += (v0 shr 8) and 0xFF; sb += (v0 shr 16) and 0xFF; sa += v0 ushr 24
                    for (k in 1..r) {
                        if (k < w) {
                            val v = src[row + k]
                            sr += v and 0xFF; sg += (v shr 8) and 0xFF; sb += (v shr 16) and 0xFF; sa += v ushr 24
                        }
                    }
                } else {
                    val v0 = src[row]
                    sr = (v0 and 0xFF) * (r + 1); sg = ((v0 shr 8) and 0xFF) * (r + 1)
                    sb = ((v0 shr 16) and 0xFF) * (r + 1); sa = (v0 ushr 24) * (r + 1)
                    for (k in 1..r) {
                        val v = src[row + min(k, w - 1)]
                        sr += v and 0xFF; sg += (v shr 8) and 0xFF; sb += (v shr 16) and 0xFF; sa += v ushr 24
                    }
                }
                var x = 0
                while (x < w) {
                    val ra = ((sa * inv + round) ushr 32).toInt()
                    val rb = ((sb * inv + round) ushr 32).toInt()
                    val rg = ((sg * inv + round) ushr 32).toInt()
                    val rr = ((sr * inv + round) ushr 32).toInt()
                    dst[row + x] = (ra shl 24) or (rb shl 16) or (rg shl 8) or rr
                    val outIdx = x - r
                    val inIdx = x + r + 1
                    if (decal) {
                        if (outIdx >= 0) {
                            val vo = src[row + outIdx]
                            sr -= vo and 0xFF; sg -= (vo shr 8) and 0xFF; sb -= (vo shr 16) and 0xFF; sa -= vo ushr 24
                        }
                        if (inIdx < w) {
                            val vi = src[row + inIdx]
                            sr += vi and 0xFF; sg += (vi shr 8) and 0xFF; sb += (vi shr 16) and 0xFF; sa += vi ushr 24
                        }
                    } else {
                        val vo = src[row + max(outIdx, 0)]
                        sr -= vo and 0xFF; sg -= (vo shr 8) and 0xFF; sb -= (vo shr 16) and 0xFF; sa -= vo ushr 24
                        val vi = src[row + min(inIdx, w - 1)]
                        sr += vi and 0xFF; sg += (vi shr 8) and 0xFF; sb += (vi shr 16) and 0xFF; sa += vi ushr 24
                    }
                    x++
                }
            }
        }
    }

    private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, decal: Boolean) {
        val div = 2 * r + 1
        val inv = ((1L shl 32) + div - 1) / div
        val round = 1L shl 31
        Parallel.forEach(w, w.toLong() * h) { x0, x1 ->
            for (x in x0 until x1) {
                var sr = 0
                var sg = 0
                var sb = 0
                var sa = 0
                if (decal) {
                    val v0 = src[x]
                    sr += v0 and 0xFF; sg += (v0 shr 8) and 0xFF; sb += (v0 shr 16) and 0xFF; sa += v0 ushr 24
                    for (k in 1..r) {
                        if (k < h) {
                            val v = src[k * w + x]
                            sr += v and 0xFF; sg += (v shr 8) and 0xFF; sb += (v shr 16) and 0xFF; sa += v ushr 24
                        }
                    }
                } else {
                    val v0 = src[x]
                    sr = (v0 and 0xFF) * (r + 1); sg = ((v0 shr 8) and 0xFF) * (r + 1)
                    sb = ((v0 shr 16) and 0xFF) * (r + 1); sa = (v0 ushr 24) * (r + 1)
                    for (k in 1..r) {
                        val v = src[min(k, h - 1) * w + x]
                        sr += v and 0xFF; sg += (v shr 8) and 0xFF; sb += (v shr 16) and 0xFF; sa += v ushr 24
                    }
                }
                var y = 0
                while (y < h) {
                    val ra = ((sa * inv + round) ushr 32).toInt()
                    val rb = ((sb * inv + round) ushr 32).toInt()
                    val rg = ((sg * inv + round) ushr 32).toInt()
                    val rr = ((sr * inv + round) ushr 32).toInt()
                    dst[y * w + x] = (ra shl 24) or (rb shl 16) or (rg shl 8) or rr
                    val outIdx = y - r
                    val inIdx = y + r + 1
                    if (decal) {
                        if (outIdx >= 0) {
                            val vo = src[outIdx * w + x]
                            sr -= vo and 0xFF; sg -= (vo shr 8) and 0xFF; sb -= (vo shr 16) and 0xFF; sa -= vo ushr 24
                        }
                        if (inIdx < h) {
                            val vi = src[inIdx * w + x]
                            sr += vi and 0xFF; sg += (vi shr 8) and 0xFF; sb += (vi shr 16) and 0xFF; sa += vi ushr 24
                        }
                    } else {
                        val vo = src[max(outIdx, 0) * w + x]
                        sr -= vo and 0xFF; sg -= (vo shr 8) and 0xFF; sb -= (vo shr 16) and 0xFF; sa -= vo ushr 24
                        val vi = src[min(inIdx, h - 1) * w + x]
                        sr += vi and 0xFF; sg += (vi shr 8) and 0xFF; sb += (vi shr 16) and 0xFF; sa += vi ushr 24
                    }
                    y++
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Bilinear sampling (clamp to edge), coordinates are in pixel space where pixel centers are at +0.5
    // ---------------------------------------------------------------------------------------------

    private fun sampleBilinear(src: IntArray, w: Int, h: Int, fx: Float, fy: Float): Int {
        val x = fx - 0.5f
        val y = fy - 0.5f
        var x0 = floor(x).toInt()
        var y0 = floor(y).toInt()
        val tx = x - x0
        val ty = y - y0
        val ix0 = if (x0 < 0) 0 else if (x0 >= w) w - 1 else x0
        val iy0 = if (y0 < 0) 0 else if (y0 >= h) h - 1 else y0
        x0 += 1
        y0 += 1
        val ix1 = if (x0 < 0) 0 else if (x0 >= w) w - 1 else x0
        val iy1 = if (y0 < 0) 0 else if (y0 >= h) h - 1 else y0
        val row0 = iy0 * w
        val row1 = iy1 * w
        val p00 = src[row0 + ix0]
        val p10 = src[row0 + ix1]
        val p01 = src[row1 + ix0]
        val p11 = src[row1 + ix1]
        val w00 = (1f - tx) * (1f - ty)
        val w10 = tx * (1f - ty)
        val w01 = (1f - tx) * ty
        val w11 = tx * ty
        val r = ((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 + (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11 + 0.5f).toInt()
        val g = (((p00 shr 8) and 0xFF) * w00 + ((p10 shr 8) and 0xFF) * w10 + ((p01 shr 8) and 0xFF) * w01 + ((p11 shr 8) and 0xFF) * w11 + 0.5f).toInt()
        val b = (((p00 shr 16) and 0xFF) * w00 + ((p10 shr 16) and 0xFF) * w10 + ((p01 shr 16) and 0xFF) * w01 + ((p11 shr 16) and 0xFF) * w11 + 0.5f).toInt()
        val a = ((p00 ushr 24) * w00 + (p10 ushr 24) * w10 + (p01 ushr 24) * w01 + (p11 ushr 24) * w11 + 0.5f).toInt()
        return (a shl 24) or (b shl 16) or (g shl 8) or r
    }

    private fun sampleNearest(src: IntArray, w: Int, h: Int, fx: Float, fy: Float): Int {
        var x = floor(fx).toInt()
        var y = floor(fy).toInt()
        if (x < 0) x = 0 else if (x >= w) x = w - 1
        if (y < 0) y = 0 else if (y >= h) y = h - 1
        return src[y * w + x]
    }

    // ---------------------------------------------------------------------------------------------
    // Lens / refraction (port of RoundedRectRefraction[WithDispersion]ShaderString)
    // ---------------------------------------------------------------------------------------------

    private fun radiusAt(cx: Float, cy: Float, radii: FloatArray): Float {
        return if (cx >= 0f) {
            if (cy <= 0f) radii[1] else radii[2]
        } else {
            if (cy <= 0f) radii[0] else radii[3]
        }
    }

    private fun refraction(src: IntArray, dst: IntArray, w: Int, h: Int, e: SoftwareRefraction) {
        val halfW = e.width * 0.5f
        val halfH = e.height * 0.5f
        val minHalf = min(halfW, halfH)
        val offX = e.offsetX
        val offY = e.offsetY
        val radii = e.cornerRadii
        val rh = e.refractionHeight
        val amount = e.refractionAmount // already negated by lens(), like the AGSL uniform
        val depth = if (e.depthEffect) 1f else 0f
        val dispersion = e.chromaticAberration
        val invHalfArea = if (halfW * halfH != 0f) 1f / (halfW * halfH) else 0f

        // Fast path: pixels deeper than `inset` inside the straight edges of the lens rect are
        // guaranteed to be outside the refraction band (sd <= -refractionHeight) for every corner
        // radius <= rMax, so the AGSL shader would return content.eval(coord) unchanged (= copy).
        //   inset(R, rh) = rh                    if R <= rh
        //                = 0.2929 R + 0.7071 rh  otherwise   (R = corner radius)
        var rMax = 0f
        for (i in 0 until radii.size) {
            if (radii[i] > rMax) rMax = radii[i]
        }
        val inset = max(rh, 0.2929f * rMax + 0.7071f * rh) + 1.5f
        val x0 = -offX
        val x1 = x0 + e.width
        val y0 = -offY
        val y1 = y0 + e.height
        val safeL = ceil(x0 + inset).toInt().coerceIn(0, w)
        val safeR = floor(x1 - inset).toInt().coerceIn(0, w)
        val safeT = ceil(y0 + inset).toInt().coerceIn(0, h)
        val safeB = floor(y1 - inset).toInt().coerceIn(0, h)
        val hasSafe = safeL < safeR && safeT < safeB
        val estWork =
            if (hasSafe) {
                (w.toLong() * h - (safeB - safeT).toLong() * (safeR - safeL)).coerceAtLeast(1L)
            } else {
                w.toLong() * h
            }

        Parallel.forEach(h, estWork) { rowStart, rowEnd ->
            for (y in rowStart until rowEnd) {
                val row = y * w
                if (hasSafe && y >= safeT && y < safeB) {
                    if (safeL > 0) {
                        refractRange(src, dst, w, h, y, 0, safeL, halfW, halfH, minHalf, offX, offY, radii, rh, amount, depth, dispersion, invHalfArea)
                    }
                    System.arraycopy(src, row + safeL, dst, row + safeL, safeR - safeL)
                    if (safeR < w) {
                        refractRange(src, dst, w, h, y, safeR, w, halfW, halfH, minHalf, offX, offY, radii, rh, amount, depth, dispersion, invHalfArea)
                    }
                } else {
                    refractRange(src, dst, w, h, y, 0, w, halfW, halfH, minHalf, offX, offY, radii, rh, amount, depth, dispersion, invHalfArea)
                }
            }
        }
    }

    private fun refractRange(
        src: IntArray,
        dst: IntArray,
        w: Int,
        h: Int,
        y: Int,
        fromX: Int,
        toX: Int,
        halfW: Float,
        halfH: Float,
        minHalf: Float,
        offX: Float,
        offY: Float,
        radii: FloatArray,
        rh: Float,
        amount: Float,
        depth: Float,
        dispersion: Boolean,
        invHalfArea: Float
    ) {
        val py = y + 0.5f
        val cy = py + offY - halfH
        val sgnY = when {
            cy > 0f -> 1f
            cy < 0f -> -1f
            else -> 0f
        }
        val absCy = abs(cy)
        val row = y * w
        for (x in fromX until toX) {
            val idx = row + x
            val px = x + 0.5f
            val cx = px + offX - halfW
            val sgnX = when {
                cx > 0f -> 1f
                cx < 0f -> -1f
                else -> 0f
            }
            val radius = radiusAt(cx, cy, radii)

            // sdRoundedRect(centeredCoord, halfSize, radius)
            val qx = abs(cx) - (halfW - radius)
            val qy = absCy - (halfH - radius)
            val ox = max(qx, 0f)
            val oy = max(qy, 0f)
            val sd = sqrt(ox * ox + oy * oy) - radius + min(max(qx, qy), 0f)
            if (-sd >= rh) {
                dst[idx] = src[idx]
                continue
            }
            val sdClamped = min(sd, 0f)

            // d = circleMap(1 - -sd / refractionHeight) * refractionAmount
            val circleInput = (1f + sdClamped / rh).coerceIn(0f, 1f)
            val d = (1f - sqrt(1f - circleInput * circleInput)) * amount

            // gradSdRoundedRect(centeredCoord, halfSize, gradRadius)
            val gradRadius = min(radius * 1.5f, minHalf)
            val gqx = abs(cx) - (halfW - gradRadius)
            val gqy = absCy - (halfH - gradRadius)
            var gx: Float
            var gy: Float
            if (gqx >= 0f || gqy >= 0f) {
                val nx = max(gqx, 0f)
                val ny = max(gqy, 0f)
                val len = sqrt(nx * nx + ny * ny)
                if (len > 0f) {
                    gx = sgnX * nx / len
                    gy = sgnY * ny / len
                } else {
                    gx = 0f
                    gy = 0f
                }
            } else {
                val gradX = if (gqx >= gqy) 1f else 0f
                gx = sgnX * gradX
                gy = sgnY * (1f - gradX)
            }
            if (depth != 0f) {
                val cl = sqrt(cx * cx + cy * cy)
                if (cl > 0f) {
                    gx += depth * cx / cl
                    gy += depth * cy / cl
                }
            }
            val gl = sqrt(gx * gx + gy * gy)
            val ngx = if (gl > 0f) gx / gl else 0f
            val ngy = if (gl > 0f) gy / gl else 0f
            val refX = px + d * ngx
            val refY = py + d * ngy

            if (!dispersion) {
                dst[idx] = sampleBilinear(src, w, h, refX, refY)
            } else {
                // chromaticAberration uniform is always 1.0 when this shader is selected
                val dispIntensity = (cx * cy) * invHalfArea
                val dx = d * ngx * dispIntensity
                val dy = d * ngy * dispIntensity

                // 7 taps: red, orange, yellow, green, cyan, blue, purple
                val p1 = sampleBilinear(src, w, h, refX + dx, refY + dy)
                val p2 = sampleBilinear(src, w, h, refX + dx * (2f / 3f), refY + dy * (2f / 3f))
                val p3 = sampleBilinear(src, w, h, refX + dx * (1f / 3f), refY + dy * (1f / 3f))
                val p4 = sampleBilinear(src, w, h, refX, refY)
                val p5 = sampleBilinear(src, w, h, refX - dx * (1f / 3f), refY - dy * (1f / 3f))
                val p6 = sampleBilinear(src, w, h, refX - dx * (2f / 3f), refY - dy * (2f / 3f))
                val p7 = sampleBilinear(src, w, h, refX - dx, refY - dy)

                val r = ((p1 and 0xFF) + (p2 and 0xFF) + (p3 and 0xFF)) / 3.5f + (p7 and 0xFF) / 7f
                val g = ((p2 shr 8) and 0xFF) / 7f +
                        (((p3 shr 8) and 0xFF) + ((p4 shr 8) and 0xFF) + ((p5 shr 8) and 0xFF)) / 3.5f
                val b = (((p5 shr 16) and 0xFF) + ((p6 shr 16) and 0xFF) + ((p7 shr 16) and 0xFF)) / 3f
                val a = ((p1 ushr 24) + (p2 ushr 24) + (p3 ushr 24) + (p4 ushr 24) +
                        (p5 ushr 24) + (p6 ushr 24) + (p7 ushr 24)) / 7f
                dst[idx] = (clamp255(a) shl 24) or
                        (clamp255(b) shl 16) or
                        (clamp255(g) shl 8) or
                        clamp255(r)
            }
        }
    }

    private fun clamp255(v: Float): Int {
        val i = (v + 0.5f).toInt()
        return if (i < 0) 0 else if (i > 255) 255 else i
    }

    // ---------------------------------------------------------------------------------------------
    // Color matrix (Android ColorMatrix, 4x5, offsets in 0..255, applied on straight RGBA)
    // ---------------------------------------------------------------------------------------------

    private fun colorMatrix(src: IntArray, dst: IntArray, n: Int, m: FloatArray) {
        val m0 = m[0]; val m1 = m[1]; val m2 = m[2]; val m3 = m[3]; val m4 = m[4]
        val m5 = m[5]; val m6 = m[6]; val m7 = m[7]; val m8 = m[8]; val m9 = m[9]
        val m10 = m[10]; val m11 = m[11]; val m12 = m[12]; val m13 = m[13]; val m14 = m[14]
        val m15 = m[15]; val m16 = m[16]; val m17 = m[17]; val m18 = m[18]; val m19 = m[19]
        Parallel.forEach(n, n.toLong()) { start, end ->
            for (i in start until end) {
                val p = src[i]
                val a = p ushr 24
                if (a == 0) {
                    dst[i] = 0
                    continue
                }
                val invA = 255f / a
                val r = (p and 0xFF) * invA
                val g = ((p shr 8) and 0xFF) * invA
                val b = ((p shr 16) and 0xFF) * invA
                val af = a.toFloat()
                val r2 = (m0 * r + m1 * g + m2 * b + m3 * af + m4).coerceIn(0f, 255f)
                val g2 = (m5 * r + m6 * g + m7 * b + m8 * af + m9).coerceIn(0f, 255f)
                val b2 = (m10 * r + m11 * g + m12 * b + m13 * af + m14).coerceIn(0f, 255f)
                val a2 = (m15 * r + m16 * g + m17 * b + m18 * af + m19).coerceIn(0f, 255f)
                if (a2 <= 0f) {
                    dst[i] = 0
                } else {
                    val af2 = a2 / 255f
                    dst[i] = (clamp255(a2) shl 24) or
                            (clamp255(b2 * af2) shl 16) or
                            (clamp255(g2 * af2) shl 8) or
                            clamp255(r2 * af2)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Custom runtime shader effects
    // ---------------------------------------------------------------------------------------------

    private fun runtimeShader(src: IntArray, dst: IntArray, w: Int, h: Int, effect: SoftwareRuntimeShaderEffect) {
        val shader = effect.shader
        when {
            effect.key == "SdfShader" || effect.shaderString.contains("sdfTex") -> {
                sdfShader(src, dst, w, h, shader)
            }

            effect.key == "AlphaMask" || effect.shaderString.contains("blurAlpha") -> {
                alphaMask(src, dst, w, h, shader)
            }

            else -> System.arraycopy(src, 0, dst, 0, w * h)
        }
    }

    /**
     * Port of the "AlphaMask" shader used by ProgressiveBlurContent:
     *
     * float blurAlpha = smoothstep(size.y, size.y * 0.5, coord.y);
     * float tintAlpha = smoothstep(size.y, size.y * 0.5, coord.y);
     * return mix(content.eval(coord) * blurAlpha, tint * tintAlpha, tintIntensity);
     */
    private fun alphaMask(src: IntArray, dst: IntArray, w: Int, h: Int, shader: SoftwareUniformProvider) {
        val size = shader.floatUniforms["size"]
        val sy = size?.getOrNull(1) ?: h.toFloat()
        val tint = shader.colorUniforms["tint"] ?: floatArrayOf(1f, 1f, 1f, 1f)
        val tintIntensity = shader.floatUniforms["tintIntensity"]?.getOrNull(0) ?: 0f
        val tintR = tint[0] * tint[3]
        val tintG = tint[1] * tint[3]
        val tintB = tint[2] * tint[3]
        val tintA = tint[3]
        val invRange = if (sy == 0f) 0f else 1f / (sy * 0.5f - sy)
        Parallel.forEach(h, w.toLong() * h) { y0, y1 ->
            for (y in y0 until y1) {
                val cy = y + 0.5f
                val t = ((cy - sy) * invRange).coerceIn(0f, 1f)
                val s = t * t * (3f - 2f * t) // smoothstep(sy, sy * 0.5, cy)
                val keep = 1f - tintIntensity
                val row = y * w
                for (x in 0 until w) {
                    val p = src[row + x]
                    val r = (p and 0xFF).toFloat()
                    val g = ((p shr 8) and 0xFF).toFloat()
                    val b = ((p shr 16) and 0xFF).toFloat()
                    val a = (p ushr 24).toFloat()
                    val outR = r * s * keep + tintR * s * tintIntensity * 255f
                    val outG = g * s * keep + tintG * s * tintIntensity * 255f
                    val outB = b * s * keep + tintB * s * tintIntensity * 255f
                    val outA = a * s * keep + tintA * s * tintIntensity * 255f
                    dst[row + x] = (clamp255(outA) shl 24) or
                            (clamp255(outB) shl 16) or
                            (clamp255(outG) shl 8) or
                            clamp255(outR)
                }
            }
        }
    }

    /**
     * Port of SdfShaderString (used by the Lock screen page).
     * Expects the "sdfTex" input image (android.graphics.Bitmap stored as Any) and the uniforms
     * size / sdfTexSize / refractionHeight / lightAngle.
     */
    private fun sdfShader(src: IntArray, dst: IntArray, w: Int, h: Int, shader: SoftwareUniformProvider) {
        val image = shader.inputImages["sdfTex"]
        val size = shader.floatUniforms["size"]
        val texSize = shader.floatUniforms["sdfTexSize"]
        val refractionHeight = shader.floatUniforms["refractionHeight"]?.getOrNull(0) ?: 0f
        val lightAngle = shader.floatUniforms["lightAngle"]?.getOrNull(0) ?: 45f
        if (image == null || size == null || size.size < 2 || texSize == null || texSize.size < 2) {
            System.arraycopy(src, 0, dst, 0, w * h)
            return
        }
        val texW = image.width
        val texH = image.height
        if (texW <= 0 || texH <= 0) {
            System.arraycopy(src, 0, dst, 0, w * h)
            return
        }
        val texPixels = image.readPixels()

        val sizeX = size[0]
        val sizeY = size[1]
        val scaleX = texSize[0] / sizeX
        val scaleY = texSize[1] / sizeY
        val lightRad = lightAngle * (kotlin.math.PI / 180.0).toFloat()
        val lightX = cos(lightRad)
        val lightY = sin(lightRad)

        Parallel.forEach(h, w.toLong() * h) { y0, y1 ->
            for (y in y0 until y1) {
                val py = y + 0.5f
                val row = y * w
                for (x in 0 until w) {
                    val idx = row + x
                    val px = x + 0.5f
                    // half2 p = coord / size * sdfTexSize
                    val sdfX = px * scaleX
                    val sdfY = py * scaleY
                    if (sdfX < 0f || sdfY < 0f || sdfX >= texW || sdfY >= texH) {
                        dst[idx] = 0
                        continue
                    }
                    // sdfTex.eval(p): nearest sample, like the default BitmapShader (CLAMP, no filtering)
                    var tx = floor(sdfX).toInt()
                    var ty = floor(sdfY).toInt()
                    if (tx < 0) tx = 0 else if (tx >= texW) tx = texW - 1
                    if (ty < 0) ty = 0 else if (ty >= texH) ty = texH - 1
                    val v = texPixels[ty * texW + tx]
                    // Raw premultiplied RGBA_8888, exactly what BitmapShader feeds to the AGSL
                    // child shader (sdfTex.eval returns premultiplied color).
                    val vr = (v and 0xFF) / 255f
                    val vg = ((v shr 8) and 0xFF) / 255f
                    val vb = ((v shr 16) and 0xFF) / 255f
                    var va = (v ushr 24) / 255f

                    var sd = vr * 2f - 1f
                    // v.a = smoothstep(0.5, 1.0, v.a)
                    val ta = ((va - 0.5f) / 0.5f).coerceIn(0f, 1f)
                    va = ta * ta * (3f - 2f * ta)
                    if (va <= 0f) {
                        dst[idx] = 0
                        continue
                    }
                    if (va < 1f) sd = 0f
                    // float2 normal = normalize(v.gb * 2.0 - 1.0);
                    var nx = vg * 2f - 1f
                    var ny = vb * 2f - 1f
                    val nl = sqrt(nx * nx + ny * ny)
                    if (nl > 0f) {
                        nx /= nl
                        ny /= nl
                    } else {
                        nx = 0f
                        ny = 0f
                    }
                    // intensity = circleMap(1.0 - min(1.0, -sd * 1.5))
                    val ci = (1f - min(1f, -sd * 1.5f)).coerceIn(0f, 1f)
                    val intensity = 1f - sqrt(1f - ci * ci)
                    val refX = px - intensity * refractionHeight * nx
                    val refY = py - intensity * refractionHeight * ny
                    val c = sampleBilinear(src, w, h, refX, refY)
                    val cr0 = (c and 0xFF) * va
                    val cg0 = ((c shr 8) and 0xFF) * va
                    val cb0 = ((c shr 16) and 0xFF) * va
                    val ca = (c ushr 24) * va

                    var bevel = (nx * lightX + ny * lightY).coerceIn(0f, 1f)
                    val f1 = 1f + 0.5f * intensity * bevel
                    val negX = -lightX
                    val negY = -lightY
                    bevel = (nx * negX + ny * negY).coerceIn(0f, 1f)
                    val t2 = (1f - abs(intensity - 0.25f) * 6f).coerceIn(0f, 1f)
                    val smooth2 = t2 * t2 * (3f - 2f * t2)
                    val f2 = 1f + 0.5f * bevel * min(1f, smooth2)

                    dst[idx] = (clamp255(ca) shl 24) or
                            (clamp255(cb0 * f1 * f2) shl 16) or
                            (clamp255(cg0 * f1 * f2) shl 8) or
                            clamp255(cr0 * f1 * f2)
                }
            }
        }
    }
}