package app.pila.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.drawscope.clipPath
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
import androidx.compose.ui.input.pointer.positionChange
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
import app.pila.core.Smooth
import app.pila.core.Story
import app.pila.core.Stretch
import app.pila.core.Use
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Quanto è pieno lo sfondo sotto la curva, e quanto resta di ciò che non è scelto: sotto questi valori i colori si confondono. */
private const val FILL = .5f
private const val DIM = .5f

/** Lo spazio di una striscia sotto la curva. */
private val LANE = 22.dp

/** L'ingrandimento massimo: le letture arrivano ogni paio di minuti, più vicino non c'è altro da vedere. */
private const val CLOSEST = 15 * 60_000L

/** I fondi scala possibili: anche la metà deve essere un numero tondo. */
private val TOPS = intArrayOf(20, 40, 50, 60, 80, 100)

/** Il livello tra [since] e [to]: il colore dice cosa succedeva, un tocco dice quanto è costato quel periodo.
 * Se le letture cominciano dopo [since] il grafico comincia da lì, e la scala arriva appena sopra la curva: niente spazio vuoto.
 * @param whole i tratti da vedere tutti insieme; ingrandendo si dividono in quelli veri
 */
@Composable
fun DayChart(samples: List<Sample>, whole: List<Stretch>, rests: List<Rest>, since: Long, to: Long, start: Long? = null, fullMah: Double? = null, explain: suspend (Stretch) -> Story? = { null }) {
    val c = Pila.colors
    val from = max(since, min(samples.firstOrNull()?.ts ?: since, to - CLOSEST))
    val ceil = remember(samples, from) { (samples.filter { it.ts >= from }.maxOfOrNull { it.level } ?: 100).let { m -> TOPS.firstOrNull { it >= m } ?: 100 } }
    /** Un istante dentro il tratto scelto: resta valido anche quando, ingrandendo, il tratto si divide. */
    var picked by remember { mutableStateOf(start) }
    val range by rememberUpdatedState(from to to)
    /** La parte ingrandita con due dita, null se si vede tutto. */
    var zoom by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    val (viewA, viewZ) = zoom ?: (from to to)
    val pause = Analyzer.pauseFor(viewZ - viewA)
    val stretches = remember(samples, whole, rests, pause) { if (pause >= Analyzer.PAUSE) whole else Analyzer.stretches(samples, rests, fullMah, pause) }
    val list by rememberUpdatedState(stretches)
    // Oltre le 24 ore la stessa ora torna più volte: serve anche il giorno.
    val days = to - from > 25 * 3_600_000L
    val nets = remember(samples) { Analyzer.nets(samples) }
    val savers = remember(samples) { Analyzer.savers(samples) }
    val smooth = remember(samples) { Smooth(samples) }
    val lanes = (if (nets.isEmpty()) 0 else 1) + if (savers.isEmpty()) 0 else 1
    val globe = rememberVectorPainter(Icons.Rounded.Language)
    val leaf = rememberVectorPainter(Icons.Rounded.Eco)
    val moon = rememberVectorPainter(Icons.Rounded.Bedtime)
    val sel = picked?.let { t -> stretches.firstOrNull { t >= it.start && t < it.end } }
    val chosen by rememberUpdatedState(sel)
    val measurer = rememberTextMeasurer()
    val axis = Pila.tiny.copy(color = c.muted)
    Column(Modifier.semantics { contentDescription = "Livello della batteria. " + stretches.joinToString(". ") { "${name(it)} ${times(it)}: ${change(it)}" } }) {
        // Sempre la stessa altezza: il grafico non si sposta quando si sceglie un tratto.
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(sel?.let { (if (days) Fmt.day(it.start) + " " else "") + times(it) } ?: "Tocca un tratto della curva", style = Pila.strong, color = c.ink, maxLines = 1)
                Text(sel?.let(::detail) ?: "Vedi cosa è successo. Allarga due dita per dividere i tratti", style = Pila.small, color = c.muted, minLines = 2, maxLines = 2)
            }
            if (sel != null) Column(horizontalAlignment = Alignment.End) {
                Text(change(sel), style = Pila.figure, color = color(sel.use, c))
                rate(sel)?.let { Text(it, style = Pila.small, color = c.muted) }
            }
        }
        Gap(12.dp)
        Canvas(
            Modifier.fillMaxWidth().height(190.dp + LANE * lanes).pointerInput(Unit) {
                val left = 36.dp.toPx()
                fun at(x: Float): Stretch? {
                    val (a, z) = zoom ?: range
                    val perPx = (z - a) / (size.width - left)
                    val t = a + ((x - left) * perPx).toLong()
                    fun far(s: Stretch) = max(0L, max(s.start - t, t - s.end))
                    // Un tratto largo pochi punti è difficile da centrare: vicino al dito vince lui.
                    val near = list.filter { it.end - it.start < 16.dp.toPx() * perPx && far(it) <= 7.dp.toPx() * perPx }
                    return near.minByOrNull(::far) ?: list.minByOrNull(::far)
                }
                // Ingrandisce attorno alle dita e sposta, senza mai uscire dalla curva.
                fun pick(s: Stretch?, x: Float) {
                    val (a, z) = zoom ?: range
                    picked = s?.let { (a + ((x - left) * (z - a) / (size.width - left)).toLong()).coerceIn(it.start, it.end - 1) }
                }
                fun view(x: Float, by: Float, pan: Float) {
                    val (from, to) = range
                    val (a, z) = zoom ?: range
                    val w = (size.width - left).toDouble()
                    val span = ((z - a) / by).toLong().coerceIn(min(CLOSEST, to - from), to - from)
                    val at = ((x - left) / w).coerceIn(.0, 1.0)
                    val start = (a + at * (z - a) - at * span - pan / w * span).toLong().coerceIn(from, to - span)
                    zoom = if (span >= (to - from) * .99) null else start to start + span
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var pinched = false; var dragged = false
                    while (true) {
                        val e = awaitPointerEvent()
                        val on = e.changes.filter { it.pressed }
                        if (on.isEmpty()) {
                            if (!pinched && !dragged && e.changes.none { it.isConsumed }) at(down.position.x).let { pick(it.takeIf { it?.start != chosen?.start }, down.position.x) }
                            break
                        }
                        val ch = on.first()
                        if (on.size > 1) {
                            pinched = true
                            val mid = e.calculateCentroid(useCurrent = false)
                            if (mid != Offset.Unspecified) view(mid.x, e.calculateZoom(), e.calculatePan().x)
                        } else if (!pinched && !dragged) {
                            val d = ch.position - down.position
                            // Lo scorrimento verticale resta alla pagina.
                            if (ch.isConsumed || abs(d.y) > viewConfiguration.touchSlop && abs(d.y) >= abs(d.x)) break
                            if (abs(d.x) <= viewConfiguration.touchSlop) continue
                            dragged = true
                        }
                        // Con un dito: da ingrandita la curva si sposta, altrimenti si passa da un tratto all'altro.
                        if (on.size == 1) if (zoom != null) view(ch.position.x, 1f, ch.positionChange().x) else if (!pinched) pick(at(ch.position.x), ch.position.x)
                        e.changes.forEach { it.consume() }
                    }
                }
            },
        ) {
            val left = 36.dp.toPx()
            val top = 8.dp.toPx()
            val h = size.height - (20.dp + LANE * lanes).toPx() - top
            val w = size.width - left
            fun x(ts: Long) = left + ((ts - viewA).toDouble() / max(1L, viewZ - viewA) * w).toFloat()
            fun y(level: Number) = top + h * (1 - min(1f, level.toFloat() / ceil))

            for (v in intArrayOf(0, ceil / 2, ceil)) {
                drawLine(c.line, Offset(left, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
                val t = measurer.measure("$v%", axis)
                drawText(t, topLeft = Offset(0f, y(v) - t.size.height / 2))
            }
            clipRect(left = if (zoom == null) 0f else left, right = if (zoom == null) size.width + 4.dp.toPx() else size.width) {
            fun all(alpha: Float) {
                curve(samples, smooth, ::x, ::y) { use, area, line ->
                    val k = color(use, c)
                    fun paint(k: Color) {
                        drawPath(area, k.copy(alpha = alpha * if (use == Use.CHARGE) .3f else FILL))
                        drawPath(line, k.copy(alpha = alpha), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                    if (use != Use.OFF) paint(k) else {
                        // Doze e schermo spento hanno ognuno il suo colore, linea e sfondo: sovrapposti si confonderebbero.
                        withTransform({ rests.forEach { r -> clipRect(left = x(r.start), top = 0f, right = x(r.end), clipOp = ClipOp.Difference) } }) { paint(k) }
                        rests.forEach { r -> clipRect(left = x(r.start), top = 0f, right = x(r.end)) { paint(c.doze) } }
                    }
                }
            }
            if (sel == null) all(1f) else {
                all(DIM)
                val a = x(sel.start); val z = max(x(sel.end), a + 2.dp.toPx())
                clipRect(left = a, right = z) { all(1f) }
                for ((px, l) in listOf(a to smooth.at(sel.start), z to smooth.at(sel.end))) {
                    drawCircle(c.surface, 6.dp.toPx(), Offset(px, y(l)))
                    drawCircle(color(sel.use, c), 4.dp.toPx(), Offset(px, y(l)))
                }
            }
            rests.forEach { r ->
                val side = 16.dp.toPx()
                val a = max(left, x(r.start)); val z = min(size.width, x(r.end))
                if (z - a > side + 4.dp.toPx()) translate((a + z - side) / 2, y(0) - side - 5.dp.toPx()) { with(moon) { draw(Size(side, side), colorFilter = ColorFilter.tint(c.bg)) } }
            }
            }
            // Rete e risparmio energetico: una striscia a testa sotto la curva, solo colori pieni.
            // Non si attenuano mai: devono restare uguali alla legenda.
            var lane = y(0) + 17.dp.toPx()
            val thick = 14.dp.toPx()
            fun strip(icon: VectorPainter, parts: List<Band>) {
                val side = 14.dp.toPx()
                translate(left - side - 6.dp.toPx(), lane - side / 2) { with(icon) { draw(Size(side, side), colorFilter = ColorFilter.tint(c.muted)) } }
                clipPath(Path().apply { addRoundRect(RoundRect(left, lane - thick / 2, size.width, lane + thick / 2, CornerRadius(6.dp.toPx()))) }) {
                    drawRect(c.raised, Offset(left, lane - thick / 2), Size(w, thick))
                    for (p in parts) if (x(p.end) > left && x(p.start) < size.width) {
                        val a = max(left, x(p.start)); val z = min(size.width, max(x(p.end), a + 2.dp.toPx()))
                        drawRect(p.color, Offset(a, lane - thick / 2), Size(z - a, thick))
                    }
                }
                lane += LANE.toPx()
            }
            // I tratti col segnale scarso si disegnano per ultimi: anche brevi, devono vedersi.
            if (nets.isNotEmpty()) strip(globe, nets.sortedBy { it.place == Place.WEAK }.map { Band(it.start, it.end, netColor(it.place, c)) })
            if (savers.isNotEmpty()) strip(leaf, savers.map { Band(it.first, it.last, c.energy) })
            for (k in 0..3) {
                val t = measurer.measure((viewA + (viewZ - viewA) * k / 3).let { if (viewZ - viewA > 25 * 3_600_000L) "${Fmt.day(it)} ${Fmt.time(it)}" else Fmt.time(it) }, axis)
                val tx = left + w * k / 3 - if (k == 0) 0f else if (k == 3) t.size.width.toFloat() else t.size.width / 2f
                drawText(t, topLeft = Offset(tx, size.height - t.size.height))
            }
        }
        zoom?.let { (a, z) ->
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ingrandito: " + (if (days) Fmt.day(a) + " " else "") + "${Fmt.time(a)} - ${Fmt.time(z)}", Modifier.weight(1f), style = Pila.small, color = c.ink)
                Pill("Vedi tutto", false, { zoom = null })
            }
        }
        FlowRow(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AreaKey(c.on, "Schermo acceso")
            AreaKey(c.off, "Schermo spento")
            if (rests.isNotEmpty()) AreaKey(c.doze, "Doze, il telefono dorme", icon = Icons.Rounded.Bedtime)
            if (stretches.any { it.use == Use.CHARGE }) AreaKey(c.energy, "In carica", fill = .3f)
        }
        if (nets.isNotEmpty()) {
            Text("Rete", Modifier.padding(top = 16.dp, bottom = 8.dp), style = Pila.strong, color = c.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in NETS) if (nets.any { it.place == p }) SolidKey(netColor(p, c), netName(p))
            }
        }
        if (savers.isNotEmpty()) Box(Modifier.padding(top = 16.dp)) { SolidKey(c.energy, "Risparmio energetico", Icons.Rounded.Eco) }
    }
    if (sel != null) key(sel.start) { Happened(sel, sel.end.takeIf { sel != stretches.last() }, explain) }
}

