package com.kyant.backdrop

expect fun isRenderEffectSupported(): Boolean

expect fun isRuntimeShaderSupported(): Boolean

/**
 * True when the full GPU pipeline (RenderEffect + RuntimeShader) can be used, which is the case on
 * Android 13 (API 33) and above as well as on Skiko based targets.
 */
fun isGpuBackdropPipelineSupported(): Boolean {
    return isRenderEffectSupported() && isRuntimeShaderSupported()
}

/**
 * True when the backdrop effects have to be executed by the CPU fallback renderer (Android below 13).
 */
expect fun isSoftwareBackdropSupported(): Boolean