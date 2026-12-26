package com.kyant.backdrop.shadow

import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * Software fallback for [InnerShadow] on Android below 12 (API 31), where RenderEffect blur is not
 * available. Recreates the crescent mask, blurs it on the CPU and composites it clipped to the shape.
 */
internal expect fun DrawScope.drawSoftwareInnerShadow(
    shape: Shape,
    shadow: InnerShadow,
    density: Density,
    layoutDirection: LayoutDirection
)