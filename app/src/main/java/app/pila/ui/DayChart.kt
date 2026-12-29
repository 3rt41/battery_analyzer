package app.pila.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.pila.core.Analyzer
import app.pila.core.DrainStats
import app.pila.core.Fmt
import app.pila.core.Place
import app.pila.core.Rest
import app.pila.core.Sample
import app.pila.core.Story
import app.pila.core.Stretch
import app.pila.core.Use
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val DOZE_FILL = .38f

/** Il livello tra [from] e [to]: il colore dice cosa succedeva, un tocco dice quanto è costato quel periodo. */
@Composable
fun DayChart(samples: List<Sample>, stretches: List<Stretch>, rests: List<Rest>, from: Long, to: Long, start: Long? = null, explain: suspend (Stretch) -> Story? = { null }) {
    val c = Pila.colors
    var picked by remember { mutableStateOf(start) }
    val list by rememberUpdatedState(stretches)
    val range by rememberUpdatedState(from to to)
    // Oltre le 24 ore la stessa ora torna più volte: serve anche il giorno.
    val days = to - from > 25 * 3_600_000L
    val nets = remember(samples) { Analyzer.nets(samples) }
    val savers = remember(samples) { Analyzer.savers(samples) }
    val leaf = rememberVectorPainter(Icons.Rounded.Eco)
    val sel = stretches.firstOrNull { it.start == picked }
    val measurer = rememberTextMeasurer()
    val axis = Pila.tiny.copy(color = c.muted)
    Column(Modifier.semantics { contentDescription = "Livello della batteria. " + stretches.joinToString(". ") { "${name(it)} ${times(it)}: ${change(it)}" } }) {
        // Sempre la stessa altezza: il grafico non si sposta quando si sceglie un tratto.
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(sel?.let { (if (days) Fmt.day(it.start) + " " else "") + times(it) } ?: "Tocca un tratto della curva", style = Pila.strong, color = c.ink, maxLines = 1)
                Text(sel?.let(::detail) ?: "Vedi quanto ha consumato e cosa è successo", style = Pila.small, color = c.muted, minLines = 2, maxLines = 2)
            }
            if (sel != null) Column(horizontalAlignment = Alignment.End) {
                Text(change(sel), style = Pila.figure, color = color(sel.use, c))
                rate(sel)?.let { Text(it, style = Pila.small, color = c.muted) }
            }
        }
        Gap(12.dp)
        Canvas(
            Modifier.fillMaxWidth().height(if (nets.isEmpty()) 190.dp else 204.dp).pointerInput(Unit) {
                val left = 36.dp.toPx()
                fun at(x: Float): Long? {
                    val (a, z) = range
                    val perPx = (z - a) / (size.width - left)
                    val t = a + ((x - left) * perPx).toLong()
                    fun far(s: Stretch) = max(0L, max(s.start - t, t - s.end))
                    // Un uso breve è largo pochi punti: vicino al dito vince lui.
                    return (list.filter { it.use == Use.ON && far(it) <= 7.dp.toPx() * perPx }.minByOrNull(::far) ?: list.minByOrNull(::far))?.start
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var moved = false
                    // Lo scorrimento verticale resta alla pagina.
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { ch, _ -> ch.consume(); moved = true; picked = at(ch.position.x) }
                    if (drag != null) horizontalDrag(drag.id) { it.consume(); picked = at(it.position.x) }
                    else if (!moved && currentEvent.changes.none { it.pressed || it.isConsumed }) at(down.position.x).let { picked = if (picked == it) null else it }
                }
            },
        ) {
            val left = 36.dp.toPx()
            val top = 8.dp.toPx()
            val h = size.height - (if (nets.isEmpty()) 20 else 34).dp.toPx() - top
            val w = size.width - left
            fun x(ts: Long) = left + (ts - from).toFloat() / max(1L, to - from) * w
            fun y(level: Int) = top + h * (1 - level / 100f)

            for (v in intArrayOf(0, 50, 100)) {
                drawLine(c.line, Offset(left, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
                val t = measurer.measure("$v%", axis)
                drawText(t, topLeft = Offset(0f, y(v) - t.size.height / 2))
            }
            // Il risparmio energetico è una fascia dietro la curva, con la fogliolina dove la curva non passa.
            for (r in savers) {
                val a = max(left, x(r.first)); val z = min(size.width, x(r.last))
                if (z <= a) continue
                drawRect(c.energy.copy(alpha = .16f), Offset(a, y(100)), Size(z - a, y(0) - y(100)))
                drawRect(c.energy, Offset(a, y(100)), Size(z - a, 2.dp.toPx()))
                val side = 18.dp.toPx()
                if (z - a < side / 2) continue
                val high = samples.any { it.ts in r && it.level > 78 }
                translate(((a + z - side) / 2).coerceIn(left, size.width - side), if (high) y(40) else y(100) + 7.dp.toPx()) {
                    with(leaf) { draw(Size(side, side), colorFilter = ColorFilter.tint(c.energy)) }
                }
            }
            fun all(alpha: Float) {
                curve(samples, ::x, ::y) { use, area, line ->
                    val k = color(use, c)
                    drawPath(area, k.copy(alpha = alpha * when (use) { Use.ON -> .34f; Use.CHARGE -> .14f; Use.OFF -> .08f }))
                    if (use == Use.OFF) rests.forEach { r ->
                        clipRect(left = x(r.start), right = x(r.end)) { drawPath(area, k.copy(alpha = alpha * DOZE_FILL)) }
                    }
                    drawPath(line, k.copy(alpha = alpha), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            if (sel == null) all(1f) else {
                all(.35f)
                val a = x(sel.start); val z = max(x(sel.end), a + 2.dp.toPx())
                clipRect(left = a, right = z) { all(1f) }
                for ((px, l) in listOf(a to sel.fromLevel, z to sel.toLevel)) {
                    drawCircle(c.surface, 6.dp.toPx(), Offset(px, y(l)))
                    drawCircle(color(sel.use, c), 4.dp.toPx(), Offset(px, y(l)))
                }
            }
            rests.forEach { r ->
                val t = measurer.measure("Doze", Pila.tiny.copy(color = c.ink))
                val a = max(left, x(r.start)); val z = min(size.width, x(r.end))
                if (z - a > t.size.width + 8.dp.toPx()) drawText(t, topLeft = Offset((a + z - t.size.width) / 2, y(0) - t.size.height - 4.dp.toPx()))
            }
            // La rete sta in una striscia a parte. I tratti col segnale scarso si disegnano per ultimi: anche brevi, devono vedersi.
            val strip = y(0) + 7.dp.toPx()
            for (n in nets.sortedBy { it.place == Place.WEAK }) {
                fun bar(a: Float, z: Float, alpha: Float) { if (z > a) netColor(n.place, c).let { drawRect(it.copy(alpha = it.alpha * alpha), Offset(a, strip), Size(z - a, 7.dp.toPx())) } }
                val a = max(left, x(n.start)); val z = min(size.width, max(x(n.end), a + if (n.place == Place.WEAK) 2.dp.toPx() else 0f))
                bar(a, z, if (sel == null) 1f else .35f)
                if (sel != null) bar(max(a, x(sel.start)), min(z, x(sel.end)), 1f)
            }
            for (k in 0..3) {
                val t = measurer.measure((from + (to - from) * k / 3).let { if (days) "${Fmt.day(it)} ${Fmt.time(it)}" else Fmt.time(it) }, axis)
                val tx = left + w * k / 3 - if (k == 0) 0f else if (k == 3) t.size.width.toFloat() else t.size.width / 2f
                drawText(t, topLeft = Offset(tx, size.height - t.size.height))
            }
        }
        FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Key(c.on, "Schermo acceso")
            Key(c.off, "Schermo spento")
            if (rests.isNotEmpty()) Key(c.off.copy(alpha = DOZE_FILL), "Doze")
            if (stretches.any { it.use == Use.CHARGE }) Key(c.energy, "In carica")
            if (savers.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Rounded.Eco, null, Modifier.size(16.dp), tint = c.energy)
                Text("Risparmio energetico", style = Pila.small, color = c.muted)
            }
        }
        if (nets.isNotEmpty()) {
            Text("Rete, nella striscia sotto la curva", Modifier.padding(top = 12.dp, bottom = 6.dp), style = Pila.small, color = c.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((p, l) in NETS) if (nets.any { it.place == p }) Key(netColor(p, c), l)
            }
        }
    }
    if (sel != null) Happened(sel, explain)
}

/** Cosa è successo nel tratto scelto, e il registro da copiare. */
@Composable
private fun Happened(x: Stretch, explain: suspend (Stretch) -> Story?) {
    val c = Pila.colors
    val story by produceState<Story?>(null, x.start) { value = null; value = explain(x) }
    val s = story ?: return
    val ctx = LocalContext.current
    var copied by remember(x.start) { mutableStateOf(false) }
    Column {
        Box(Modifier.padding(top = 18.dp, bottom = 16.dp).fillMaxWidth().height(1.dp).background(c.line))
        Text(s.title, style = Pila.title, color = c.ink)
        Text(s.text, Modifier.padding(top = 2.dp, bottom = 6.dp), style = Pila.small, color = c.muted)
        s.facts.forEach { (label, value, note) -> Fact(label, value, note) }
        Box(Modifier.padding(top = 8.dp)) {
            Pill(if (copied) "Copiato" else "Copia il registro", copied, {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Pila", s.log))
                copied = true
            })
        }
    }
}

@Composable
private fun Key(color: Color, text: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    Box(Modifier.size(10.dp).background(color, RoundedCornerShape(3.dp)))
    Text(text, style = Pila.small, color = Pila.colors.muted)
}

private val NETS = listOf(Place.WIFI to "Wi-Fi", Place.MOBILE to "Dati mobili", Place.WEAK to "Dati, segnale scarso o assente", Place.OFFLINE to "Senza rete")

private fun netColor(p: Place, c: Palette) = when (p) { Place.WIFI -> c.muted.copy(alpha = .4f); Place.WEAK -> c.high; Place.OFFLINE -> c.raised; else -> c.ink }

private fun color(use: Use, c: Palette) = when (use) { Use.ON -> c.on; Use.OFF -> c.off; Use.CHARGE -> c.energy }

private fun name(s: Stretch) = when (s.use) { Use.ON -> "Schermo acceso"; Use.OFF -> "Schermo spento"; Use.CHARGE -> "In carica" }

private fun times(s: Stretch) = "${Fmt.time(s.start)} - ${Fmt.time(s.end)}"

private fun change(s: Stretch) = if (s.use == Use.CHARGE) "+${s.pct.roundToInt()}%" else if (s.pct < .05) "0%" else "-${Fmt.dec(s.pct)}%"

private fun rate(s: Stretch): String? {
    val ms = if (s.use == Use.ON) s.onMs else s.end - s.start
    return if (s.use == Use.CHARGE || ms < 5 * 60_000) null else "${Fmt.dec(s.pct / (ms / DrainStats.HOUR))}% all'ora"
}

private fun detail(s: Stretch) = "${name(s)} ${Fmt.duration(if (s.use == Use.ON) s.onMs else s.end - s.start)}" + if (s.dozeMs > 0) ", in doze ${Fmt.duration(s.dozeMs)}" else ""

/** Un tracciato per ogni pezzo continuo con lo stesso stato: i vuoti di misura restano vuoti. */
private fun DrawScope.curve(s: List<Sample>, x: (Long) -> Float, y: (Int) -> Float, draw: (Use, Path, Path) -> Unit) {
    fun use(a: Sample) = if (!a.onBattery) Use.CHARGE else if (a.screenOn) Use.ON else Use.OFF
    var i = 0
    while (i < s.lastIndex) {
        if (s[i + 1].gap) { i++; continue }
        val u = use(s[i])
        val line = Path().apply { moveTo(x(s[i].ts), y(s[i].level)) }
        var j = i
        while (j < s.lastIndex && !s[j + 1].gap && use(s[j]) == u) { j++; line.lineTo(x(s[j].ts), y(s[j].level)) }
        val area = Path().apply { addPath(line); lineTo(x(s[j].ts), y(0)); lineTo(x(s[i].ts), y(0)); close() }
        draw(u, area, line)
        i = j
    }
}
