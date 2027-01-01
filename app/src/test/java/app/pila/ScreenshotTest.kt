package app.pila

import androidx.compose.foundation.layout.height
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.pila.core.*
import app.pila.data.BatteryFacts
import app.pila.data.Prefs
import app.pila.ui.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Calendar

/** Disegna ogni schermata con dati finti: verifica che nessuno stato vada in errore e salva le immagini in build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "it-w400dp-h1800dp-xhdpi")
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = Calendar.getInstance().apply { set(2026, 11, 20, 18, 40, 0) }.timeInMillis
    private val h = 3_600_000L

    private fun shot(name: String, s: UiState, tab: Tab, dark: Boolean = true, settings: Boolean = false) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PilaTheme(dark) { Shell(s, tab, settings, {}, {}, Actions()) { SettingsScreen(s, Prefs(RuntimeEnvironment.getApplication()), Actions(), {}, { "dati\nscariche" }, {}) } }
        }
        save(name)
    }

    private fun save(name: String) {
        rule.mainClock.advanceTimeBy(5000)
        val dir = File("build/screens").apply { mkdirs() }
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bmp)) }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Fuori casa dalle 9 alle 17, con un'ora di segnale scarso. */
    private fun net(x: Sample) = ((now - x.ts) / 600_000.0).let { t -> x.copy(net = if (t in 10.0..58.0) 2 else 1, signal = if (t in 30.0..38.0) 1 else 3, saver = x.onBattery && x.level <= 30) }

    private fun state(bad: Boolean, charging: Boolean): UiState {
        val off = if (bad) 4.1 else 0.6
        val f = Fake(now - 24 * h, 62.0).run(180, 12.0, true).run(60, 1.0, false)
            .run(30, 126.0, false, plugged = 1, temp = 345, watts = { l -> 26.0 - (l - 25) * .09 })
        f.run(420, off, false, awake = if (bad) .68 else .08).run(50, 11.0, true).run(150, off, false).run(75, 9.0, true)
            .run(120, off, false).run(45, 14.0, true).run(100, off, false).run(30, 10.0, true)
        while (f.ts < now - (if (charging) 15 * 60_000 else 0)) f.run(10, off, false)
        if (charging) f.run(15, 128.0, true, plugged = 1, temp = 352, watts = { l -> 24.6 - (l % 7) * .2 })
        f.add(true, plugged = if (charging) 1 else 0, w = if (charging) 23.8 else 1.9)
        val all = f.out.map(::net)
        val r = Analyzer.lastDischarge(all)!!
        val s = Analyzer.slice(all, r.first, r.last)
        val d = Analyzer.drain(s, 4700.0)
        val apps = listOf(
            AppDrain("a", "Instagram", 78 * 60_000, 15.2), AppDrain("b", "Chrome", 65 * 60_000, 9.4), AppDrain("c", "Google Maps", 24 * 60_000, 7.1),
            AppDrain("d", "WhatsApp", 38 * 60_000, 4.2), AppDrain("e", "Spotify", 9 * 60_000, 1.1),
        )
        val energy = if (charging) listOf(AppEnergy("s", "Spotify", 412.0, 3 * h, 8.8, 40 * 60_000, 2.0), AppEnergy("m", "Google Maps", 206.0, 45 * 60_000, 4.4, 24 * 60_000, 7.1)) else null
        val report = DrainReport(d, Analyzer.verdict(d, null), apps, energy)
        val rests = listOf(Rest(now - 19 * h, now - 14 * h, 4 * h + 12 * 60_000, 31 * 60_000, 2.6))
        val days = Analyzer.screenByDay(emptyList(), now, 7).mapIndexed { i, x -> x.copy(ms = (longArrayOf(212, 185, 301, 240, 158, 275, 200)[i]) * 60_000) }
            .map { x ->
                val m = 60_000L; val a = x.dayStart
                val sp = listOf(7 * h + 10 * m..7 * h + 45 * m, 8 * h + 30 * m..8 * h + 42 * m, 13 * h..13 * h + 50 * m, 13 * h + 58 * m..14 * h + 20 * m).map { a + it.first..a + it.last }
                x.copy(spans = sp, apps = listOf("a" to 85 * m, "b" to x.ms - 107 * m, "c" to 12 * m, "d" to 7 * m, "e" to 3 * m), times = mapOf("a" to listOf(sp[0], sp[2]), "d" to listOf(sp[3].first..sp[3].first + 7 * m)), idle = listOf(a + 10 * h..a + 11 * h + 22 * m), idlePct = 1.4, longest = listOf(LitStretch(sp[0], "a", 9.8), LitStretch(sp[2], "c", 0.9), LitStretch(sp[3], null, null)))
            }
        val trend = listOf(4710.0, 4702.0, 4690.0, 4699.0).mapIndexed { i, m -> now - (20 - i * 5) * 24 * h to m }
        return UiState(
            now, all.last(), if (charging) 24 * 60_000 else null, Access(true, true, charging), Period.SINCE_CHARGE, report, report,
            d.mixedRate, d.onRate, d.offRate, all, Analyzer.stretches(all, rests, 4700.0), rests, Analyzer.sessions(all).asReversed(), null, days,
            Analyzer.health(if (bad) listOf(CapacityMeasure(0, 50, 1488.0, 2100.0)) else trend.map { CapacityMeasure(it.first, 50, it.second / 2, it.second / 2) }, 5000.0, null), BatteryFacts(5000.0, null),
            span = 21, charges = Analyzer.charges(all, 4700.0),
        ).copy(unplugged = d, half = (now - 12 * h).let { f -> Curve(f, 0, Analyzer.slice(all, f), Analyzer.stretches(Analyzer.slice(all, f), emptyList(), 4700.0), emptyList()) }, names = mapOf("a" to "Instagram", "b" to "Chrome", "c" to "Google Maps", "d" to "WhatsApp"), situations = listOf(
            Situation(Place.ALL, 60 * h, 780.0, 300 * h, 420.0), Situation(Place.WIFI, 40 * h, 440.0, 220 * h, 198.0), Situation(Place.MOBILE, 20 * h, 340.0, 80 * h, 222.0),
            Situation(Place.OFFLINE, 0, 0.0, 0, 0.0), Situation(Place.GOOD, 14 * h, 210.0, 60 * h, 108.0), Situation(Place.WEAK, 23 * h / 4, 125.0, 16 * h, 100.0), Situation(Place.NONE, h / 4, 5.0, 4 * h, 14.0),
        ), check = LevelCheck.of(LevelCheck.lastCharge(all), 4700.0))
    }

    private fun hid(h: Hidden) = state(false, false).copy(hidden = h)
    @Test fun nascosto() {
        shot("2-nascosto", hid(Hidden(4.7, Level.SEVERE, listOf(Suspect("l", "Levetta", 7 * h, 4.9, 1.2, 9 * h)), emptyList(), false)), Tab.DRAIN)
        assertTop("Un'app consuma a schermo spento", "Consumo medio all'ora")
    }
    @Test fun nascostoOra() = shot("1-ora-nascosto", hid(Hidden(4.7, Level.SEVERE, listOf(Suspect("l", "Levetta", 7 * h, 4.9, 1.2, 9 * h)), emptyList(), false)), Tab.NOW)
    @Test fun nascostoForse() = shot("2-nascosto-forse", hid(Hidden(4.7, Level.SEVERE, emptyList(), listOf(Suspect("l", "Levetta", 6 * h), Suspect("m", "MacroDroid", 4 * h)), false)), Tab.DRAIN, dark = false)
    @Test fun nascostoNo() {
        shot("2-nascosto-no", hid(Hidden(1.1, Level.NORMAL, emptyList(), emptyList(), false)), Tab.DRAIN)
        assertTop("Mentre usi le app", "Nessuna app consuma di nascosto")
    }
    /** [first] sta più in alto di [then]. */
    private fun assertTop(first: String, then: String) {
        fun top(t: String) = rule.onNodeWithText(t).fetchSemanticsNode().positionInRoot.y
        org.junit.Assert.assertTrue(top(first) < top(then))
    }

    @Test fun ora() = shot("1-ora", state(false, false), Tab.NOW)
    @Test fun oraCaricaDecimali() = shot("1-ora-decimali", state(false, true).let { it.copy(rising = LiveLevel(it.live!!.level, it.live!!.level + .42, 1.23, System.currentTimeMillis() + 3_600_000)) }, Tab.NOW)
    @Test fun oraTratto() {
        val s = state(false, false)
        rule.mainClock.autoAdvance = false
        for (u in listOf(Use.ON, Use.OFF)) assert(s.stretches.any { it.use == u })
        rule.setContent {
            PilaTheme(true) {
                androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                    for (p in listOf(s.stretches.filter { it.use == Use.ON }.maxBy { it.pct }, s.stretches.maxBy { it.dozeMs }))
                        Panel { Title("Ultime 24 ore"); DayChart(s.timeline, s.stretches, s.rests, now - 24 * h, now, p.start) }
                }
            }
        }
        save("1-ora-tratto")
    }

    @Test @Config(qualifiers = "it-w400dp-h1100dp-xhdpi")
    fun `un tratto toccato racconta cosa e successo`() {
        val s = state(false, false)
        val x = s.stretches.maxBy { it.dozeMs }.copy(pct = 25.0)
        val story = Story("Consumo vero", "Il telefono ha lavorato a schermo spento: la corrente uscita spiega il calo.", listOf(
            Triple("Potenza media", "3,1 W", null), Triple("Temperatura", "da 29,0 a 36,4 °C", null), Triple("Processore sveglio", "54 min su 56 min", null),
            Triple("Ultima app aperta", "Chrome", "Alle 04:31"), Triple("Attive in background", "2 app", "Spotify 56 min, MacroDroid 56 min"),
            Triple("Traffico di rete", "1,2 GB", "Dalle 03:00 alle 07:00: Google Foto 1,1 GB, Chrome 60,0 MB"),
        ), "registro")
        rule.mainClock.autoAdvance = false
        rule.setContent { PilaTheme(true) { Panel { Title("Dal 100%, lun 28 dic, 23:59"); DayChart(s.timeline, s.stretches.map { if (it.start == x.start) x else it }, s.rests, now - 24 * h, now, x.start) { story } } } }
        save("1-ora-successo")
        rule.onNodeWithText("Copia", substring = true).assertDoesNotExist() // si copia da un punto solo, nelle impostazioni
    }

    @Test fun `toccare la curva sceglie il periodo`() {
        val s = state(false, false)
        rule.setContent { PilaTheme(true) { Panel { DayChart(s.timeline, s.stretches, s.rests, now - 24 * h, now) } } }
        val chart = rule.onNodeWithContentDescription("Livello della batteria", substring = true)
        fun at(ts: Long, act: TouchInjectionScope.(Offset) -> Unit) = chart.performTouchInput {
            val left = 36.dp.toPx()
            act(Offset(left + (ts - (now - 24 * h)) / (24f * h) * (width - left), height * .5f))
        }
        val doze = s.stretches.maxBy { it.dozeMs }
        at((doze.start + doze.end) / 2) { click(it) }
        rule.onNodeWithText("${Fmt.time(doze.start)} - ${Fmt.time(doze.end)}").assertExists()
        rule.onNodeWithText("in doze", substring = true).assertExists()
        // trascinando si passa agli altri periodi, un secondo tocco deseleziona
        val use = s.stretches.first { it.use == Use.ON }
        at((use.start + use.end) / 2) { down(it + Offset(200f, 0f)); moveTo(it + Offset(100f, 0f)); moveTo(it); up() }
        rule.onNodeWithText("${Fmt.time(use.start)} - ${Fmt.time(use.end)}").assertExists()
        at((use.start + use.end) / 2) { click(it) }
        rule.onNodeWithText("Tocca un tratto della curva").assertExists()
    }
    /** Tanti risvegli brevi: qui doze e schermo spento si devono distinguere anche quando un tratto scelto attenua il resto. */
    @Test fun pomeriggioSpezzato() {
        val f = Fake(now - 8 * h, 90.0); val rests = ArrayList<Rest>()
        for (k in 0 until 9) {
            val a = f.ts; f.run(25 + k % 3 * 6, 4.0, false); rests += Rest(a, f.ts, f.ts - a, 0, 1.5)
            f.run(6 + k % 2 * 8, 5.0, false)
            if (k % 3 == 1) f.run(12, 14.0, true)
        }
        f.run(60, 20.0, true).add(true)
        f.out.replaceAll { x -> val k = (x.ts - f.out.first().ts) / 60_000; x.copy(net = if (k < 100) 3 else if (k in 200..290) 2 else 1, signal = if (k in 225..229 || k in 250..262) 1 else 3, saver = k > 420) }
        val st = Analyzer.stretches(f.out, rests, 4700.0)
        rule.mainClock.autoAdvance = false
        rule.setContent { PilaTheme(true) { androidx.compose.foundation.layout.Column { for (p in listOf(null, st.last { it.use == Use.ON && it.end < f.ts }.start)) Panel { DayChart(f.out, st, rests, f.out.first().ts, f.ts, p) } } } }
        save("1-ora-spezzato")
    }

    /** Storico appena azzerato: due ore e mezza di letture devono riempire tutto il grafico, non un angolo. */
    @Test fun `con poche letture la curva riempie il grafico`() {
        val s = state(false, false)
        val f = Fake(now - 140 * 60_000L, 48.0)
        f.run(25, 16.0, true).run(30, 4.0, false).run(20, 17.0, true).run(65, 4.0, false).add(false)
        val rests = listOf(Rest(now - 60 * 60_000L, now - 20 * 60_000L, 40 * 60_000L, 0, 1.5))
        shot("1-ora-poche", s.copy(timeline = f.out.map(::net), stretches = Analyzer.stretches(f.out, rests, 4700.0), rests = rests, sinceFull = null, half = null), Tab.NOW)
        rule.onNodeWithText("Ultime 24 ore").assertDoesNotExist()
        rule.onNodeWithText("Da ${Fmt.dayTime(f.out.first().ts).lowercase()}").assertExists()
        val use = Analyzer.stretches(f.out, rests, 4700.0).first { it.use == Use.ON }
        rule.mainClock.autoAdvance = true
        // Il primo tratto sta a sinistra: prima era schiacciato a destra.
        rule.onNodeWithContentDescription("Livello della batteria", substring = true).performTouchInput { click(Offset(36.dp.toPx() + (width - 36.dp.toPx()) * .08f, height * .5f)) }
        rule.onNodeWithText("${Fmt.time(use.start)} - ${Fmt.time(use.end)}").assertExists()
    }

    @Test fun `due dita ingrandiscono la curva`() {
        val s = state(false, false)
        rule.setContent { PilaTheme(true) { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) { Panel { DayChart(s.timeline, s.stretches, s.rests, now - 24 * h, now) } } } }
        val chart = rule.onNodeWithContentDescription("Livello della batteria", substring = true)
        chart.performTouchInput { val m = Offset(width * .6f, height * .5f); pinch(m - Offset(40f, 0f), m - Offset(200f, 0f), m + Offset(40f, 0f), m + Offset(200f, 0f)) }
        rule.waitForIdle()
        fun shown() = rule.onNodeWithText("Ingrandito", substring = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text
        val first = shown()
        rule.onNodeWithText("Tocca un tratto della curva").assertExists() // le due dita non scelgono niente
        save("1-ora-zoom")
        // un dito sposta la parte ingrandita, un tocco sceglie il tratto
        chart.performTouchInput { down(Offset(width * .4f, height * .5f)); moveBy(Offset(60f, 0f)); moveBy(Offset(100f, 0f)); up() }
        rule.waitForIdle()
        org.junit.Assert.assertNotEquals(first, shown())
        rule.onNodeWithText("Tocca un tratto della curva").assertExists()
        chart.performTouchInput { click(Offset(width * .6f, height * .5f)) }
        rule.onNodeWithText("Tocca un tratto della curva").assertDoesNotExist()
        rule.onNodeWithText("Vedi tutto").performClick()
        rule.onNodeWithText("Ingrandito", substring = true).assertDoesNotExist()
    }
    @Test fun `ingrandendo si toccano anche i tratti brevi di schermo spento`() {
        val f = Fake(now - 24 * h, 95.0).run(21 * 60, 1.0, false)
        for (k in 0 until 6) f.run(20, 14.0, true).run(6, 2.0, false)
        f.run(24, 1.0, false).add(false)
        val whole = Analyzer.stretches(f.out, emptyList(), 4700.0)
        val fine = Analyzer.stretches(f.out, emptyList(), 4700.0, 0)
        assert(whole.size == 3 && fine.size == 13) { "${whole.size} ${fine.size}" }
        rule.setContent { PilaTheme(true) { Panel { DayChart(f.out, whole, emptyList(), now - 24 * h, now, fullMah = 4700.0) { Story("Il telefono era in uso", "${it.start}", emptyList(), "") } } } }
        val chart = rule.onNodeWithContentDescription("Livello della batteria", substring = true)
        fun Stretch.label() = "${Fmt.time(start)} - ${Fmt.time(end)}"
        // Da lontano il pomeriggio è un periodo solo.
        chart.performTouchInput { val l = 36.dp.toPx(); click(Offset(l + (width - l) * 22.2f / 24, height * .4f)) }
        rule.onNodeWithText(whole[1].label()).assertExists()
        repeat(2) { chart.performTouchInput { val m = Offset(width * .93f, height * .4f); pinch(m - Offset(20f, 0f), m - Offset(150f, 0f), m + Offset(10f, 0f), m + Offset(45f, 0f)) }; rule.waitForIdle() }
        val (a, z) = rule.onNodeWithText("Ingrandito", substring = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].first().text.removePrefix("Ingrandito: ").split(" - ").map { t ->
            val (hh, mm) = t.takeLast(5).split(":").map(String::toInt); Analyzer.midnight(now) + hh * h + mm * 60_000L
        }
        val seen = fine.filter { it.start > a + 60_000 && it.end < z - 60_000 }
        assert(seen.any { it.use == Use.OFF } && seen.any { it.use == Use.ON }) { "$a $z" }
        for (x in listOf(seen.first { it.use == Use.OFF }, seen.first { it.use == Use.ON })) {
            chart.performTouchInput { val l = 36.dp.toPx(); click(Offset(l + (width - l) * ((x.start + x.end) / 2 - a).toFloat() / (z - a), height * .4f)) }
            rule.onNodeWithText(x.label()).assertExists()
            rule.onNodeWithText("${x.start}").assertExists()
            save("1-ora-zoom-" + x.use)
        }
    }

    @Test fun ricaricaInCorso() {
        val f = Fake(now - 32 * 60_000L, 24.0).run(14, 130.0, false, plugged = 1).run(18, 70.0, false, plugged = 1).add(false, plugged = 1, w = 12.0)
        val k = Analyzer.charges(f.out, 4700.0)
        shot("3-ricarica-in-corso", state(false, true).copy(now = f.ts, live = f.out.last(), sessions = Analyzer.sessions(f.out), charges = k), Tab.CHARGE)
        rule.onNodeWithText("In corso").assertExists()
    }

    @Test fun `il grafico parte dall'ultima carica e passa a 24 e 12 ore`() {
        val s = state(false, false)
        val f = Fake(now - 53 * h, 97.0)
        for (k in 0 until 6) f.run(60, 9.0, true).run(if (k == 2) 40 else 400, .7, false).run(if (k == 2) 20 else 45, 6.0, true)
        while (f.ts < now) f.run(10, .5, false)
        f.add(false)
        val rests = listOf(Rest(now - 51 * h, now - 46 * h, 5 * h, 0, 3.0))
        shot("1-ora-dalla-carica", s.copy(sinceFull = Curve(f.out.first().ts, 97, f.out.map(::net), Analyzer.stretches(f.out, rests, 4700.0), rests)), Tab.NOW)
        rule.onNodeWithText("Dal 97%, ven 18 dic, 13:40").assertExists()
        rule.mainClock.autoAdvance = true // a batteria l'onda si ferma da sola
        for (k in listOf("24 ore", "12 ore")) {
            rule.onNodeWithText(k).performClick()
            rule.mainClock.advanceTimeBy(500)
            rule.onNodeWithText("Ultime $k").assertExists()
        }
        save("1-ora-12")
        rule.onNodeWithText("Ultima ricarica").performClick()
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithContentDescription("Livello della batteria", substring = true).performTouchInput { click(Offset(width * .22f, height * .5f)) }
        rule.mainClock.advanceTimeBy(500)
        save("1-ora-dalla-carica")
    }
    /** Spotify segnata come normale: il giudizio cambia, il numero vero resta scritto. */
    @Test fun consumiNormale() {
        val s = state(true, false)
        val r = s.selected!!
        val judged = r.stats.copy(offMs = r.stats.offMs / 2, offPct = r.stats.offPct * .2)
        shot("2-consumi-normale", s.copy(normal = listOf(NormalApp("s", "Spotify")), selected = r.copy(verdict = Analyzer.verdict(judged, null), judged = judged, spared = emptyList<String>() to listOf("Spotify"))), Tab.DRAIN)
    }
    @Test fun oraChiaro() = shot("1-ora-chiaro", state(false, false), Tab.NOW, dark = false)
    @Test fun oraCarica() = shot("1-ora-carica", state(true, true), Tab.NOW)
    @Test fun consumi() = shot("2-consumi", state(true, false), Tab.DRAIN)

    @Test @Config(qualifiers = "it-w400dp-h3600dp-xhdpi")
    fun oreDiSchermo() {
        shot("2-consumi-schermo", state(true, false), Tab.DRAIN)
        rule.onNodeWithText("13:00 - 13:50").assertDoesNotExist() // chiusi finché non si toccano
        rule.onNodeWithText("Totale").assertDoesNotExist()
        rule.mainClock.autoAdvance = true // ogni tocco ha effetto prima del successivo
        rule.onNodeWithText("I tratti più lunghi").performClick()
        rule.onNodeWithText("App per app").performClick()
        rule.onNodeWithText("Totale").assertExists()
        rule.onNodeWithText("13:00 - 13:50").assertExists() // solo tra i tratti più lunghi
        rule.onAllNodesWithText("Instagram").onFirst().performClick() // in "Ore di schermo", prima dell'elenco delle app
        rule.onNodeWithText("Altre 2 app").performClick()
        rule.onNodeWithText("13:00:00 - 13:50:00").assertExists()
        save("2-consumi-app")
    }
    /** Più scariche nello stesso periodo: niente percentuali oltre il 100. */
    @Test fun consumiGiorno() {
        val s = state(true, false); val r = s.selected!!
        shot("2-consumi-24", s.copy(period = Period.DAY, selected = r.copy(stats = r.stats.copy(onPct = 90.0, offPct = 52.0), spared = listOf("MacroDroid", "TikTok", "WhatsApp") to emptyList())), Tab.DRAIN)
        rule.onNodeWithText("142", substring = true).assertDoesNotExist()
        rule.onNodeWithText("In media 7,3% all'ora", substring = true).assertExists()
    }
    /** Il giudizio compare solo sulla settimana. */
    @Test fun consumiSettimana() {
        shot("2-consumi-7", state(true, false).copy(period = Period.WEEK), Tab.DRAIN)
        rule.onNodeWithText("Consumo normale").assertExists()
        rule.onNodeWithText("Perché").assertDoesNotExist()
    }
    @Test fun `conti di Android in arrivo`() {
        val s = state(false, false)
        shot("2-consumi-app-attesa", s.copy(selected = s.selected!!.copy(waiting = true)), Tab.DRAIN)
        rule.onNodeWithText("Android sta preparando", substring = true).assertExists(); rule.onNodeWithText("Mentre usi le app").assertDoesNotExist()
    }
    /** Con i conti di Android resta un elenco solo, e il sistema sta in una riga. */
    @Test fun `un elenco solo di app`() {
        val s = state(false, false)
        fun u(pkg: String, name: String, mah: Double, min: Int, on: Double, bg: Double) = AppEnergy(pkg, name, mah, 12 * 60_000, mah / 43.05, min * 60_000L, on, bg)
        val l = listOf(u("t", "TikTok", 142.0, 45, 9.4, 8.0), u("w", "WhatsApp", 282.0, 33, 5.8, 96.0), u("c", "Claude", 99.0, 35, 5.9, 4.0), u("i", "Intesa Sanpaolo", 185.0, 8, 2.1, 131.0).copy(cause = "il GPS"), u("m", "MacroDroid", 40.0, 0, 0.0, 40.0), u("", "Sistema Android", 200.0, 0, 0.0, 0.0), u("", "Kernel di Android", 159.0, 0, 0.0, 0.0))
        shot("2-consumi-app-android", s.copy(selected = s.selected!!.copy(energy = l, energyPct = 45.6)), Tab.DRAIN)
        rule.mainClock.autoAdvance = true
        for (t in listOf("Mentre usi le app", "escluso", "Kernel di Android", "In background")) rule.onNodeWithText(t, substring = true).assertDoesNotExist()
        rule.onNodeWithText("Tutto il resto").assertExists()
        rule.onNodeWithText("Solo in background").assertExists()
        rule.onNodeWithText("5,1%").assertExists() // 2,1 sullo schermo e 3,0 in background
        rule.onNodeWithText("Intesa Sanpaolo").performScrollTo().performClick()
        rule.onNodeWithText("A schermo acceso").assertExists(); rule.onNodeWithText("2,1%").assertExists(); rule.onNodeWithText("3,0%").assertExists()
        rule.onNodeWithText("Tutto il resto").performScrollTo(); save("2-consumi-app-dettaglio")
        assertTop("Ore di schermo", "Consumo delle app")
    }
    @Test fun consumiChiaro() = shot("2-consumi-chiaro", state(true, true), Tab.DRAIN, dark = false)
    @Test fun ricarica() = shot("3-ricarica", state(false, true), Tab.CHARGE)
    @Test fun ricaricaFerma() = shot("3-ricarica-ferma", state(false, false), Tab.CHARGE, dark = false)
    @Test fun ricaricaIgnota() = shot("3-ricarica-ignota", state(true, true), Tab.CHARGE)
    @Test fun ricaricaTempi() {
        val f = Fake(now - 30 * h, 18.0).run(20, 150.0, false, plugged = 1).run(16, 60.0, false, plugged = 1)
        f.run(1200, 2.4, false)
        f.level = 45.0
        f.run(14, 150.0, false, plugged = 1, watts = { 27.0 }).run(25, 48.0, false, plugged = 1, watts = { 9.0 }).run(40, 3.0, true).add(true)
        shot("3-ricarica-tempi", state(false, false).copy(live = f.out.last(), charges = Analyzer.charges(f.out, 4700.0)), Tab.CHARGE)
        rule.onNodeWithText("Ultima ricarica", substring = true).assertExists()
        rule.onNodeWithText("Le tue ricariche").assertDoesNotExist()
    }
    @Test fun ricaricaStimata() = shot("3-ricarica-stimata", state(false, true).let { s ->
        s.copy(live = s.live!!.copy(currentMa = 900), check = s.check!!.copy(currentRatio = .1, sensorW = 3.6, recentW = 58.0, levelW = 55.0), facts = s.facts!!.copy(phone = Phones.find("OPPO", listOf("CPH2307"))))
    }, Tab.CHARGE)
    @Test fun ricaricaInAuto() = shot("3-ricarica-auto", state(false, true).copy(msToFull = null, stalled = true, car = true), Tab.CHARGE)
    @Test fun oraInAuto() = shot("1-ora-auto", state(false, true).copy(msToFull = null, stalled = true, car = true), Tab.NOW)
    @Test fun ricaricaInizio() = shot("3-ricarica-inizio", state(false, true).let { it.copy(check = it.check!!.copy(points = 3)) }, Tab.CHARGE)
    @Test fun impostazioni() = shot("5-impostazioni", state(false, false).copy(normal = listOf(NormalApp("s", "Spotify"))), Tab.NOW, settings = true)
    @Test fun `un solo pulsante copia tutto`() {
        shot("5-impostazioni-copia", state(false, false).let { it.copy(access = it.access.copy(precise = true)) }, Tab.NOW, settings = true)
        rule.onAllNodesWithText("Copia", substring = true).filter(hasClickAction()).assertCountEquals(1)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Copia tutto").performScrollTo().performClick()
        rule.onNodeWithText("Copiato").assertExists()
        val clip = rule.activity.getSystemService(android.content.ClipboardManager::class.java).primaryClip
        org.junit.Assert.assertEquals("dati\nscariche", clip?.getItemAt(0)?.text.toString())
    }
    @Test fun iconaHome() {
        File("build/screens").mkdirs()
        for ((l, on) in listOf(100 to false, 74 to false, 42 to true, 12 to false, 5 to false, 100 to true)) {
            val w = app.pila.service.IconWidget.cell(RuntimeEnvironment.getApplication(), l, on)
            File("build/screens", "6-home-$l${if (on) "-carica" else ""}.png").outputStream().use { w.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val b = app.pila.service.IconWidget.draw(RuntimeEnvironment.getApplication(), l, on)
            File("build/screens", "6-icona-$l${if (on) "-carica" else ""}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    @Test fun impostazioniPrimaStima() {
        shot("5-impostazioni-prima", state(false, false).let { it.copy(health = it.health!!.copy(percent = 90, fullMah = 4337.0, designMah = 4800.0, confidence = app.pila.core.Confidence.PRELIMINARY, measures = 1)) }, Tab.NOW, settings = true)
        rule.onNodeWithText("circa 90%").assertExists()
    }
    @Test fun impostazioniUsurata() = shot("5-impostazioni-usurata", state(false, false).let { it.copy(health = it.health!!.copy(percent = 64, fullMah = 3065.0, designMah = 4800.0)) }, Tab.NOW, dark = false, settings = true)

    private fun first(): UiState {
        val s = Fake(now, 15.0).add(true, w = 0.0).out
        val d = Analyzer.drain(s, null)
        val r = DrainReport(d, Analyzer.verdict(d, null), emptyList())
        return UiState(now, s.last(), access = Access(false, false, false), current = r, selected = r, timeline = s, health = Analyzer.health(emptyList(), 5000.0, null))
    }
    /** Appena staccato dal caricatore: ritmo alto, ma troppo presto per giudicare. */
    @Test fun consumiPresto() {
        val all = Fake(now - 39 * 60_000, 91.0).run(4, 40.0, true).run(35, 7.8, false).add(true).out
        val d = Analyzer.drain(all, 4700.0)
        val r = DrainReport(d, Analyzer.verdict(d, null), emptyList())
        shot("2-consumi-presto", first().copy(live = all.last(), access = Access(true, true, false), current = r, selected = r, timeline = all), Tab.DRAIN)
    }
    @Test fun primoAvvio() = shot("0-primo-avvio", first(), Tab.NOW)
    @Test fun primoAvvioConsumi() = shot("0-primo-avvio-consumi", first(), Tab.DRAIN)
    @Test fun primoAvvioRicarica() = shot("0-primo-avvio-ricarica", first(), Tab.CHARGE)
    private val used = (0..13).map { i ->
        val a = Analyzer.midnight(now, i)
        app.pila.core.UseChunk(a, if (i == 0) now else Analyzer.midnight(now, i - 1), mapOf("a" to (95 - i * 3) * 60_000L, "b" to (40 + i) * 60_000L, "c" to 22 * 60_000L, "d" to (61 + i * 4) * 60_000L, "e" to 12 * 60_000L, "casa" to 30 * 60_000L, "f" to 20_000L))
    }.reversed()
    private fun usedState() = state(false, false).let { it.copy(uses = listOf(app.pila.core.UseChunk(used[0].start - 300 * 24 * 3_600_000L, used[0].start, mapOf("a" to 500 * 3_600_000L, "d" to 210 * 3_600_000L, "g" to 33 * 3_600_000L))) + used, home = "casa",
        useNames = it.names + mapOf("e" to "Spotify", "casa" to "Launcher di sistema", "f" to "Orologio", "g" to "Un'app disinstallata")) }

    @Config(qualifiers = "it-w400dp-h2200dp-xhdpi")
    @Test fun piuUsate() {
        shot("7-usate", usedState(), Tab.DRAIN)
        for ((n, t) in listOf("settimana-prima" to "Periodo prima", "mese" to "Mese", "sempre" to "Sempre", "tutte" to "Tutte le app")) {
            (if (n == "settimana-prima") rule.onNodeWithContentDescription(t) else rule.onNodeWithText(t)).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            rule.mainClock.advanceTimeBy(1000)
            save("7-usate-$n")
        }
        rule.onNodeWithText("Un'app disinstallata").assertExists()
    }

    @Test fun vuoto() = shot("0-vuoto", UiState(now), Tab.NOW)
}
