package com.kyant.backdrop.internal

import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.kyant.backdrop.SoftwareEffect

internal actual class SoftwareBackdropBuffer actual constructor() {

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
        // The software fallback is only used on Android; other targets always support the GPU pipeline.
        block()
    }

    actual fun release() {
    }
}