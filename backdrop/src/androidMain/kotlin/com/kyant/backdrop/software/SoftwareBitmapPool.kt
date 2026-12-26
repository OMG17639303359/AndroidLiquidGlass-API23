package com.kyant.backdrop.software

import android.graphics.Bitmap
import android.graphics.Color

/**
 * Small bitmap reuse pool for the Android < 13 software shadow fallbacks. Inner / drop shadows are
 * re-rendered every frame while presses and spring animations run, so recycling the same few
 * buffers avoids per-frame allocations and GC pauses.
 *
 * Only touched from the main thread (draw pass).
 */
internal object SoftwareBitmapPool {

    private val pool = ArrayList<Bitmap>(4)

    fun obtain(width: Int, height: Int): Bitmap {
        for (i in pool.indices.reversed()) {
            val b = pool[i]
            if (!b.isRecycled && b.width == width && b.height == height) {
                pool.removeAt(i)
                b.eraseColor(Color.TRANSPARENT)
                return b
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    }

    fun recycle(bitmap: Bitmap) {
        if (bitmap.isRecycled) return
        if (!bitmap.isMutable || pool.size >= 6) {
            bitmap.recycle()
            return
        }
        pool.add(bitmap)
    }
}
