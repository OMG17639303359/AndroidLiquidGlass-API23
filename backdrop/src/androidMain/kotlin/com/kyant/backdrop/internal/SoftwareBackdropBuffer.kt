package com.kyant.backdrop.internal

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.kyant.backdrop.SoftwareBlur
import com.kyant.backdrop.SoftwareColorMatrix
import com.kyant.backdrop.SoftwareEffect
import com.kyant.backdrop.SoftwareRefraction
import com.kyant.backdrop.software.SoftwarePixelPipeline
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

internal actual class SoftwareBackdropBuffer actual constructor() {

    private var bitmap: Bitmap? = null
    private var imageBitmap: ImageBitmap? = null
    private var composeCanvas: Canvas? = null

    // Low resolution buffers used when `resolutionScale` < 1 (opt-in, see BackdropEffectScope).
    private var smallBitmap: Bitmap? = null
    private var smallCanvas: Canvas? = null

    // Cached anti-aliased shape coverage mask (1 byte per pixel).
    private var maskBitmap: Bitmap? = null
    private var maskKey: MaskKey? = null
    private var maskBytes: ByteArray? = null

    private val drawScope = CanvasDrawScope()
    private val scratch = SoftwarePixelPipeline.Scratch()
    private var pixels = IntArray(0)
    private var smallPixels = IntArray(0)
    private var byteBuffer: ByteBuffer? = null
    private var intBuffer: IntBuffer? = null
    private var capacity = 0

    // Reusable direct buffer for reading back the low-resolution recording (previously a brand new
    // direct ByteBuffer was allocated on every call / every frame, adding GC pressure).
    private var smallByteBuffer: ByteBuffer? = null
    private var smallIntBuffer: IntBuffer? = null
    private var smallCapacity = 0

    // Cached horizontal taps for the bilinear upscale (depends only on sw / dw).
    private var tapSrcW = -1
    private var tapDstW = -1
    private var tapX0: IntArray = IntArray(0)
    private var tapX1: IntArray = IntArray(0)
    private var tapFx: FloatArray = FloatArray(0)
    private var tapInvFx: FloatArray = FloatArray(0)

    actual fun DrawScope.drawSoftwareBackdrop(
        width: Int,
        height: Int,
        padding: Float,
        density: Density,
        layoutDirection: LayoutDirection,
        effects: List<SoftwareEffect>,
        shape: Shape,
        resolutionScale: Float,
        block: DrawScope.() -> Unit
    ) {
        if (width <= 0 || height <= 0) return
        // Use ONE integer padding for both recording and drawing (ceil of the requested padding).
        // Before this, the content was translated by the fractional padding while the processed
        // bitmap was drawn at `padding.toInt()`; the resulting 0.x px offset resampled the glass
        // with nearest-neighbour and made capsule edges look rough / jagged ("毛刺").
        val pad = ceil(padding).toInt().coerceAtLeast(0)
        val n = width * height
        val scale = resolutionScale.coerceIn(0.3f, 1f)
        val canScale = scale < 0.99f &&
            width - pad * 2 > 0 && height - pad * 2 > 0 &&
            effects.all { it is SoftwareBlur || it is SoftwareRefraction || it is SoftwareColorMatrix }

        val result: IntArray
        if (canScale) {
            result = renderScaled(width, height, pad, scale, density, layoutDirection, effects, block)
        } else {
            var bmp = bitmap
            if (bmp == null || bmp.isRecycled || bmp.width != width || bmp.height != height) {
                bmp?.recycle()
                bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap = bmp
                val image = bmp.asImageBitmap()
                imageBitmap = image
                composeCanvas = Canvas(image)
            }

            // Record the backdrop content into a software Bitmap using the very same drawing block
            // that the GPU path records into the GraphicsLayer.
            bmp.eraseColor(0)
            drawScope.draw(
                density = density,
                layoutDirection = layoutDirection,
                canvas = composeCanvas!!,
                size = Size(width.toFloat(), height.toFloat())
            ) {
                if (pad != 0) {
                    translate(pad.toFloat(), pad.toFloat()) {
                        block()
                    }
                } else {
                    block()
                }
            }

            // Read raw premultiplied RGBA_8888 pixels.
            val bytes = n * 4
            ensureBufferCapacity(bytes)
            val bb = byteBuffer!!
            val ib = intBuffer!!
            if (pixels.size < n) pixels = IntArray(n)
            val src = pixels
            bb.clear()
            bb.limit(bytes)
            bmp.copyPixelsToBuffer(bb)
            ib.clear()
            ib.get(src, 0, n)

            // Execute the recorded effect chain on the CPU.
            result = SoftwarePixelPipeline.apply(src, width, height, effects, scratch)
        }

        // Anti-aliased shape mask: multiply the premultiplied RGBA pixels by the coverage of the
        // glass outline (rasterised by Skia with anti-aliasing). This replaces the hard, aliased
        // layer clip and removes the jagged edges on capsules / rounded corners.
        applyShapeMask(result, width, height, pad, shape, density, layoutDirection)

        // Write the final pixels into the output bitmap and draw it 1:1 at (-pad, -pad).
        var outBmp = bitmap
        if (outBmp == null || outBmp.isRecycled || outBmp.width != width || outBmp.height != height) {
            outBmp?.recycle()
            outBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap = outBmp
            val image = outBmp.asImageBitmap()
            imageBitmap = image
            composeCanvas = Canvas(image)
        }
        val bytes = n * 4
        ensureBufferCapacity(bytes)
        val bb = byteBuffer!!
        val ib = intBuffer!!
        ib.clear()
        ib.put(result, 0, n)
        bb.clear()
        bb.limit(bytes)
        outBmp.copyPixelsFromBuffer(bb)

        drawContext.canvas.nativeCanvas.drawBitmap(outBmp, (-pad).toFloat(), (-pad).toFloat(), drawPaint)
    }

    /**
     * Opt-in low-resolution path: records the backdrop content and runs the effect chain at
     * `width * scale` x `height * scale`, then bilinearly upscales the result to full resolution.
     * Only blur / refraction / color-matrix effects are supported here (all scalar geometry of the
     * effects is scaled accordingly); effects with custom shaders fall back to the full-res path.
     */
    private fun DrawScope.renderScaled(
        width: Int,
        height: Int,
        pad: Int,
        scale: Float,
        density: Density,
        layoutDirection: LayoutDirection,
        effects: List<SoftwareEffect>,
        block: DrawScope.() -> Unit
    ): IntArray {
        val sw = max(1, (width * scale).roundToInt())
        val sh = max(1, (height * scale).roundToInt())
        val sx = sw.toFloat() / width
        val sy = sh.toFloat() / height

        var sb = smallBitmap
        if (sb == null || sb.isRecycled || sb.width != sw || sb.height != sh) {
            sb?.recycle()
            sb = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            smallBitmap = sb
            smallCanvas = Canvas(sb.asImageBitmap())
        }
        sb.eraseColor(0)
        // scale first, then translate: node point (x, y) -> ((x + pad) * sx, (y + pad) * sy)
        drawScope.draw(
            density = density,
            layoutDirection = layoutDirection,
            canvas = smallCanvas!!,
            size = Size(sw.toFloat(), sh.toFloat())
        ) {
            withTransform({
                scale(sx, sy, pivot = Offset.Zero)
                translate(pad.toFloat(), pad.toFloat())
            }) {
                block()
            }
        }

        val sn = sw * sh
        val sBytes = sn * 4
        if (smallCapacity < sBytes) {
            val bb = ByteBuffer.allocateDirect(sBytes).order(ByteOrder.nativeOrder())
            smallByteBuffer = bb
            smallIntBuffer = bb.asIntBuffer()
            smallCapacity = sBytes
        }
        val sbb = smallByteBuffer!!
        val sib = smallIntBuffer!!
        if (smallPixels.size < sn) smallPixels = IntArray(sn)
        val smallSrc = smallPixels
        sbb.clear()
        sbb.limit(sBytes)
        sb.copyPixelsToBuffer(sbb)
        sib.clear()
        sib.get(smallSrc, 0, sn)

        val scaledEffects = ArrayList<SoftwareEffect>(effects.size)
        for (effect in effects) {
            scaledEffects.add(
                when (effect) {
                    is SoftwareBlur -> SoftwareBlur(effect.radius * sx, effect.decal)
                    is SoftwareRefraction -> SoftwareRefraction(
                        width = effect.width * sx,
                        height = effect.height * sy,
                        offsetX = effect.offsetX * sx,
                        offsetY = effect.offsetY * sy,
                        cornerRadii = FloatArray(effect.cornerRadii.size) {
                            effect.cornerRadii[it] * sx
                        },
                        refractionHeight = effect.refractionHeight * sx,
                        refractionAmount = effect.refractionAmount * sx,
                        depthEffect = effect.depthEffect,
                        chromaticAberration = effect.chromaticAberration
                    )
                    else -> effect
                }
            )
        }
        val smallResult = SoftwarePixelPipeline.apply(smallSrc, sw, sh, scaledEffects, scratch)

        val n = width * height
        if (pixels.size < n) pixels = IntArray(n)
        val dst = pixels
        updateHorizontalTaps(sw, width)
        val x0 = tapX0
        val x1 = tapX1
        val fx = tapFx
        val invFx = tapInvFx
        SoftwarePixelPipeline.forEachRows(height, height.toLong() * width * 2) { rowStart, rowEnd ->
            upscaleBilinearRows(smallResult, sw, sh, dst, width, height, rowStart, rowEnd, x0, x1, fx, invFx)
        }
        return dst
    }

    private fun applyShapeMask(
        pixels: IntArray,
        width: Int,
        height: Int,
        pad: Int,
        shape: Shape,
        density: Density,
        layoutDirection: LayoutDirection
    ) {
        val nodeW = width - pad * 2
        val nodeH = height - pad * 2
        if (nodeW <= 0 || nodeH <= 0) return
        val outline = shape.createOutline(
            Size(nodeW.toFloat(), nodeH.toFloat()),
            layoutDirection,
            density
        )
        if (outline is Outline.Rectangle && pad == 0 &&
            outline.rect == Rect(0f, 0f, nodeW.toFloat(), nodeH.toFloat())
        ) return

        val coverage = obtainMaskCoverage(outline, width, height, pad)
        if (coverage != null) {
            SoftwarePixelPipeline.forEachRows(height, height.toLong() * width * 2) { rowStart, rowEnd ->
                for (y in rowStart until rowEnd) {
                    val row = y * width
                    val end = row + width
                    var i = row
                    while (i < end) {
                        val c = coverage[i].toInt() and 0xFF
                        if (c != 255) {
                            val p = pixels[i]
                            if (c == 0) {
                                pixels[i] = 0
                            } else {
                                val a = (p ushr 24) * c + 127
                                val r = (p and 0xFF) * c + 127
                                val g = ((p shr 8) and 0xFF) * c + 127
                                val b = ((p shr 16) and 0xFF) * c + 127
                                pixels[i] = ((a / 255) shl 24) or
                                        ((b / 255) shl 16) or
                                        ((g / 255) shl 8) or
                                        (r / 255)
                            }
                        }
                        i++
                    }
                }
            }
        }
    }

    /**
     * Rasterises the glass outline into an 8-bit coverage mask using Android's anti-aliased
     * software canvas and caches it per (size, padding, outline) so normal frames pay only a
     * cheap array lookup.
     */
    private fun obtainMaskCoverage(
        outline: Outline,
        width: Int,
        height: Int,
        pad: Int
    ): ByteArray? {
        val key = maskKeyOf(outline, width, height, pad)
        if (key != null) {
            val cached = maskBytes
            if (cached != null && maskKey == key && cached.size == width * height) return cached
        }
        var bmp = maskBitmap
        if (bmp == null || bmp.isRecycled || bmp.width != width || bmp.height != height) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            maskBitmap = bmp
        }
        bmp.eraseColor(0)
        val androidCanvas = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = android.graphics.Paint.Style.FILL
        }
        androidCanvas.save()
        androidCanvas.translate(pad.toFloat(), pad.toFloat())
        try {
            when (outline) {
                is Outline.Rounded -> {
                    val path = Path().apply { addRoundRect(outline.roundRect) }
                    androidCanvas.drawPath(path.asAndroidPath(), paint)
                }
                is Outline.Generic -> androidCanvas.drawPath(outline.path.asAndroidPath(), paint)
                is Outline.Rectangle -> {
                    val r = outline.rect
                    androidCanvas.drawRect(r.left, r.top, r.right, r.bottom, paint)
                }
            }
        } finally {
            androidCanvas.restore()
        }
        val n = width * height
        val bytes = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
        val ints = bytes.asIntBuffer()
        bmp.copyPixelsToBuffer(bytes)
        val argb = IntArray(n)
        ints.clear()
        ints.get(argb, 0, n)
        val coverage = ByteArray(n)
        for (i in 0 until n) {
            coverage[i] = (argb[i] ushr 24).toByte()
        }
        maskKey = key
        maskBytes = coverage
        return coverage
    }

    private fun maskKeyOf(outline: Outline, width: Int, height: Int, pad: Int): MaskKey? {
        return when (outline) {
            is Outline.Rounded -> {
                val rr = outline.roundRect
                MaskKey(
                    width, height, pad, 1,
                    rr.left, rr.top, rr.right, rr.bottom,
                    rr.topLeftCornerRadius.x, rr.topLeftCornerRadius.y,
                    rr.topRightCornerRadius.x, rr.topRightCornerRadius.y,
                    rr.bottomRightCornerRadius.x, rr.bottomRightCornerRadius.y,
                    rr.bottomLeftCornerRadius.x, rr.bottomLeftCornerRadius.y,
                    0f
                )
            }
            is Outline.Rectangle -> {
                val r = outline.rect
                MaskKey(width, height, pad, 2, r.left, r.top, r.right, r.bottom, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
            }
            is Outline.Generic -> null
        }
    }

    private fun ensureBufferCapacity(bytes: Int) {
        if (capacity < bytes) {
            val bb = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
            byteBuffer = bb
            intBuffer = bb.asIntBuffer()
            capacity = bytes
        }
    }

    actual fun release() {
        bitmap?.recycle()
        bitmap = null
        imageBitmap = null
        composeCanvas = null
        smallBitmap?.recycle()
        smallBitmap = null
        smallCanvas = null
        maskBitmap?.recycle()
        maskBitmap = null
        maskKey = null
        maskBytes = null
        byteBuffer = null
        intBuffer = null
        capacity = 0
        smallByteBuffer = null
        smallIntBuffer = null
        smallCapacity = 0
        tapSrcW = -1
        tapDstW = -1
        tapX0 = IntArray(0)
        tapX1 = IntArray(0)
        tapFx = FloatArray(0)
        tapInvFx = FloatArray(0)
        pixels = IntArray(0)
        smallPixels = IntArray(0)
    }

    private fun updateHorizontalTaps(sw: Int, dw: Int) {
        if (tapSrcW == sw && tapDstW == dw && tapX0.size == dw) return
        val xRatio = sw.toFloat() / dw
        val x0 = if (tapX0.size == dw) tapX0 else IntArray(dw)
        val x1 = if (tapX1.size == dw) tapX1 else IntArray(dw)
        val fx = if (tapFx.size == dw) tapFx else FloatArray(dw)
        val invFx = if (tapInvFx.size == dw) tapInvFx else FloatArray(dw)
        for (x in 0 until dw) {
            val f = (x + 0.5f) * xRatio - 0.5f
            val xf = floor(f).toInt()
            x0[x] = xf.coerceIn(0, sw - 1)
            x1[x] = (xf + 1).coerceIn(0, sw - 1)
            fx[x] = f - xf
            invFx[x] = 1f - (f - xf)
        }
        tapX0 = x0
        tapX1 = x1
        tapFx = fx
        tapInvFx = invFx
        tapSrcW = sw
        tapDstW = dw
    }


    private data class MaskKey(
        val width: Int, val height: Int, val pad: Int, val kind: Int,
        val l: Float, val t: Float, val r: Float, val b: Float,
        val rr0: Float, val rr1: Float, val rr2: Float, val rr3: Float,
        val rr4: Float, val rr5: Float, val rr6: Float, val rr7: Float,
        val extra: Float
    )

    companion object {
        private val drawPaint = Paint().apply {
            isAntiAlias = false
            isFilterBitmap = false
            isDither = false
        }

        /**
         * Bilinear upscale of premultiplied RGBA_8888 rows. Pixel centres are aligned
         * ((x + 0.5) * srcW / dstW - 0.5) so the result stays registered with the node.
         */
        private fun upscaleBilinearRows(
            src: IntArray,
            sw: Int,
            sh: Int,
            dst: IntArray,
            dw: Int,
            dh: Int,
            rowStart: Int,
            rowEnd: Int,
            x0: IntArray,
            x1: IntArray,
            fx: FloatArray,
            oneMinusFx: FloatArray
        ) {
            val yRatio = sh.toFloat() / dh
            for (y in rowStart until rowEnd) {
                val f = (y + 0.5f) * yRatio - 0.5f
                val yf = floor(f).toInt()
                val fy = f - yf
                val row0 = yf.coerceIn(0, sh - 1) * sw
                val row1 = (yf + 1).coerceIn(0, sh - 1) * sw
                val outRow = y * dw
                val oneMinusFy = 1f - fy
                for (x in 0 until dw) {
                    val p00 = src[row0 + x0[x]]
                    val p10 = src[row0 + x1[x]]
                    val p01 = src[row1 + x0[x]]
                    val p11 = src[row1 + x1[x]]
                    val w00 = oneMinusFy * oneMinusFx[x]
                    val w10 = oneMinusFy * fx[x]
                    val w01 = fy * oneMinusFx[x]
                    val w11 = fy * fx[x]
                    val a = ((p00 ushr 24) * w00 + (p10 ushr 24) * w10 + (p01 ushr 24) * w01 + (p11 ushr 24) * w11 + 0.5f).toInt()
                    val r = (((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 + (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11 + 0.5f).toInt())
                    val g = ((((p00 shr 8) and 0xFF) * w00 + ((p10 shr 8) and 0xFF) * w10 + ((p01 shr 8) and 0xFF) * w01 + ((p11 shr 8) and 0xFF) * w11 + 0.5f).toInt())
                    val b = ((((p00 shr 16) and 0xFF) * w00 + ((p10 shr 16) and 0xFF) * w10 + ((p01 shr 16) and 0xFF) * w01 + ((p11 shr 16) and 0xFF) * w11 + 0.5f).toInt())
                    dst[outRow + x] = ((a.coerceIn(0, 255)) shl 24) or
                            ((b.coerceIn(0, 255)) shl 16) or
                            ((g.coerceIn(0, 255)) shl 8) or
                            (r.coerceIn(0, 255))
                }
            }
        }
    }
}