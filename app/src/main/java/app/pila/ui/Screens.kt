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
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SignalCellularAlt1Bar
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import app.pila.core.BackgroundUse
import app.pila.core.Cause
import app.pila.core.ChargeAdvisor
import app.pila.core.ChargeSession
import app.pila.core.Confidence
import app.pila.core.DrainStats
import app.pila.core.Finding
import app.pila.core.ChargeLog
import app.pila.core.ChargeStep
import app.pila.core.Fit
import app.pila.core.FitReport
import app.pila.core.Fmt
import app.pila.core.Level
import app.pila.core.LevelCheck
import app.pila.core.LiveLevel
import app.pila.core.PhoneSpec
import app.pila.core.Place
import app.pila.core.Situation
import app.pila.core.Sample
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
    val openSettings: () -> Unit = {},
    val openDrain: () -> Unit = {},
    /** L'app può consumare senza che sia un problema, oppure non più. */
    val normal: (String, Boolean) -> Unit = { _, _ -> },
)

// ---------------------------------------------------------------- Ora

@Composable
fun NowScreen(s: UiState, a: Actions) {
    val live = s.live ?: return
    Vessel(live.level, s.charging, Modifier.height(300.dp)) {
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
    }
    Setup(s, a)
    val r = s.current ?: return
    Panel(onClick = a.openDrain) {
        val l = look(r.verdict.overall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { IconLine(l.icon, l.color, headline(r.verdict.overall), subline(r), style = Pila.title) }
            Icon(Icons.Rounded.ChevronRight, "Apri i consumi", tint = Pila.colors.muted)
        }
    }
    if (r.stats.totalMs >= 60_000) Panel {
        Title(if (s.charging) "Nell'ultima scarica" else "Dall'ultima ricarica")
        Gap(18.dp)
        ScreenSplit(r.stats)
    }
    if (s.timeline.size > 1) Panel {
        var wide by rememberSaveable { mutableStateOf(false) }
        val f = s.sinceFull?.takeIf { wide }
        if (f == null) Title("Ultime 24 ore") else Title("Dal ${f.level}%, ${Fmt.dayTime(f.from).lowercase()}")
        if (s.sinceFull != null) Row(Modifier.padding(top = 12.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("24 ore", !wide, { wide = false })
            Pill("Dall'ultima carica", wide, { wide = true })
        }
        // Cambiando intervallo il tratto scelto non vale più.
        key(wide) {
            if (f == null) DayChart(s.timeline, s.stretches, s.rests, s.now - 86_400_000, s.now)
            else DayChart(f.samples, f.stretches, f.rests, f.from, s.now)
        }
    }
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
        s.msToFull != null -> "Piena tra ${Fmt.duration(s.msToFull)}" + (s.rising?.takeIf { it.perMinute > 0 }?.let { ", +${Fmt.dec2(it.perMinute)}% al minuto" } ?: "")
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

private fun subline(r: DrainReport) = when {
    r.verdict.overall == Level.UNKNOWN -> NEEDED
    r.verdict.overall >= Level.HIGH && r.verdict.findings.isNotEmpty() -> r.verdict.findings.first().title
    r.verdict.overall >= Level.HIGH -> "Apri per i dettagli"
    r.verdict.off >= Level.HIGH -> "Un po' alto a schermo spento, per ora è un episodio"
    r.verdict.on >= Level.HIGH -> "Un po' alto a schermo acceso, per ora è un episodio"
    else -> "Nessuna anomalia"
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
    val l = look(r.verdict.overall)
    Panel {
        IconLine(
            l.icon, l.color, headline(r.verdict.overall),
            if (r.verdict.overall == Level.UNKNOWN) NEEDED
            // Su più scariche la somma supera il 100% e non dice niente: conta il ritmo medio.
            else if (s.period == Period.SINCE_CHARGE && r.stats.totalPct <= 100) "${Fmt.dec(r.stats.totalPct)}% in ${Fmt.duration(r.stats.totalMs)} a batteria"
            else "In media ${Fmt.dec(r.stats.totalPct / (r.stats.totalMs / DrainStats.HOUR))}% all'ora, in ${Fmt.duration(r.stats.totalMs)} a batteria",
            style = Pila.title,
        )
        RateScale("Schermo acceso", c.on, r.judged.onRate, r.judged.onReady, Analyzer.ON_LIMITS, "mezz'ora", r.spared.first, r.stats.onRate)
        RateScale("Schermo spento", c.off, r.judged.offRate, r.judged.offReady, Analyzer.OFF_LIMITS, "2 ore", r.spared.second, r.stats.offRate)
    }
    if (r.verdict.findings.isNotEmpty()) Panel {
        Title(if (r.verdict.overall >= Level.HIGH) "Perché" else "Da tenere d'occhio")
        r.verdict.findings.forEach { f ->
            IconLine(causeIcon(f), c.high, f.title, f.detail, Modifier.padding(top = 16.dp))
            // Il tasto sta sotto il testo, allineato a lui e non all'icona.
            f.pkg?.takeIf { it.isNotEmpty() }?.let { p ->
                Box(Modifier.padding(start = 36.dp, top = 8.dp)) { Pill("Per me è normale", false, { a.normal(p, true) }) }
            }
        }
    }
    Situations(s.situations, s.habits?.days ?: 1)
    Panel {
        Title("App a schermo", if (s.access.usage) "Batteria per ogni ora d'uso, schermo compreso" else null)
        when {
            !s.access.usage -> {
                Text("Serve l'accesso ai dati di utilizzo.", Modifier.padding(top = 4.dp, bottom = 14.dp), style = Pila.small, color = c.muted)
                Button(onClick = a.grantUsage, colors = ButtonDefaults.buttonColors(containerColor = c.ink, contentColor = c.bg)) {
                    Text("Attiva", style = Pila.strong)
                }
            }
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
    if (r.background.isNotEmpty()) Background(r, s.normal.map { it.pkg }, a)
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
private fun RateScale(label: String, color: Color, rate: Double?, ready: Boolean, limits: DoubleArray, needed: String, spared: List<String>, whole: Double?) {
    val c = Pila.colors
    Row(Modifier.padding(top = 22.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Dot(color)
        Text(label, Modifier.weight(1f), style = Pila.body, color = c.ink)
        Text(if (rate != null) "${Fmt.dec(rate)}% all'ora" else "in misura", style = Pila.strong, color = if (rate != null && ready) c.ink else c.muted)
    }
    if (rate != null && !ready) Text("Presto per giudicare: serve almeno $needed", style = Pila.small, color = c.muted)
    if (spared.isNotEmpty()) Text(
        "Senza ${spared.dropLast(1).joinToString(", ") + (if (spared.size > 1) " e " else "") + spared.last()}" + (whole?.let { ". Tutto compreso: ${Fmt.dec(it)}% all'ora" } ?: ""),
        Modifier.padding(bottom = 8.dp), style = Pila.small, color = c.muted,
    )
    if (rate != null && ready) Scale(rate, limits, listOf("Contenuto", "Normale", "Alto", "Eccessivo"), listOf(c.energy, c.energy, c.high, c.severe))
}

private fun causeIcon(f: Finding) = when (f.cause) {
    Cause.AWAKE -> Icons.Rounded.Bedtime
    Cause.SIGNAL -> Icons.Rounded.SignalCellularAlt1Bar
    Cause.BRIGHTNESS -> Icons.Rounded.BrightnessHigh
    Cause.APP -> Icons.Rounded.PhoneAndroid
    Cause.BACKGROUND -> Icons.Rounded.Sync
    Cause.HEAT -> Icons.Rounded.Thermostat
    Cause.BASELINE -> Icons.AutoMirrored.Rounded.TrendingUp
    Cause.HISTORY -> Icons.Rounded.HourglassEmpty
}

@Composable
private fun Background(r: DrainReport, normal: List<String>, a: Actions) {
    val c = Pila.colors
    val list = r.background
    val d = r.stats
    if (list.first().mah != null) {
        val hours = d.totalMs / DrainStats.HOUR
        Panel {
            Title("Conti di Android", "Consumo di ogni app dall'ultima carica completa, background incluso")
            val top = list.maxOf { it.mah!! }
            list.take(6).forEach { b ->
                val pct = b.pct
                AppRow(
                    b.pkg, b.label, if (pct != null && hours >= .5) "${Fmt.dec(pct / hours)}% all'ora" else "${Fmt.int(b.mah!!)} mAh",
                    (b.mah!! / top).toFloat(), c.off, if (pct != null) "${Fmt.dec(pct)}% di batteria in ${Fmt.duration(d.totalMs)}" else null, a,
                )
            }
        }
        return
    }
    val heavy = list.filter { it.weighs && it.pkg !in normal }.take(5)
    if (heavy.isEmpty()) return
    Panel {
        Title("In background", "Quanto cala la batteria a schermo spento mentre l'app lavora")
        heavy.forEach { b ->
            AppRow(
                b.pkg, b.label, "${Fmt.dec(b.rate!!)}% all'ora", (b.rate / heavy.maxOf { it.rate!! }).toFloat(), c.off,
                "${Fmt.dec(b.pct!!)}% in ${Fmt.duration(b.offMs)}. Quando non lavora: ${Fmt.dec(b.restRate!!)}% all'ora", a,
            )
            // Se l'app è già tra le cause qui sopra, il tasto è lì.
            if (r.verdict.findings.none { it.pkg == b.pkg }) Box(Modifier.padding(start = 54.dp, bottom = 4.dp)) { Pill("Per me è normale", false, { a.normal(b.pkg, true) }) }
        }
    }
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
private fun AppIcon(pkg: String) {
    val ctx = LocalContext.current
    val bmp by produceState<ImageBitmap?>(null, pkg) {
        value = if (pkg.isEmpty()) null else withContext(Dispatchers.IO) {
            runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(120, 120).asImageBitmap() }.getOrNull()
        }
    }
    val b = bmp
    if (b != null) Image(b, null, Modifier.size(40.dp))
    else Box(Modifier.size(40.dp).background(Pila.colors.raised, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Android, null, Modifier.size(22.dp), tint = Pila.colors.muted)
    }
}

// ------------------------------------------------------------ Ricarica

private val SPEED_LIMITS = doubleArrayOf(6.0, 13.0, 25.0)

@Composable
fun ChargeScreen(s: UiState, a: Actions) {
    val c = Pila.colors
    val live = s.live ?: return
    val phone = s.facts?.phone
    val cur = s.sessions.firstOrNull()?.takeIf { s.charging && s.now - it.end < 5 * 60_000 }
    val shown = if (s.charging) cur else s.charges.firstOrNull()?.session
    val doubtful = s.check?.sensorOk == false
    val w = if (s.charging) s.chargeW else if (doubtful) s.check.peakW else shown?.maxW

    if (w == null) Panel {
        Title("Nessuna ricarica registrata")
        Text(
            "Collega il caricatore: qui vedrai i watt in tempo reale e se stai usando tutta la velocità del telefono.",
            Modifier.padding(top = 4.dp), style = Pila.small, color = c.muted,
        )
    } else Panel {
        Text(
            when {
                !s.charging -> "Picco dell'ultima ricarica"
                live.level >= 100 -> "Carica completa"
                else -> "Ricarica ${Fmt.chargeSpeed(w).lowercase()}"
            },
            style = Pila.title, color = c.ink,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(Fmt.watts(w), Modifier.alignByBaseline(), style = Pila.big, color = c.ink)
            Text("W", Modifier.alignByBaseline(), style = Pila.screen, color = c.muted)
        }
        Gap(8.dp)
        if (phone != null) {
            Meter(ChargeAdvisor.share(w, phone).toFloat(), c.energy, 10.dp)
            Text("Il tuo ${phone.name} arriva a ${phone.maxW} W", Modifier.padding(top = 10.dp), style = Pila.small, color = c.muted)
        } else {
            Scale(w, SPEED_LIMITS, listOf("Lenta", "Normale", "Veloce", "Ultra"), List(4) { c.energy })
        }
    }

    if (phone != null) SpeedCheck(phone, s, live, shown)
    else Panel(onClick = a.openSettings) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Title("Sai quanti watt regge?", "Non conosco questo modello. Inserisci la potenza massima e ti dirò se la sfrutti tutta.")
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = c.muted)
        }
    }

    if (s.charging) Panel {
        val cents = livePercent(live.level, s.rising)
        Fact("Livello", "${cents / 100},${(cents % 100).toString().padStart(2, '0')}%")
        Fact("Piena tra", s.msToFull?.let(Fmt::duration) ?: if (live.level >= 100) "Già piena" else "In stima")
        if (cur != null) Fact("Aggiunti finora", "${live.level - cur.fromLevel}% in ${Fmt.duration(s.now - cur.start)}")
        LevelRow(s.check)
        Fact("Temperatura", "${Fmt.dec(live.temp / 10.0)} °C")
        if (!doubtful) Fact("Corrente e tensione", "${Fmt.int(abs(live.currentMa).toDouble())} mA, ${Fmt.dec(live.mv / 1000.0)} V")
        Fact("Collegamento", plug(live.plugged))
    }
    if (shown != null && !doubtful) PowerChart(if (s.charging) "Potenza di questa ricarica" else "Potenza dell'ultima ricarica", shown)

    if (s.charges.isNotEmpty()) ChargeTimes(s.charges, s.charging && cur != null && s.charges.first().session.end == cur.end)
}

/** Quanto ci mette a caricarsi: una ricarica alla volta, scelta dall'elenco. */
@Composable
private fun ChargeTimes(list: List<ChargeLog>, live: Boolean) {
    val c = Pila.colors
    var pick by rememberSaveable { mutableStateOf<Long?>(null) }
    val x = list.firstOrNull { it.session.start == pick } ?: list.first()
    val t = x.total
    val best = x.steps.maxBy { it.perMinute }
    Panel {
        Title(
            "Dal ${t.from} al ${t.to}% in ${Fmt.duration(t.ms)}",
            if (live && x === list.first()) "Ricarica in corso" else (if (x === list.first()) "Ultima ricarica, " else "Ricarica di ") + Fmt.dayTime(x.session.start).lowercase(),
        )
        Gap(6.dp)
        x.steps.forEach { p ->
            val top = x.steps.size > 1 && p == best
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Da ${p.from} a ${p.to}%", style = Pila.body, color = c.ink)
                    Text("${Fmt.dec(p.perMinute)}% al minuto" + if (top) ", la fase più veloce" else "", style = Pila.small, color = if (top) c.energy else c.muted)
                }
                Text(Fmt.duration(p.ms), style = Pila.figure, color = if (top) c.energy else c.ink)
            }
        }
    }
    if (x.decades.size >= 3) Decades(x.decades, x.estimated)
    if (list.size > 1) Panel {
        Title("Le tue ricariche", "Toccane una per vedere i suoi tempi")
        Gap(6.dp)
        list.take(8).forEach { r ->
            val on = r === x
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { pick = r.session.start }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Dot(if (on) c.energy else c.raised)
                Column(Modifier.weight(1f)) {
                    Text("Da ${r.total.from} a ${r.total.to}%", style = Pila.body, color = c.ink)
                    Text(Fmt.dayTime(r.session.start), style = Pila.small, color = c.muted)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Fmt.duration(r.total.ms), style = Pila.strong, color = c.ink)
                    Text("${Fmt.dec(r.total.perMinute)}% al minuto", style = Pila.small, color = c.muted)
                }
            }
        }
    }
}

