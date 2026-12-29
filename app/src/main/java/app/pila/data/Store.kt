package app.pila.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.pila.core.Analyzer
import app.pila.core.CapacityMeasure
import app.pila.core.CellScale
import app.pila.core.DozeMark
import app.pila.core.Episode
import app.pila.core.Slips
import app.pila.core.Sample
import app.pila.core.Screen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Archivio delle letture: SQLite più una copia in memoria, condivisa tra servizio e interfaccia.
 * Chiamare fuori dal thread principale.
 */
class Store(context: Context, private val prefs: Prefs, private val scale: () -> CellScale) {
    private val helper = object : SQLiteOpenHelper(context, "pila.db", null, 5) {
        // Ogni lettura è una scrittura: così non costringe la memoria a sincronizzarsi ogni volta.
        init { setWriteAheadLoggingEnabled(true) }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE sample(ts INTEGER NOT NULL, elapsed INTEGER, uptime INTEGER, level INTEGER, charge INTEGER, " +
                    "ma INTEGER, mv INTEGER, temp INTEGER, plugged INTEGER, screen INTEGER, bright INTEGER, sig INTEGER, gap INTEGER, net INTEGER DEFAULT 0, saver INTEGER DEFAULT 0)",
            )
            db.execSQL("CREATE INDEX sample_ts ON sample(ts)")
            db.execSQL(MEASURE)
            db.execSQL(DOZE)
        }

        /** La 1.1 salvava letture già corrette, a volte male: si tornano a grezze, e la carica dubbia si scarta. */
        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
            if (old < 2) {
                db.execSQL("UPDATE sample SET charge = 0")
                if (prefs.oldDoubled) db.execSQL("UPDATE sample SET ma = ma / 2")
                db.execSQL("DROP TABLE IF EXISTS capacity")
                db.execSQL(MEASURE)
            }
            if (old < 3) db.execSQL(DOZE)
            if (old < 4) db.execSQL("ALTER TABLE sample ADD COLUMN net INTEGER DEFAULT 0")
            db.execSQL("ALTER TABLE sample ADD COLUMN saver INTEGER DEFAULT 0")
        }
    }

    /** Letture corrette per le celle, con i silenzi già riparati. */
    private val cache = ArrayList<Sample>()
    private var loaded = false
    private var applied = CellScale()
    private val _version = MutableStateFlow(0)

    /** Cambia a ogni nuova lettura. */
    val version: StateFlow<Int> = _version

    @Synchronized
    private fun load() {
        val wanted = scale()
        if (loaded && wanted == applied) return
        cache.clear()
        fullAge = 0
        applied = wanted
        val db = helper.writableDatabase
        val old = arrayOf((System.currentTimeMillis() - KEEP_MS).toString())
        db.delete("sample", "ts < ?", old)
        db.delete("doze", "ts < ?", old)
        db.rawQuery(
            "SELECT ts,elapsed,uptime,level,charge,ma,mv,temp,plugged,screen,bright,sig,gap,net,saver FROM sample ORDER BY rowid", null,
        ).use { c ->
            while (c.moveToNext()) {
                val s = Sample(
                    c.getLong(0), c.getLong(1), c.getLong(2), c.getInt(3), c.getLong(4), c.getInt(5), c.getInt(6),
                    c.getInt(7), c.getInt(8), c.getInt(9) == 1, c.getInt(10), c.getInt(11), c.getInt(12) == 1, c.getInt(13), c.getInt(9) == Screen.DARK,
                    saver = c.getInt(14) == 1,
                ).let(applied::apply)
                append(s)
            }
        }
        loaded = true
    }

    /** @param s lettura grezza: nel database resta com'è, in memoria va corretta per le celle. */
    @Synchronized
    fun add(s: Sample) {
        load()
        append(applied.apply(s))
        helper.writableDatabase.insert("sample", null, ContentValues().apply {
            put("ts", s.ts); put("elapsed", s.elapsed); put("uptime", s.uptime); put("level", s.level)
            put("charge", s.chargeUah); put("ma", s.currentMa); put("mv", s.mv); put("temp", s.temp)
            put("plugged", s.plugged); put("screen", if (s.screenOn) Screen.ON else if (s.dark) Screen.DARK else Screen.OFF); put("bright", s.brightness)
            put("sig", s.signal); put("gap", if (s.gap) 1 else 0); put("net", s.net); put("saver", if (s.saver) 1 else 0)
        })
        _version.update { it + 1 }
    }

    private fun append(s: Sample) {
        // Se l'orologio è stato spostato indietro l'ordine salta: si scartano le letture "future".
        while (cache.isNotEmpty() && cache.last().ts > s.ts) cache.removeAt(cache.lastIndex)
        cache.lastOrNull()?.let { Analyzer.bridge(it, s) }?.let(cache::add)
        cache += s
    }

    private var full: Double? = null
    private var fullAge = 0

    /** Cambia piano: si ricalcola una volta ogni tanto, non a ogni lettura. */
    private fun reference(): Double? {
        if (fullAge-- <= 0) { full = Episode.fullCounter(cache.takeLast(2000)); fullAge = 200 }
        return full
    }

    @Synchronized
    fun samples(from: Long = 0): List<Sample> { load(); return Slips.mark(ArrayList(Analyzer.slice(cache, from)), reference()) }

    fun addDoze(m: DozeMark) {
        helper.writableDatabase.insert("doze", null, ContentValues().apply { put("ts", m.ts); put("mode", m.mode); put("start", if (m.start) 1 else 0) })
        _version.update { it + 1 }
    }

    fun doze(): List<DozeMark> =
        helper.readableDatabase.rawQuery("SELECT ts, mode, start FROM doze ORDER BY ts", null).use { c ->
            List(c.count) { c.moveToNext(); DozeMark(c.getLong(0), c.getInt(1), c.getInt(2) == 1) }
        }

    @Synchronized
    fun last(): Sample? { load(); return cache.lastOrNull() }

    /** @param m valori grezzi: la correzione per le celle si applica in lettura. */
    fun addMeasure(m: CapacityMeasure) {
        helper.writableDatabase.insertWithOnConflict(
            "measure", null,
            ContentValues().apply { put("start", m.start); put("points", m.points); put("counter", m.counterMah); put("current", m.currentMah) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun rawMeasures(): List<CapacityMeasure> =
        helper.readableDatabase.rawQuery("SELECT start, points, counter, current FROM measure ORDER BY start", null).use { c ->
            List(c.count) { c.moveToNext(); CapacityMeasure(c.getLong(0), c.getInt(1), c.getDouble(2), c.getDouble(3)) }
        }

    fun measures(): List<CapacityMeasure> = scale().let { k -> rawMeasures().map { it.scaled(k) } }

    @Synchronized
    fun clear() {
        helper.writableDatabase.apply { delete("sample", null, null); delete("measure", null, null); delete("doze", null, null) }
        cache.clear()
        fullAge = 0
        loaded = true
        _version.update { it + 1 }
    }

    private companion object {
        const val KEEP_MS = 45L * 86_400_000

        /** Una riga per ricarica lunga: resta anche quando i campioni vecchi vengono eliminati. */
        const val MEASURE = "CREATE TABLE measure(start INTEGER PRIMARY KEY, points INTEGER, counter REAL, current REAL)"

        /** Una riga per ogni cambio di stato del doze. */
        const val DOZE = "CREATE TABLE doze(ts INTEGER NOT NULL, mode INTEGER, start INTEGER)"
    }
}
