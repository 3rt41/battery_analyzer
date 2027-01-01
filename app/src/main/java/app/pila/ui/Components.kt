package app.pila.ui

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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pila.core.DayScreen
import app.pila.core.DrainStats
import app.pila.core.Fmt
import app.pila.core.Level
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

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

data class LevelLook(val icon: ImageVector, val color: Color)

@Composable
fun look(l: Level) = when (l) {
    Level.UNKNOWN -> LevelLook(Icons.Rounded.HourglassEmpty, Pila.colors.muted)
    Level.LOW -> LevelLook(Icons.Rounded.CheckCircle, Pila.colors.energy)
    Level.NORMAL -> LevelLook(Icons.Rounded.CheckCircle, Pila.colors.energy)
    Level.HIGH -> LevelLook(Icons.Rounded.Warning, Pila.colors.high)
    Level.SEVERE -> LevelLook(Icons.Rounded.Error, Pila.colors.severe)
}

@Composable
fun ScreenSplit(d: DrainStats) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Half("Schermo acceso", Pila.colors.on, d.onMs, d.onPct, d.onRate, Modifier.weight(1f))
        Half("Schermo spento", Pila.colors.off, d.offMs, d.offPct, d.offRate, Modifier.weight(1f))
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

/** La batteria di fabbrica per intero: quanto c'è adesso, fin dove arriva una carica piena, e la parte persa a righe. */
@Composable
fun CapacityBar(level: Int?, full: Double, design: Double) {
    val c = Pila.colors
    val part = (full / design).toFloat().coerceIn(.05f, 1f)
    val now = level?.let { full * it / 100 }
    @Composable
    fun Value(mah: Double, label: String, modifier: Modifier = Modifier, end: Boolean = false) = Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = c.ink, fontWeight = FontWeight.SemiBold)) { append("${Fmt.int(mah)} mAh") }
            append(" $label")
        },
        modifier, style = Pila.small, color = c.muted, textAlign = if (end) TextAlign.End else TextAlign.Start,
    )
    Column(Modifier.padding(top = 10.dp)) {
        // Sopra il segno della carica piena; se è troppo a sinistra il testo resta comunque su una riga.
        Value(full, "effettivi", Modifier.fillMaxWidth(max(part, .6f)), end = true)
        Canvas(
            Modifier.padding(vertical = 8.dp).fillMaxWidth().height(44.dp)
                .semantics { contentDescription = "Capacità effettiva ${Fmt.int(full)} mAh su ${Fmt.int(design)} di fabbrica" },
        ) {
            val r = CornerRadius(14.dp.toPx())
            val x = size.width * part
            clipPath(Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, r)) }) {
                drawRect(c.raised)
                if (now != null) drawRect(c.energy, size = Size((size.width * now / design).toFloat().coerceAtMost(x), size.height))
                if (part < 1) clipRect(left = x) {
                    drawRect(c.surface)
                    var a = x - size.height
                    while (a < size.width) { drawLine(c.muted.copy(alpha = .45f), Offset(a, size.height), Offset(a + size.height, 0f), 1.5.dp.toPx()); a += 9.dp.toPx() }
                }
            }
            drawRoundRect(c.muted.copy(alpha = .5f), Offset(.75.dp.toPx(), .75.dp.toPx()), Size(size.width - 1.5.dp.toPx(), size.height - 1.5.dp.toPx()), r, style = Stroke(1.5.dp.toPx()))
            if (part < 1) drawLine(c.ink, Offset(x, -6.dp.toPx()), Offset(x, size.height), 2.dp.toPx())
        }
        Row(Modifier.fillMaxWidth()) {
            if (now != null) Value(now, "adesso", Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            Value(design, "di fabbrica")
        }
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
    height: Dp = 150.dp,
    /** Il punto più alto e come chiamarlo. */
    peak: Pair<Point, String>? = null,
) {
    val c = Pila.colors
    val bold = Pila.strong.copy(color = c.ink)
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
            val bottom = 20.dp.toPx()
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
            for (k in 0..3) {
                val t = measurer.measure(Fmt.time(from + (span * k / 3).toLong()), axis)
                val tx = (left + w * k / 3 - if (k == 0) 0f else if (k == 3) t.size.width.toFloat() else t.size.width / 2f)
                drawText(t, topLeft = Offset(tx, size.height - t.size.height))
            }
            if (picked == null) peak?.let { (p, name) ->
                val at = Offset(x(p.ts), y(p.y))
                drawCircle(c.surface, 7.dp.toPx(), at)
                drawCircle(c.energy, 5.dp.toPx(), at)
                val t = measurer.measure(name, bold)
                drawText(t, topLeft = Offset((at.x - t.size.width / 2).coerceIn(left, size.width - t.size.width), max(0f, at.y - 9.dp.toPx() - t.size.height)))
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
fun DayBars(days: List<DayScreen>, names: Map<String, String>) {
    val c = Pila.colors
    var pick by remember { mutableStateOf<Int?>(null) }
    val sel = pick ?: days.lastIndex
    val measurer = rememberTextMeasurer()
    val axis = Pila.tiny.copy(color = c.muted)
    val strong = Pila.tiny.copy(color = c.ink)
    val used = days.dropLast(1).filter { it.ms > 0 }
    val avg = if (used.isEmpty()) null else used.sumOf { it.ms } / used.size
    val max = max(1.0, ceil(days.maxOf { it.ms } / DrainStats.HOUR))
    val shown = days[sel]
    val name = if (sel == days.lastIndex) "Oggi" else Fmt.dayTime(shown.dayStart).substringBefore(',')
    val head = "$name ${Fmt.duration(shown.ms)}" + (avg?.let { ", in media ${Fmt.duration(it)} al giorno" } ?: "")
    Text(head, Modifier.padding(top = 2.dp, bottom = 14.dp), style = Pila.small, color = c.muted)
    Canvas(
        Modifier.fillMaxWidth().height(140.dp)
            .semantics { contentDescription = days.joinToString { "${Fmt.day(it.dayStart)} ${Fmt.duration(it.ms)}" } }
            .pointerInput(days.size) {
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false)
                    val i = (d.position.x / size.width * days.size).toInt().coerceIn(0, days.lastIndex)
                    pick = i.takeIf { it != days.lastIndex }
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
            }, c.on.copy(alpha = if (sel == i) 1f else .4f))
            val today = i == days.lastIndex
            if (d.ms >= 60_000) {
                val m = (d.ms + 30_000) / 60_000 // arrotonda come il titolo
                val v = measurer.measure(if (m < 60) "${m}m" else "${m / 60}h ${"%02d".format(m % 60)}", if (sel == i) strong else axis)
                drawText(v, topLeft = Offset(cx - v.size.width / 2, top + h - bh - v.size.height - 2.dp.toPx()))
            }
            val l = measurer.measure(if (today) "oggi" else Fmt.day(d.dayStart), if (sel == i) strong else axis)
            drawText(l, topLeft = Offset(cx - l.size.width / 2, size.height - l.size.height))
        }
    }
    DayDetail(shown, names)
}

