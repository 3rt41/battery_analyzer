package app.pila.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.CheckCircle
import app.pila.core.AppEnergy
import app.pila.core.Hidden
import app.pila.core.Suspect
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import app.pila.core.UseSpan
import app.pila.core.Uses
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.pila.core.Analyzer
import app.pila.core.ChargeSession
import app.pila.core.DrainStats
import app.pila.core.ChargeLog
import app.pila.core.ChargeStep
import app.pila.core.Fmt
import app.pila.core.Level
import app.pila.core.LevelCheck
import app.pila.core.LiveLevel
import app.pila.core.Place
import app.pila.core.Situation
import app.pila.core.Stretch
import app.pila.core.Story
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Quello che le schermate possono chiedere al sistema. */
class Actions(
    val grantUsage: () -> Unit = {},
    val allowBackground: () -> Unit = {},
    val openApp: (String) -> Unit = {},
    val select: (Period) -> Unit = {},
    /** L'app può consumare senza che sia un problema, oppure non più. */
    val normal: (String, Boolean) -> Unit = { _, _ -> },
    /** Cosa è successo in un tratto della curva. */
    val explain: suspend (Stretch) -> Story? = { null },
)

// ---------------------------------------------------------------- Ora

@Composable
fun NowScreen(s: UiState, a: Actions) {
    val live = s.live ?: return
    Vessel(live.level, s.charging, Modifier.height(if (s.charging) 300.dp else 340.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(
                when {
                    s.charging && live.level >= 100 -> "Carica completa"
                    s.charging -> "In carica"
                    else -> "A batteria"
                },
                Modifier.weight(1f), style = Pila.strong, color = Color.White,
            )
            val w = if (s.charging) s.chargeW else abs(live.watts)
            if (w > 0) Text("${Fmt.watts(w)} W", style = Pila.strong, color = Color.White)
        }
        Spacer(Modifier.weight(1f))
        if (s.charging) Percent(live.level, s.rising) else Text("${live.level}%", style = Pila.hero, color = Color.White)
        Text(outlook(s), style = Pila.body, color = Color.White)
        if (!s.charging) {
            val (on, off) = Analyzer.hoursByScreen(live.level, s.onRate, s.offRate, s.mixedRate)
            if (on != null || off != null) Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Left("A schermo acceso", on, Modifier.weight(1f))
                Left("A schermo spento", off, Modifier.weight(1f))
            }
        }
    }
    Setup(s, a)
    val r = s.current ?: return
    if (r.stats.totalMs >= 60_000) Panel {
        Title(if (s.charging) "Nell'ultima scarica" else "Dall'ultima ricarica")
        Gap(18.dp)
        ScreenSplit(r.stats)
        if (s.slipped >= 1) Text("Altri ${Fmt.dec(s.slipped)}% per un ricalcolo del telefono, non per consumo", Modifier.padding(top = 14.dp), style = Pila.small, color = Pila.colors.muted)
    }
    // Sulla prima schermata solo se ci sono le prove.
    s.hidden?.guilty?.firstOrNull()?.let { x ->
        Panel(onClick = { a.openApp(x.pkg) }) { IconLine(Icons.Rounded.BatteryAlert, Pila.colors.off, "${x.label} consuma a schermo spento", if (x.pct != null) "${Fmt.dec(x.pct)}% di batteria in background dall'ultima carica completa" else "${Fmt.dec(x.rate!!)}% all'ora quando è attiva, ${Fmt.dec(x.restRate!!)}% da chiusa") }
    }
    if (s.timeline.size > 1) Panel {
        val ranges = listOfNotNull(s.sinceFull?.let { "Ultima ricarica" to it }, s.half?.let { "12 ore" to it }, "24 ore" to Curve(s.asOf - 24 * HOUR, 0, s.timeline, s.stretches, s.rests, s.fullMah))
        var pick by rememberSaveable { mutableStateOf<String?>(null) }
        val (name, f) = ranges.firstOrNull { it.first == pick } ?: if (s.sinceFull != null) ranges.first() else ranges.last()
        // Con uno storico più corto dell'intervallo il titolo dice da quando si parte davvero.
        val first = f.samples.firstOrNull()?.ts?.takeIf { it > f.from + HOUR / 2 }
        Title(if (f === s.sinceFull) "Dal ${f.level}%, ${Fmt.dayTime(f.from).lowercase()}" else if (first != null) "Da ${Fmt.dayTime(first).lowercase()}" else "Ultime $name")
        if (ranges.size > 1) Row(Modifier.padding(top = 12.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ranges.forEach { (l, _) -> Pill(l, l == name, { pick = l }) }
        }
        // Cambiando intervallo il tratto scelto non vale più.
        key(name) { DayChart(f.samples, f.stretches, f.rests, f.from, s.asOf, fullMah = f.fullMah, explain = a.explain) }
    }
}

