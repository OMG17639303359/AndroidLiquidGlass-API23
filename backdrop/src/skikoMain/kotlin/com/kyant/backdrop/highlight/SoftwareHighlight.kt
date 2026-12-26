package com.kyant.backdrop.highlight

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

internal actual fun createSoftwareHighlightShader(
    style: HighlightStyle,
    shape: Shape,
    size: Size,
    density: Density,
    layoutDirection: LayoutDirection
): Shader? = null