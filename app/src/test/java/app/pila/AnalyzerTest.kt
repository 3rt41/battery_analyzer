package app.pila

import app.pila.core.AppDrain
import app.pila.core.Sample
import app.pila.core.Suspect
import app.pila.core.DayScreen
import app.pila.core.DozeMark
import app.pila.core.ChargeForecast
import app.pila.core.Episode
import app.pila.core.EventLog
import app.pila.core.UseEvent
import app.pila.core.Slips
import app.pila.core.Smooth
import app.pila.core.Intake
import app.pila.core.Place
import app.pila.core.Net
import app.pila.core.LiveLevel
import app.pila.core.Use
import app.pila.core.Rest
import app.pila.core.Busy
import app.pila.core.Analyzer
import app.pila.core.AppEnergy
import app.pila.core.CapacityMeasure
import app.pila.core.CellScale
import app.pila.core.Cells
import app.pila.core.Confidence
import app.pila.core.DrainStats
import app.pila.core.History
import app.pila.core.Level
import app.pila.core.LevelCheck
import app.pila.core.Phones
import app.pila.core.Span
import app.pila.core.Verdict
import app.pila.data.BatteryStatsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class AnalyzerTest {
    private val t0 = 1_760_000_000_000L
    private val h = 3_600_000L

    @Test fun `separa schermo acceso e spento`() {
        val f = Fake(t0).run(120, 10.0, true).run(600, 0.5, false).add(true)
        val d = Analyzer.drain(f.out, 4700.0)
        assertEquals(2 * h, d.onMs); assertEquals(10 * h, d.offMs)
        assertEquals(20.0, d.onPct, .1); assertEquals(5.0, d.offPct, .1)
        assertEquals(10.0, d.onRate!!, .1); assertEquals(0.5, d.offRate!!, .05)
    }

    @Test fun `senza contatore di carica usa il livello`() {
        val f = Fake(t0).run(120, 10.0, true).add(true)
        assertEquals(20.0, Analyzer.drain(f.out.map { it.copy(chargeUah = 0) }, 4700.0).onPct, 1.0)
        // contatore fermo: non credibile
        assertEquals(20.0, Analyzer.drain(f.out.map { it.copy(chargeUah = 3_000_000) }, 4700.0).onPct, 1.0)
        assertEquals(20.0, Analyzer.drain(f.out, null).onPct, 1.0)
    }

    @Test fun `ignora ricarica, buchi e riavvii`() {
        val f = Fake(t0, 50.0).run(60, 30.0, true, plugged = 1).run(60, 10.0, true)
        val n = f.out.size
        f.level = 20.0; f.ts += 5 * h; f.add(true, gap = true)
        val d = Analyzer.drain(f.out, 4700.0)
        assertEquals(10.0, d.onPct, .4)
        val rebooted = f.out.toMutableList().also { it[n] = it[n].copy(gap = false, elapsed = 1000) }
        assertEquals(10.0, Analyzer.drain(rebooted, 4700.0).onPct, .4)
    }

    @Test fun `ultima scarica in corso, conclusa e senza dati`() {
        val f = Fake(t0, 50.0).run(60, 30.0, true, plugged = 1)
        val unplug = f.ts
        f.run(120, 10.0, true)
        assertEquals(unplug..f.out.last().ts, Analyzer.lastDischarge(f.out))
        val plug = f.ts
        f.run(30, 30.0, true, plugged = 1)
        assertEquals(unplug..plug, Analyzer.lastDischarge(f.out))
        // staccato 3 minuti e riattaccato: conta ancora la scarica vera
        f.run(3, 10.0, true).run(10, 30.0, true, plugged = 1)
        assertEquals(unplug..plug, Analyzer.lastDischarge(f.out))
        assertNull(Analyzer.lastDischarge(emptyList()))
        assertNull(Analyzer.lastDischarge(Fake(t0, 20.0).run(5, 30.0, true, plugged = 1).out))
    }

    @Test fun `un collegamento breve non azzera la scarica`() {
        val f = Fake(t0, 50.0).run(60, 50.0, true, plugged = 1)
        val unplug = f.ts
        f.run(300, 10.0, true).run(4, 30.0, true, plugged = 1).run(8, 10.0, true).add(true)
        val r = Analyzer.lastDischarge(f.out)!!
        assertEquals(unplug, r.first); assertEquals(f.ts, r.last)
        assertEquals(308 * 60_000L, Analyzer.drain(Analyzer.slice(f.out, r.first, r.last), 4700.0).onMs)
        // una ricarica vera invece sì
        f.run(20, 30.0, true, plugged = 1)
        val again = f.ts
        f.run(8, 10.0, true)
        assertEquals(again, Analyzer.lastDischarge(f.out)!!.first)
    }

    @Test fun `attribuisce il consumo all'app in primo piano`() {
        val f = Fake(t0).run(60, 6.0, true).run(60, 24.0, true).add(false)
        val a = Analyzer.apps(f.out, listOf(Span("lettura", t0, t0 + h), Span("gioco", t0 + h, t0 + 2 * h)), 4700.0) { it }
        assertEquals(listOf("gioco", "lettura"), a.map { it.pkg })
        assertEquals(24.0, a[0].pct, .1); assertEquals(6.0, a[1].rate!!, .1)
    }

    @Test fun `riconosce un consumo anomalo a riposo`() {
        val s = Fake(t0).run(30, 7.0, true).run(480, 4.6, false, awake = .7).add(true).out
        val v = Analyzer.verdict(Analyzer.drain(s, 4700.0), null, History(offDays = 3))
        assertEquals(Level.SEVERE, v.overall); assertEquals(Level.LOW, v.on)
    }

    @Test fun `mezz'ora a schermo spento non basta per dire eccessivo`() {
        fun v(minutes: Int, rate: Double) = Fake(t0, 91.0).run(4, 40.0, true).run(minutes, rate, false).add(true).out
            .let { Analyzer.drain(it, 4700.0) }.let { it to Analyzer.verdict(it, null) }
        v(35, 7.8).let { (d, x) -> assertEquals(7.8, d.offRate!!, .3); assertEquals(Level.UNKNOWN, x.overall); assertTrue(!Analyzer.standbyAnomaly(d)) }
        v(125, 7.8).let { (d, x) -> assertEquals(Level.SEVERE, x.off); assertEquals(Level.HIGH, x.overall); assertTrue(Analyzer.standbyAnomaly(d)) }
        v(180, 2.0).let { (_, x) -> assertEquals(Level.NORMAL, x.overall) }
        // 3%/h: alto; di giorno non disturba, per una notte intera sì
        v(180, 3.0).let { (d, x) -> assertEquals(Level.HIGH, x.off); assertTrue(!Analyzer.standbyAnomaly(d)) }
        v(420, 3.0).let { (d, _) -> assertTrue(Analyzer.standbyAnomaly(d)) }
    }

    @Test fun `severo solo se si ripete da giorni`() {
        // [bad] giorni finali a 5%/h di notte, gli altri a 0,7
        fun days(bad: Int): Verdict {
            val f = Fake(t0)
            repeat(7) { k ->
                f.level = 100.0
                f.run(120, 10.0, true).run(600, if (k >= 7 - bad) 5.0 else 0.7, false).run(720, 10.0, false, plugged = 1)
            }
            f.level = 100.0
            val end = f.ts
            return Analyzer.verdict(Analyzer.drain(Analyzer.slice(f.out, end - 86_400_000L), 4700.0), null, Analyzer.history(f.out, end, 4700.0))
        }
        days(1).let { assertEquals(Level.SEVERE, it.off); assertEquals(Level.HIGH, it.overall) }
        days(4).let { assertEquals(Level.SEVERE, it.overall) }
        assertEquals(Level.NORMAL, days(0).overall)
    }

    @Test fun `consumo medio per rete e segnale`() {
        val f = Fake(t0)
        fun add(m: Int, rate: Double, on: Boolean, net: Int, bars: Int) { val n = f.out.size; f.run(m, rate, on, signal = bars); for (i in n until f.out.size) f.out[i] = f.out[i].copy(net = net) }
        add(60, 10.0, true, Net.WIFI, 3); add(240, 1.0, false, Net.WIFI, 3); add(60, 15.0, true, Net.MOBILE, 3)
        add(180, 3.0, false, Net.MOBILE, 1); add(20, 6.0, true, Net.OFFLINE, 0)
        add(60, 9.0, true, Net.WIFI, 0); add(20, 4.0, true, Net.OFFLINE, -1); f.add(false)
        val by = Analyzer.situations(f.out, 4700.0).associateBy { it.place }
        assertEquals(9.5, by[Place.WIFI]!!.onRate!!, .2); assertEquals(1.0, by[Place.WIFI]!!.offRate!!, .1)
        assertEquals(17.0 / (80 / 60.0), by[Place.MOBILE]!!.onRate!!, .3); assertEquals(3.0, by[Place.WEAK]!!.offRate!!, .1)
        // il segnale conta solo con i dati mobili: né quello buono né quello assente in Wi-Fi entrano
        assertEquals(15.0, by[Place.GOOD]!!.onRate!!, .3); assertEquals(20 * 60_000.0, by[Place.NONE]!!.onMs.toDouble(), 90_000.0)
        // venti minuti senza rete non bastano per una media
        assertEquals(null, by[Place.OFFLINE]!!.onRate); assertTrue(by[Place.OFFLINE]!!.onMs > 0)
        assertEquals("Con dati mobili, a schermo spento, consumi 3,0 volte tanto che con il Wi-Fi", app.pila.ui.contrast(by))
        assertEquals(null, app.pila.ui.contrast(by.filterKeys { it == Place.WIFI }))
    }

    @Test fun `i watt dal livello tornano con l'energia della batteria`() {
        // i tempi letti su un Find X5 vero: 30-40% in 3 min ... 90-100% in 20
        val f = Fake(t0, 30.0, 4800.0)
        for (m in listOf(3, 3, 4, 7, 7, 12, 20)) f.run(m, 600.0 / m, false, plugged = 1, watts = { 3.0 })
        val c = Analyzer.charges(f.add(false).out, 4800.0).single()
        assertTrue(c.estimated)
        val wh = c.decades.sumOf { it.watts!! * it.ms } / h
        assertTrue(c.decades.size >= 6); assertEquals(c.decades.size * .1 * 4.8 * 4.07, wh, .3)
    }

    @Test fun `una corrente già smentita non vale all'inizio della ricarica dopo`() {
        val old = Fake(t0, 30.0).run(40, 90.0, false, plugged = 1, watts = { 4.0 }).run(300, 5.0, false)
        old.level = 30.0
        val s = old.run(5, 90.0, false, plugged = 1, watts = { 4.0 }).add(false, plugged = 1, w = 4.0).out
        val check = LevelCheck.of(LevelCheck.lastCharge(s), 4700.0)!!
        assertTrue(!check.ready)
        val ui = app.pila.ui.UiState(s.last().ts, s.last(), check = check, charges = Analyzer.charges(s, 4700.0))
        assertEquals(check.recentW, ui.chargeW, 1e-9); assertTrue(ui.chargeW > 12)
        assertEquals(4.0, ui.copy(charges = emptyList()).chargeW, .1)
    }

    @Test fun `dall'ultima carica ad almeno il 95`() {
        val f = Fake(t0, 60.0).run(60, 40.0, false, plugged = 1) // arriva al 99
        val off = f.ts
        f.run(600, 5.0, false).run(30, 60.0, false, plugged = 1) // fino all'80: non conta
        f.run(60, 5.0, false)
        assertEquals(off, Analyzer.sinceFull(f.out)!!.ts)
        // adesso ricarica fino a 100 e il cavo si muove: resta la scarica di prima finché non si stacca davvero
        f.run(60, 60.0, false, plugged = 1).run(2, 1.0, false).run(5, 5.0, false, plugged = 1)
        assertEquals(off, Analyzer.sinceFull(f.out)!!.ts)
        val now = f.ts
        assertEquals(now, Analyzer.sinceFull(f.run(3, 5.0, true).out)!!.ts)
        assertEquals(null, Analyzer.sinceFull(Fake(t0, 40.0).run(30, 60.0, false, plugged = 1).run(60, 5.0, false).out))
    }

    @Test fun `perdonare un'app non peggiora il giudizio`() {
        val s = Fake(t0).run(60, 10.0, true).run(60, 25.0, true).run(180, 5.0, false).run(300, 1.0, false).add(false).out
        val light = t0..t0 + h; val heavy = t0 + h..t0 + 2 * h; val music = t0 + 2 * h..t0 + 5 * h
        assertEquals(Busy(), Analyzer.lenient(s, 4700.0, Busy(on = listOf(light))))
        assertEquals(Busy(listOf(heavy), listOf(music)), Analyzer.lenient(s, 4700.0, Busy(listOf(heavy), listOf(music))))
        // sempre attiva: non può cancellare tutto lo schermo spento
        val service = mapOf("auto" to listOf(t0..t0 + 10 * h), "music" to listOf(music))
        assertEquals(setOf("auto"), Analyzer.alwaysOn(s, service))
    }

    @Test fun `la percentuale con i decimali segue la carica vera`() {
        // corrente dichiarata dimezzata: si calibra sugli scatti già visti
        for (k in listOf(1.0, .5, 0.0)) {
            val f = Fake(t0, 40.4).run(30, 1.0, false)
            val a = f.out.size
            f.run(20, 72.0, false, plugged = 1, watts = { 13.0 * k })
            for (n in a + 6 until f.out.size) {
                val v = LiveLevel.of(f.out.take(n + 1), 4700.0)!!
                val real = f.out[n].chargeUah / 47_000.0
                assertEquals("k=$k", real, v.percent, .9); assertEquals(f.out[n].level, v.percent.toInt()); assertEquals(1.2, v.perMinute, .35)
                // tra una lettura e l'altra sale, ma non supera lo scatto
                assertTrue(v.at(v.at + 10_000) >= v.percent); assertEquals(v.level + .99, v.at(v.at + 3_600_000), 1e-9)
            }
        }
        assertEquals(67.42, LiveLevel(67, 67.10, 1.2, t0).after(67.42, t0), 1e-9)
        assertEquals(67.70, LiveLevel(67, 67.10, 1.2, t0).after(67.42, t0 + 30_000), 1e-9)
        val f = Fake(t0, 40.4).run(3, 72.0, false, plugged = 1)
        assertEquals(42, LiveLevel.of(f.out, 4700.0)!!.level)
        assertEquals(100.0, LiveLevel.of(Fake(t0, 100.0).run(5, 5.0, true, plugged = 1).out, 4700.0)!!.at(t0 + 9_000_000), 1e-9)
    }

    @Test fun `i decimali ci sono anche a batteria`() {
        // appena staccata dalla carica, poi uso e riposo; con e senza contatore
        for (counter in listOf(true, false)) {
            val f = Fake(t0, 40.4).run(20, 18.0, false, plugged = 1)
            val a = f.out.size
            f.run(60, 18.0, true).run(60, 1.0, false).run(30, 18.0, true)
            val s = if (counter) f.out.toList() else f.out.map { it.copy(chargeUah = 0) }
            var before = 100.0
            for (n in a until s.size) {
                val v = LiveLevel.of(s.take(n + 1), 4700.0)!!
                assertEquals("$counter $n", f.out[n].chargeUah / 47_000.0, v.percent, .4) // una lettura al minuto: lo scatto si vede fino a 0,3 punti dopo
                assertEquals(s[n].level, v.percent.toInt()); assertTrue(v.percent <= before + .1); before = v.percent
                assertTrue(v.perMinute < 0); assertTrue(v.after(v.percent, v.at + 5_000) <= v.percent)
                assertEquals(v.level.toDouble(), v.at(v.at + 36_000_000), 1e-9)
            }
        }
        // attaccata all'auto ma ferma: resta un numero, e non sale
        val still = Fake(t0, 62.5).run(60, 0.0, true, plugged = 2, watts = { 0.0 }).out
        assertEquals(62.5, LiveLevel.of(still, 4700.0)!!.percent, .01)
        assertEquals(1, listOfNotNull(LiveLevel.of(still.take(1).map { it.copy(chargeUah = 0) }, null)).size)
    }

    @Test fun `quanto costa ogni periodo della curva`() {
        val m = 60_000L
        // due usi separati da una pausa di 5 minuti sono uno solo; poi notte, uso breve, ricarica
        val s = Fake(t0, 80.0).run(30, 12.0, true).run(5, 1.0, false).run(20, 12.0, true).run(300, 0.6, false).run(10, 12.0, true).run(30, 60.0, false, plugged = 1).add(false).out
        val rest = Rest(t0 + 100 * m, t0 + 300 * m, 180 * m, 10 * m, 2.0)
        val r = Analyzer.stretches(s, listOf(rest), 4700.0)
        assertEquals(listOf(Use.ON, Use.OFF, Use.ON, Use.CHARGE), r.map { it.use })
        assertEquals(50 * m, r[0].onMs); assertEquals(55 * m, r[0].end - r[0].start); assertEquals(10.1, r[0].pct, .1)
        assertEquals(3.0, r[1].pct, .1); assertEquals(190 * m, r[1].dozeMs)
        assertEquals(2.0, r[2].pct, .1); assertEquals(30.0, r[3].pct, 1.0)
        for (i in 1 until r.size) assertEquals(r[i - 1].end, r[i].start)
    }

    @Test fun `le app normali restano fuori dal giudizio, il resto no`() {
        val music = t0..t0 + 3 * h
        fun judged(rest: Double): Verdict {
            val s = Fake(t0).run(180, 5.0, false).run(300, rest, false).add(false).out
            val d = Analyzer.drain(s, 4700.0, Busy(off = listOf(music, t0 + h..t0 + 2 * h)))
            assertEquals(5 * h, d.offMs); assertEquals(rest, d.offRate!!, .1)
            // a schermo acceso la stessa app non toglie nulla
            assertEquals(8 * h, Analyzer.drain(s, 4700.0, Busy(on = listOf(music))).offMs)
            return Analyzer.verdict(d, null, Analyzer.history(s, s.last().ts, 4700.0, Busy(off = listOf(music))))
        }
        assertEquals(Level.LOW, judged(0.8).off); assertEquals(Level.SEVERE, judged(4.5).off)
    }

    @Test fun `il silenzio a schermo acceso non conta come schermo`() {
        val f = Fake(t0).run(10, 10.0, true)
        f.ts += 2 * h; f.add(true).run(5, 10.0, true)
        assertTrue(Analyzer.drain(f.out, null).onMs > 2 * h)
        val fixed = repair(f.out)
        assertTrue(Analyzer.drain(fixed, null).onMs < 20 * 60_000)
        assertTrue(Analyzer.drain(fixed, null).offMs > 2 * h - 60_000)
        val normal = Fake(t0).run(60, 10.0, true).run(60, 1.0, false).out
        assertEquals(normal, repair(normal))
    }

    @Test fun `contatore gonfiato, vale la percentuale`() {
        val s = Fake(t0).run(240, 5.0, false).add(true).out.map { it.copy(chargeUah = it.chargeUah * 3 / 2) }
        assertEquals(5.0, Analyzer.drain(s, 4700.0).offRate!!, .3)
    }

    @Test fun `consumo normale`() {
        val s = Fake(t0).run(180, 11.0, true).run(480, 0.7, false).add(true).out
        val v = Analyzer.verdict(Analyzer.drain(s, 4700.0), null)
        assertEquals(Level.NORMAL, v.overall)
    }

    @Test fun `segnala lo scostamento dalla media personale`() {
        val base = Analyzer.drain(Fake(t0).run(600, 6.0, true).out, 4700.0)
        val now = Analyzer.drain(Fake(t0).run(120, 12.0, true).out, 4700.0)
        val v = Analyzer.verdict(now, base)
        assertEquals(Level.HIGH, v.on); assertEquals(Level.NORMAL, v.overall)
    }

    @Test fun `pochi dati, nessun giudizio`() {
        val v = Analyzer.verdict(Analyzer.drain(Fake(t0).run(4, 40.0, true).out, 4700.0), null)
        assertEquals(Level.UNKNOWN, v.overall)
        assertEquals(Level.UNKNOWN, Analyzer.verdict(Analyzer.drain(emptyList(), null), null).overall)
    }

    @Test fun `ricarica, watt e capacita`() {
        val f = Fake(t0, 20.0).run(5, 5.0, true).run(60, 60.0, false, plugged = 1, watts = { 18.0 }).run(5, 5.0, true)
        val c = Analyzer.sessions(f.out).single()
        assertEquals(18.0, c.maxW, .1); assertEquals(h, c.durationMs)
        assertEquals(4700.0, c.addedMah / c.gained * 100, 90.0)
    }

    @Test fun `la capacita non e falsata dal tratto al 100`() {
        val f = Fake(t0, 40.0).run(60, 60.0, false, plugged = 1)
        val last = f.out.last()
        repeat(60) { k -> f.out += last.copy(ts = f.ts + k * 60_000, elapsed = last.elapsed + (k + 1) * 60_000, level = 100, chargeUah = 4_700_000L + k * 5000) }
        assertEquals(4700.0, Analyzer.sessions(f.out).single().let { it.addedMah / it.gained * 100 }, 60.0)
    }

    private fun m(counter: Double, current: Double = counter, points: Int = 50) =
        CapacityMeasure(0, points, counter * points / 100, current * points / 100)

    @Test fun `salute solo da misure concordi`() {
        fun h(vararg x: CapacityMeasure) = Analyzer.health(x.toList(), 4800.0, null)
        h(m(4200.0)).let { assertEquals(88, it.percent); assertEquals(Confidence.PRELIMINARY, it.confidence) }
        h(m(4200.0), m(4300.0, 4100.0)).let { assertEquals(88, it.percent); assertEquals(Confidence.GOOD, it.confidence) }
        h(m(4200.0, 0.0)).let { assertEquals(88, it.percent) }
        // contatore e corrente in disaccordo, o valore impossibile: nessun numero
        h(m(2976.0, 4200.0)).let { assertNull(it.percent); assertEquals(0, it.measures) }
        assertNull(h(m(5900.0)).percent); assertNull(h().percent)
        assertEquals(93, Analyzer.health(emptyList(), 4800.0, 93).percent)
        assertNull(Analyzer.health(listOf(m(4200.0)), null, null).percent)
    }

    @Test fun `celle in serie, dal grezzo al totale`() {
        // Find X5: il telefono vede 2400 mAh e la tensione di una cella
        val raw = Fake(t0, 20.0, 2100.0).run(60, 60.0, true, plugged = 1, watts = { 30.0 }).out
        val c = Analyzer.sessions(raw.map(CellScale(2, 2)::apply)).single()
        assertEquals(60.0, c.maxW, .2)
        assertEquals(4200.0, c.addedMah / c.gained * 100, 100.0)
        // tensione dell'intero pacco: i watt sono già giusti e non raddoppiano
        val pack = raw.first().copy(currentMa = 7000, mv = 8600)
        assertEquals(pack.watts, CellScale(2, 2).apply(pack).watts, .1)
        assertEquals(14000, CellScale(2, 2).apply(pack).currentMa)
        assertEquals(raw.first(), CellScale().apply(raw.first()))
    }

    private fun check(s: List<app.pila.core.Sample>, k: CellScale = CellScale()) =
        LevelCheck.of(LevelCheck.lastCharge(s.map(k::apply)), 4800.0)

    /** Ricarica vera a 3 punti al minuto, circa 33 W; [share] è la quota dichiarata dal telefono. */
    private fun fast(share: Double, minutes: Int = 15) = Fake(t0, 20.0, 4800.0).run(5, 5.0, true)
        .also { it.level = 20.0 }.run(minutes, 180.0, false, plugged = 1, watts = { l -> 1.8 * 4800 / 1000 * (3.7 + l.toInt() * .006) * share }).out

    @Test fun `scopre da solo i watt dimezzati`() {
        val c = check(fast(.5))!!
        assertTrue(c.ready); assertEquals(33.5, c.levelW, 1.5); assertEquals(.5, c.currentRatio!!, .03); assertEquals(false, c.sensorOk)
        assertEquals(2, Cells.factor(c.currentRatio, 1))
        val fixed = check(fast(.5), CellScale(2, 1))!!
        assertEquals(true, fixed.sensorOk); assertEquals(fixed.levelW, fixed.sensorW, 1.5)
    }

    @Test fun `smette di raddoppiare se il telefono dichiara gia il totale`() {
        val c = check(fast(1.0), CellScale(2, 1))!!
        assertEquals(false, c.sensorOk); assertEquals(1, Cells.factor(c.currentRatio!! / 2, 2))
        assertEquals(true, check(fast(1.0))!!.sensorOk)
    }

    @Test fun `corrente assurda, valgono i watt del livello`() {
        val c = check(fast(.1))!!
        assertEquals(1, Cells.factor(c.currentRatio, 1)); assertEquals(2, Cells.factor(c.currentRatio, 2))
        assertEquals(false, c.sensorOk); assertEquals(33.5, c.recentW, 2.0)
        assertEquals(false, check(fast(1.0).map { it.copy(currentMa = 0) })!!.sensorOk)
    }

    @Test fun `con pochi punti non decide`() {
        assertNull(check(fast(.5, 3))!!.sensorOk)
        assertNull(check(Fake(t0).run(30, 10.0, true).out))
        assertEquals(2, Cells.factor(null, 2)); assertEquals(2, Cells.factor(.63, 2)); assertEquals(1, Cells.factor(.63, 1))
    }

    @Test fun `tempi di ricarica a 20, 50, 80 e 100`() {
        // 3 punti al minuto fino al 50, poi 2, poi 1
        val f = Fake(t0, 14.0).run(12, 180.0, false, plugged = 1).run(15, 120.0, false, plugged = 1).run(40, 60.0, false, plugged = 1).run(5, 5.0, true)
        val c = Analyzer.charges(f.out, 4700.0).single()
        assertEquals(listOf(14 to 20, 20 to 50, 50 to 80, 80 to 100), c.steps.map { it.from to it.to })
        listOf(2.0, 10.0, 15.0, 20.0).zip(c.steps) { m, s -> assertEquals(m, s.ms / 60_000.0, 1.0) }
        // i 20 minuti attaccato al 100% non contano
        assertEquals(47.0, c.total.ms / 60_000.0, 1.0)
        assertEquals((20..90 step 10).toList(), c.decades.map { it.from })
    }

    @Test fun `periodi di doze con le pause di manutenzione`() {
        val m = 60_000L
        val s = Fake(t0, 80.0).run(10, 10.0, true).run(400, 0.6, false).run(10, 10.0, true).run(60, 0.6, false).run(30, 60.0, false, plugged = 1).out
        val marks = listOf(
            DozeMark(t0, 0, true), DozeMark(t0 + 15 * m, 1), DozeMark(t0 + 60 * m, 2), DozeMark(t0 + 200 * m, 0), DozeMark(t0 + 205 * m, 2),
            // il secondo riposo non viene mai chiuso: lo ferma il caricatore
            DozeMark(t0 + 410 * m, 0), DozeMark(t0 + 440 * m, 1),
        )
        val spans = Analyzer.doze(marks, s, s.last().ts)
        val r = Analyzer.rests(spans, s, t0, s.last().ts, 4700.0)
        assertEquals(2, r.size)
        assertEquals(t0 + 440 * m, r[0].start); assertEquals(t0 + 480 * m, r[0].end); assertEquals(0L, r[0].deepMs)
        assertEquals(t0 + 15 * m, r[1].start); assertEquals(t0 + 410 * m, r[1].end)
        assertEquals(45 * m, r[1].lightMs); assertEquals(345 * m, r[1].deepMs)
        assertEquals(3.9, r[1].pct, .2)
        // tagliato sul periodo scelto
        assertEquals(t0 + 300 * m, Analyzer.rests(spans, s, t0 + 300 * m, t0 + 420 * m, 4700.0).single().start)
    }

    @Test fun `il doze non si estende dove Pila non guardava`() {
        val m = 60_000L
        val f = Fake(t0, 80.0).run(30, 0.6, false)
        f.ts += 300 * m; f.add(false, gap = true)
        val spans = Analyzer.doze(listOf(DozeMark(t0 + 5 * m, 2), DozeMark(f.ts, 2, true)), f.out, f.ts + 10 * m)
        assertEquals(24 * m, spans[0].end - spans[0].start); assertEquals(10 * m, spans[1].end - spans[1].start)
    }

    @Test fun `watt medi di ogni decina`() {
        fun f(share: Double) = Fake(t0, 28.0).run(11, 120.0, false, plugged = 1, watts = { 22.0 * share }).run(32, 60.0, false, plugged = 1, watts = { 11.0 * share }).out
        val c = Analyzer.charges(f(1.0), 4700.0).single()
        assertTrue(!c.estimated); assertEquals(listOf(30, 40, 50, 60, 70), c.decades.map { it.from })
        assertEquals(22.0, c.decades[0].watts!!, .1); assertEquals(11.0, c.decades[3].watts!!, .1)
        // corrente dichiarata assurda: valgono i watt che spiegano la salita
        val e = Analyzer.charges(f(.2), 4700.0).single()
        assertTrue(e.estimated); assertEquals(22.0, e.decades[0].watts!!, 1.5); assertEquals(11.5, e.decades[3].watts!!, 1.0)
        // senza capacità né corrente, nessun numero
        val n = Analyzer.charges(f(1.0).map { it.copy(currentMa = 0) }, null).single()
        assertTrue(n.decades.all { it.watts == null }); assertTrue(!n.estimated)
    }

    @Test fun `finte ricariche scartate, ricarica spezzata ricucita`() {
        // come dal telefono: attaccato senza caricare, poi 45-86 e 86-100 divisi da un riavvio dell'app
        val f = Fake(t0, 50.0).run(31, 1.0, false).also { x -> x.out.replaceAll { it.copy(plugged = 2) } }.run(30, 9.0, true)
        f.level = 45.0
        f.run(33, 75.0, false, plugged = 1)
        f.ts += 20_000; f.add(false, plugged = 1, gap = true); f.ts += 40_000
        f.run(28, 32.0, false, plugged = 1).run(20, 12.0, true)
        val c = Analyzer.charges(f.out, 4700.0).single()
        assertEquals(45, c.total.from); assertEquals(100, c.total.to)
        assertEquals(listOf(45 to 50, 50 to 80, 80 to 100), c.steps.map { it.from to it.to })
        assertEquals(60.0, c.total.ms / 60_000.0, 2.0)
        assertTrue(Analyzer.charges(emptyList(), null).isEmpty())
    }

    @Test fun `ore di schermo spezzate a mezzanotte`() {
        val utc = TimeZone.getTimeZone("UTC")
        val midnight = t0 / 86_400_000 * 86_400_000
        val d = Analyzer.screenByDay(listOf(midnight - h..midnight + 2 * h), midnight + 5 * h, 2, utc)
        assertEquals(listOf(h, 2 * h), d.map { it.ms })
    }

    @Test fun `contatore e corrente possono leggere un numero diverso di celle`() {
        // un Find X5 vero: raddoppiare anche il contatore darebbe 6.200 mAh su 4.800
        val raw = listOf(CapacityMeasure(1, 41, 1258.0, 637.0), CapacityMeasure(2, 79, 2544.0, 1149.0))
        for (design in listOf(4800.0, 5000.0)) assertEquals(CellScale(2, 1), Cells.decide(raw, design, CellScale(2, 2)))
        val h = Analyzer.health(raw.map { it.scaled(CellScale(2, 1)) }, 4800.0, null)
        assertEquals(64, h.percent); assertEquals(3076.0, h.fullMah!!, 5.0)
        fun one(c: Double, i: Double) = Cells.decide(listOf(CapacityMeasure(1, 50, c * 2400, i * 2400)), 4800.0, CellScale(2, 2))
        assertEquals(CellScale(2, 2), one(.46, .45)); assertEquals(CellScale(1, 1), one(.93, .9))
        assertEquals(CellScale(2, 2), one(.55, .54)) // possibili entrambe: resta com'era
        assertNull(one(.95, .33)) // non tornano in nessun modo
    }

    @Test fun `quanta carica entra ogni 10 per cento`() {
        // batteria da 4800 che ne tiene 3076, con i tempi di una ricarica vera
        val f = Fake(t0, 25.0, 3076.0).run(2, 150.0, false, plugged = 1)
        for (m in listOf(3, 3, 4, 7, 7, 12, 20)) f.run(m, 600.0 / m, false, plugged = 1)
        val x = Analyzer.intake(f.add(false).out)
        assertTrue(x.size >= 6); assertTrue(x.none { it.from < 30 })
        for (i in x) assertEquals("${i.from}", 307.6, i.mah, 25.0)
        assertEquals(3076.0, x.sumOf { it.mah } / x.size * 10, 90.0)
        // una corrente che non torna col contatore non dà numeri
        val bad = Fake(t0, 25.0, 3076.0).run(40, 100.0, false, plugged = 1, watts = { 3.0 }).add(false).out
        assertEquals(emptyList<Intake>(), Analyzer.intake(bad))
    }

    @Test fun `il conto riparte da quando si stacca il cavo`() {
        // in auto col cavo: 72 minuti accesi senza caricare. Poi 2h07 accesi e 2h50 spenti
        val f = Fake(t0, 90.0).run(200, 8.0, true).run(72, 1.0, true, plugged = 2)
        val off = f.ts
        val u = Analyzer.unplugged(f.run(60, 20.0, true).run(170, 2.0, false).run(67, 20.0, true).add(true).out, 3076.0)!!
        assertEquals(off, u.from); assertEquals(127.0, u.onMs / 60_000.0, 1.0); assertEquals(170.0, u.offMs / 60_000.0, 1.0)
        assertNull(Analyzer.unplugged(f.run(5, 1.0, true, plugged = 2).add(true, plugged = 2).out, 3076.0))
    }

    @Test fun `con Android Auto il display del telefono e spento`() {
        val f = Fake(t0, 80.0).run(10, 10.0, true)
        val a = f.ts; val n = f.out.size
        f.run(72, 1.0, false, plugged = 2)
        for (i in n until f.out.size) f.out[i] = f.out[i].copy(dark = true)
        val b = f.ts
        val s = f.run(10, 10.0, true).add(true).out
        assertEquals(listOf(a..b), Analyzer.dark(s))
        // per Android era tutto acceso
        val lit = listOf(t0..f.ts)
        assertEquals(20.0, Analyzer.without(lit, Analyzer.dark(s)).sumOf { it.last - it.first } / 60_000.0, .1)
        assertEquals(listOf(a..b), Analyzer.without(lit, Analyzer.without(lit, Analyzer.dark(s))))
    }

    @Test fun `i tratti piu lunghi con app e batteria`() {
        val f = Fake(t0, 90.0, 3076.0).run(60, 2.0, true); val a = f.ts
        f.run(60, 1.0, false); val b = f.ts
        f.run(30, 20.0, true); val c = f.ts
        f.run(20, 1.0, false); val e = f.ts
        val s = f.run(20, 1.0, true, plugged = 1).add(true, plugged = 1).out
        val d = DayScreen(t0, 0, listOf(t0..a, b..c, e..f.ts, c + 60_000..c + 120_000))
        val x = Analyzer.longest(d, listOf(Span("m", t0, a), Span("t", b, c), Span("u", c - 60_000, c)), s, 3076.0)
        assertEquals(listOf("m", "t", null), x.map { it.pkg }); assertEquals(listOf(60L, 30L, 20L), x.map { it.ms / 60_000 })
        assertEquals(2.0, x[0].pct!!, .5); assertEquals(10.0, x[1].pct!!, .7); assertNull(x[2].pct)
    }

    @Test fun `il totale del giorno e la somma delle app`() {
        val m = 60_000L; val a = Analyzer.midnight(t0)
        val lit = listOf(a - 10 * m..a + 20 * m, a + 60 * m..a + 100 * m)
        // aperta a cavallo di mezzanotte; poi 5 minuti di blocco schermo e un'app rimasta aperta a schermo spento
        val apps = listOf(Span("x", a - 10 * m, a + 20 * m), Span("y", a + 65 * m, a + 90 * m), Span("x", a + 90 * m, a + 130 * m))
        val d = Analyzer.screenByDay(lit, a + 200 * m, 1, apps = apps).single().byApp()
        assertEquals(listOf("x" to 30 * m, "y" to 25 * m), d.apps); assertEquals(55 * m, d.ms)
        assertEquals(listOf(a..a + 20 * m, a + 90 * m..a + 100 * m), d.times["x"]); assertEquals(0L, d.noApp)
    }

    @Test fun `le aperture di pochi secondi contano solo i loro secondi`() {
        val a = Analyzer.midnight(t0)
        // 100 passaggi da 4,2 secondi sul launcher, ognuno seguito da 30 secondi di un'altra app
        val apps = (0 until 100).flatMap { i -> val b = a + i * 34_200L; listOf(Span("home", b, b + 4_200), Span("x", b + 4_200, b + 34_200)) }
        val d = Analyzer.screenByDay(listOf(a..a + 3_420_000), a + 4_000_000, 1, apps = apps).single().byApp()
        assertEquals(listOf("x" to 3_000_000L, "home" to 420_000L), d.apps); assertEquals(3_420_000L, d.ms)
        val home = d.times["home"]!!
        assertEquals(100, home.size); assertEquals(420_000L, home.sumOf { it.last - it.first })
        assertEquals("4 s", app.pila.core.Fmt.exact(4_200)); assertEquals("3m 05s", app.pila.core.Fmt.exact(185_000)); assertEquals("1h 31m 05s", app.pila.core.Fmt.exact(5_465_000))
    }

    @Test fun `un calo nella notte puo essere vero o un salto`() {
        fun night(watts: Double, hot: Int): Episode {
            val f = Fake(t0, 64.0, 3076.0)
            for (t in 0 until 56) f.run(1, 26.6, false, awake = .9, temp = 280 + hot * t / 56, watts = { watts })
            val s = f.add(false, temp = 280 + hot, w = watts).out
            return Episode.of(s, Analyzer.stretches(s, emptyList(), 3076.0).single(), 3076.0)!!
        }
        val real = night(3.2, 80)
        assertEquals(Episode.Kind.REAL, real.kind); assertEquals(3.2, real.watts!!, .1); assertEquals(25.0, real.pct, .5); assertEquals(1.0, real.explained!!, .15)
        assertEquals(.9, real.awakeMs.toDouble() / real.ms, .05)
        assertEquals(Episode.Kind.JUMP, night(.3, 5).kind)
        assertEquals(Episode.Kind.UNCLEAR, night(.3, 80).kind) // poca corrente ma scaldava: non si può dire
        val calm = Fake(t0, 64.0, 3076.0).run(120, 1.0, false).add(false).out
        assertEquals(Episode.Kind.REST, Episode.of(calm, Analyzer.stretches(calm, emptyList(), 3076.0).single(), 3076.0)!!.kind)
    }

    /** Letture vere di un Find X5: il contatore crolla alle 04:31, la percentuale lo raggiunge in un'ora di riposo. */
    @Test fun `il contatore smaschera un salto`() {
        // minuto, livello, mA, mV, temperatura, contatore, minuti sveglio dalla lettura prima
        val rows = """
            0 71 -2246 4073 206 812 0; 1.3 69 -926 3838 247 784 1.3; 1.9 69 -896 3886 257 768 .6; 2.7 68 -1466 3775 277 644 .8
            3.9 68 -614 3927 292 552 1.1; 5.1 67 -246 3822 297 482 1.2; 8.3 66 -450 3941 304 466 2.6; 12.1 64 -1010 3905 307 458 3.6
            14.3 63 -46 3995 311 456 .9; 17 60 -154 4003 311 456 .2; 21.5 57 -330 3976 313 456 .5; 31.5 50 -16 4022 313 454 .2
            41.5 44 -126 3991 313 452 .5; 43.9 42 -806 3920 309 450 .1; 61.5 40 -664 3943 307 450 0; 68.6 39 -92 4002 311 448 .1
        """.trim().split(";", "\n").map { r -> r.trim().split(" ").map(String::toDouble) }
        val base = Fake(t0, 71.0, 3075.0).run(1, 1.0, false).out.first()
        var up = 0.0
        val s = rows.map { r ->
            up += r[6]
            val ms = (r[0] * 60_000).toLong()
            base.copy(ts = t0 + ms, elapsed = base.elapsed + ms, uptime = base.uptime + (up * 60_000).toLong(), level = r[1].toInt(), currentMa = r[2].toInt(),
                mv = r[3].toInt(), temp = r[4].toInt(), chargeUah = (r[5] * 1000).toLong(), screenOn = r[0] < 12)
        }
        val x = Analyzer.stretches(s, emptyList(), 3075.0).last()
        assertEquals(64, x.fromLevel); assertEquals(39, x.toLevel)
        val e = Episode.of(s.filter { it.ts >= x.start }, x.copy(pct = 25.0), 3075.0, 1_150_000.0)!!
        assertEquals(Episode.Kind.JUMP, e.kind); assertEquals(.9, e.counted!!, .1)
        val marked = Slips.mark(s, 1_150_000.0)
        assertEquals(24.0, marked.sumOf { it.slip }, 1.5)
        assertEquals(25.0, s.filter { it.ts >= x.start }.let { it.first().level - it.last().level }.toDouble(), 0.0)
        assertTrue(Analyzer.drain(marked, 3075.0).offPct < 2.5); assertTrue(Analyzer.drain(s, 3075.0).offPct > 24)
        assertEquals(25.0, Analyzer.stretches(marked, emptyList(), 3075.0).last().pct, .1) // la curva non cambia
        val night = Fake(t0, 80.0, 3075.0).run(300, 4.0, false).add(false).out
        assertEquals(0.0, Slips.mark(night, Episode.fullCounter(night)).sumOf { it.slip }, 0.0) // un consumo vero resta tale
        assertEquals(t0 + 162_000, Episode.recount(s, 1_150_000.0))
        assertEquals(1_150_000.0, Episode.fullCounter(List(20) { base.copy(level = 80, chargeUah = 920_000) })!!, 1.0)
    }

    @Test fun `il riparto torna col calo visto`() {
        // Il contatore vale meno di quanto si crede: 2550 invece di 3065.
        val f = Fake(t0, 100.0, 2550.0).run(164, 20.0, true).run(298, 4.8, false).add(false)
        val d = Analyzer.drain(f.out, 3065.0)
        assertEquals((100 - f.out.last().level).toDouble(), d.onPct + d.offPct, .1)
        assertEquals(20.0, d.onRate!!, .5)
    }

    @Test fun `le fasce del risparmio energetico`() {
        val f = Fake(t0, 90.0).run(40, 5.0, true).add(true).out
        assertEquals(emptyList<Any>(), Analyzer.savers(f))
        assertEquals(listOf(f[5].ts..f[12].ts, f[30].ts..f.last().ts), Analyzer.savers(f.mapIndexed { i, x -> x.copy(saver = i in 5..11 || i >= 30) }))
    }

    @Test fun `chi consuma a schermo spento`() {
        val utc = TimeZone.getTimeZone("UTC")
        val day = t0 / 86_400_000 * 86_400_000
        // Notte a 1%/h, pomeriggio con Levetta a 5, e il giorno dopo la stessa fascia senza di lei a 1,2.
        fun two(second: Double): List<Sample> {
            val f = Fake(day, 100.0).run(480, 1.0, false).run(240, 1.2, false).run(300, 5.0, false).run(60, 90.0, false, plugged = 1)
            while (f.ts < day + 36 * h) f.run(10, 1.0, false)
            return f.run(300, second, false).add(true).out
        }
        val on = mapOf("levetta" to listOf(day + 12 * h..day + 17 * h), "vpn" to listOf(day..day + 60 * h), "notturna" to listOf(day..day + 6 * h))
        val l = Analyzer.suspects(two(1.2), on, null, utc)
        assertEquals("levetta", l[0].pkg); assertTrue(l[0].guilty)
        assertEquals(5.0, l[0].rate!!, .3); assertEquals(1.2, l[0].restRate!!, .3)
        assertNull(l.first { it.pkg == "vpn" }.rate); assertTrue(l.none { it.pkg != "levetta" && it.guilty })
        // Se di pomeriggio si consuma sempre così, non è colpa sua: la notte non fa da confronto.
        val f = Fake(day, 100.0).run(480, 1.0, false).run(300, 5.0, false).run(300, 5.0, false).add(true).out
        assertTrue(Analyzer.suspects(f, mapOf("x" to listOf(day + 8 * h..day + 13 * h)), null, utc).none { it.guilty })

        val d = Analyzer.drain(Fake(day, 100.0).run(300, 5.0, false).add(false).out, null)
        val found = listOf(Suspect("x", "X", 5 * h), Suspect("y", "Y", 5 * h))
        val v = Analyzer.hidden(d, found, mapOf("x" to 5 * h, "y" to h / 2), null, emptySet())
        assertEquals(listOf("x"), v.maybe.map { it.pkg }); assertTrue(v.guilty.isEmpty())
        assertTrue(Analyzer.hidden(d, found, mapOf("x" to 5 * h), null, setOf("x")).maybe.isEmpty())
        val o = listOf(AppEnergy("a", "A", 300.0, pct = 9.0, screenPct = 9.0), AppEnergy("b", "B", 200.0, pct = 6.0, screenPct = .2), AppEnergy("?", "Ignota", 400.0, pct = 12.0), AppEnergy("", "Kernel", 200.0, pct = 6.0, screenPct = .0))
        assertEquals(listOf("b"), Analyzer.hidden(d, found, emptyMap(), o, emptySet()).guilty.map { it.pkg })
        // Usate davvero, anche se pesanti: non è consumo nascosto. Una che supera quello che è sceso con lei davanti invece sì.
        val used = listOf(
            AppEnergy("w", "WhatsApp", mah = 282.0, pct = 6.5, wakeMs = 40 * 60_000, screenMs = 44 * 60_000, screenPct = 9.0),
            AppEnergy("i", "Banca", mah = 185.0, pct = 4.2, screenMs = 8 * 60_000, screenPct = 3.5),
            AppEnergy("z", "Zitta", mah = 250.0, pct = 5.8, screenMs = 2 * 60_000, screenPct = .8),
        )
        assertEquals(listOf("z" to 5.0), Analyzer.hidden(d, found, emptyMap(), used, emptySet()).guilty.map { it.pkg to it.pct!! })
    }

    @Test fun `le fasce di rete`() {
        val f = Fake(t0, 90.0).run(40, 5.0, true).add(true)
        val s = f.out.mapIndexed { i, x -> x.copy(net = if (i < 10) 1 else if (i < 30) 2 else 3, signal = if (i in 20 until 25) 1 else 4) }
        assertEquals(listOf(Place.WIFI to 10L, Place.MOBILE to 10L, Place.WEAK to 5L, Place.MOBILE to 5L, Place.OFFLINE to 10L), Analyzer.nets(s).map { it.place to (it.end - it.start) / 60_000 })
        assertEquals(emptyList<Any>(), Analyzer.nets(f.out)) // rete sconosciuta: nessuna striscia
    }

    @Test fun `quanto dura a schermo acceso e spento`() {
        val (on, off) = Analyzer.hoursByScreen(50, 20.0, 1.0, 5.0)
        assertEquals(2.5, on!!, .01); assertEquals(50.0, off!!, .01)
        // L'uso misto di oggi è più pesante del solito: lo schermo acceso non può durare di più.
        assertEquals(2.0, Analyzer.hoursByScreen(50, 20.0, null, 25.0).first!!, .01)
        assertEquals(null, Analyzer.hoursByScreen(50, null, 0.0, 5.0).second)
    }

    @Test fun `quanto manca al cento`() {
        fun charge(f: Fake, slow: Double, upTo: Double = 100.0) {
            while (f.level < upTo) f.run(1, (if (f.level < 80) 120.0 else 40.0) / slow, false, plugged = 1)
        }
        val f = Fake(t0, 20.0)
        repeat(3) { charge(f, 1.0); f.run(5, .1, false, plugged = 1); f.level = 100.0; f.run(600, 8.0, false) }
        val typical = ChargeForecast.typical(f.out)
        for (slow in listOf(1.0, 2.0)) {
            val g = Fake(t0 + 10 * 86_400_000L, 20.0)
            charge(g, slow, 50.0)
            // Da 50 a 80 a due punti al minuto, da 80 a 100 a due terzi: 15 + 30 minuti.
            assertEquals(45.0 * slow, ChargeForecast.toFull(typical, g.add(false, plugged = 1).out)!! / 60_000.0, 4.0 * slow)
        }
        val start = Fake(t0 + 10 * 86_400_000L, 20.0).run(1, 120.0, false, plugged = 1).add(false, plugged = 1).out
        assertEquals(null, ChargeForecast.toFull(typical, start)) // troppo presto
        assertEquals(null, ChargeForecast.toFull(emptyMap(), f.out.takeWhile { !it.onBattery }.take(20))) // mai visto una ricarica
    }

    @Test fun `quanto manca al cento senza ricariche passate`() {
        fun min(f: Fake, full: Double? = 4800.0) = ChargeForecast.rough(f.out, full)?.div(60_000.0)
        // 80 W dal 15%: intorno ai 40 minuti. Dalla corrente, prima che scatti un solo punto.
        val fast = Fake(t0, 15.0, 4800.0); repeat(2) { fast.add(false, plugged = 1, w = 72.0); fast.ts += 30_000 }
        assertEquals(37.0, min(fast)!!, 6.0)
        assertEquals(null, min(fast, null))
        assertEquals(null, min(Fake(t0, 15.0).add(false, plugged = 1, w = 72.0)))       // appena collegato
        // Caricatore lento, 24% all'ora: comanda lui quasi fino in fondo, dal ritmo dei punti anche senza capacità.
        val slow = Fake(t0, 50.0).run(60, 24.0, false, plugged = 1).add(false, plugged = 1)
        assertEquals(26 / 24.0 * 60, min(slow, null)!!, 4.0)
        assertEquals(null, min(Fake(t0, 50.0).run(10, 5.0, false).add(false)))            // a batteria
        assertEquals(null, min(Fake(t0, 100.0).run(10, .0, false, plugged = 1)))
        // Avvicinandosi alla fine il tempo scende sempre.
        val f = Fake(t0, 60.0); val left = ArrayList<Double>()
        while (f.level < 99) { f.run(1, 60.0, false, plugged = 1); if (f.out.size > 5) min(f, 4800.0)?.let(left::add) }
        assertTrue(left.first() > left.last() && left.last() < 5)
    }

    @Test fun `il registro letto a pezzi è identico a quello riletto da capo`() {
        val day = 86_400_000L
        val rnd = java.util.Random(7)
        val all = ArrayList<UseEvent>() // spesso due eventi nello stesso istante
        var t = t0 - 9 * day
        while (t < t0 + 3 * day) { all += UseEvent(rnd.nextInt(3), t, "p${rnd.nextInt(5)}", "c"); t += rnd.nextInt(4) * 20_000L }
        var read = 0L
        var skew = 0L
        val log = EventLog { a, b -> read += b - a; all.map { it.copy(ts = it.ts + skew) }.filter { it.ts in a until b } }
        var now = t0
        var full = 0L
        for (i in 0 until 300) {
            now += rnd.nextInt(20 * 60_000)
            if (i == 200) skew = 5_000 // l'ora cambia: Android sposta anche gli eventi vecchi
            val a = now + skew - longArrayOf(7 * day, day, 3_600_000L)[rnd.nextInt(3)]
            val b = if (rnd.nextBoolean()) now + skew else a + day / 48
            full += now + skew - a
            assertEquals(all.map { it.copy(ts = it.ts + skew) }.filter { it.ts in a until b }, log.get(a, b, now + skew, now))
        }
        assertTrue("letti ${read / day} giorni invece di ${full / day}", read < full / 10)
    }

    @Test fun `registro non leggibile`() {
        var ok = false
        val log = EventLog { a, _ -> if (ok) listOf(UseEvent(1, a, "p", "c")) else null }
        assertNull(log.get(t0, t0 + 1000, t0 + 1000, 0))
        ok = true // appena dato il permesso si legge tutto
        assertEquals(1, log.get(t0, t0 + 1000, t0 + 1000, 0)!!.size)
    }

    @Test fun `collegata ma la carica non sale`() {
        fun run(level: Double, rate: Double, min: Int, w: Double) = Fake(t0, level).run(min, rate, false, plugged = 1, watts = { w }).out
        assertTrue(ChargeForecast.stalled(run(60.0, 1.0, 20, .2), 4400.0))             // in auto: entra quanto esce
        assertTrue(!ChargeForecast.stalled(run(60.0, 1.0, 2, .2), 4400.0))             // troppo presto
        assertTrue(!ChargeForecast.stalled(run(60.0, 18.0, 20, 3.0), 4400.0))          // lenta ma sale
        assertTrue(!ChargeForecast.stalled(run(60.0, 60.0, 20, .2), 4400.0))           // corrente non credibile, il livello sale
        assertTrue(!ChargeForecast.stalled(run(97.0, 1.0, 20, .2), 4400.0))            // finale
        assertTrue(!ChargeForecast.stalled(Fake(t0, 60.0).run(20, 1.0, false).out, 4400.0)) // a batteria
        // Una ricarica ferma non insegna i tempi delle prossime.
        assertTrue(ChargeForecast.typical(run(60.0, 2.0, 200, .2) + Fake(t0 + 300 * 60_000L, 66.0).run(5, 5.0, false).out).isEmpty())
    }

    @Test fun `schermo acceso senza nessuna app`() {
        val m = 60_000L
        val lit = listOf(t0..t0 + 82 * m, t0 + 100 * m..t0 + 130 * m)
        val apps = listOf(Span("x", t0, t0 + 2 * m), Span("y", t0 + 103 * m, t0 + 130 * m))
        val idle = Analyzer.idle(lit, apps, 0)
        assertEquals(listOf(t0 + 2 * m..t0 + 82 * m), idle)
        assertEquals(listOf(t0..t0 + 2 * m, t0 + 100 * m..t0 + 130 * m), Analyzer.without(lit, idle))
        // prima di sapere quali app erano aperte non si toglie niente
        assertEquals(emptyList<LongRange>(), Analyzer.idle(lit, emptyList(), t0 + 200 * m))
    }

    @Test fun `quando e in quali app e stato acceso lo schermo`() {
        val utc = TimeZone.getTimeZone("UTC")
        val a = t0 / 86_400_000 * 86_400_000; val m = 60_000L
        // acceso 60 minuti con un'interruzione di mezzo minuto, poi altri 10; l'app resta "davanti" anche a schermo spento
        val lit = listOf(a + h..a + h + 30 * m, a + h + 30 * m + 30_000..a + 2 * h, a + 5 * h..a + 5 * h + 10 * m)
        val d = Analyzer.screenByDay(lit, a + 9 * h, 1, utc, listOf(Span("x", a + h, a + h + 20 * m), Span("y", a + h + 20 * m, a + 5 * h + 5 * m))).single()
        assertEquals(listOf(a + h..a + 2 * h, a + 5 * h..a + 5 * h + 10 * m), d.spans)
        assertEquals(listOf("y" to 44 * m + 30_000, "x" to 20 * m), d.apps)
        assertEquals(5 * m, d.noApp); assertEquals(69 * m + 30_000, d.ms)
    }

    @Test fun `lo schermo si conta una volta sola e vale il conto di Android`() {
        val m = 60_000L
        // noi abbiamo perso uno spegnimento: Android dice 10 minuti, noi 60
        val own = listOf(t0..t0 + 5 * m, t0 + 60 * m..t0 + 120 * m)
        val sys = listOf(t0 + 60 * m..t0 + 70 * m, t0 + 100 * m..t0 + 101 * m)
        fun sum(l: List<LongRange>) = l.sumOf { it.last - it.first } / m
        assertEquals(16, sum(Analyzer.screen(own, sys, t0 + 30 * m)))
        assertEquals(65, sum(Analyzer.screen(own, emptyList(), null)))
        // spento di colpo tra 80 e 100: lì valgono le nostre letture
        assertEquals(5 + 10 + 1 + 20, sum(Analyzer.screen(own, sys, t0 + 30 * m, listOf(t0 + 80 * m..t0 + 100 * m))))
        // a cavallo dell'inizio: niente buchi e niente doppioni
        assertEquals(20, sum(Analyzer.screen(listOf(t0..t0 + 20 * m), listOf(t0 + 10 * m..t0 + 20 * m), t0 + 10 * m)))
        assertEquals(10, sum(Analyzer.screen(emptyList(), listOf(t0..t0 + 20 * m), t0 + 10 * m)))
    }

    @Test fun `legge i conti di Android`() {
        val r = BatteryStatsParser.parse(
            sequenceOf("9,0,i,vers,36,1,A,B", "9,10123,l,pwi,uid,45.6,0,10.1,2.2", "9,10123,l,awl,600000,300000", "9,0,l,pwi,scrn,200,0,0,0", "9,1000,l,pwi,uid,12,1,0,0", "9,10123,h,x", "rotta", "9,0,l,bt,0,55000,40000,60000,45000,1760000000000,30000,20000"),
        ).also { assertEquals(1_760_000_000_000L, it.since) }.uids.associateBy { it.uid }
        assertEquals(45.6, r[10123]!!.mah, 0.0); assertEquals(600000, r[10123]!!.wakeMs)
        assertEquals(setOf(10123, 1000), r.keys)
    }

    @Test fun `quanto consuma un'app, sullo schermo e in background`() {
        val b = BatteryStatsParser.usage(sequenceOf(
            "  Estimated power use (mAh):", "    Global", "      screen: 300 apps: 300",
            "    UID u0a123: 185 fg: 20.1 bg: 150 fgs: 3.5 cached: 1.00 ( screen=8.2 (8m 1s) cpu=100 (9m) cpu:fg=20.1 wakelock=2.4 (3m) ) ",
            "    UID u10a5: 6.20 fg: 6.20 ( cpu=6.20 ) ", "    UID 1000: 90.5 ( cpu=90.5 wakelock=1.5 ) ", "    UID u0i7: 2 bg: 2 ( cpu=2 ) ",
        ))
        assertEquals(setOf(10123, 1010005, 1000), b.keys); assertEquals(156.9, b[10123]!!.bgMah, .01); assertEquals(0.0, b[1010005]!!.bgMah, 0.0)
        assertTrue(BatteryStatsParser.usage(sequenceOf("    UID 1000: 90.5 ( cpu=90.5 wakelock=1.5 ) ")).isEmpty())
        // Dal telefono vero: la fotocamera di WhatsApp non è background, e Intesa pesa per il GPS.
        val real = BatteryStatsParser.usage(sequenceOf(
            "    UID u0a340: 280 fg: 36.6 bg: 28.8 fgs: 0.709 cached: 48.7 ( screen=84.2 (35m 23s 282ms) cpu=33.2 cpu:fg=11.9 cpu:bg=14.4 camera=155 (4m 26s 450ms) camera:fg=24.1 camera:bg=12.0 camera:fgs=0.325 camera:cached=40.8 audio=0 (3m 3s) ) ",
            "    UID u0a335: 184 fg: 44.1 bg: 3.32 fgs: 0.00384 cached: 50.2 ( screen=20.8 (8m 44s 995ms) cpu=75.0 cpu:cached=28.9 camera=1.41 (2s 425ms) camera:cached=0.00377 gnss=86.9 (9m) ) ",
            "    UID u0a329: 144 fg: 32.6 bg: 1.58 cached: 0.926 ( screen=107 (45m 2s 817ms) cpu=35.3 wifi=1.2 (4s) ) ",
        ))
        assertEquals(25.4, real[10340]!!.bgMah, .1); assertEquals("la fotocamera", real[10340]!!.cause)
        assertEquals(53.5, real[10335]!!.bgMah, .1); assertEquals("il GPS", real[10335]!!.cause); assertNull(real[10329]!!.cause)
        // Il display si conta una volta sola, nella parte misurata a schermo acceso.
        val x = AppEnergy("i", "Banca", 200.0, pct = 4.0, screenMs = 8 * 60_000, screenPct = 2.5, bgMah = 150.0)
        assertEquals(2.5, x.front!!, .001); assertEquals(3.0, x.back!!, .001); assertEquals(5.5, x.total!!, .001)
        assertEquals(1.5, x.copy(bgMah = null).back!!, .001); assertEquals(4.0, x.copy(bgMah = null, screenPct = 1.0).total!!, .001)
        x.copy(screenPct = null, screenMs = null).let { assertEquals(1.0, it.front!!, .001); assertEquals(4.0, it.total!!, .001) }
        assertEquals(4.0, x.copy(screenPct = null, bgMah = null).total!!, .001)
    }

    @Test fun `la curva non fa gradini e resta sulla lettura`() {
        val f = Fake(0, 48.3).run(90, 10.0, true).run(300, 1.0, false).run(60, 16.0, true)
        val c = Smooth(f.out)
        for (s in f.out) assertEquals(s.level.toDouble(), c.at(s.ts), 1.0)
        val v = (0..f.out.last().ts step 60_000L).map(c::at)
        assertTrue(v.zipWithNext().all { (a, b) -> b < a })                 // scende sempre: nessun gradino piatto
        assertTrue(v.zipWithNext().all { (a, b) -> a - b < .5 })            // e nessuno scatto
        assertTrue(f.out.zipWithNext().any { (a, b) -> a.level != b.level })
    }

    @Test fun `la curva tiene crolli, inversioni e vuoti`() {
        val f = Fake(0, 60.0).run(30, 6.0, true)
        val before = f.ts; f.level -= 20
        f.run(30, 6.0, true)
        val c = Smooth(f.out)
        assertTrue(c.at(before - 60_000) - c.at(before) > 19)               // il crollo resta un crollo
        val g = Fake(0, 20.5).run(20, 30.0, false, plugged = 1).run(60, 5.0, true)
        val top = g.out.maxOf { it.level }
        val s = Smooth(g.out)
        assertTrue((0..g.out.last().ts step 30_000L).maxOf(s::at) in top - .01..top + .5)
        val h = Fake(0, 50.0).run(10, 6.0, true); h.ts += 3_600_000; h.level = 30.0; h.add(true, gap = true).run(10, 6.0, true)
        val k = Smooth(h.out)
        assertEquals(49.0, k.at(20 * 60_000L), 1.0)
        assertEquals(30.0, k.at(h.out.first { it.gap }.ts), 1.0)
        assertEquals(70.0, Smooth(Fake(0, 70.0).add(true).out).at(5), .001)
    }

    @Test fun `riconosce OPPO Find X5`() {
        val x = Phones.find("OPPO", listOf("CPH2307"))!!
        assertEquals("OPPO Find X5", x.name); assertEquals(4800, x.designMah); assertTrue(x.series)
        assertEquals("OPPO Find X5 Pro", Phones.find("OPPO", listOf("CPH2305"))!!.name)
        assertEquals(x, Phones.find("OPPO", listOf("?", "OPPO Find X5 5G"))); assertEquals(x, Phones.find("OPPO", listOf("Find X5")))
        assertEquals("OPPO Find X5 Lite", Phones.find("OPPO", listOf("?", "Find X5 Lite"))!!.name)
        assertNull(Phones.find("OPPO", listOf("CPH9999", "Find X55")))
    }

    @Test fun `ingrandendo le pause brevi tornano tratti a se`() {
        val s = Fake(t0, 90.0).run(20, 12.0, true).run(4, 2.0, false).run(15, 12.0, true).run(40, 1.0, false).add(false).out
        assertEquals(listOf(Use.ON, Use.OFF), Analyzer.stretches(s, emptyList(), 4700.0).map { it.use })
        val fine = Analyzer.stretches(s, emptyList(), 4700.0, Analyzer.pauseFor(60 * 60_000L))
        assertEquals(listOf(20, 4, 15, 40), fine.map { ((it.end - it.start) / 60_000).toInt() })
        assertEquals(listOf(Use.ON, Use.OFF, Use.ON, Use.OFF), fine.map { it.use })
        // Dividere non cambia il totale.
        assertEquals(Analyzer.stretches(s, emptyList(), 4700.0).sumOf { it.pct }, fine.sumOf { it.pct }, 1e-6)
        assertEquals(listOf(600_000L, 600_000L, 300_000L, 0L), listOf(72, 12, 6, 0).map { Analyzer.pauseFor(it * 3_600_000L) })
    }

    @Test fun `mAh entrati in ogni tratto, anche in quello in corso`() {
        val s = Fake(t0, 24.0).run(41, 60.0, false, plugged = 1).out // da 24 a 64
        val c = Analyzer.charges(s, 4700.0).single()
        assertEquals(40 * 47.0, c.total.mah!!, 50.0)
        assertEquals(listOf(30, 40, 50), c.decades.map { it.from })
        c.decades.forEach { assertEquals(470.0, it.mah!!, 1.0) }
        assertEquals(24 to 30, c.head!!.let { it.from to it.to }); assertEquals(60 to 64, c.tail!!.let { it.from to it.to })
        assertEquals(4 * 47.0, c.tail!!.mah!!, 1.0)
        // I pezzi sommati danno il totale.
        assertEquals(c.total.mah!!, c.head!!.mah!! + c.decades.sumOf { it.mah!! } + c.tail!!.mah!!, 1.0)
        // Contatore fermo: vale la corrente. Contatore e corrente a metà: vale il livello.
        assertEquals(470.0, Analyzer.charges(s.map { it.copy(chargeUah = 0) }, 4700.0).single().decades[0].mah!!, 15.0)
        assertEquals(470.0, Analyzer.charges(s.map { it.copy(chargeUah = it.chargeUah / 2, currentMa = it.currentMa / 2) }, 4700.0).single().decades[0].mah!!, .1)
        assertTrue(Analyzer.charges(s.map { it.copy(chargeUah = 0, currentMa = 0) }, null).single().total.mah == null)
        // Una ricarica tutta dentro una decina.
        assertEquals(41 to 48, Analyzer.charges(Fake(t0, 41.0).run(8, 60.0, false, plugged = 1).out, 4700.0).single().head!!.let { it.from to it.to })
    }
}
