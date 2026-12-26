package com.kyant.backdrop

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import android.os.Build
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shader as ComposeShader
import androidx.compose.ui.graphics.toColorLong
import org.intellij.lang.annotations.Language

actual fun RuntimeShader(@Language("AGSL") shaderString: String): RuntimeShader {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val shader = android.graphics.RuntimeShader(shaderString)
        AndroidRuntimeShader(shader)
    } else {
        // Android < 13 has no AGSL runtime shader support. Return a stub that records all uniforms
        // so the software renderer can replay an equivalent CPU implementation of the shader.
        SoftwareRuntimeShader(shaderString)
    }
}

actual fun RuntimeShader.asComposeShader(): ComposeShader {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && this is AndroidRuntimeShader) {
        return this.asAndroidRuntimeShader()
    }
    throw UnsupportedOperationException(
        "Runtime shaders cannot be used directly as a Compose Shader below Android 13."
    )
}

fun RuntimeShader.asAndroidRuntimeShader(): android.graphics.RuntimeShader {
    return (this as AndroidRuntimeShader).shader
}

/**
 * Feeds a bitmap as an input buffer (a `uniform shader` child) to this runtime shader.
 * Works on Android 13+ (through `RuntimeShader.setInputBuffer`) and on older versions it stores the
 * bitmap for the software fallback renderer.
 */
fun RuntimeShader.setInputImage(name: String, bitmap: Bitmap) {
    when {
        this is SoftwareRuntimeShader -> setInputImage(name, bitmap)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && this is AndroidRuntimeShader -> {
            shader.setInputBuffer(name, BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class AndroidRuntimeShader(val shader: android.graphics.RuntimeShader) : RuntimeShader {

    override fun setFloatUniform(name: String, value: Float) {
        shader.setFloatUniform(name, value)
    }

    override fun setFloatUniform(name: String, value1: Float, value2: Float) {
        shader.setFloatUniform(name, value1, value2)
    }

    override fun setFloatUniform(name: String, value1: Float, value2: Float, value3: Float) {
        shader.setFloatUniform(name, value1, value2, value3)
    }

    override fun setFloatUniform(name: String, value1: Float, value2: Float, value3: Float, value4: Float) {
        shader.setFloatUniform(name, value1, value2, value3, value4)
    }

    override fun setFloatUniform(name: String, values: FloatArray) {
        shader.setFloatUniform(name, values)
    }

    override fun setIntUniform(name: String, value: Int) {
        shader.setIntUniform(name, value)
    }

    override fun setIntUniform(name: String, value1: Int, value2: Int) {
        shader.setIntUniform(name, value1, value2)
    }

    override fun setIntUniform(name: String, value1: Int, value2: Int, value3: Int) {
        shader.setIntUniform(name, value1, value2, value3)
    }

    override fun setIntUniform(name: String, value1: Int, value2: Int, value3: Int, value4: Int) {
        shader.setIntUniform(name, value1, value2, value3, value4)
    }

    override fun setIntUniform(name: String, values: IntArray) {
        shader.setIntUniform(name, values)
    }

    override fun setColorUniform(name: String, color: Color) {
        shader.setColorUniform(name, color.toColorLong())
    }
}

/**
 * Software counterpart of [AndroidRuntimeShader] used below Android 13 (API 33).
 * It does not execute anything by itself, it only records the uniform values that were set inside
 * `runtimeShaderEffect { ... }` so that the software renderer can run the matching CPU shader.
 */
internal class SoftwareRuntimeShader(val shaderString: String) : RuntimeShader, SoftwareUniformProvider {

    override val floatUniforms = mutableMapOf<String, FloatArray>()
    override val colorUniforms = mutableMapOf<String, FloatArray>()
    override val intUniforms = mutableMapOf<String, IntArray>()
    override val inputImages = mutableMapOf<String, SoftwareImage>()

    fun setInputImage(name: String, bitmap: Bitmap) {
        inputImages[name] = object : SoftwareImage {
            override val width: Int get() = bitmap.width
            override val height: Int get() = bitmap.height
            private var cached: IntArray? = null
            override fun readPixels(): IntArray {
                cached?.let { return it }
                val w = bitmap.width
                val h = bitmap.height
                val buffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
                bitmap.copyPixelsToBuffer(buffer)
                buffer.rewind()
                val pixels = IntArray(w * h)
                buffer.asIntBuffer().get(pixels)
                cached = pixels
                return pixels
            }
        }
    }

    override fun setFloatUniform(name: String, value: Float) {
        floatUniforms[name] = floatArrayOf(value)
    }

    override fun setFloatUniform(name: String, value1: Float, value2: Float) {
        floatUniforms[name] = floatArrayOf(value1, value2)
    }

    override fun setFloatUniform(name: String, value1: Float, value2: Float, value3: Float) {
        floatUniforms[name] = floatArrayOf(value1, value2, value3)
    }

    override fun setFloatUniform(name: String, value1: Float, value2: Float, value3: Float, value4: Float) {
        floatUniforms[name] = floatArrayOf(value1, value2, value3, value4)
    }

    override fun setFloatUniform(name: String, values: FloatArray) {
        floatUniforms[name] = values.copyOf()
    }

    override fun setIntUniform(name: String, value: Int) {
        intUniforms[name] = intArrayOf(value)
    }

    override fun setIntUniform(name: String, value1: Int, value2: Int) {
        intUniforms[name] = intArrayOf(value1, value2)
    }

    override fun setIntUniform(name: String, value1: Int, value2: Int, value3: Int) {
        intUniforms[name] = intArrayOf(value1, value2, value3)
    }

    override fun setIntUniform(name: String, value1: Int, value2: Int, value3: Int, value4: Int) {
        intUniforms[name] = intArrayOf(value1, value2, value3, value4)
    }

    override fun setIntUniform(name: String, values: IntArray) {
        intUniforms[name] = values.copyOf()
    }

    override fun setColorUniform(name: String, color: Color) {
        colorUniforms[name] = floatArrayOf(color.red, color.green, color.blue, color.alpha)
    }
}