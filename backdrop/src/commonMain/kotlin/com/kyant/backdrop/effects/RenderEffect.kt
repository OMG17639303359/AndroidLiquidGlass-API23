package com.kyant.backdrop.effects

import androidx.compose.ui.graphics.RenderEffect
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.SoftwareRuntimeShaderEffect
import com.kyant.backdrop.SoftwareUniformProvider
import com.kyant.backdrop.internal.RuntimeShaderEffect
import com.kyant.backdrop.internal.chain
import com.kyant.backdrop.isGpuBackdropPipelineSupported
import com.kyant.backdrop.isSoftwareBackdropSupported
import org.intellij.lang.annotations.Language
import kotlin.contracts.ExperimentalContracts

fun BackdropEffectScope.effect(effect: RenderEffect) {
    if (!isGpuBackdropPipelineSupported()) return

    renderEffect = renderEffect.chain(effect)
}

@OptIn(ExperimentalContracts::class)
fun BackdropEffectScope.runtimeShaderEffect(
    key: String,
    @Language("AGSL") shaderString: String,
    uniformShaderName: String,
    block: RuntimeShader.() -> Unit
) {
    val gpuPipeline = isGpuBackdropPipelineSupported()
    if (!gpuPipeline && !isSoftwareBackdropSupported()) return

    val runtimeShader = obtainRuntimeShader(key, shaderString).apply(block)
    if (gpuPipeline) {
        val effect =
            RuntimeShaderEffect(
                runtimeShader = runtimeShader,
                uniformShaderName = uniformShaderName
            )
        renderEffect = renderEffect.chain(effect)
    } else if (runtimeShader is SoftwareUniformProvider) {
        // Software fallback: keep the shader (with its recorded uniforms) so the CPU renderer can
        // execute an equivalent implementation of the AGSL program.
        softwareEffects += SoftwareRuntimeShaderEffect(
            key = key,
            shaderString = shaderString,
            uniformShaderName = uniformShaderName,
            shader = runtimeShader
        )
    }
}