private const val HOUR = 3_600_000L

@Composable
private fun Left(label: String, hours: Double?, modifier: Modifier) = Column(modifier) {
    Text(label, style = Pila.small, color = Color.White.copy(alpha = .8f))
    Text(hours?.let(Fmt::roughly) ?: "In misura", style = Pila.strong, color = Color.White)
}

/** La percentuale con due decimali, che scorre da sola tra una lettura e l'altra. */
@Composable
private fun livePercent(level: Int, live: LiveLevel?): Int {
    val r = live?.takeIf { it.level == level } ?: LiveLevel(level, level.toDouble(), 0.0, 0)
    val latest by rememberUpdatedState(r)
    val down = r.perMinute < 0
    var shown by remember(level, down) { mutableDoubleStateOf(r.percent) }
    LaunchedEffect(level, down) {
        while (true) {
            shown = latest.after(shown, System.currentTimeMillis())
            delay(200)
        }
    }
    return (shown * 100 + 1e-6).toInt()
}

@Composable
private fun Percent(level: Int, live: LiveLevel?) {
    val cents = livePercent(level, live)
    Text(
        buildAnnotatedString {
            append("${cents / 100}")
            withStyle(SpanStyle(fontSize = Pila.hero.fontSize * .5f)) { append(",${(cents % 100).toString().padStart(2, '0')}%") }
        },
        // Cifre tutte larghe uguali: scorrendo non fanno ballare il testo.
        Modifier.clearAndSetSemantics { contentDescription = "$level%" }, style = Pila.hero.copy(fontFeatureSettings = "tnum"), color = Color.White, maxLines = 1,
    )
}

private fun outlook(s: UiState): String {
    val live = s.live!!
    if (s.charging) return when {
        live.level >= 100 -> "Puoi staccare il caricatore"
        s.stalled -> if (s.car) "Non sale: Android Auto usa quasi tutto" else "La carica non sale"
        s.msToFull != null -> "Al 100% tra ${Fmt.duration(s.msToFull)}" + (s.rising?.takeIf { it.perMinute > 0 }?.let { ", +${Fmt.dec2(it.perMinute)}% al minuto" } ?: "")
        s.rising != null && s.rising.perMinute > 0 -> "+${Fmt.dec2(s.rising.perMinute)}% al minuto"
        else -> "Ricarica ${Fmt.chargeSpeed(s.chargeW).lowercase()}"
    }
    return Analyzer.hoursLeft(live.level, s.mixedRate)?.let { "Dura ancora circa ${Fmt.roughly(it)}" }
        ?: "Sto imparando i tuoi consumi"
}

private fun headline(l: Level) = when (l) {
    Level.UNKNOWN -> "Sto ancora misurando"
    Level.LOW -> "Consumo contenuto"
    Level.NORMAL -> "Consumo normale"
    Level.HIGH -> "Consumo sopra la norma"
    Level.SEVERE -> "Consumo eccessivo"
}

@Composable
private fun Setup(s: UiState, a: Actions) {
    if (s.current == null) return
    val c = Pila.colors
    val (title, text, action, run) = when {
        !s.access.usage -> Step(
            "Vuoi sapere quali app consumano?",
            "Attiva Pila in \"Accesso ai dati di utilizzo\". I dati restano sul telefono.", "Attiva", a.grantUsage,
        )
        !s.access.unrestricted -> Step(
            "Evita buchi nelle misure",
            "Consenti a Pila di restare attiva in background, altrimenti Android può fermarla.", "Consenti", a.allowBackground,
        )
        else -> return
    }
    Panel {
        Text(title, style = Pila.title, color = c.ink)
        Text(text, Modifier.padding(top = 4.dp, bottom = 14.dp), style = Pila.small, color = c.muted)
        Button(onClick = run, colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.bg)) { Text(action, style = Pila.strong) }
    }
}

private data class Step(val title: String, val text: String, val action: String, val run: () -> Unit)

// ------------------------------------------------------------ Consumi

