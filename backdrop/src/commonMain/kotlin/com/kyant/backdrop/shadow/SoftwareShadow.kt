package com.kyant.backdrop.shadow

import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * True when a blurred drop shadow cannot be produced by the platform canvas (Android < 9 / API 28
 * ignores BlurMaskFilter on hardware accelerated canvases), so the CPU fallback has to draw it.
 */
internal expect fun isSoftwareShadowBlurNeeded(): Boolean

/**
 * Software drop shadow fallback: renders the blurred silhouette (BlurMaskFilter equivalent, same
 * radius to sigma conversion) into an off-screen bitmap and composites it behind the content.
 */
internal expect fun DrawScope.drawSoftwareShadow(
    shape: Shape,
    shadow: Shadow,
    density: Density,
    layoutDirection: LayoutDirection
)
