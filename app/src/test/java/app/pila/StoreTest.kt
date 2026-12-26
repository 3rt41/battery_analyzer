package app.pila

import android.database.sqlite.SQLiteDatabase
import app.pila.core.CapacityMeasure
import app.pila.core.CellLayout
import app.pila.core.CellScale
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

    @Test fun `scegliere le celle azzera le conclusioni precedenti`() {
        val p = Prefs(ctx)
        p.currentTotal = true; p.counterTotal = true
        p.cells = CellLayout.SERIES
        assertEquals(CellLayout.SERIES, p.cells); assertEquals(false, p.currentTotal); assertEquals(false, p.counterTotal)
    }
}