@Composable
fun DrainScreen(s: UiState, a: Actions) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Period.entries.forEach { p -> Pill(p.label, s.period == p, { a.select(p) }) }
    }
    val r = s.selected ?: return
    val c = Pila.colors
    // Un giorno storto non è un problema: il giudizio si dà solo sulla settimana.
    val week = s.period == Period.WEEK
    Panel {
        val sum = when {
            r.stats.totalMs < 60_000 -> "Sto ancora misurando"
            // Su più scariche la somma supera il 100% e non dice niente: conta il ritmo medio.
            s.period == Period.SINCE_CHARGE && r.stats.totalPct <= 100 -> "${Fmt.dec(r.stats.totalPct)}% in ${Fmt.duration(r.stats.totalMs)} a batteria"
            else -> "In media ${Fmt.dec(r.stats.totalPct / (r.stats.totalMs / DrainStats.HOUR))}% all'ora, in ${Fmt.duration(r.stats.totalMs)} a batteria"
        }
        if (week) look(r.verdict.overall).let { IconLine(it.icon, it.color, headline(r.verdict.overall), if (r.verdict.overall == Level.UNKNOWN) NEEDED else sum, style = Pila.title) }
        else Text(sum, style = Pila.title, color = c.ink)
        RateScale("Schermo acceso", c.on, r.judged.onRate, r.judged.onReady, Analyzer.ON_LIMITS, "mezz'ora", r.spared.first, r.stats.onRate, week)
        RateScale("Schermo spento", c.off, r.judged.offRate, r.judged.offReady, Analyzer.OFF_LIMITS, "2 ore", r.spared.second, r.stats.offRate, week)
    }
    // Se c'è un'app da guardare si dice subito; se va tutto bene basta saperlo in fondo, dopo le app.
    val alert = s.hidden?.let { it.guilty.isNotEmpty() || it.level >= Level.HIGH } == true
    if (alert) HiddenDrain(s.hidden!!, a)
    Situations(s.situations, s.span)
    if (s.days.any { it.ms > 0 }) Panel {
        Title("Ore di schermo")
        s.unplugged?.takeIf { it.onMs + it.offMs >= 60_000 }?.let { u ->
            val at = if (u.from >= s.days.last().dayStart) "alle ${Fmt.time(u.from)}" else Fmt.dayTime(u.from).lowercase()
            Text("Da quando hai staccato il cavo, $at", Modifier.padding(top = 2.dp, bottom = 6.dp), style = Pila.small, color = Pila.colors.muted)
            Fact("Acceso", Fmt.duration(u.onMs))
            Fact("Spento", Fmt.duration(u.offMs))
            Text("Giorno per giorno", Modifier.padding(top = 20.dp), style = Pila.strong, color = Pila.colors.ink)
        }
        DayBars(s.days, s.names)
    }
    if (s.uses.any { it.apps.isNotEmpty() }) MostUsed(s)
    Panel {
        // Un elenco alla volta, e dice cosa misura: i conti di Android quando ci sono, altrimenti il telefono intero mentre usi l'app.
        val official = r.energy != null || r.waiting
        Title(
            if (official) "Consumo delle app" else "Mentre usi le app",
            if (!s.access.usage) null else if (official) "Dall'ultima carica completa. Tocca un'app per il dettaglio"
            else "Quanto scende il telefono con ognuna aperta, display compreso",
        )
        when {
            !s.access.usage -> {
                Text("Serve l'accesso ai dati di utilizzo.", Modifier.padding(top = 4.dp, bottom = 14.dp), style = Pila.small, color = c.muted)
                Button(onClick = a.grantUsage, colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.bg)) {
                    Text("Attiva", style = Pila.strong)
                }
            }
            r.waiting -> Text("Android sta preparando i conti, qualche secondo", Modifier.padding(top = 10.dp), style = Pila.small, color = c.muted)
            r.energy != null -> AppsByUse(r.energy, r.energyPct, a)
            else -> {
                // Tra le app che hanno pesato di più, prima quelle che consumano più in fretta.
                val rated = r.apps.filter { it.rate != null }.take(8).sortedByDescending { it.rate }
                if (rated.isEmpty()) Text("Serve almeno qualche minuto in un'app per misurarne il ritmo.", Modifier.padding(top = 10.dp), style = Pila.small, color = c.muted)
                rated.forEach { x ->
                    AppRow(
                        x.pkg, x.label, "${Fmt.dec(x.rate!!)}% all'ora", (x.rate!! / max(0.1, rated.first().rate!!)).toFloat(), c.on,
                        "${Fmt.dec(x.pct)}% in ${Fmt.duration(x.ms)}", a,
                    )
                }
            }
        }
    }
    if (!alert) s.hidden?.let { HiddenDrain(it, a) }
}

