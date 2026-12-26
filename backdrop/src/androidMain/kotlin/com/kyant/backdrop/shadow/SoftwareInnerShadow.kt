package com.kyant.backdrop.shadow

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.kyant.backdrop.SoftwareBlur
import com.kyant.backdrop.internal.clipOutline
import com.kyant.backdrop.software.SoftwareBitmapPool
import com.kyant.backdrop.software.SoftwarePixelPipeline
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil

internal actual fun DrawScope.drawSoftwareInnerShadow(
    shape: Shape,
    shadow: InnerShadow,
    density: Density,
    layoutDirection: LayoutDirection
) {
    val width = ceil(size.width).toInt()
    val height = ceil(size.height).toInt()
    if (width <= 0 || height <= 0) return
    val radius = shadow.radius.toPx()
    val offsetX = shadow.offset.x.toPx()
    val offsetY = shadow.offset.y.toPx()
    val outline = shape.createOutline(size, layoutDirection, density)
    val fillPaint = Paint().apply { color = shadow.color }
    val clearPaint = Paint().apply { blendMode = BlendMode.Clear }

    val bitmap = SoftwareBitmapPool.obtain(width, height)
    val imageBitmap = bitmap.asImageBitmap()
    try {
        val clipPath = if (outline is Outline.Rounded) Path() else null
        CanvasDrawScope().draw(
            density = density,
            layoutDirection = layoutDirection,
            canvas = Canvas(imageBitmap),
            size = Size(width.toFloat(), height.toFloat())
        ) {
            val canvas = drawContext.canvas
            canvas.save()
            canvas.clipOutline(outline, clipPath)
            canvas.drawOutline(outline, fillPaint)
            translate(offsetX, offsetY) {
                drawContext.canvas.drawOutline(outline, clearPaint)
            }
            canvas.restore()
        }

        if (radius > 0f) {
            val n = width * height
            val bytes = n * 4
            val bb = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
            val ib = bb.asIntBuffer()
            val pixels = IntArray(n)
            bb.clear()
            bitmap.copyPixelsToBuffer(bb)
            ib.clear()
            ib.get(pixels, 0, n)
            val scratch = innerScratch
            val result = SoftwarePixelPipeline.apply(
                pixels, width, height,
                listOf(SoftwareBlur(radius, decal = true)),
                scratch
            )
            ib.clear()
            ib.put(result, 0, n)
            bb.clear()
            bitmap.copyPixelsFromBuffer(bb)
        }

        val canvas = drawContext.canvas
        canvas.save()
        val drawClipPath = if (outline is Outline.Rounded) Path() else null
        canvas.clipOutline(outline, drawClipPath)
        drawImage(
            image = imageBitmap,
            topLeft = Offset.Zero,
            alpha = shadow.alpha,
            blendMode = shadow.blendMode
        )
        canvas.restore()
    } finally {
        SoftwareBitmapPool.recycle(bitmap)
    }
}

private val innerScratch = SoftwarePixelPipeline.Scratch()