/** Cosa è successo nel tratto scelto. [end] è null se è ancora in corso: non si rifà tutto a ogni lettura. */
@Composable
private fun Happened(x: Stretch, end: Long?, explain: suspend (Stretch) -> Story?) {
    val c = Pila.colors
    val story by produceState<Story?>(null, x.start, end) { value = explain(x) }
    val s = story ?: return
    Column {
        Box(Modifier.padding(top = 18.dp, bottom = 16.dp).fillMaxWidth().height(1.dp).background(c.line))
        Text(s.title, style = Pila.title, color = c.ink)
        Text(s.text, Modifier.padding(top = 2.dp, bottom = 6.dp), style = Pila.small, color = c.muted)
        s.facts.forEach { (label, value, note) -> Fact(label, value, note) }
    }
}

/** Il quadratino ha lo stesso sfondo e lo stesso bordo della curva: si riconosce a colpo d'occhio. */
@Composable
private fun AreaKey(color: Color, text: String, fill: Float = FILL, icon: ImageVector? = null) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
    Box(Modifier.size(16.dp).background(color.copy(alpha = fill), RoundedCornerShape(5.dp)).border(1.5.dp, color, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
        if (icon != null) Icon(icon, null, Modifier.size(10.dp), tint = Pila.colors.bg)
    }
    Text(text, style = Pila.small, color = Pila.colors.muted)
}