/** Quanto costa in media un'ora, a seconda di rete e segnale. */
@Composable
private fun Situations(list: List<Situation>, days: Int) {
    val c = Pila.colors
    val by = list.associateBy { it.place }
    val all = by[Place.ALL]?.takeIf { it.onMs + it.offMs > 0 } ?: return
    @Composable
    fun line(x: Situation, strong: Boolean = false, inner: Boolean = false) = Row(Modifier.fillMaxWidth().padding(start = if (inner) 18.dp else 0.dp, top = if (inner) 5.dp else 8.dp, bottom = if (inner) 5.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(x.place.label, Modifier.weight(1f), style = if (strong) Pila.strong else if (inner) Pila.small else Pila.body, color = if (inner) c.muted else c.ink)
        for (rate in listOf(x.onRate, x.offRate)) Text(
            rate?.let { "${Fmt.dec(it)}%" } ?: "in misura", Modifier.width(82.dp), style = if (rate == null || inner) Pila.small else Pila.strong,
            color = if (rate == null) c.muted else c.ink, textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1,
        )
    }
    Panel {
        Title("Consumo medio all'ora", if (days == 1) "Nell'ultimo giorno" else "Negli ultimi $days giorni, in ogni situazione")
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            for ((k, t) in listOf(c.on to "Acceso", c.off to "Spento")) Row(
                Modifier.width(82.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically,
            ) { Dot(k); Text(t, style = Pila.small, color = c.muted) }
        }
        line(all, strong = true)
        Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(1.dp).background(c.line))
        // Wi-Fi e dati si vedono da subito, così si sa che la misura è in corso; gli altri solo se è capitato.
        fun met(vararg p: Place) = p.mapNotNull(by::get).filter { it.onMs + it.offMs >= 10 * 60_000 }
        by[Place.WIFI]?.let { line(it) }
        by[Place.MOBILE]?.let { line(it) }
        // Sempre con segnale buono, ripeterebbe la riga dei dati mobili.
        if (met(Place.WEAK, Place.NONE).isNotEmpty()) met(Place.GOOD, Place.WEAK, Place.NONE).forEach { line(it, inner = true) }
        met(Place.OFFLINE).forEach { line(it) }
        contrast(by)?.let { Text(it, Modifier.padding(top = 10.dp), style = Pila.small, color = c.muted) }
    }
}

/** La differenza più grande tra due situazioni confrontabili, se vale la pena dirla. */
internal fun contrast(by: Map<Place, Situation>): String? {
    val pairs = listOf(Place.MOBILE to Place.WIFI, Place.WEAK to Place.GOOD, Place.NONE to Place.GOOD)
    return pairs.flatMap { (bad, ref) ->
        val x = by[bad]; val y = by[ref]
        listOf(Triple(bad, "acceso", x?.onRate to y?.onRate), Triple(bad, "spento", x?.offRate to y?.offRate)).mapNotNull { (p, screen, r) ->
            val (a, b) = r
            // Differenze di pochi decimi non contano, anche se in proporzione sono grandi.
            if (a == null || b == null || b <= 0 || a - b < .3 || a / b < 1.2) null
            else a / b to "${if (ref == Place.WIFI) p.label else "Con dati mobili e ${p.label.lowercase()}"}, a schermo $screen, consumi " + (if (a / b >= 2) "${Fmt.dec(a / b)} volte tanto" else "il ${((a / b - 1) * 100).roundToInt()}% in più") +
                if (ref == Place.WIFI) " che con il Wi-Fi" else " che con segnale buono"
        }
    }.maxByOrNull { it.first }?.second
}

private const val NEEDED = "Serve mezz'ora a schermo acceso o 2 ore a schermo spento"