@Composable
private fun SpeedCheck(phone: PhoneSpec, s: UiState, live: Sample, x: ChargeSession?) {
    val c = Pila.colors
    val check = s.check
    val peak = when {
        x == null -> 0.0
        check?.sensorOk == false -> check.peakW
        s.charging -> max(x.maxW, live.watts)
        else -> x.maxW
    }
    val judged = if (x != null) ChargeAdvisor.judge(phone, peak, x.fromLevel, x.maxTemp, x.plugged, s.offeredW, s.charging) else null
    // Prima di dire che il caricatore è lento, i watt devono aver superato il controllo.
    val r = if (judged?.fit == Fit.BELOW && check?.ready != true) FitReport(
        Fit.CANT_TELL, "Sto verificando i watt",
        if (s.charging) "Tra ${LevelCheck.NEEDED - (check?.points ?: 0)} punti di ricarica saprò se vai alla velocità giusta"
        else "L'ultima ricarica era troppo corta per giudicare la velocità",
    ) else judged
    Panel {
        if (r != null) {
            val (icon, tint) = when (r.fit) {
                Fit.FULL, Fit.CHARGER_OK -> Icons.Rounded.CheckCircle to c.energy
                Fit.BELOW -> Icons.Rounded.Speed to c.high
                Fit.CANT_TELL, Fit.WIRELESS -> Icons.Rounded.Info to c.muted
            }
            IconLine(icon, tint, r.title, r.detail, style = Pila.title)
            if (r.fit == Fit.FULL || r.fit == Fit.CHARGER_OK || check?.ready != true) return@Panel
            Gap(12.dp)
        } else Title("Per caricarlo al massimo")
        val adv = ChargeAdvisor.advice(phone)
        Need("Caricatore", adv.charger)
        Need("Cavo", adv.cable)
        adv.note?.let {
            Text(it, Modifier.padding(top = 10.dp), style = Pila.small, color = c.muted)
        }
    }
}