/** Lo stesso colore pieno che si vede nella striscia. */
@Composable
private fun SolidKey(color: Color, text: String, icon: ImageVector? = null) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = color) else Box(Modifier.size(18.dp).background(color, RoundedCornerShape(5.dp)))
    Text(text, style = Pila.small, color = Pila.colors.ink)
}

/** Un pezzo di striscia. */
private class Band(val start: Long, val end: Long, val color: Color)

private val NETS = listOf(Place.WIFI, Place.MOBILE, Place.WEAK, Place.OFFLINE)

private fun netName(p: Place) = when (p) { Place.WIFI -> "Wi-Fi"; Place.WEAK -> "Segnale scarso o assente"; Place.OFFLINE -> "Senza rete"; else -> "Dati mobili" }

private fun netColor(p: Place, c: Palette) = when (p) { Place.WIFI -> c.wifi; Place.WEAK -> c.weak; Place.OFFLINE -> c.offline; else -> c.mobile }

private fun color(use: Use, c: Palette) = when (use) { Use.ON -> c.on; Use.OFF -> c.off; Use.CHARGE -> c.energy }

private fun name(s: Stretch) = when (s.use) { Use.ON -> "Schermo acceso"; Use.OFF -> "Schermo spento"; Use.CHARGE -> "In carica" }