@Composable
private fun RateScale(label: String, color: Color, rate: Double?, ready: Boolean, limits: DoubleArray, needed: String, spared: List<String>, whole: Double?, judge: Boolean) {
    val c = Pila.colors
    Row(Modifier.padding(top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Dot(color)
        Text(label, Modifier.weight(1f), style = Pila.body, color = c.ink)
        Text(if (rate != null) "${Fmt.dec(rate)}% all'ora" else "in misura", style = Pila.strong, color = if (rate != null && ready) c.ink else c.muted)
    }
    if (judge && rate != null && !ready) Text("Presto per giudicare: serve almeno $needed", style = Pila.small, color = c.muted)
    if (spared.isNotEmpty()) Text(
        "Senza ${spared.dropLast(1).joinToString(", ") + (if (spared.size > 1) " e " else "") + spared.last()}" + (whole?.let { ". Tutto compreso: ${Fmt.dec(it)}% all'ora" } ?: ""),
        Modifier.padding(bottom = 8.dp), style = Pila.small, color = c.muted,
    )
    if (judge && rate != null && ready) Scale(rate, limits, listOf("Contenuto", "Normale", "Alto", "Eccessivo"), listOf(c.energy, c.energy, c.high, c.severe))
}

/**
 * Un elenco solo: quanto ha consumato ogni app in tutto, sullo schermo e in background. Il resto sta in una riga.
 * @param whole quanto è sceso in tutto il telefono, null se non si sa
 */
@Composable
private fun AppsByUse(list: List<AppEnergy>, whole: Double?, a: Actions) {
    val (apps, system) = list.partition { it.pkg.isNotEmpty() }
    val shown = apps.take(8)
    val rest = if (whole != null) max(0.0, whole - shown.sumOf { it.total ?: 0.0 }) else system.sumOf { it.total ?: 0.0 }
    val top = max(rest, shown.maxOfOrNull { it.total ?: 0.0 } ?: 0.0).coerceAtLeast(.1)
    shown.forEach { key(it.pkg) { AppUse(it, top, a) } }
    if (rest >= .1) AppRow(
        "", if (whole != null) "Tutto il resto" else "Sistema Android", "${Fmt.dec(rest)}%", (rest / top).toFloat(), Pila.colors.muted,
        if (whole != null) "Sistema, rete e app minori" else "Lavora per tutte le app", a,
    )
}

/** Un'app col suo totale; toccandola si vede quanto è dello schermo e quanto del background. */
@Composable
private fun AppUse(x: AppEnergy, top: Double, a: Actions) {
    val c = Pila.colors
    var open by rememberSaveable(x.pkg) { mutableStateOf(false) }
    val front = x.front; val back = x.back
    val split = front != null && back != null
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = split, onClickLabel = if (open) "Chiudi" else "Apri il dettaglio") { open = !open }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AppIcon(x.pkg)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(x.label, Modifier.weight(1f), style = Pila.body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(x.total?.let { "${Fmt.dec(it)}%" } ?: "${Fmt.int(x.mah)} mAh", Modifier.padding(start = 8.dp), style = Pila.strong, color = c.ink)
                if (split) Chevron(open)
            }
            if (x.total != null) Box(Modifier.padding(vertical = 5.dp)) { SplitMeter(((front ?: x.total!!) / top).toFloat(), ((back ?: 0.0) / top).toFloat()) }
            x.screenMs?.let { Text(if (it < 60_000) "Solo in background" else "${Fmt.duration(it)} sullo schermo", style = Pila.small, color = c.muted) }
        }
    }
    if (open && split) Column(Modifier.padding(start = 54.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val ms = x.screenMs
        Share(c.on, "A schermo acceso", front!!, if (ms != null && ms >= 5 * 60_000) "Display compreso, ${Fmt.dec(front / (ms / HOUR.toDouble()))}% all'ora" else "Display compreso")
        Share(c.off, "In background", back!!, if (x.wakeMs >= 60_000) "Ha tenuto sveglio il telefono per ${Fmt.duration(x.wakeMs)}" else null)
        x.cause?.let { Text("Pesa soprattutto $it", style = Pila.small, color = c.muted) }
        Pill("Impostazioni dell'app", false, { a.openApp(x.pkg) })
    }
}

@Composable
private fun Share(color: Color, name: String, pct: Double, note: String?) = Row(verticalAlignment = Alignment.Top) {
    Box(Modifier.padding(top = 6.dp, end = 10.dp)) { Dot(color) }
    Column(Modifier.weight(1f)) {
        Text(name, style = Pila.body, color = Pila.colors.ink)
        if (note != null) Text(note, style = Pila.small, color = Pila.colors.muted)
    }
    Text("${Fmt.dec(pct)}%", style = Pila.strong, color = Pila.colors.ink)
}

