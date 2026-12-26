package app.pila

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.pila.core.Liquid
import app.pila.ui.Pila
import app.pila.ui.Vessel
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
            PilaTheme(dark) { Shell(s, tab, settings, {}, {}, Actions()) { SettingsScreen(s, Prefs(RuntimeEnvironment.getApplication()), Actions(), {}, { "" }, {}) } }
        }
        rule.mainClock.advanceTimeBy(600)
        val dir = File("build/screens").apply { mkdirs() }
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bmp)) }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun state(bad: Boolean, charging: Boolean): UiState {
        val off = if (bad) 4.1 else 0.6
        val f = Fake(now - 24 * h, 62.0).run(180, 12.0, true).run(60, 1.0, false)
            .run(30, 126.0, false, plugged = 1, temp = 345, watts = { l -> 26.0 - (l - 25) * .09 })
        f.run(420, off, false, awake = if (bad) .68 else .08).run(50, 11.0, true).run(150, off, false).run(75, 9.0, true)
            .run(120, off, false).run(45, 14.0, true).run(100, off, false).run(30, 10.0, true)
        while (f.ts < now - (if (charging) 15 * 60_000 else 0)) f.run(10, off, false)
        if (charging) f.run(15, 128.0, true, plugged = 1, temp = 352, watts = { l -> 24.6 - (l % 7) * .2 })
        f.add(true, plugged = if (charging) 1 else 0, w = if (charging) 23.8 else 1.9)
        val all = f.out
        val r = Analyzer.lastDischarge(all)!!
        val s = Analyzer.slice(all, r.first, r.last)
        val d = Analyzer.drain(s, 4700.0)
        val apps = listOf(
            AppDrain("a", "Instagram", 78 * 60_000, 15.2), AppDrain("b", "Chrome", 65 * 60_000, 9.4), AppDrain("c", "Google Maps", 24 * 60_000, 7.1),
            AppDrain("d", "WhatsApp", 38 * 60_000, 4.2), AppDrain("e", "Spotify", 9 * 60_000, 1.1),
        )
        val bg = listOf(BackgroundUse("s", "Spotify", 210_000_000, offMs = 6 * h, pct = 22.8, rate = 3.8, restRate = 1.1), BackgroundUse("m", "Google Maps", 12_000_000, offMs = h, pct = 2.9, rate = 2.9, restRate = 1.9))
            .let { if (charging) it.mapIndexed { i, b -> b.copy(mah = 412.0 / (i + 1), pct = 8.8 / (i + 1), wakeMs = 3 * h / (i * 3 + 1)) } else it }
        val report = DrainReport(d, Analyzer.verdict(d, null, apps, bg), apps, bg)
        val days = Analyzer.screenByDay(emptyList(), now, 7).mapIndexed { i, x -> x.copy(ms = (longArrayOf(212, 185, 301, 240, 158, 275, 200)[i]) * 60_000) }
        val trend = listOf(4710.0, 4702.0, 4690.0, 4699.0).mapIndexed { i, m -> now - (20 - i * 5) * 24 * h to m }
        return UiState(
            now, all.last(), if (charging) 24 * 60_000 else null, null, Access(true, true, charging), Period.SINCE_CHARGE, report, report,
            d.mixedRate, d.onRate, d.offRate, all, Analyzer.screenByHour(Analyzer.screenSpans(all), now - 24 * h, now), Analyzer.sessions(all).asReversed(), null, days,
            Analyzer.health(if (bad) listOf(CapacityMeasure(0, 50, 1488.0, 2100.0)) else trend.map { CapacityMeasure(it.first, 50, it.second / 2, it.second / 2) }, 5000.0, null), trend, BatteryFacts(5000.0, if (bad) 5 else 312, null, 2, if (bad) null else PhoneSpec("Galaxy S24 Ultra", 45, Protocol.PPS)),
            Habits(2 * h, 9 * h, 4, 21), Analyzer.decades(LevelCheck.lastCharge(all)), Analyzer.sessions(all).last(),
        ).copy(check = LevelCheck.of(LevelCheck.lastCharge(all), 4700.0))
    }

    @Test fun ora() = shot("1-ora", state(false, false), Tab.NOW)
    @Test fun oraChiaro() = shot("1-ora-chiaro", state(false, false), Tab.NOW, dark = false)
    @Test fun oraCarica() = shot("1-ora-carica", state(true, true), Tab.NOW)
    @Test fun consumi() = shot("2-consumi", state(true, false), Tab.DRAIN)
    @Test fun consumiChiaro() = shot("2-consumi-chiaro", state(true, true), Tab.DRAIN, dark = false)
    @Test fun ricarica() = shot("3-ricarica", state(false, true), Tab.CHARGE)
    @Test fun ricaricaFerma() = shot("3-ricarica-ferma", state(false, false), Tab.CHARGE, dark = false)
    @Test fun ricaricaIgnota() = shot("3-ricarica-ignota", state(true, true), Tab.CHARGE)
    @Test fun ricaricaStimata() = shot("3-ricarica-stimata", state(false, true).let { s ->
        s.copy(live = s.live!!.copy(currentMa = 900), check = s.check!!.copy(currentRatio = .1, sensorW = 3.6, recentW = 58.0, peakW = 64.0, levelW = 55.0), facts = s.facts!!.copy(phone = Phones.find("OPPO", listOf("CPH2307"))))
    }, Tab.CHARGE)
    @Test fun ricaricaInizio() = shot("3-ricarica-inizio", state(false, true).let { it.copy(check = it.check!!.copy(points = 3)) }, Tab.CHARGE)
    @Test fun salute() = shot("4-salute", state(false, false), Tab.HEALTH)
    @Test fun saluteDubbia() = shot("4-salute-dubbia", state(true, false).copy(capacityTrend = emptyList()), Tab.HEALTH)
    @Test fun impostazioni() = shot("5-impostazioni", state(false, false), Tab.NOW, settings = true)

    private fun first(): UiState {
        val s = Fake(now, 15.0).add(true, w = 0.0).out
        val d = Analyzer.drain(s, null)
        val r = DrainReport(d, Analyzer.verdict(d, null, emptyList(), emptyList()), emptyList(), emptyList())
        return UiState(now, s.last(), access = Access(false, false, false), current = r, selected = r, timeline = s, health = Analyzer.health(emptyList(), 5000.0, null))
    }
    /** Appena staccato dal caricatore: ritmo alto, ma troppo presto per giudicare. */
    @Test fun consumiPresto() {
        val all = Fake(now - 39 * 60_000, 91.0).run(4, 40.0, true).run(35, 7.8, false).add(true).out
        val d = Analyzer.drain(all, 4700.0)
        val r = DrainReport(d, Analyzer.verdict(d, null, emptyList(), emptyList()), emptyList(), emptyList())
        shot("2-consumi-presto", first().copy(live = all.last(), access = Access(true, true, false), current = r, selected = r, timeline = all), Tab.DRAIN)
    }
    /** Il liquido fermo a vari angoli e, nelle ultime due, nel pieno del rimbalzo. */
    @Test fun liquido() {
        rule.mainClock.autoAdvance = false
        val poses = listOf(0.0 to 8f, 30.0 to 8f, 90.0 to 8f, 180.0 to 8f, 90.0 to .25f, 90.0 to .5f).map { (deg, sec) ->
            Liquid().apply {
                val r = Math.toRadians(deg)
                feel((9.81 * Math.sin(r)).toFloat(), (9.81 * Math.cos(r)).toFloat())
                repeat((sec * 60).toInt()) { step(1 / 60f) }
            }
        }
        rule.setContent {
            PilaTheme(true) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    poses.forEach { l ->
                        Vessel(47, false, Modifier.height(270.dp), l) {
                            Text("A batteria", style = Pila.strong, color = Color.White)
                            Spacer(Modifier.weight(1f))
                            Text("47%", style = Pila.hero, color = Color.White)
                            Text("Dura ancora circa 5h 10m", style = Pila.body, color = Color.White)
                        }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(32)
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bmp)) }
        File("build/screens").apply { mkdirs() }.resolve("6-liquido.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun primoAvvio() = shot("0-primo-avvio", first(), Tab.NOW)
    @Test fun primoAvvioConsumi() = shot("0-primo-avvio-consumi", first(), Tab.DRAIN)
    @Test fun primoAvvioRicarica() = shot("0-primo-avvio-ricarica", first(), Tab.CHARGE)
    @Test fun primoAvvioSalute() = shot("0-primo-avvio-salute", first(), Tab.HEALTH)
    @Test fun vuoto() = shot("0-vuoto", UiState(now), Tab.NOW)
}
