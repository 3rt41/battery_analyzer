package app.pila.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Posizione orizzontale, raggio in dp, durata della salita in secondi, ritardo: sparse a mano perché non sembrino in fila. */
private class Bubble(val x: Float, val r: Float, val seconds: Float, val delay: Float)

private val BUBBLES = listOf(
    Bubble(.12f, 3f, 5.2f, .10f), Bubble(.27f, 5f, 6.8f, .55f), Bubble(.44f, 2.5f, 4.6f, .80f), Bubble(.58f, 4f, 6.1f, .30f),
    Bubble(.71f, 3f, 5.0f, .65f), Bubble(.82f, 5.5f, 7.4f, .05f), Bubble(.93f, 2.5f, 4.9f, .45f),
)

private const val LIVELY = 4f
private const val CALMING = 3f

/** La batteria: il pannello si riempie, con un'onda lenta e qualche bollicina durante la ricarica. */
@Composable
fun Vessel(level: Int, charging: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // Alla prima apertura il livello sale dal basso; dopo segue solo i cambi veri.
    var shown by rememberSaveable { mutableStateOf(false) }
    val first = remember { !shown }
    val fill = remember { Animatable(if (shown) level / 100f else 0f) }
    LaunchedEffect(level) {
        shown = true
        fill.animateTo(level / 100f, spring(dampingRatio = .65f, stiffness = 28f, visibilityThreshold = .0005f))
    }
    // Letto solo in disegno: a ogni fotogramma non si ricompone nulla.
    val time = remember { mutableFloatStateOf(0f) }
    var taps by remember { mutableIntStateOf(0) }
    // Disegnare costa batteria: senza cavo l'onda si muove pochi secondi, solo all'apertura dell'app o se la tocchi.
    LaunchedEffect(charging, taps) {
        if (!charging && !first && taps == 0) return@LaunchedEffect
        var last = withFrameNanos { it }
        var ran = 0f
        while (charging || ran < LIVELY) {
            delay(26) // circa 30 fotogrammi al secondo
            val now = withFrameNanos { it }
            val dt = min(.1f, (now - last) / 1e9f)
            last = now
            ran += dt
            time.floatValue += dt * if (charging) 1f else min(1f, (LIVELY - ran).coerceAtLeast(0f) / CALMING)
        }
    }

    val low = level <= 15 && !charging
    val top = if (low) Color(0xFFC23A4B) else Color(0xFF15866D)
    val bottom = if (low) Color(0xFF7E2036) else Color(0xFF0B5A56)
    val path = remember { Path() }
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(40.dp)).background(Color(0xFF222849))
            .pointerInput(Unit) { detectTapGestures { taps++ } },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val t = time.floatValue
            val f = fill.value.coerceIn(0f, 1f)
            val y = size.height * (1 - f)
            // Quasi pieno o quasi vuoto non c'è spazio per le onde.
            val room = min(1f, min(f, 1 - f) * 12)
            // Due onde di passo diverso: il profilo cambia sempre un po' e non sembra un nastro che scorre.
            fun surface(x: Float, turns: Float, amp: Float): Float {
                val u = x / size.width
                return y + room * amp * (sin((u + turns) * 2 * PI) + .35 * sin((u * 1.8 - turns * 1.4 + .2) * 2 * PI)).toFloat()
            }
            fun wave(turns: Float, amp: Float, brush: Brush) {
                path.rewind()
                path.moveTo(0f, size.height)
                var x = 0f
                while (x <= size.width + 8f) { path.lineTo(x, surface(x, turns, amp)); x += 8f }
                path.lineTo(size.width, size.height)
                path.close()
                drawPath(path, brush)
            }
            val back = top.copy(alpha = .45f)
            wave(.45f - t * .13f, 9.dp.toPx(), Brush.verticalGradient(listOf(back, back)))
            wave(.15f + t * .19f, 7.dp.toPx(), Brush.verticalGradient(listOf(top, bottom)))
            if (charging && level < 100) BUBBLES.forEach { b ->
                val p = (t / b.seconds + b.delay) % 1f
                val r = b.r.dp.toPx()
                val by = size.height + r - p * (size.height + r - y - 12.dp.toPx())
                val bx = b.x * size.width + sin(p * 3 * PI + b.delay * 6).toFloat() * 5.dp.toPx()
                // Svaniscono prima di toccare la superficie.
                drawCircle(Color.White.copy(alpha = .2f * min(1f, (1 - p) * 5)), r, Offset(bx, by))
            }
        }
        Column(Modifier.matchParentSize().padding(24.dp), content = content)
    }
}