/** Le app più usate in una settimana, in un mese o da sempre; con le frecce si torna indietro. */
@Composable
private fun MostUsed(s: UiState) = Panel {
    val c = Pila.colors
    var span by rememberSaveable { mutableStateOf(UseSpan.WEEK) }
    var back by rememberSaveable { mutableStateOf(0) }
    var all by rememberSaveable { mutableStateOf(false) }
    val depth = remember(s.uses, span) { Uses.depth(s.uses, span, s.asOf) }
    val at = back.coerceAtMost(depth)
    val p = remember(s.uses, span, at) { Uses.period(s.uses, span, at, s.asOf) }
    val before = remember(s.uses, span, at) { if (at < depth) Uses.period(s.uses, span, at + 1, s.asOf) else null }

    Title("App più usate")
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((k, t) in listOf(UseSpan.WEEK to "Settimana", UseSpan.MONTH to "Mese", UseSpan.ALL to "Sempre")) Pill(t, span == k, { span = k; back = 0 })
    }
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val (a, b) = Uses.bounds(span, at, s.asOf)
            Text(
                when (span) {
                    UseSpan.ALL -> "Dal ${Fmt.date(p.start)}"
                    UseSpan.MONTH -> Fmt.month(a)
                    UseSpan.WEEK -> if (at == 0) "Questa settimana" else if (at == 1) "Settimana scorsa" else "${Fmt.dayMonth(a)} - ${Fmt.dayMonth(b - HOUR * 12)}"
                },
                style = Pila.small, color = c.muted,
            )
            Text(Fmt.hours(p.total), style = Pila.figure, color = c.ink)
        }
        if (depth > 0) {
            Arrow(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Periodo prima", at < depth) { back = at + 1 }
            Arrow(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Periodo dopo", at > 0) { back = at - 1 }
        }
    }
    val gap = before?.takeIf { it.total > 0 }?.let { p.perDay - it.perDay }
    val than = if (span == UseSpan.WEEK) "della settimana prima" else "del mese prima"
    Text(
        "In media ${Fmt.hours(p.perDay)} al giorno" + when {
            gap == null -> ""
            kotlin.math.abs(gap) < 5 * 60_000 -> ", come ${than.replaceFirst("del", "nel")}"
            else -> ", ${Fmt.hours(kotlin.math.abs(gap))} in ${if (gap > 0) "più" else "meno"} $than"
        },
        Modifier.padding(top = 2.dp), style = Pila.small, color = c.muted,
    )
    val top = p.apps.filter { it.first != s.home }.take(6)
    if (top.isEmpty()) { Text("Nessun dato in questo periodo", Modifier.padding(top = 16.dp), style = Pila.small, color = c.muted); return@Panel }
    Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (i in 0 until 6) Column(Modifier.weight(1f).semantics(mergeDescendants = true) { top.getOrNull(i)?.let { contentDescription = s.useNames[it.first] ?: it.first } }, horizontalAlignment = Alignment.CenterHorizontally) {
            val x = top.getOrNull(i) ?: return@Column
            Box(Modifier.width(28.dp).height(120.dp).clip(RoundedCornerShape(10.dp)).background(c.raised), contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.fillMaxWidth().fillMaxHeight((x.second.toFloat() / top[0].second).coerceIn(.04f, 1f)).background(c.on, RoundedCornerShape(10.dp)))
            }
            Spacer(Modifier.height(10.dp))
            AppIcon(x.first, 32.dp)
            Text(Fmt.hours(x.second), Modifier.padding(top = 6.dp), style = Pila.tiny, color = c.ink, maxLines = 1, softWrap = false)
        }
    }
    Section("Tutte le app", all) { all = !all }
    if (all) p.apps.take(40).forEach { (pkg, ms) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(pkg, 28.dp)
            Text(s.useNames[pkg] ?: pkg, Modifier.weight(1f), style = Pila.body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Fmt.hours(ms), style = Pila.strong, color = c.ink)
        }
    }
}

@Composable
private fun Arrow(icon: ImageVector, name: String, on: Boolean, go: () -> Unit) = IconButton(go, enabled = on) {
    Icon(icon, name, tint = if (on) Pila.colors.ink else Pila.colors.line)
}

/** Una risposta sola, sempre presente: c'è un'app che consuma a schermo spento, forse c'è, oppure no. */
@Composable
private fun HiddenDrain(h: Hidden, a: Actions) {
    val c = Pila.colors
    val pace = h.rate?.let { "A schermo spento scende del ${Fmt.dec(it)}% all'ora" }
    Panel {
        when {
            h.guilty.isNotEmpty() -> {
                Title(if (h.guilty.size == 1) "Un'app consuma a schermo spento" else "Queste app consumano a schermo spento")
                h.guilty.forEach { x ->
                    AppRow(x.pkg, x.label, x.pct?.let { "${Fmt.dec(it)}%" } ?: "${Fmt.dec(x.rate!!)}% all'ora", null, c.off, proof(x), a)
                    Box(Modifier.padding(start = 54.dp, bottom = 4.dp)) { Pill("Per me è normale", false, { a.normal(x.pkg, true) }) }
                }
            }
            h.level == Level.UNKNOWN -> Title("App in background", "Servono 2 ore a schermo spento per dirti se qualcuna consuma")
            h.level < Level.HIGH -> IconLine(Icons.Rounded.CheckCircle, c.energy, "Nessuna app consuma di nascosto", "$pace: è normale", style = Pila.title)
            h.maybe.isNotEmpty() -> {
                Title("Forse è una di queste app", "$pace, più del normale. Erano attive in quel momento, ma manca il confronto con le ore in cui sono chiuse: chiudine una per un paio d'ore")
                h.maybe.forEach { x ->
                    AppRow(x.pkg, x.label, null, null, c.off, "Attiva per ${Fmt.duration(x.offMs)} a schermo spento", a)
                    Box(Modifier.padding(start = 54.dp, bottom = 4.dp)) { Pill("Per me è normale", false, { a.normal(x.pkg, true) }) }
                }
            }
            else -> Title("Nessuna app in vista lo spiega", "$pace, più del normale." + if (h.official) " Dai conti di Android non emerge un'app responsabile" else " Per sapere chi è serve la modalità precisa, nelle impostazioni")
        }
    }
}