/** A che ora e in quali app è stato acceso lo schermo quel giorno. */
@Composable
private fun DayDetail(d: DayScreen, names: Map<String, String>) {
    val c = Pila.colors
    if (d.spans.isEmpty() && d.idle.isEmpty()) return
    Text("Quando", Modifier.padding(top = 20.dp, bottom = 10.dp), style = Pila.strong, color = c.ink)
    Canvas(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(6.dp)).background(c.raised)) {
        for ((x, color) in d.idle.map { it to c.muted.copy(alpha = .45f) } + d.spans.map { it to c.on }) {
            val a = size.width * ((x.first - d.dayStart) / 86_400_000f).coerceIn(0f, 1f)
            val b = size.width * ((x.last - d.dayStart) / 86_400_000f).coerceIn(0f, 1f)
            drawRect(color, Offset(a, 0f), Size(max(1f, b - a), size.height))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (h in listOf("0:00", "6:00", "12:00", "18:00", "24:00")) Text(h, style = Pila.tiny, color = c.muted)
    }
    // Il dettaglio resta chiuso: chi lo vuole lo apre, e rimane aperto cambiando giorno.
    var stretches by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var byApp by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Spacer(Modifier.height(12.dp))
    if (d.longest.isNotEmpty()) {
        Section("I tratti più lunghi", stretches) { stretches = !stretches }
        if (stretches) for (x in d.longest) Fact(
            "${Fmt.time(x.at.first)} - ${Fmt.time(x.at.last)}", Fmt.duration(x.ms),
            listOf(x.pkg?.let { names[it] ?: it } ?: "Nessuna app", x.pct?.let { "${Fmt.dec(it)}% di batteria" } ?: "in carica").joinToString(", "),
        )
    }
    if (d.apps.isEmpty()) return
    Section("App per app", byApp) { byApp = !byApp }
    if (!byApp) return
    // Tutte quelle che pesano almeno 10 minuti, e comunque le prime tre: le altre si aprono con un tocco.
    val (top, rest) = d.apps.withIndex().partition { (i, x) -> i < 3 || x.second >= 10 * 60_000 }
    var all by remember(d.dayStart) { mutableStateOf(false) }
    Text("Tocca un'app per vedere gli orari contati", Modifier.padding(bottom = 4.dp), style = Pila.small, color = c.muted)
    for ((_, x) in top) AppRow(names[x.first] ?: x.first, x.second, d.times[x.first].orEmpty())
    if (rest.isNotEmpty()) {
        Expandable(if (rest.size == 1) "Un'altra app" else "Altre ${rest.size} app", rest.sumOf { it.value.second }, all) { all = !all }
        if (all) Column(Modifier.padding(start = 14.dp)) {
            for ((_, x) in rest) AppRow(names[x.first] ?: x.first, x.second, d.times[x.first].orEmpty())
        }
    }
    if (d.noApp >= 60_000) Expandable("Senza app", d.noApp, null) {}
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text("Totale", Modifier.weight(1f), style = Pila.strong, color = c.on)
        Text(Fmt.exact(d.ms), style = Pila.strong, color = c.on)
    }
}

