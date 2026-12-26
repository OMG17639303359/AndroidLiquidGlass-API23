package com.kyant.backdrop.internal

import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.kyant.backdrop.SoftwareEffect

/**
 * Per-node off-screen buffer used by the Android < 13 software backdrop renderer.
 *
 * The buffer records the backdrop content into a software Bitmap, applies the recorded
 * [SoftwareEffect] chain on the CPU (same math as the AGSL shaders / RenderEffect chain) and then
 * draws the result at the node position. The Bitmap is reused between frames and only re-allocated
 * when the size changes.
 *
 * Parameters added for quality / performance:
 *  - [shape]: the glass outline. The software output is masked with a Skia anti-aliased coverage
 *    bitmap of this shape, because the processed Bitmap is otherwise clipped by the layer outline
 *    without anti-aliasing and its capsule edges look jagged ("毛刺").
 *  - [resolutionScale]: opt-in internal resolution scale (0.3..1.0) for the CPU effect chain.
 *    Values < 1 render the content + effects at a lower resolution and bilinearly upscale them.
 */
internal expect class SoftwareBackdropBuffer() {

    fun DrawScope.drawSoftwareBackdrop(
        width: Int,
        height: Int,
        padding: Float,
        density: Density,
        layoutDirection: LayoutDirection,
        effects: List<SoftwareEffect>,
        shape: Shape,
        resolutionScale: Float,
        block: DrawScope.() -> Unit
    )

    fun release()
}