private fun proof(x: Suspect) = when {
    x.pct != null && x.wakeMs >= 30 * 60_000 -> "Di batteria in background, e ha tenuto sveglio il telefono per ${Fmt.duration(x.wakeMs)}"
    x.pct != null -> "Di batteria in background"
    else -> "Quando è attiva. Alle stesse ore, da chiusa: ${Fmt.dec(x.restRate!!)}% all'ora"
}

@Composable
private fun AppRow(pkg: String, label: String, value: String?, share: Float?, color: Color, note: String?, a: Actions) {
    val c = Pila.colors
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = pkg.isNotEmpty(), onClickLabel = "Impostazioni dell'app") { a.openApp(pkg) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AppIcon(pkg)
        Column(Modifier.weight(1f)) {
            Row {
                Text(label, Modifier.weight(1f), style = Pila.body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (value != null) Text(value, Modifier.padding(start = 8.dp), style = Pila.strong, color = c.ink)
            }
            if (share != null) Box(Modifier.padding(vertical = 5.dp)) { Meter(share, color) }
            if (!note.isNullOrEmpty()) Text(note, style = Pila.small, color = c.muted)
        }
    }
}

@Composable
private fun AppIcon(pkg: String, size: Dp = 40.dp) {
    val ctx = LocalContext.current
    val bmp by produceState<ImageBitmap?>(null, pkg) {
        value = if (pkg.isEmpty()) null else withContext(Dispatchers.IO) {
            runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(120, 120).asImageBitmap() }.getOrNull()
        }
    }
    val b = bmp
    if (b != null) Image(b, null, Modifier.size(size))
    else Box(Modifier.size(size).background(Pila.colors.raised, RoundedCornerShape(size * .3f)), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Android, null, Modifier.size(size * .55f), tint = Pila.colors.muted)
    }
}

// ------------------------------------------------------------ Ricarica

@Composable
fun ChargeScreen(s: UiState) {
    val c = Pila.colors
    val live = s.live ?: return
    val cur = s.sessions.firstOrNull()?.takeIf { s.charging && s.now - it.end < 5 * 60_000 }
    val shown = if (s.charging) cur else s.charges.firstOrNull()?.session
    val doubtful = s.check?.sensorOk == false
    if (!s.charging && s.charges.isEmpty()) Panel { Title("Nessuna ricarica registrata", "Collega il caricatore: qui vedrai watt e tempi.") }

    if (s.charging) Panel {
        val cents = livePercent(live.level, s.rising)
        when {
            live.level >= 100 -> Title("Carica completa", "Puoi staccare il caricatore")
            s.stalled -> Title(
                "La carica non sale",
                if (s.car) "Android Auto usa quasi tutta l'energia che arriva dalla presa" else "Il telefono usa quasi tutta l'energia che entra, oppure la ricarica è in pausa",
            )
            s.msToFull != null -> {
                Text("Al 100% tra", style = Pila.body, color = c.muted)
                Text(Fmt.duration(s.msToFull), style = Pila.screen, color = c.energy)
                Text("Verso le ${Fmt.time(s.now + s.msToFull)}, a questo ritmo", style = Pila.small, color = c.muted)
            }
            else -> Title("Al 100% tra: in stima", "Ancora qualche secondo")
        }
        Gap(10.dp)
        if (live.level < 100) Fact("Potenza", "${Fmt.watts(s.chargeW)} W", Fmt.chargeSpeed(s.chargeW))
        Fact("Livello", "${cents / 100},${(cents % 100).toString().padStart(2, '0')}%")
        val log = s.charges.firstOrNull()?.takeIf { cur != null && it.session.end == cur.end }
        if (cur != null) Fact("Aggiunti finora", log?.total?.mah?.let { "${Fmt.int(it)} mAh" } ?: "${live.level - cur.fromLevel}%", "${live.level - (log?.session ?: cur).fromLevel}% in ${Fmt.duration(s.now - (log?.session ?: cur).start)}")
        LevelRow(s.check)
        Fact("Temperatura", "${Fmt.dec(live.temp / 10.0)} °C")
        if (!doubtful) Fact("Corrente e tensione", "${Fmt.int(abs(live.currentMa).toDouble())} mA, ${Fmt.dec(live.mv / 1000.0)} V")
        Fact("Collegamento", plug(live.plugged))
    }
    if (shown != null && !doubtful) PowerChart(if (s.charging) "Potenza di questa ricarica" else "Potenza dell'ultima ricarica", shown)

    if (s.charges.isNotEmpty()) ChargeTimes(s.charges.first(), s.charging && cur != null && s.charges.first().session.end == cur.end)
}

