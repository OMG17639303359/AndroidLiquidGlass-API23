package com.kyant.backdrop.highlight

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader as AndroidShader
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.fastCoerceAtMost
import java.util.LinkedHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal actual fun createSoftwareHighlightShader(
    style: HighlightStyle,
    shape: Shape,
    size: Size,
    density: Density,
    layoutDirection: LayoutDirection
): Shader? {
    if (style !is HighlightStyle.Default && style !is HighlightStyle.Ambient) return null
    val w = ceil(size.width).toInt().coerceAtLeast(1)
    val h = ceil(size.height).toInt().coerceAtLeast(1)

    val cornerRadii = cornerRadii(shape, size, density, layoutDirection)
    val angleDeg: Float
    val falloff: Float
    val color: Color
    when (style) {
        is HighlightStyle.Default -> {
            angleDeg = style.angle
            falloff = style.falloff
            color = style.color.copy(alpha = 1f)
        }
        is HighlightStyle.Ambient -> {
            angleDeg = 45f
            falloff = 1f
            color = Color.White
        }
        else -> return null
    }

    val key = CacheKey(
        kind = if (style is HighlightStyle.Ambient) 1 else 0,
        w = w, h = h,
        radiusTl = cornerRadii[0],
        radiusTr = cornerRadii[1],
        radiusBr = cornerRadii[2],
        radiusBl = cornerRadii[3],
        angle = angleDeg,
        falloff = falloff,
        color = color.value
    )
    synchronized(cache) {
        cache[key]?.let { return it }
    }

    // 【流畅优化】把与角度无关的几何量（每像素的单位梯度 gx、gy）单独缓存起来。
    // 以前加速度计每更新一次角度，都要对 13 块玻璃的整张高光贴图重新做 sqrt / 半径判断；
    // 现在角度变化时只做一次点积 + 幂运算，计算量下降一个数量级。
    val geometryKey = GeometryKey(w, h, cornerRadii[0], cornerRadii[1], cornerRadii[2], cornerRadii[3])
    val geometry = obtainGeometry(geometryKey, w, h, cornerRadii)

    val pixels = IntArray(w * h)
    val halfW = size.width * 0.5f
    val halfH = size.height * 0.5f
    val angle = angleDeg * (PI / 180f).toFloat()
    val normalX = cos(angle)
    val normalY = sin(angle)
    val r255 = (color.red * 255f + 0.5f).toInt().coerceIn(0, 255)
    val g255 = (color.green * 255f + 0.5f).toInt().coerceIn(0, 255)
    val b255 = (color.blue * 255f + 0.5f).toInt().coerceIn(0, 255)
    val fixedRgb = (r255 shl 16) or (g255 shl 8) or b255
    val isAmbient = style is HighlightStyle.Ambient
    val squareFalloff = falloff == 2f
    val linearFalloff = falloff == 1f

    var idx = 0
    for (y in 0 until h) {
        for (x in 0 until w) {
            val gx = geometry[idx * 2]
            val gy = geometry[idx * 2 + 1]
            val d = gx * normalX + gy * normalY
            val ad = abs(d)
            val intensity = when {
                squareFalloff -> (ad * ad).coerceIn(0f, 1f)
                linearFalloff -> ad.coerceIn(0f, 1f)
                else -> ad.pow(falloff).coerceIn(0f, 1f)
            }
            val a = (intensity * 255f + 0.5f).toInt().coerceIn(0, 255)
            // Default shader: color * intensity (rgb = color, alpha = intensity).
            // Ambient shader: half4(step(0, d), step(0, d), step(0, d), 1.0) * intensity
            // (rgb is white on the lit half and black on the other half, alpha = intensity).
            val rgb = if (isAmbient && d < 0f) 0 else fixedRgb
            // setPixels expects non premultiplied ARGB; the bitmap premultiplies internally.
            pixels[idx] = (a shl 24) or rgb
            idx++
        }
    }
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    val shader = BitmapShader(bitmap, AndroidShader.TileMode.CLAMP, AndroidShader.TileMode.CLAMP)
    synchronized(cache) {
        if (cache.size >= 48) {
            val it = cache.entries.iterator()
            it.next()
            it.remove()
        }
        cache[key] = shader
    }
    return shader
}