private fun times(s: Stretch) = "${Fmt.time(s.start)} - ${Fmt.time(s.end)}"

private fun change(s: Stretch) = if (s.use == Use.CHARGE) "+${s.pct.roundToInt()}%" else if (s.pct < .05) "0%" else "-${Fmt.dec(s.pct)}%"

private fun rate(s: Stretch): String? {
    val ms = if (s.use == Use.ON) s.onMs else s.end - s.start
    return if (s.use == Use.CHARGE || ms < 5 * 60_000) null else "${Fmt.dec(s.pct / (ms / DrainStats.HOUR))}% all'ora"
}

/** Un tratto breve si dice al secondo. */
private fun lasted(ms: Long) = if (ms < 10 * 60_000) Fmt.exact(ms) else Fmt.duration(ms)

private fun detail(s: Stretch) = "${name(s)} ${lasted(if (s.use == Use.ON) s.onMs else s.end - s.start)}" + if (s.dozeMs > 0) ", in doze ${Fmt.duration(s.dozeMs)}" else ""

/** Un tracciato per ogni pezzo continuo con lo stesso stato: i vuoti di misura restano vuoti. */
private fun DrawScope.curve(s: List<Sample>, level: Smooth, x: (Long) -> Float, y: (Number) -> Float, draw: (Use, Path, Path) -> Unit) {
    fun use(a: Sample) = if (!a.onBattery) Use.CHARGE else if (a.screenOn) Use.ON else Use.OFF
    /** Da una lettura alla successiva a passi di pochi punti, solo dove si vede. */
    fun Path.follow(a: Long, b: Long) {
        val xa = x(a); val xb = x(b)
        if (xb > 0 && xa < size.width) {
            val n = min(400, ((xb - xa) / 2.dp.toPx()).toInt())
            for (k in 1..n) (a + (b - a) * k / (n + 1)).let { lineTo(x(it), y(level.at(it))) }
        }
        lineTo(xb, y(level.at(b)))
    }
    var i = 0
    while (i < s.lastIndex) {
        if (s[i + 1].gap) { i++; continue }
        val u = use(s[i])
        val line = Path().apply { moveTo(x(s[i].ts), y(level.at(s[i].ts))) }
        var j = i
        while (j < s.lastIndex && !s[j + 1].gap && use(s[j]) == u) { line.follow(s[j].ts, s[j + 1].ts); j++ }
        val area = Path().apply { addPath(line); lineTo(x(s[j].ts), y(0)); lineTo(x(s[i].ts), y(0)); close() }
        draw(u, area, line)
        i = j
    }
}
