package com.kyant.backdrop.shadow

import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

internal actual fun DrawScope.drawSoftwareInnerShadow(
    shape: Shape,
    shadow: InnerShadow,
    density: Density,
    layoutDirection: LayoutDirection
) = Unit