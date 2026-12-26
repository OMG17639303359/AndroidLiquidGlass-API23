package com.kyant.backdrop

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

sealed interface BackdropEffectScope : Density, RuntimeShaderCache {

    val size: Size

    val layoutDirection: LayoutDirection

    val shape: Shape

    var padding: Float

    var renderEffect: RenderEffect?

    /**
     * Ordered effect chain used by the software fallback renderer on Android below 13 (API 33).
     * On Android 13+ the same effects are stored in [renderEffect] instead.
     */
    val softwareEffects: MutableList<SoftwareEffect>

    /**
     * Linear resolution scale (0.3 .. 1.0) used ONLY by the Android < 13 software (CPU) renderer.
     * 1.0 = full device resolution (default, identical to before). A value below 1 makes the
     * software fallback render the backdrop content + effect chain into a smaller off-screen bitmap
     * and upscale it with bilinear filtering, which cuts CPU pixel work quadratically. It is a
     * per-node, opt-in quality knob (e.g. the Control Center page uses 0.5 for its 13 small glass
     * tiles); the GPU pipeline (Android 13+) ignores it completely.
     */
    var softwareResolutionScale: Float

    /** Opt-in helper: render this node's software backdrop at [scale] linear resolution. */
    fun softwareScale(scale: Float) {
        softwareResolutionScale = scale.coerceIn(0.3f, 1f)
    }
}

internal abstract class BackdropEffectScopeImpl : BackdropEffectScope, RuntimeShaderCache {

    override var density: Float = 1f
    override var fontScale: Float = 1f
    override var size: Size = Size.Unspecified
    override var layoutDirection: LayoutDirection = LayoutDirection.Ltr
    override var padding: Float = 0f
    override var renderEffect: RenderEffect? = null
    override val softwareEffects: MutableList<SoftwareEffect> = mutableListOf()
    override var softwareResolutionScale: Float = 1f

    private val runtimeShaderCache = RuntimeShaderCacheImpl()

    override fun obtainRuntimeShader(key: String, string: String): RuntimeShader {
        return runtimeShaderCache.obtainRuntimeShader(key, string)
    }

    fun update(scope: DrawScope): Boolean {
        val newDensity = scope.density
        val newFontScale = scope.fontScale
        val newSize = scope.size
        val newLayoutDirection = scope.layoutDirection

        val changed = newDensity != density ||
                newFontScale != fontScale ||
                newSize != size ||
                newLayoutDirection != layoutDirection

        if (changed) {
            density = newDensity
            fontScale = newFontScale
            size = newSize
            layoutDirection = newLayoutDirection
        }

        return changed
    }

    fun apply(effects: BackdropEffectScope.() -> Unit) {
        padding = 0f
        renderEffect = null
        softwareEffects.clear()
        softwareResolutionScale = 1f
        effects()
    }

    fun reset() {
        density = 1f
        fontScale = 1f
        size = Size.Unspecified
        layoutDirection = LayoutDirection.Ltr
        padding = 0f
        renderEffect = null
        softwareEffects.clear()
        softwareResolutionScale = 1f
        runtimeShaderCache.clear()
    }
}