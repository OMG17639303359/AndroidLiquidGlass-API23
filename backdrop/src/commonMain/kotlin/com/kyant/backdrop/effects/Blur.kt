package com.kyant.backdrop.effects

import androidx.annotation.FloatRange
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.SoftwareBlur
import com.kyant.backdrop.isGpuBackdropPipelineSupported
import com.kyant.backdrop.isSoftwareBackdropSupported

fun BackdropEffectScope.blur(
    @FloatRange(from = 0.0) radius: Float,
    edgeTreatment: TileMode = TileMode.Clamp
) {
    val gpuPipeline = isGpuBackdropPipelineSupported()
    if (!gpuPipeline && !isSoftwareBackdropSupported()) return
    if (radius <= 0f) return

    val hasPreviousEffect = renderEffect != null || softwareEffects.isNotEmpty()
    if (edgeTreatment != TileMode.Clamp || hasPreviousEffect) {
        if (radius > padding) {
            padding = radius
        }
    }

    if (gpuPipeline) {
        renderEffect =
            BlurEffect(
                renderEffect,
                radius,
                radius,
                edgeTreatment
            )
    } else {
        softwareEffects += SoftwareBlur(radius, edgeTreatment == TileMode.Decal)
    }
}