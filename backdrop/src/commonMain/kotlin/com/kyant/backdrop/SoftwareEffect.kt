package com.kyant.backdrop

/**
 * Platform independent description of one step in the software rendering pipeline.
 *
 * On Android 13 (API 33) and above the effects are executed on the GPU through
 * android.graphics.RenderEffect and AGSL android.graphics.RuntimeShader. On older Android versions
 * those APIs are not available, so the very same operations (and the very same AGSL formulas /
 * constants) are recorded here and replayed on the CPU by the software renderer.
 */
sealed interface SoftwareEffect

class SoftwareBlur(
    val radius: Float,
    /** true for TileMode.Decal (zero padded edges), false for TileMode.Clamp */
    val decal: Boolean
) : SoftwareEffect

class SoftwareRefraction(
    val width: Float,
    val height: Float,
    val offsetX: Float,
    val offsetY: Float,
    val cornerRadii: FloatArray,
    val refractionHeight: Float,
    val refractionAmount: Float,
    val depthEffect: Boolean,
    val chromaticAberration: Boolean
) : SoftwareEffect

class SoftwareColorMatrix(
    val values: FloatArray
) : SoftwareEffect

class SoftwareRuntimeShaderEffect(
    val key: String,
    val shaderString: String,
    val uniformShaderName: String,
    val shader: SoftwareUniformProvider
) : SoftwareEffect

/**
 * Implemented by the software RuntimeShader stub (Android < 13) so the renderer can read back the
 * uniforms that were set on the shader inside the `runtimeShaderEffect { ... }` block.
 */
interface SoftwareUniformProvider {
    /** name -> float values (float / float2 / float3 / float4) */
    val floatUniforms: Map<String, FloatArray>

    /** name -> straight (non premultiplied) sRGB channels in 0..1, as (r, g, b, a) */
    val colorUniforms: Map<String, FloatArray>

    /** name -> int values */
    val intUniforms: Map<String, IntArray>

    /** name -> input image (e.g. the SDF texture used by SdfShader) */
    val inputImages: Map<String, SoftwareImage>
}

/**
 * Platform independent view of an input image for software runtime shaders.
 * [readPixels] returns raw premultiplied RGBA_8888 pixels in row-major order, packed exactly like
 * Android's in-memory bitmap layout (bits 0..7 = R, 8..15 = G, 16..23 = B, 24..31 = A).
 */
interface SoftwareImage {
    val width: Int
    val height: Int
    fun readPixels(): IntArray
}