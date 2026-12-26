package app.pila.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pila.core.DayScreen
import app.pila.core.DrainStats
import app.pila.core.Fmt
import app.pila.core.HourScreen
import app.pila.core.Level
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Pila.colors.surface)
    Column((if (onClick != null) m.clickable(onClick = onClick) else m).padding(20.dp), content = content)
}

@Composable
fun Title(text: String, note: String? = null) {
    Text(text, style = Pila.title, color = Pila.colors.ink)
    if (note != null) Text(note, Modifier.padding(top = 2.dp), style = Pila.small, color = Pila.colors.muted)
}

@Composable
fun Dot(color: Color) = Box(Modifier.size(10.dp).background(color, CircleShape))

/** Riga etichetta / valore. */
@Composable
fun Fact(label: String, value: String, note: String? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = Pila.body, color = Pila.colors.ink)
            if (note != null) Text(note, style = Pila.small, color = Pila.colors.muted)
        }
        Text(value, style = Pila.strong, color = Pila.colors.ink)
    }
}

data class LevelLook(val icon: ImageVector, val color: Color, val word: String)

@Composable
fun look(l: Level) = when (l) {
    Level.UNKNOWN -> LevelLook(Icons.Rounded.HourglassEmpty, Pila.colors.muted, "In misura")
    Level.LOW -> LevelLook(Icons.Rounded.CheckCircle, Pila.colors.energy, "Contenuto")
    Level.NORMAL -> LevelLook(Icons.Rounded.CheckCircle, Pila.colors.energy, "Normale")
    Level.HIGH -> LevelLook(Icons.Rounded.Warning, Pila.colors.high, "Alto")
    Level.SEVERE -> LevelLook(Icons.Rounded.Error, Pila.colors.severe, "Eccessivo")
}

/** La batteria: il pannello stesso si riempie. L'onda si muove solo in carica, per non consumare a vuoto. */
@Composable
fun Vessel(level: Int, charging: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val phase = if (charging) {
        val t = rememberInfiniteTransition(label = "onda")
        val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(4200, easing = LinearEasing)), label = "fase")
        p
    } else 0.15f
    val low = level <= 15 && !charging
    val top = if (low) Color(0xFFC23A4B) else Color(0xFF15866D)
    val bottom = if (low) Color(0xFF7E2036) else Color(0xFF0B5A56)
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(40.dp)).background(Color(0xFF222849))) {
        Canvas(Modifier.matchParentSize()) {
            fun wave(shift: Float, amp: Float, brush: Brush) {
                val y = size.height * (1 - level / 100f)
                val a = if (level >= 99) 0f else amp
                val path = Path().apply {
                    moveTo(0f, size.height)
                    var x = 0f
                    while (x <= size.width + 8f) {
                        lineTo(x, y + a * sin((x / size.width + shift) * 2 * PI).toFloat())
                        x += 8f
                    }
                    lineTo(size.width, size.height); close()
                }
                drawPath(path, brush)
            }
            wave(phase + 0.45f, 9.dp.toPx(), Brush.verticalGradient(listOf(top.copy(alpha = .45f), top.copy(alpha = .45f))))
            wave(phase, 7.dp.toPx(), Brush.verticalGradient(listOf(top, bottom)))
        }
        Column(Modifier.matchParentSize().padding(24.dp), content = content)
    }
}

@Composable
private fun SplitBar(on: Double, off: Double) {
    val total = on + off
    val c = Pila.colors
    if (total <= 0) {
        Box(Modifier.fillMaxWidth().height(12.dp).background(c.raised, CircleShape))
        return
    }
    Row(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (on > 0) Box(Modifier.weight((on / total).toFloat().coerceAtLeast(.01f)).height(12.dp).background(c.on))
        if (off > 0) Box(Modifier.weight((off / total).toFloat().coerceAtLeast(.01f)).height(12.dp).background(c.off))
    }
}

@Composable
fun ScreenSplit(d: DrainStats) {
    // Due barre: poco tempo a schermo acceso può valere gran parte della batteria.
    SplitRow("Tempo", d.onMs.toDouble(), d.offMs.toDouble())
    Gap(12.dp)
    SplitRow("Batteria", d.onPct, d.offPct)
    Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Half("Schermo acceso", Pila.colors.on, d.onMs, d.onPct, d.onRate, Modifier.weight(1f))
        Half("Schermo spento", Pila.colors.off, d.offMs, d.offPct, d.offRate, Modifier.weight(1f))
    }
}

@Composable
private fun SplitRow(label: String, on: Double, off: Double) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(72.dp), style = Pila.small, color = Pila.colors.muted)
        SplitBar(on, off)
    }
}

@Composable
private fun Half(label: String, color: Color, ms: Long, pct: Double, rate: Double?, modifier: Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Dot(color)
            Text(label, style = Pila.small, color = Pila.colors.muted)
        }
        Text(Fmt.duration(ms), Modifier.padding(top = 6.dp), style = Pila.figure, color = Pila.colors.ink)
        Text("${Fmt.dec(pct)}% di batteria", style = Pila.small, color = Pila.colors.ink)
        Text(if (rate != null) "${Fmt.dec(rate)}% all'ora" else "ritmo in misura", style = Pila.small, color = Pila.colors.muted)
    }
}

