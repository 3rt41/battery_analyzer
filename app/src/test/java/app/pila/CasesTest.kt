package app.pila

import app.pila.core.Analyzer
import app.pila.core.CellScale
import app.pila.data.Prefs
import app.pila.data.Store
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Casi d'uso poco comuni ma veri, in cui i conti sbagliavano. */
@RunWith(RobolectricTestRunner::class)
class CasesTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val now = System.currentTimeMillis()
    private val h = 3_600_000L
    private fun store() = Store(ctx, Prefs(ctx)) { CellScale() }

    /** Spento al 20%, caricato da spento, riacceso al 100%: Pila non ha visto il cavo, ma è una ricarica. */
    @Test fun `ricarica a telefono spento`() {
        val f = Fake(now - 10 * h, 60.0).run(240, 10.0, true).add(true)
        f.ts += 2 * h; f.level = 100.0
        val on = f.ts
        f.add(true, gap = true).run(60, 10.0, true).add(true)
        assertEquals(on, Analyzer.lastDischarge(f.out)!!.first)
        assertEquals(on, Analyzer.sinceFull(f.out)?.ts)
        assertEquals(on, Analyzer.unplugged(f.out, 4700.0)?.from)
    }

    /** Un vuoto senza ricarica non spezza la scarica. */
    @Test fun `vuoto senza ricarica`() {
        val f = Fake(now - 10 * h, 60.0)
        val a = f.ts
        f.run(120, 10.0, true).add(true); f.ts += h; f.level -= 1
        f.add(true, gap = true).run(60, 10.0, true).add(true)
        assertEquals(a, Analyzer.lastDischarge(f.out)!!.first)
    }

    /** Batteria scollegata: il telefono riparte con una data vecchia di anni, poi la corregge. */
    @Test fun `orologio azzerato al riavvio`() {
        val s = store()
        val f = Fake(now - 2 * h, 60.0).run(60, 10.0, true)
        f.out.forEach(s::add)
        s.add(f.out.last().copy(ts = 1_230_768_000_000, elapsed = 20_000))
        s.add(f.out.last().copy(ts = now - 60_000, elapsed = f.out.last().elapsed + 50_000))
        assertEquals(61, s.samples().size)
        assertEquals(60 * 60_000L - 60_000, Analyzer.drain(s.samples(), 4700.0).onMs)
    }

    /** Un ricalcolo del telefono resta tale da qualunque momento si cominci a guardare. */
    @Test fun `ricalcolo visto da meta`() {
        val s = store()
        val f = Fake(now - 10 * h, 90.0).run(120, 10.0, true).run(60, .5, false)
        val before = f.out.toList()
        before.forEach(s::add)
        // 12 punti in mezz'ora, ma il contatore è fermo e il telefono dorme
        val z = before.last()
        for (k in 1..12) s.add(z.copy(ts = z.ts + k * 150_000L, elapsed = z.elapsed + k * 150_000L, uptime = z.uptime + k * 1000L, level = z.level - k))
        val whole = s.samples().sumOf { it.slip }
        assertEquals(12.0, whole, 1.5)
        val from = z.ts + 9 * 150_000L
        assertEquals(s.samples().filter { it.ts >= from }.sumOf { it.slip }, s.samples(from).sumOf { it.slip }, .001)
    }

    @Test fun `cancellare lo storico cancella tutto`() {
        val p = Prefs(ctx)
        p.appDays = mapOf(now to listOf("a" to h)); p.idle = listOf(now - h..now); p.lastDrainAlert = now; p.chargeLimit = 80
        store().clear()
        assertEquals(emptyMap<Long, Any>(), p.appDays); assertEquals(emptyList<LongRange>(), p.idle); assertEquals(0L, p.lastDrainAlert)
        assertEquals(80, p.chargeLimit) // le impostazioni restano
    }

    @Test fun `lo storico non cresce all'infinito`() {
        val s = store()
        val old = Fake(now - 44 * 24 * h, 60.0).run(30, 10.0, true).out
        old.forEach(s::add)
        assertEquals(30, s.samples().size)
        s.add(old.last().copy(ts = now + 3 * 24 * h))
        assertEquals(1, s.samples().size)
    }

    /** Senza sapere quali app erano aperte non si può dire chi consuma di nascosto. */
    @Test fun `conti di Android confrontabili solo se Pila ha visto tutto`() {
        val a = now - 20 * h
        val s = Fake(a, 90.0).run(60, 10.0, true).run(600, .8, false).run(60, 10.0, true).add(true).out
        assertEquals(true, Analyzer.covered(s, a, a))
        assertEquals(false, Analyzer.covered(s, a, a + 2 * h))                  // Android ha dimenticato un'ora di schermo acceso
        assertEquals(false, Analyzer.covered(s, a - 3 * h, a - 3 * h))          // Pila non c'era ancora
        val blind = s.toMutableList().also { l -> l.subList(100, 300).clear(); l[100] = l[100].copy(gap = true) }
        assertEquals(false, Analyzer.covered(blind, a, a))                      // tre ore senza letture
    }

    @Test fun `i dati di un altro telefono non contano qui`() {
        val p = Prefs(ctx)
        ctx.getSharedPreferences("pila", 0).edit().remove("model").commit() // l'app di prova si è già avviata
        p.currentFactor = 2; p.designMah = 5000; p.chargeLimit = 80
        assertEquals(false, p.foreign("A")); assertEquals(2, p.currentFactor)   // primo avvio con questa versione
        assertEquals(false, p.foreign("A"))
        assertEquals(true, p.foreign("B")); assertEquals(0, p.currentFactor); assertEquals(0, p.designMah); assertEquals(80, p.chargeLimit)
    }
}
