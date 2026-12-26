package app.pila.ui

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.pila.core.Liquid
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** La batteria: il pannello si riempie di un liquido che segue la gravità, e la scritta resta dritta. */
@Composable
fun Vessel(level: Int, charging: Boolean, modifier: Modifier = Modifier, liquid: Liquid = remember { Liquid() }, content: @Composable ColumnScope.() -> Unit) {
    // Letto solo in disegno e disposizione: a ogni fotogramma non si ricompone nulla.
    val frame = remember { mutableLongStateOf(0L) }
    val view = LocalView.current
    val ctx = LocalContext.current

    // Sensore acceso solo con la schermata visibile.
    LifecycleResumeEffect(Unit) {
        val sensors = ctx.getSystemService(SensorManager::class.java)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val (x, y) = e.values
                when (view.display?.rotation) {
                    Surface.ROTATION_90 -> liquid.feel(-y, x)
                    Surface.ROTATION_180 -> liquid.feel(-x, -y)
                    Surface.ROTATION_270 -> liquid.feel(y, -x)
                    else -> liquid.feel(x, y)
                }
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        }
        sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }
        onPauseOrDispose { sensors?.unregisterListener(listener) }
    }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            liquid.step((now - last) / 1e9f)
            last = now
            frame.longValue = now
        }
    }

    val low = level <= 15 && !charging
    val top = if (low) Color(0xFFC23A4B) else Color(0xFF15866D)
    val bottom = if (low) Color(0xFF7E2036) else Color(0xFF0B5A56)
    val path = remember { Path() }
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(40.dp)).background(Color(0xFF222849))) {
        Canvas(Modifier.matchParentSize()) {
            frame.longValue
            val fill = level / 100f
            val y0 = center.y + Liquid.surface(size.width, size.height, liquid.tilt, fill)
            val reach = hypot(size.width, size.height) / 2 + 8.dp.toPx()
            // Quasi pieno o quasi vuoto non c'è spazio per le onde.
            val room = min(1f, min(fill, 1 - fill) * 10)
            fun wave(shift: Float, ripple: Float, side: Float, brush: Brush) {
                path.rewind()
                path.moveTo(center.x - reach, center.y + reach)
                var x = -reach
                while (x <= reach + 8f) {
                    val u = x / size.width
                    val idle = sin((u + shift) * 2 * PI).toFloat() * ripple * (1 + liquid.stir * 1.6f)
                    val chop = sin((u * 2.3f - shift * 1.7f) * 2 * PI).toFloat() * ripple * liquid.stir
                    val bounce = sin(u * 3 * PI).toFloat() * liquid.slosh * side
                    path.lineTo(center.x + x, y0 + (idle + chop + bounce) * room)
                    x += 8f
                }
                path.lineTo(center.x + reach, center.y + reach)
                path.close()
                drawPath(path, brush)
            }
            rotate(Math.toDegrees(liquid.tilt.toDouble()).toFloat(), center) {
                val back = top.copy(alpha = .45f)
                wave(liquid.phase * .8f + .45f, 7.dp.toPx(), -16.dp.toPx(), Brush.verticalGradient(listOf(back, back)))
                wave(liquid.phase, 5.dp.toPx(), 22.dp.toPx(), Brush.verticalGradient(listOf(top, bottom), y0, center.y + reach))
            }
        }
        Column(
            Modifier.matchParentSize().layout { m, c ->
                frame.longValue
                val a = liquid.text
                // Girando, larghezza e altezza si scambiano poco a poco: la scritta sta sempre nel riquadro.
                val k = abs(sin(a)).let { it * it }
                val w = (c.maxWidth + (c.maxHeight - c.maxWidth) * k).roundToInt()
                val h = (c.maxHeight + (c.maxWidth - c.maxHeight) * k).roundToInt()
                val p = m.measure(Constraints.fixed(w, h))
                layout(c.maxWidth, c.maxHeight) {
                    p.placeWithLayer((c.maxWidth - w) / 2, (c.maxHeight - h) / 2) { rotationZ = Math.toDegrees(a.toDouble()).toFloat() }
                }
            }.padding(24.dp),
            content = content,
        )
    }
}