private const val ROWS = 40

/** Un'app e i suoi minuti; aperta, gli orari di cui sono la somma. */
@Composable
private fun AppRow(name: String, ms: Long, times: List<LongRange>) {
    val c = Pila.colors
    var open by remember(name, times.firstOrNull()?.first) { mutableStateOf(false) }
    var all by remember(name, times.firstOrNull()?.first) { mutableStateOf(false) }
    Expandable(name, ms, if (times.isEmpty()) null else open) { open = !open }
    if (!open || times.isEmpty()) return
    if (times.size > 1) Text("${times.size} tratti, in media ${Fmt.exact(ms / times.size)}", Modifier.padding(start = 14.dp, bottom = 4.dp), style = Pila.small, color = c.ink)
    for (x in if (all) times else times.take(ROWS)) Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 2.dp, bottom = 2.dp)) {
        Text("${Fmt.timeSec(x.first)} - ${Fmt.timeSec(x.last)}", Modifier.weight(1f), style = Pila.small, color = c.muted)
        Text(Fmt.exact(x.last - x.first), style = Pila.small, color = c.muted)
    }
    if (!all && times.size > ROWS) Box(Modifier.padding(start = 14.dp)) {
        Expandable("Altri ${times.size - ROWS} tratti", times.drop(ROWS).sumOf { it.last - it.first }, false) { all = true }
    }
}

@Composable
private fun Section(name: String, open: Boolean, onClick: () -> Unit) = Expandable(name, null, open, onClick)

/**
 * @param ms null per il titolo di una sezione
 * @param open null se non c'è niente da aprire
 */
@Composable
private fun Expandable(name: String, ms: Long?, open: Boolean?, onClick: () -> Unit) {
    val c = Pila.colors
    Row(
        Modifier.fillMaxWidth().clickable(enabled = open != null, onClickLabel = if (open == true) "Chiudi" else "Apri", onClick = onClick).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, Modifier.weight(1f), style = if (ms == null) Pila.strong else Pila.body, color = c.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (ms != null) Text(Fmt.exact(ms), style = Pila.strong, color = c.ink)
        Chevron(open)
    }
}

@Composable
fun Chevron(open: Boolean?) {
    val c = Pila.colors
    Canvas(Modifier.padding(start = 12.dp).size(10.dp, 6.dp)) {
        if (open == null) return@Canvas
        val (a, b) = if (open) size.height to 0f else 0f to size.height
        val w = 1.5.dp.toPx()
        drawLine(c.muted, Offset(0f, a), Offset(size.width / 2, b), w, androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(c.muted, Offset(size.width / 2, b), Offset(size.width, a), w, androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

/** Barra di proporzione sottile. */
@Composable
fun Meter(share: Float, color: Color, height: Dp = 6.dp) {
    Box(Modifier.fillMaxWidth().height(height).background(Pila.colors.raised, CircleShape)) {
        if (share > 0) Box(Modifier.fillMaxWidth(share.coerceIn(.015f, 1f)).height(height).background(color, CircleShape))
    }
}

/** La stessa barra in due parti: schermo acceso e background. */
@Composable
fun SplitMeter(on: Float, off: Float, height: Dp = 6.dp) {
    val c = Pila.colors
    Row(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(c.raised)) {
        if (on > .005f) Box(Modifier.weight(on).fillMaxHeight().background(c.on))
        if (off > .005f) Box(Modifier.weight(off).fillMaxHeight().background(c.off))
        (1 - on - off).let { if (it > .001f) Spacer(Modifier.weight(it)) }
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
