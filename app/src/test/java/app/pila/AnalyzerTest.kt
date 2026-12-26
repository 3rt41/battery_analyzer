package app.pila

import app.pila.core.Analyzer
import app.pila.core.BackgroundUse
import app.pila.core.Cause
import app.pila.core.ChargeAdvisor
import app.pila.core.Confidence
import app.pila.core.DrainStats
import app.pila.core.Fit
import app.pila.core.Level
import app.pila.core.PhoneSpec
import app.pila.core.Phones
import app.pila.core.Protocol
import app.pila.core.Span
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
        assertEquals(0.1, d.awakeOffShare!!, .01)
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

    @Test fun `attribuisce il consumo all'app in primo piano`() {
        val f = Fake(t0).run(60, 6.0, true).run(60, 24.0, true).add(false)
        val a = Analyzer.apps(f.out, listOf(Span("lettura", t0, t0 + h), Span("gioco", t0 + h, t0 + 2 * h)), 4700.0) { it }
        assertEquals(listOf("gioco", "lettura"), a.map { it.pkg })
        assertEquals(24.0, a[0].pct, .1); assertEquals(6.0, a[1].rate!!, .1)
    }

    @Test fun `spiega un consumo anomalo a riposo`() {
        val s = Fake(t0).run(30, 7.0, true).run(480, 4.0, false, awake = .7).add(true).out
        val v = Analyzer.verdict(Analyzer.drain(s, 4700.0), null, emptyList(), listOf(BackgroundUse("p", "Mappe", serviceMs = 5 * h)))
        assertEquals(Level.SEVERE, v.overall); assertEquals(Level.LOW, v.on)
        assertEquals(listOf(Cause.AWAKE, Cause.BACKGROUND), v.findings.map { it.cause })
    }

    @Test fun `consumo normale non ha cause`() {
        val s = Fake(t0).run(180, 11.0, true).run(480, 0.7, false).add(true).out
        val v = Analyzer.verdict(Analyzer.drain(s, 4700.0), null, emptyList(), emptyList())
        assertEquals(Level.NORMAL, v.overall); assertTrue(v.findings.isEmpty())
    }

    @Test fun `segnala lo scostamento dalla media personale`() {
        val base = Analyzer.drain(Fake(t0).run(600, 6.0, true).out, 4700.0)
        val now = Analyzer.drain(Fake(t0).run(120, 12.0, true).out, 4700.0)
        val v = Analyzer.verdict(now, base, emptyList(), emptyList())
        assertEquals(Level.HIGH, v.overall); assertEquals(Cause.BASELINE, v.findings.single().cause)
    }

    @Test fun `pochi dati, nessun giudizio`() {
        val v = Analyzer.verdict(Analyzer.drain(Fake(t0).run(4, 40.0, true).out, 4700.0), null, emptyList(), emptyList())
        assertEquals(Level.UNKNOWN, v.overall)
        assertEquals(Level.UNKNOWN, Analyzer.verdict(Analyzer.drain(emptyList(), null), null, emptyList(), emptyList()).overall)
    }

    @Test fun `ricarica, watt e capacita`() {
        val f = Fake(t0, 20.0).run(5, 5.0, true).run(60, 60.0, false, plugged = 1, watts = { 18.0 }).run(5, 5.0, true)
        val c = Analyzer.sessions(f.out).single()
        assertEquals(18.0, c.avgW, .1); assertEquals(h, c.durationMs)
        assertEquals(4700.0, c.capacityMah!!, 90.0)
    }

    @Test fun `la capacita non e falsata dal tratto al 100`() {
        val f = Fake(t0, 40.0).run(60, 60.0, false, plugged = 1)
        val last = f.out.last()
        repeat(60) { k -> f.out += last.copy(ts = f.ts + k * 60_000, elapsed = last.elapsed + (k + 1) * 60_000, level = 100, chargeUah = 4_700_000L + k * 5000) }
        assertEquals(4700.0, Analyzer.sessions(f.out).single().capacityMah!!, 60.0)
    }

    @Test fun `salute`() {
        val s = Fake(t0, 90.0, full = 4500.0).run(60, 10.0, true).out
        Analyzer.health(s, emptyList(), 5000.0, null).let { assertEquals(90.0, it.percent!!.toDouble(), 1.0); assertEquals(Confidence.PRELIMINARY, it.confidence) }
        Analyzer.health(s, listOf(4400.0, 4420.0, 90.0), 5000.0, null).let { assertEquals(88, it.percent); assertEquals(Confidence.GOOD, it.confidence) }
        assertEquals(93, Analyzer.health(s, emptyList(), 5000.0, 93).percent)
        assertNull(Analyzer.health(emptyList(), emptyList(), null, null).percent)
    }

    @Test fun `ore di schermo spezzate a mezzanotte`() {
        val utc = TimeZone.getTimeZone("UTC")
        val midnight = t0 / 86_400_000 * 86_400_000
        val d = Analyzer.screenByDay(listOf(midnight - h..midnight + 2 * h), midnight + 5 * h, 2, utc)
        assertEquals(listOf(h, 2 * h), d.map { it.ms })
    }

    @Test fun `legge i conti di Android`() {
        val r = BatteryStatsParser.parse(
            sequenceOf("9,0,i,vers,36,1,A,B", "9,10123,l,pwi,uid,45.6,0,10.1,2.2", "9,10123,l,awl,600000,300000", "9,0,l,pwi,scrn,200,0,0,0", "9,1000,l,pwi,uid,12,1,0,0", "9,10123,h,x", "rotta"),
        ).associateBy { it.uid }
        assertEquals(45.6, r[10123]!!.mah, 0.0); assertEquals(600000, r[10123]!!.wakeMs)
        assertEquals(setOf(10123, 1000), r.keys)
    }

    @Test fun `riconosce i modelli senza confondere quelli simili`() {
        fun w(brand: String, vararg n: String) = Phones.find(brand, n.toList())?.maxW
        assertEquals(45, w("samsung", "SM-S928B")); assertEquals(25, w("samsung", "SM-S921B/DS"))
        assertEquals(30, w("google", "Pixel 10 Pro")); assertEquals(45, w("google", "Pixel 10 Pro XL"))
        assertEquals(90, w("Xiaomi", "24129PN74G", "Xiaomi 15")); assertEquals(120, w("Redmi", "x", "Redmi Note 13 Pro+ 5G"))
        assertEquals(45, w("Redmi", "x", "Redmi Note 14 5G")); assertEquals(125, w("motorola", "motorola edge 50 pro"))
        assertEquals(50, w("Nothing", "A059P")); assertNull(w("google", "Pixel 99")); assertNull(w("samsung", "SM-X"))
    }

    @Test fun `giudica la velocita di ricarica`() {
        val p = PhoneSpec("Prova", 45, Protocol.PPS)
        fun fit(peak: Double, from: Int = 20, temp: Int = 320, plug: Int = 1, offered: Double? = null) =
            ChargeAdvisor.judge(p, peak, from, temp, plug, offered, true).fit
        assertEquals(Fit.FULL, fit(33.0)); assertEquals(Fit.BELOW, fit(14.0)); assertEquals(Fit.CANT_TELL, fit(14.0, from = 70))
        assertEquals(Fit.CANT_TELL, fit(14.0, temp = 410)); assertEquals(Fit.WIRELESS, fit(12.0, plug = 4)); assertEquals(Fit.CHARGER_OK, fit(20.0, offered = 45.0))
        assertEquals("USB-C PD con PPS da 45 W", ChargeAdvisor.advice(p).charger)
        assertEquals("USB-C PD con PPS da 30 W", ChargeAdvisor.advice(p.copy(maxW = 27)).charger)
    }

    @Test fun `riconosce OPPO Find X5`() {
        val x = Phones.find("OPPO", listOf("CPH2307"))!!
        assertEquals("OPPO Find X5", x.name); assertEquals(80, x.maxW); assertEquals(4800, x.designMah); assertTrue(x.maybeDualCell)
        assertEquals("OPPO Find X5 Pro", Phones.find("OPPO", listOf("CPH2305"))!!.name)
        assertEquals(x, Phones.find("OPPO", listOf("?", "OPPO Find X5 5G"))); assertEquals(x, Phones.find("OPPO", listOf("Find X5")))
        assertEquals("SUPERVOOC da 80 W", ChargeAdvisor.advice(x).charger)
    }

    @Test fun `scopre se la corrente e di una cella sola`() {
        val f = Fake(t0, 20.0, 4800.0).run(30, 60.0, false, plugged = 1)
        fun half(s: List<app.pila.core.Sample>) = Analyzer.halvedCurrent(Analyzer.sessions(s).single(), 4800.0)
        assertEquals(false, half(f.out))
        assertEquals(true, half(f.out.map { it.copy(currentMa = it.currentMa / 2) }))
        assertNull(half(f.out.take(6)))
        assertTrue(Analyzer.halvedCounter(1_104_000, 46, 4800.0)); assertTrue(!Analyzer.halvedCounter(2_050_000, 46, 4800.0))
    }
}
