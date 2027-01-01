package app.pila

import android.database.sqlite.SQLiteDatabase
import app.pila.core.Analyzer
import app.pila.core.CapacityMeasure
import app.pila.core.CellLayout
import app.pila.core.CellScale
import app.pila.core.DozeMark
import app.pila.core.UseChunk
import app.pila.data.Prefs
import app.pila.data.Store
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StoreTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val now = System.currentTimeMillis()

    @Test fun `aggiorna il database della 1_1 tornando ai valori grezzi`() {
        ctx.getSharedPreferences("pila", 0).edit().putBoolean("dualCell", true).commit()
        val f = ctx.getDatabasePath("pila.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE sample(ts INTEGER NOT NULL, elapsed INTEGER, uptime INTEGER, level INTEGER, charge INTEGER, ma INTEGER, mv INTEGER, temp INTEGER, plugged INTEGER, screen INTEGER, bright INTEGER, sig INTEGER, gap INTEGER)")
            db.execSQL("CREATE TABLE capacity(start INTEGER PRIMARY KEY, mah REAL NOT NULL)")
            db.execSQL("INSERT INTO sample VALUES($now,1,1,50,2976000,-800,3900,300,0,1,40,3,0)")
            db.version = 1
        }
        val s = Store(ctx, Prefs(ctx)) { CellScale() }.samples().single()
        assertEquals(-400, s.currentMa); assertEquals(0L, s.chargeUah); assertEquals(50, s.level)
    }

    @Test fun `cambiare le celle ricalcola tutto lo storico`() {
        var k = CellScale()
        val store = Store(ctx, Prefs(ctx)) { k }
        store.add(Fake(now - 60_000, 50.0, 2400.0).add(true, w = 2.0).out.single())
        store.addMeasure(CapacityMeasure(now, 50, 1050.0, 1060.0))
        val ma = store.samples().single().currentMa
        k = CellScale(2, 2)
        assertEquals(ma * 2, store.samples().single().currentMa)
        assertEquals(2_400_000L, store.samples().single().chargeUah)
        assertEquals(2100.0, store.measures().single().counterMah, .1)
        store.add(Fake(now, 49.0, 2400.0).add(true, w = 2.0).out.single())
        assertEquals(2, store.samples().size); assertEquals(2_352_000L, store.last()!!.chargeUah)
        k = CellScale()
        assertEquals(ma, store.samples().first().currentMa)
    }

    @Test fun `il passaggio dalla 1_10 conserva le letture`() {
        val f = ctx.getDatabasePath("pila.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE sample(ts INTEGER NOT NULL, elapsed INTEGER, uptime INTEGER, level INTEGER, charge INTEGER, ma INTEGER, mv INTEGER, temp INTEGER, plugged INTEGER, screen INTEGER, bright INTEGER, sig INTEGER, gap INTEGER)")
            db.execSQL("CREATE TABLE measure(start INTEGER PRIMARY KEY, points INTEGER, counter REAL, current REAL)")
            db.execSQL("INSERT INTO sample VALUES($now,1,1,50,2976000,-800,3900,300,0,1,40,3,0)")
            db.execSQL("INSERT INTO measure VALUES($now,50,2300,2310)")
            db.version = 2
        }
        val store = Store(ctx, Prefs(ctx)) { CellScale() }
        val s = store.samples().single()
        assertEquals(-800, s.currentMa); assertEquals(2_976_000L, s.chargeUah); assertEquals(1, store.measures().size)
        store.addDoze(DozeMark(now, 2)); assertEquals(DozeMark(now, 2), store.doze().single())
        store.add(s.copy(ts = now + 1, elapsed = 2, net = 2)); assertEquals(listOf(0, 2), Store(ctx, Prefs(ctx)) { CellScale() }.samples().map { it.net })
        store.clear(); assertEquals(0, store.doze().size)
    }

    @Test fun `il passaggio dalla 1_39 conserva le letture`() {
        val f = ctx.getDatabasePath("pila.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE sample(ts INTEGER NOT NULL, elapsed INTEGER, uptime INTEGER, level INTEGER, charge INTEGER, ma INTEGER, mv INTEGER, temp INTEGER, plugged INTEGER, screen INTEGER, bright INTEGER, sig INTEGER, gap INTEGER, net INTEGER DEFAULT 0)")
            db.execSQL("CREATE TABLE measure(start INTEGER PRIMARY KEY, points INTEGER, counter REAL, current REAL)")
            db.execSQL("CREATE TABLE doze(ts INTEGER NOT NULL, mode INTEGER, start INTEGER)")
            db.execSQL("INSERT INTO sample VALUES($now,1,1,50,2976000,-800,3900,300,0,1,40,3,0,2)")
            db.version = 4
        }
        val store = Store(ctx, Prefs(ctx)) { CellScale() }
        val s = store.samples().single()
        assertEquals(-800, s.currentMa); assertEquals(2, s.net); assertEquals(false, s.saver)
        store.add(s.copy(ts = now + 1, elapsed = 2, saver = true))
        assertEquals(listOf(false, true), Store(ctx, Prefs(ctx)) { CellScale() }.samples().map { it.saver })
    }

    @Test fun `la copia in memoria è uguale allo storico riparato`() {
        val raw = Fake(now - 90 * 60_000, 80.0).run(5, 10.0, true).also { it.ts += 30 * 60_000 }.run(3, 1.0, false).run(4, 9.0, true).out
        val store = Store(ctx, Prefs(ctx)) { CellScale() }
        raw.forEach(store::add)
        assertEquals(repair(raw), store.samples())
        assertEquals(store.samples(), Store(ctx, Prefs(ctx)) { CellScale() }.samples())
        assertEquals(raw.takeLast(2), store.samples(raw[raw.size - 2].ts))
    }

    @Test fun `scegliere le celle azzera le conclusioni precedenti`() {
        val p = Prefs(ctx)
        p.currentFactor = 1; p.counterFactor = 1
        p.cells = CellLayout.SERIES
        assertEquals(CellLayout.SERIES, p.cells); assertEquals(0, p.currentFactor); assertEquals(0, p.counterFactor)
    }

    @Test fun `ore di schermo dagli eventi di Android`() {
        val ctx = RuntimeEnvironment.getApplication()
        val usm = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowUsageStatsManager>(ctx.getSystemService(android.app.usage.UsageStatsManager::class.java))
        val t = 1_750_000_000_000L
        fun event(sec: Int, type: Int) = usm.addEvent(
            org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder.buildEvent().setTimeStamp(t + sec * 1000L).setEventType(type).setPackage("a").setClass("b").build(),
        )
        // acceso 11 s e spento; riavvio, dove Android segna l'avvio dopo l'accensione dello schermo
        event(0, 15); event(11, 26); event(100, 15); event(112, 27); event(480, 16)
        // acceso, si spegne di colpo dopo l'ultima app aperta, poi riparte ed è ancora acceso
        event(600, 15); event(630, 1); event(900, 15); event(912, 27)
        val x = app.pila.data.UsageReader(ctx).timeline(t - 1000, t + 1_000_000)
        assertEquals(listOf(11L, 380L, 100L), x.screen.map { (it.last - it.first) / 1000 })
        // la prima non dice mai che è finita: chiusa la seconda, non c'è nessuna app davanti
        fun win(sec: Int, type: Int, p: String) = usm.addEvent(org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder.buildEvent().setTimeStamp(t + 2_000_000 + sec * 1000L).setEventType(type).setPackage(p).setClass(p).build())
        win(0, 1, "p"); win(10, 1, "q"); win(30, 2, "q"); win(5000, 16, "p")
        assertEquals(listOf("p" to 10L, "q" to 20L), app.pila.data.UsageReader(ctx).timeline(t + 2_000_000, t + 9_000_000).foreground.map { it.pkg to (it.end - it.start) / 1000 })
        assertEquals(t, x.screenFrom); assertEquals(listOf(t + 600_000..t + 900_000), x.unsure)
    }

    @Test fun `conta il display del telefono, non quello dell'auto`() {
        val r = app.pila.data.BatteryReader(ctx, Prefs(ctx))
        val display = ctx.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(0)
        val power = org.robolectric.Shadows.shadowOf(ctx.getSystemService(android.os.PowerManager::class.java))
        fun state(v: Int) = org.robolectric.Shadows.shadowOf(display).setState(v)
        state(2); assertEquals(1, r.screen())
        state(1); assertEquals(2, r.screen()) // attivo per Android, display spento
        power.turnScreenOn(false); assertEquals(0, r.screen())
        val store = Store(ctx, Prefs(ctx)) { CellScale() }
        val x = app.pila.core.Sample(now, 1, 1, 50, 0, 0, 3900, 300, 2, false, dark = true)
        store.add(x); store.add(x.copy(ts = now + 1, elapsed = 2, screenOn = true, dark = false)); store.add(x.copy(ts = now + 2, elapsed = 3, dark = false))
        assertEquals(store.samples(), Store(ctx, Prefs(ctx)) { CellScale() }.samples())
        assertEquals(listOf(true, false, false), store.samples().map { it.dark })
    }

    @Test fun `i giorni conclusi restano salvati app per app`() {
        val days = mapOf(1000L to listOf("a.b" to 5L, "c" to 7L), 2000L to listOf("d_e" to 9L))
        assertEquals(emptyMap<Long, Any>(), Prefs(ctx).appDays)
        Prefs(ctx).appDays = days
        assertEquals(days, Prefs(ctx).appDays)
    }

    /** Il conto di Pila contro uno indipendente che guarda ogni singolo secondo della giornata. */
    @Test fun `i minuti di ogni app contati secondo per secondo`() {
        val usm = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowUsageStatsManager>(ctx.getSystemService(android.app.usage.UsageStatsManager::class.java))
        val t = Analyzer.midnight(1_750_000_000_000L)
        val rnd = java.util.Random(7)
        val real = HashMap<String, Long>()
        var on = false; var top: String? = null
        fun event(sec: Int, type: Int, p: String) = usm.addEvent(org.robolectric.shadows.ShadowUsageStatsManager.EventBuilder.buildEvent().setTimeStamp(t + sec * 1000L).setEventType(type).setPackage(p).setClass(p).build())
        for (sec in 0 until 80_000) {
            val r = rnd.nextInt(1000)
            if (!on) { if (r < 5) { on = true; event(sec, 15, "android") } }
            else if (r < 8) { on = false; top?.let { event(sec, 2, it) }; top = null; event(sec, 16, "android") }
            else if (r < 90) { top?.let { event(sec, 2, it) }; top = "app" + rnd.nextInt(9); event(sec, 1, top!!) }
            else if (r < 95 && top != null) { event(sec, 2, top!!); top = null }
            if (on && top != null) real.merge(top!!, 1000L, Long::plus)
        }
        val x = app.pila.data.UsageReader(ctx).timeline(t, t + 80_000_000)
        val d = Analyzer.screenByDay(x.screen, t + 80_000_000, 1, apps = x.foreground).single().byApp()
        assertEquals(9, real.size); assertEquals(real, d.apps.toMap())
        assertEquals(real.values.sum(), d.ms)
        for ((p, ms) in d.apps) assertEquals(p, ms, d.times[p]!!.sumOf { it.last - it.first })
        println("eventi casuali: ${d.times.values.sumOf { it.size }} tratti, ${d.ms / 1000} s")
    }

    @Test fun `l'icona della Home segue il livello`() {
        val m = android.appwidget.AppWidgetManager.getInstance(ctx)
        val id = org.robolectric.Shadows.shadowOf(m).createWidget(app.pila.service.IconWidget::class.java, app.pila.R.layout.icon_widget)
        fun text() = org.robolectric.Shadows.shadowOf(m).getViewFor(id).findViewById<android.view.View>(app.pila.R.id.icon).contentDescription
        app.pila.service.IconWidget.show(ctx, 74, false)
        assertEquals("Pila, batteria al 74%", text())
        app.pila.service.IconWidget.show(ctx, 9, false)
        assertEquals("Pila, batteria al 9%", text())
    }

    @Test fun `il registro di un tratto`() {
        val f = Fake(now - 100 * 60_000, 70.0, 3076.0).run(10, 40.0, true).run(56, 26.6, false).run(20, 1.0, false)
        val store = Store(ctx, Prefs(ctx)) { CellScale() }
        f.out.forEach(store::add)
        val x = Analyzer.stretches(f.out, emptyList(), 3076.0).last()
        val ops = org.robolectric.Shadows.shadowOf(ctx.getSystemService(android.app.AppOpsManager::class.java))
        ops.setMode(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), ctx.packageName, android.app.AppOpsManager.MODE_ALLOWED)
        val s = app.pila.data.Explainer(store, app.pila.data.UsageReader(ctx)).explain(x, 3076.0)!!
        val whole = app.pila.data.Explainer(store, app.pila.data.UsageReader(ctx)).discharges(3076.0)
        assertEquals(true, whole.contains("App a schermo") && whole.contains("Punto per punto"))
        // Una scarica appena cominciata c'è lo stesso.
        val few = Store(ctx, Prefs(ctx)) { CellScale() }.apply { clear() }
        Fake(now - 30 * 60_000, 70.0, 3076.0).run(20, 10.0, true).out.forEach(few::add)
        assertEquals(true, app.pila.data.Explainer(few, app.pila.data.UsageReader(ctx)).discharges(3076.0).contains("Punto per punto"))
        assertEquals(true, s.log.contains("Eventi di Android")); assertEquals(true, s.log.lines().size > 40)
    }

    @Test fun `aggiorna il database della 1_66 senza perdere le letture`() {
        val f = ctx.getDatabasePath("pila.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE sample(ts INTEGER NOT NULL, elapsed INTEGER, uptime INTEGER, level INTEGER, charge INTEGER, ma INTEGER, mv INTEGER, temp INTEGER, plugged INTEGER, screen INTEGER, bright INTEGER, sig INTEGER, gap INTEGER, net INTEGER DEFAULT 0, saver INTEGER DEFAULT 0)")
            db.execSQL("CREATE TABLE measure(start INTEGER PRIMARY KEY, points INTEGER, counter REAL, current REAL)")
            db.execSQL("CREATE TABLE doze(ts INTEGER NOT NULL, mode INTEGER, start INTEGER)")
            db.execSQL("INSERT INTO sample VALUES($now,1,1,50,2976000,-800,3900,300,0,1,40,3,0,1,0)")
            db.version = 5
        }
        val st = Store(ctx, Prefs(ctx)) { CellScale() }
        assertEquals(50, st.samples().single().level)
        assertEquals(emptyList<UseChunk>(), st.uses())
    }

    @Test fun `l'uso delle app resta con il suo nome e sopravvive al cambio batteria`() {
        val d = 86_400_000L
        val st = Store(ctx, Prefs(ctx)) { CellScale() }
        st.addUses(listOf(UseChunk(0, d / 2, mapOf("a" to 5L)), UseChunk(d, 2 * d, emptyMap()))) { "Nome $it" }
        // Il giorno intero sostituisce il pezzo che conteneva.
        st.addUses(listOf(UseChunk(0, d, mapOf("a" to 9L, "b" to 3L)))) { "Nome $it" }
        st.clear()
        val again = Store(ctx, Prefs(ctx)) { CellScale() }
        assertEquals(listOf(UseChunk(0, d, mapOf("a" to 9L, "b" to 3L)), UseChunk(d, 2 * d, emptyMap())), again.uses())
        assertEquals("Nome a", again.useNames()["a"])
        again.clear(uses = true)
        assertEquals(0, again.uses().size)
    }
}