/**
 * Builds and caches the angle-independent unit gradient (gx, gy) for every pixel of the
 * highlight rectangle, interleaved as [gx0, gy0, gx1, gy1, ...].
 */
private fun obtainGeometry(key: GeometryKey, w: Int, h: Int, cornerRadii: FloatArray): FloatArray {
    synchronized(geometryCache) {
        geometryCache[key]?.let { return it }
    }
    val halfW = w * 0.5f
    val halfH = h * 0.5f
    val minHalf = min(halfW, halfH)
    val result = FloatArray(w * h * 2)
    var idx = 0
    for (y in 0 until h) {
        val my = (y + 0.5f) - halfH
        val absY = abs(my)
        val sgnY = if (my > 0f) 1f else if (my < 0f) -1f else 0f
        for (x in 0 until w) {
            val mx = (x + 0.5f) - halfW
            val absX = abs(mx)
            val sgnX = if (mx > 0f) 1f else if (mx < 0f) -1f else 0f
            val radius = radiusAt(mx, my, cornerRadii)
            val gradRadius = min(radius * 1.5f, minHalf)
            val qx = absX - (halfW - gradRadius)
            val qy = absY - (halfH - gradRadius)
            val gx: Float
            val gy: Float
            if (qx >= 0f || qy >= 0f) {
                val nx = max(qx, 0f)
                val ny = max(qy, 0f)
                val len = sqrt(nx * nx + ny * ny)
                if (len > 0f) {
                    gx = sgnX * nx / len
                    gy = sgnY * ny / len
                } else {
                    gx = 0f
                    gy = 0f
                }
            } else {
                val gradX = if (qx >= qy) 1f else 0f
                gx = sgnX * gradX
                gy = sgnY * (1f - gradX)
            }
            result[idx] = gx
            result[idx + 1] = gy
            idx += 2
        }
    }
    synchronized(geometryCache) {
        if (geometryCache.size >= 32) {
            val it = geometryCache.entries.iterator()
            it.next()
            it.remove()
        }
        geometryCache[key] = result
    }
    return result
}

private data class GeometryKey(
    val w: Int,
    val h: Int,
    val radiusTl: Float,
    val radiusTr: Float,
    val radiusBr: Float,
    val radiusBl: Float
)

private val geometryCache = object : LinkedHashMap<GeometryKey, FloatArray>(8, 0.75f, true) {}

private data class CacheKey(
    val kind: Int,
    val w: Int,
    val h: Int,
    val radiusTl: Float,
    val radiusTr: Float,
    val radiusBr: Float,
    val radiusBl: Float,
    val angle: Float,
    val falloff: Float,
    val color: ULong
)

private val cache = object : LinkedHashMap<CacheKey, BitmapShader>(64, 0.75f, true) {}

private fun radiusAt(cx: Float, cy: Float, radii: FloatArray): Float {
    return if (cx >= 0f) {
        if (cy <= 0f) radii[1] else radii[2]
    } else {
        if (cy <= 0f) radii[0] else radii[3]
    }
}

private fun cornerRadii(shape: Shape, size: Size, density: Density, layoutDirection: LayoutDirection): FloatArray {
    val maxRadius = size.minDimension / 2f
    val shape = shape as? CornerBasedShape ?: return FloatArray(4) { maxRadius }
    with(density) {
        val isLtr = layoutDirection == LayoutDirection.Ltr
        val topLeft = if (isLtr) shape.topStart.toPx(size, this) else shape.topEnd.toPx(size, this)
        val topRight = if (isLtr) shape.topEnd.toPx(size, this) else shape.topStart.toPx(size, this)
        val bottomRight = if (isLtr) shape.bottomEnd.toPx(size, this) else shape.bottomStart.toPx(size, this)
        val bottomLeft = if (isLtr) shape.bottomStart.toPx(size, this) else shape.bottomEnd.toPx(size, this)
        return floatArrayOf(
            topLeft.fastCoerceAtMost(maxRadius),
            topRight.fastCoerceAtMost(maxRadius),
            bottomRight.fastCoerceAtMost(maxRadius),
            bottomLeft.fastCoerceAtMost(maxRadius)
        )
    }
}