package com.kyant.backdrop.shadow

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.kyant.backdrop.SoftwareBlur
import com.kyant.backdrop.software.SoftwareBitmapPool
import com.kyant.backdrop.software.SoftwarePixelPipeline
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil

internal actual fun isSoftwareShadowBlurNeeded(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.P

internal actual fun DrawScope.drawSoftwareShadow(
    shape: Shape,
    shadow: Shadow,
    density: Density,
    layoutDirection: LayoutDirection
) {
    val radius = shadow.radius.toPx()
    val offsetX = shadow.offset.x.toPx()
    val offsetY = shadow.offset.y.toPx()
    val shadowWidth = ceil(size.width + radius * 4f + offsetX).toInt()
    val shadowHeight = ceil(size.height + radius * 4f + offsetY).toInt()
    if (shadowWidth <= 0 || shadowHeight <= 0) return

    val outline = shape.createOutline(size, layoutDirection, density)
    val fillPaint = Paint().apply { color = shadow.color }
    val clearPaint = Paint().apply { blendMode = BlendMode.Clear }

    val bitmap = SoftwareBitmapPool.obtain(shadowWidth, shadowHeight)
    val imageBitmap = bitmap.asImageBitmap()
    try {
        // Same geometry as ShadowNode: silhouette drawn at (+offset), overlapping part cleared at
        // the origin position, leaving a crescent that gets blurred.
        CanvasDrawScope().draw(
            density = density,
            layoutDirection = layoutDirection,
            canvas = Canvas(imageBitmap),
            size = Size(shadowWidth.toFloat(), shadowHeight.toFloat())
        ) {
            translate(radius * 2f + offsetX, radius * 2f + offsetY) {
                drawContext.canvas.drawOutline(outline, fillPaint)
            }
            translate(radius * 2f, radius * 2f) {
                drawContext.canvas.drawOutline(outline, clearPaint)
            }
        }

        if (radius > 0f) {
            val n = shadowWidth * shadowHeight
            val bytes = n * 4
            val bb = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
            val ib = bb.asIntBuffer()
            val pixels = IntArray(n)
            bb.clear()
            bitmap.copyPixelsToBuffer(bb)
            ib.clear()
            ib.get(pixels, 0, n)
            val result = SoftwarePixelPipeline.apply(
                pixels, shadowWidth, shadowHeight,
                listOf(SoftwareBlur(radius, decal = true)),
                shadowScratch
            )
            ib.clear()
            ib.put(result, 0, n)
            bb.clear()
            bitmap.copyPixelsFromBuffer(bb)
        }

        translate(-radius * 2f, -radius * 2f) {
            drawImage(
                image = imageBitmap,
                topLeft = Offset.Zero,
                alpha = shadow.alpha,
                blendMode = shadow.blendMode
            )
        }
    } finally {
        SoftwareBitmapPool.recycle(bitmap)
    }
}

private val shadowScratch = SoftwarePixelPipeline.Scratch()
