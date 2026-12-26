package com.kyant.backdrop.catalog.utils

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Composable
actual fun rememberUISensor(): UISensor {
    val context = LocalContext.current
    val uiSensor = remember { UISensorImpl(context) }

    DisposableEffect(Unit) {
        uiSensor.start()
        onDispose { uiSensor.stop() }
    }

    return uiSensor
}

private class UISensorImpl(context: Context) : UISensor {

    override var gravityAngle: Float by mutableFloatStateOf(45f)
        private set

    override var gravity: Offset by mutableStateOf(Offset.Zero)
        private set

    // 【流畅优化】平滑后的真实角度（不直接写进 Compose 状态）。
    // 以前每个加速度计事件（SENSOR_DELAY_UI，最高约 60Hz）都会把经过 EMA 平滑的、
    // 每次只差零点几度的角度写进 mutableFloatStateOf，于是控制中心页 13 块玻璃的
    // Highlight 节点每秒被 invalidate 60 次，并在软件渲染下反复重算整张高光贴图，
    // 就算手指没碰屏幕也一直掉帧。现在先内部平滑，再量化到 2° 一档，只有档位真的
    // 变化时才写入状态；手机静止或几乎不动时状态不再变化，不再触发任何重绘。
    private var smoothedAngle = 45f

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val listener = object : SensorEventListener {

        override fun onSensorChanged(event: SensorEvent?) {
            if (event == null) return
            if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                val x = event.values[0]
                val y = event.values[1]
                val norm = sqrt(x * x + y * y + 9.81f * 9.81f)

                val alpha = 0.5f
                smoothedAngle = smoothedAngle * (1f - alpha) + atan2(y, x) * (180f / PI).toFloat() * alpha
                val quantized = (smoothedAngle / 2f).roundToInt() * 2f
                if (quantized != gravityAngle) {
                    gravityAngle = quantized
                }
                gravity = gravity * (1f - alpha) + Offset(x / norm, y / norm) * alpha
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    override fun start() {
        sensorManager.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_UI)
    }

    override fun stop() {
        sensorManager.unregisterListener(listener)
    }
}
