package com.kyant.backdrop.shadow

import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

internal actual fun isSoftwareShadowBlurNeeded(): Boolean = false

internal actual fun DrawScope.drawSoftwareShadow(
    shape: Shape,
    shadow: Shadow,
    density: Density,
    layoutDirection: LayoutDirection
) = Unit