/** Quanto ci mette a caricarsi: la ricarica in corso, o l'ultima. */
@Composable
private fun ChargeTimes(x: ChargeLog, live: Boolean) {
    val c = Pila.colors
    val t = x.total
    val best = x.steps.maxBy { it.perMinute }
    Panel {
        Title(
            "Dal ${t.from} al ${t.to}% in ${Fmt.duration(t.ms)}",
            (t.mah?.let { "${Fmt.int(it)} mAh entrati\n" } ?: "") + if (live) "Ricarica in corso" else "Ultima ricarica, " + Fmt.dayTime(x.session.start).lowercase(),
        )
        Gap(6.dp)
        x.steps.forEach { p ->
            val top = x.steps.size > 1 && p == best
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Da ${p.from} a ${p.to}%", style = Pila.body, color = c.ink)
                    Text("${Fmt.dec(p.perMinute)}% al minuto" + if (top) ", la fase più veloce" else "", style = Pila.small, color = if (top) c.energy else c.muted)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Fmt.duration(p.ms), style = Pila.figure, color = if (top) c.energy else c.ink)
                    p.mah?.let { Text("${Fmt.int(it)} mAh", style = Pila.small, color = c.muted) }
                }
            }
        }
    }
    val parts = listOfNotNull(x.head) + x.decades + listOfNotNull(x.tail)
    if (parts.size >= (if (live) 2 else 3)) Decades(parts, x.decades, x.tail?.takeIf { live }, x.estimated)
}

/** Il confronto tra i watt del telefono e quelli che spiegano la salita della percentuale. */
@Composable
private fun LevelRow(k: LevelCheck?) = when {
    k == null || !k.ready -> Fact("Controllo dei watt", "Tra ${LevelCheck.NEEDED - (k?.points ?: 0)} punti", "Confronto con la salita del livello")
    k.sensorOk == true -> Fact("Watt verificati", "${Fmt.watts(k.levelW)} W", "Media dalla salita del livello; il telefono dice ${Fmt.watts(k.sensorW)} W")
    else -> Fact("Watt stimati dal livello", "${Fmt.watts(k.levelW)} W", "In media. Il telefono dichiara ${Fmt.watts(k.sensorW)} W, che non torna")
}

/** Minuti per ogni decina: barra corta, ricarica veloce. Solo le decine [whole] si confrontano tra loro; [now] è quella in corso. */
@Composable
private fun Decades(list: List<ChargeStep>, whole: List<ChargeStep>, now: ChargeStep?, estimated: Boolean) {
    val c = Pila.colors
    val slowest = list.maxOf { it.ms }
    val best = whole.minByOrNull { it.ms }
    Panel {
        Title("Ogni 10%", if (estimated) "Tempo, mAh e watt entrati, calcolati da quanto è salita" else "Tempo, mAh entrati e watt medi")
        Gap(8.dp)
        list.forEach { d ->
            val top = d === best
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(84.dp)) {
                    Text("${d.from}-${d.to}%", style = Pila.body, color = c.ink, maxLines = 1)
                    if (d === now) Text("In corso", style = Pila.small, color = c.energy)
                }
                Box(Modifier.weight(1f)) { Meter(d.ms.toFloat() / slowest, if (top) c.energy else c.muted) }
                Column(Modifier.width(124.dp), horizontalAlignment = Alignment.End) {
                    Text(Fmt.duration(d.ms), style = Pila.strong, color = if (top) c.energy else c.ink, maxLines = 1)
                    listOfNotNull(d.mah?.let { "${Fmt.int(it)} mAh" }, d.watts?.let { "${it.roundToInt()} W" }).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(", "), style = Pila.small, color = c.muted, maxLines = 1) }
                }
            }
        }
    }
}

@Composable
private fun PowerChart(title: String, x: ChargeSession) {
    if (x.points.size < 3) return
    val step = if (x.maxW > 40) 20.0 else if (x.maxW > 10) 5.0 else 2.0
    val points = x.points.map { Point(it.first, it.second) }
    Panel {
        Title(title)
        // Sopra il picco resta spazio per scriverlo.
        TimeChart(
            points, points.first().ts, points.last().ts, max(step, ceil(x.maxW * 1.2 / step) * step), " W",
            { "${Fmt.time(it.ts)}: ${Fmt.watts(it.y)} W" }, Fmt.dayTime(x.start), "Grafico della potenza di ricarica, picco di ${Fmt.watts(x.maxW)} W",
            peak = points.maxBy { it.y } to "${Fmt.watts(x.maxW)} W",
        )
    }
}

private fun plug(p: Int) = when (p) { 1 -> "Presa"; 2 -> "USB"; 4 -> "Wireless"; 8 -> "Dock"; else -> "Altro" }