/** Scala a tratti uguali con un indicatore: dice subito se un valore è nella norma. */
@Composable
fun Scale(value: Double, limits: DoubleArray, labels: List<String>, colors: List<Color>, modifier: Modifier = Modifier) {
    val n = labels.size
    val seg = limits.count { value > it }
    val lo = if (seg == 0) 0.0 else limits[seg - 1]
    val hi = if (seg < limits.size) limits[seg] else limits.last() * 1.8
    val pos = ((seg + ((value - lo) / (hi - lo)).coerceIn(0.04, 0.96)) / n).toFloat()
    val c = Pila.colors
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(18.dp)) {
            val gap = 2.dp.toPx()
            val w = (size.width - gap * (n - 1)) / n
            val h = 8.dp.toPx()
            for (i in 0 until n) {
                drawRoundRect(
                    if (i == seg) colors[i] else c.raised, Offset(i * (w + gap), (size.height - h) / 2), Size(w, h), CornerRadius(h / 2),
                )
            }
            val x = pos * size.width
            drawCircle(c.surface, 9.dp.toPx(), Offset(x, center.y))
            drawCircle(c.ink, 6.dp.toPx(), Offset(x, center.y))
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            labels.forEachIndexed { i, l ->
                Text(
                    l, Modifier.weight(1f), style = Pila.tiny, maxLines = 1,
                    color = if (i == seg) c.ink else c.muted,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

data class Point(val ts: Long, val y: Double, val gap: Boolean = false)

/** Linea nel tempo; scorrendo col dito si legge ogni punto. [hours] aggiunge sotto una barra per ora con i minuti di schermo acceso. */
@Composable
fun TimeChart(
    points: List<Point>,
    from: Long,
    to: Long,
    maxY: Double,
    unit: String,
    describe: (Point) -> String,
    idle: String,
    summary: String,
    hours: List<HourScreen> = emptyList(),
    height: Dp = 150.dp,
) {
    val c = Pila.colors
    var touch by remember { mutableStateOf<Float?>(null) }
    val measurer = rememberTextMeasurer()
    val axis = Pila.tiny.copy(color = c.muted)
    val span = max(1L, to - from).toFloat()
    val picked = touch?.let { f ->
        val t = from + (f * span).toLong()
        points.minByOrNull { kotlin.math.abs(it.ts - t) }
    }
    Column(Modifier.semantics { contentDescription = summary }) {
        Text(picked?.let(describe) ?: idle, Modifier.padding(top = 2.dp, bottom = 12.dp), style = Pila.small, color = if (picked != null) c.ink else c.muted)
        Canvas(
            Modifier.fillMaxWidth().height(height).pointerInput(Unit) {
                val left = 36.dp.toPx()
                fun at(x: Float) = ((x - left) / (size.width - left)).coerceIn(0f, 1f)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    touch = at(down.position.x)
                    // Lo scorrimento verticale resta alla pagina.
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { ch, _ -> ch.consume(); touch = at(ch.position.x) }
                    if (drag != null) horizontalDrag(drag.id) { it.consume(); touch = at(it.position.x) }
                    touch = null
                }
            },
        ) {
            val left = 36.dp.toPx()
            val bottom = 20.dp.toPx() + if (hours.isNotEmpty()) 44.dp.toPx() else 0f
            val top = 8.dp.toPx()
            val h = size.height - bottom - top
            val w = size.width - left
            fun x(ts: Long) = left + (ts - from) / span * w
            fun y(v: Double) = top + h * (1 - (v / maxY).toFloat().coerceIn(0f, 1f))

            for (k in 0..2) {
                val v = maxY * k / 2
                drawLine(c.line, Offset(left, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
                val t = measurer.measure("${v.roundToInt()}$unit", axis)
                drawText(t, topLeft = Offset(0f, y(v) - t.size.height / 2))
            }
            line(points, ::x, ::y, y(0.0), c.energy)
            // Ogni colonna è un'ora e l'ambra la riempie in proporzione: niente larghezze minime che gonfiano i tocchi brevi.
            val band = 32.dp.toPx()
            val sy = top + h + 8.dp.toPx()
            hours.forEach { b ->
                val a = max(left, x(b.start)) + 1.dp.toPx()
                val z = minOf(size.width, x(b.start + 3_600_000L)) - 1.dp.toPx()
                if (z <= a) return@forEach
                drawRect(c.raised, Offset(a, sy), Size(z - a, band))
                val fill = band * (b.ms / 3_600_000f).coerceIn(0f, 1f)
                drawRect(c.on, Offset(a, sy + band - fill), Size(z - a, fill))
            }
            for (k in 0..3) {
                val t = measurer.measure(Fmt.time(from + (span * k / 3).toLong()), axis)
                val tx = (left + w * k / 3 - if (k == 0) 0f else if (k == 3) t.size.width.toFloat() else t.size.width / 2f)
                drawText(t, topLeft = Offset(tx, size.height - t.size.height))
            }
            picked?.let {
                drawLine(c.muted, Offset(x(it.ts), top), Offset(x(it.ts), top + h), 1.dp.toPx())
                drawCircle(c.surface, 7.dp.toPx(), Offset(x(it.ts), y(it.y)))
                drawCircle(c.energy, 5.dp.toPx(), Offset(x(it.ts), y(it.y)))
            }
        }
    }
}

private fun DrawScope.line(pts: List<Point>, x: (Long) -> Float, y: (Double) -> Float, base: Float, color: Color) {
    var i = 0
    while (i < pts.size) {
        // Un tratto per ogni periodo continuo: i vuoti di misura restano vuoti.
        var j = i
        val path = Path().apply { moveTo(x(pts[i].ts), y(pts[i].y)) }
        while (j + 1 < pts.size && !pts[j + 1].gap) { j++; path.lineTo(x(pts[j].ts), y(pts[j].y)) }
        if (j > i) {
            val area = Path().apply { addPath(path); lineTo(x(pts[j].ts), base); lineTo(x(pts[i].ts), base); close() }
            drawPath(area, color.copy(alpha = .12f))
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        i = j + 1
    }
}

@Composable
fun DayBars(days: List<DayScreen>) {
    val c = Pila.colors
    var sel by remember { mutableStateOf<Int?>(null) }
    val measurer = rememberTextMeasurer()
    val axis = Pila.tiny.copy(color = c.muted)
    val strong = Pila.tiny.copy(color = c.ink)
    val used = days.dropLast(1).filter { it.ms > 0 }
    val avg = if (used.isEmpty()) null else used.sumOf { it.ms } / used.size
    val max = max(1.0, ceil(days.maxOf { it.ms } / DrainStats.HOUR))
    val shown = sel?.let { days[it] }
    val head = if (shown != null) "${Fmt.dayTime(shown.dayStart).substringBefore(',')}: ${Fmt.duration(shown.ms)}"
    else "Oggi ${Fmt.duration(days.last().ms)}" + (avg?.let { ", in media ${Fmt.duration(it)} al giorno" } ?: "")
    Text(head, Modifier.padding(top = 2.dp, bottom = 14.dp), style = Pila.small, color = if (shown != null) c.ink else c.muted)
    Canvas(
        Modifier.fillMaxWidth().height(140.dp)
            .semantics { contentDescription = days.joinToString { "${Fmt.day(it.dayStart)} ${Fmt.duration(it.ms)}" } }
            .pointerInput(days.size) {
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false)
                    val i = (d.position.x / size.width * days.size).toInt().coerceIn(0, days.lastIndex)
                    sel = if (sel == i) null else i
                }
            },
    ) {
        val bottom = 22.dp.toPx()
        val top = 18.dp.toPx()
        val h = size.height - bottom - top
        val slot = size.width / days.size
        val bw = minOf(24.dp.toPx(), slot * .6f)
        drawLine(c.line, Offset(0f, top + h), Offset(size.width, top + h), 1.dp.toPx())
        days.forEachIndexed { i, d ->
            val cx = slot * (i + .5f)
            val bh = (d.ms / DrainStats.HOUR / max * h).toFloat()
            val r = minOf(4.dp.toPx(), bh)
            if (bh > 0) drawPath(Path().apply {
                addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        cx - bw / 2, top + h - bh, cx + bw / 2, top + h,
                        topLeftCornerRadius = CornerRadius(r), topRightCornerRadius = CornerRadius(r),
                    ),
                )
            }, c.on.copy(alpha = if (sel == null || sel == i) 1f else .4f))
            val today = i == days.lastIndex
            val l = measurer.measure(if (today) "oggi" else Fmt.day(d.dayStart), if (today || sel == i) strong else axis)
            drawText(l, topLeft = Offset(cx - l.size.width / 2, size.height - l.size.height))
        }
        if (avg != null) {
            val y = top + h - (avg / DrainStats.HOUR / max * h).toFloat()
            drawLine(c.muted, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        }
    }
}

/** Barra di proporzione sottile. */
@Composable
fun Meter(share: Float, color: Color, height: Dp = 6.dp) {
    Box(Modifier.fillMaxWidth().height(height).background(Pila.colors.raised, CircleShape)) {
        if (share > 0) Box(Modifier.fillMaxWidth(share.coerceIn(.015f, 1f)).height(height).background(color, CircleShape))
    }
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Pila.colors
    Box(
        modifier.clip(CircleShape).background(if (selected) c.ink else c.raised).clickable(onClick = onClick)
            .heightIn(min = 44.dp).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Pila.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = if (selected) c.bg else c.ink, maxLines = 1)
    }
}

@Composable
fun IconLine(icon: ImageVector, tint: Color, title: String, detail: String, modifier: Modifier = Modifier, style: TextStyle = Pila.strong) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(icon, null, Modifier.padding(top = 1.dp).size(22.dp), tint = tint)
        Column(Modifier.weight(1f)) {
            Text(title, style = style, color = Pila.colors.ink)
            Text(detail, style = Pila.small, color = Pila.colors.muted)
        }
    }
}

@Composable
fun Gap(h: Dp) = Spacer(Modifier.height(h))