/** Il confronto tra i watt del telefono e quelli che spiegano la salita della percentuale. */
@Composable
private fun LevelRow(k: LevelCheck?) = when {
    k == null || !k.ready -> Fact("Controllo dei watt", "Tra ${LevelCheck.NEEDED - (k?.points ?: 0)} punti", "Confronto con la salita del livello")
    k.sensorOk == true -> Fact("Watt verificati", "${Fmt.watts(k.levelW)} W", "Media dalla salita del livello; il telefono dice ${Fmt.watts(k.sensorW)} W")
    else -> Fact("Watt stimati dal livello", "${Fmt.watts(k.levelW)} W", "In media. Il telefono dichiara ${Fmt.watts(k.sensorW)} W, che non torna")
}

@Composable
private fun Need(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, Modifier.width(104.dp), style = Pila.body, color = Pila.colors.muted)
        Text(value, Modifier.weight(1f), style = Pila.strong, color = Pila.colors.ink)
    }
}

/** Minuti per ogni decina: barra corta, ricarica veloce. */
@Composable
private fun Decades(list: List<ChargeStep>, estimated: Boolean) {
    val c = Pila.colors
    val slowest = list.maxOf { it.ms }
    val best = list.minBy { it.ms }
    Panel {
        Title("Ogni 10%", if (estimated) "Tempo e watt entrati in batteria, calcolati da quanto è salita" else "Tempo e watt medi entrati in batteria")
        Gap(8.dp)
        list.forEach { d ->
            val top = d === best
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${d.from}-${d.to}%", Modifier.width(80.dp), style = Pila.body, color = c.ink)
                Box(Modifier.weight(1f)) { Meter(d.ms.toFloat() / slowest, if (top) c.energy else c.muted) }
                Text(
                    Fmt.duration(d.ms), Modifier.width(68.dp), style = Pila.strong, color = if (top) c.energy else c.ink, maxLines = 1,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                )
                if (list.any { it.watts != null }) Text(
                    d.watts?.let { "${it.roundToInt()} W" } ?: "", Modifier.width(56.dp), style = Pila.body, color = c.muted, maxLines = 1,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun PowerChart(title: String, x: ChargeSession) {
    if (x.points.size < 3) return
    val step = if (x.maxW > 40) 20.0 else if (x.maxW > 10) 10.0 else 4.0
    Panel {
        Title(title)
        TimeChart(
            x.points.map { Point(it.first, it.second) }, x.points.first().first, x.points.last().first, max(step, ceil(x.maxW / step) * step), " W",
            { "${Fmt.time(it.ts)}: ${Fmt.watts(it.y)} W" }, "Picco di ${Fmt.watts(x.maxW)} W", "Grafico della potenza di ricarica",
        )
    }
}

private fun plug(p: Int) = when (p) { 1 -> "Presa"; 2 -> "USB"; 4 -> "Wireless"; 8 -> "Dock"; else -> "Altro" }

// -------------------------------------------------------------- Salute

@Composable
fun HealthScreen(s: UiState) {
    val c = Pila.colors
    val h = s.health ?: return
    val f = s.facts
    Panel {
        val p = h.percent
        if (p == null) {
            Title(
                if (h.rejected > 0) "Letture poco affidabili" else "Salute non ancora misurata",
                if (h.rejected > 0) "Nelle ultime ricariche i dati del telefono si contraddicevano, quindi Pila non dà un numero. Controlla capacità e celle nelle impostazioni."
                else if (h.designMah == null) "Il telefono non dichiara la capacità di fabbrica. Inseriscila nelle impostazioni."
                else "Fai una ricarica di almeno 25 punti percentuali: Pila misurerà quanta energia entra davvero.",
            )
        } else {
            val (word, color) = when {
                p >= 90 -> "Eccellente" to c.energy
                p >= 80 -> "Buona" to c.energy
                p >= 70 -> "Usurata" to c.high
                else -> "Da sostituire" to c.severe
            }
            Text(word, style = Pila.title, color = c.ink)
            Text("$p%", style = Pila.big, color = c.ink)
            Gap(6.dp)
            Meter(p / 100f, color, 10.dp)
            val full = h.fullMah
            val design = h.designMah
            if (full != null && design != null) Text(
                "Oggi contiene ${Fmt.int(full)} mAh dei ${Fmt.int(design)} di fabbrica" +
                    if (p < 100) ": ha perso il ${100 - p}%" else "",
                Modifier.padding(top = 12.dp), style = Pila.body, color = c.ink,
            )
            Text(
                when (h.confidence) {
                    Confidence.OFFICIAL -> "Valore comunicato da Android."
                    Confidence.GOOD -> "Stima solida: misurata su ${h.measures} ricariche."
                    else -> "Stima preliminare, da una sola ricarica. Diventa solida dalla seconda di almeno 25 punti."
                },
                Modifier.padding(top = 4.dp), style = Pila.small, color = c.muted,
            )
        }
    }
    if (s.intake.size >= 3 && h.designMah != null) Panel {
        val whole = h.designMah / 10
        Title("Quanta carica entra", "mAh e watt ogni 10%, nelle tue ricariche. Da nuova ne entrerebbero ${Fmt.int(whole)}")
        Gap(8.dp)
        s.intake.forEach { x ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${x.from}-${x.to}%", Modifier.width(80.dp), style = Pila.body, color = c.ink)
                Box(Modifier.weight(1f)) { Meter((x.mah / whole).toFloat(), c.energy) }
                val end = androidx.compose.ui.text.style.TextAlign.End
                Text("${Fmt.int(x.mah)} mAh", Modifier.width(86.dp), style = Pila.strong, color = c.ink, maxLines = 1, textAlign = end)
                Text("${x.watts.roundToInt()} W", Modifier.width(50.dp), style = Pila.body, color = c.muted, maxLines = 1, textAlign = end)
            }
        }
        val sum = s.intake.sumOf { it.mah }
        val points = s.intake.sumOf { it.to - it.from }
        Text("In tutto ${Fmt.int(sum)} mAh per il $points%: al 100% sarebbero circa ${Fmt.int(sum / points * 100)}", Modifier.padding(top = 10.dp), style = Pila.small, color = c.muted)
    }
    val trend = s.capacityTrend
    if (trend.size >= 3 && h.designMah != null) Panel {
        Title("Capacità nel tempo", "Una misura per ogni ricarica lunga")
        Gap(8.dp)
        trend.takeLast(4).asReversed().forEach { (ts, mah) ->
            Fact(Fmt.dayTime(ts).substringBefore(','), "${Fmt.int(mah)} mAh")
        }
    }
    Panel {
        Fact("Cicli di ricarica", f?.cycles?.toString() ?: "Non dichiarati", "Dato fornito dal telefono")
        s.live?.let {
            Fact("Temperatura", "${Fmt.dec(it.temp / 10.0)} °C", tempWord(it.temp))
        }
        condition(f?.condition)?.let { Fact("Diagnosi del sistema", it) }
    }
    s.habits?.takeIf { it.days >= 2 }?.let { x ->
        Panel {
            Title("Cosa la usura", "Negli ultimi ${x.days} giorni")
            Gap(6.dp)
            Fact("Sopra i 40 °C", Fmt.duration(x.hotMs), "Il calore è il primo nemico")
            Fact("Al 100% e ancora in carica", Fmt.duration(x.fullPluggedMs), "Meglio staccare prima, o fermarsi all'80%")
            Fact("Scesa sotto il 15%", if (x.deepDischarges == 1) "1 volta" else "${x.deepDischarges} volte", "Ricarica prima quando puoi")
        }
    }
}

private fun tempWord(t: Int) = when {
    t < 100 -> "Fredda: rende meno del solito"
    t < 370 -> "Nella norma"
    t < 420 -> "Tiepida"
    else -> "Troppo calda"
}

private fun condition(h: Int?) = when (h) {
    2 -> "Buona"; 3 -> "Surriscaldata"; 4 -> "Guasta"; 5 -> "Sovratensione"; 6 -> "Errore"; 7 -> "Fredda"; else -> null
}
