package app.pila.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.pila.core.Sample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Archivio delle letture: SQLite più una copia in memoria, condivisa tra servizio e interfaccia.
 * Chiamare fuori dal thread principale.
 */
class Store(context: Context) {
    private val helper = object : SQLiteOpenHelper(context, "pila.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE sample(ts INTEGER NOT NULL, elapsed INTEGER, uptime INTEGER, level INTEGER, charge INTEGER, " +
                    "ma INTEGER, mv INTEGER, temp INTEGER, plugged INTEGER, screen INTEGER, bright INTEGER, sig INTEGER, gap INTEGER)",
            )
            db.execSQL("CREATE INDEX sample_ts ON sample(ts)")
            // Una misura di capacità per ricarica: resta anche quando i campioni vecchi vengono eliminati.
            db.execSQL("CREATE TABLE capacity(start INTEGER PRIMARY KEY, mah REAL NOT NULL)")
        }

        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    }

    private val cache = ArrayList<Sample>()
    private var loaded = false
    private val _version = MutableStateFlow(0)

    /** Cambia a ogni nuova lettura. */
    val version: StateFlow<Int> = _version

    @Synchronized
    private fun load() {
        if (loaded) return
        val db = helper.writableDatabase
        db.delete("sample", "ts < ?", arrayOf((System.currentTimeMillis() - KEEP_MS).toString()))
        db.rawQuery(
            "SELECT ts,elapsed,uptime,level,charge,ma,mv,temp,plugged,screen,bright,sig,gap FROM sample ORDER BY rowid", null,
        ).use { c ->
            while (c.moveToNext()) {
                val s = Sample(
                    c.getLong(0), c.getLong(1), c.getLong(2), c.getInt(3), c.getLong(4), c.getInt(5), c.getInt(6),
                    c.getInt(7), c.getInt(8), c.getInt(9) == 1, c.getInt(10), c.getInt(11), c.getInt(12) == 1,
                )
                // Se l'orologio è stato spostato indietro l'ordine salta: si scartano le letture "future".
                while (cache.isNotEmpty() && cache.last().ts > s.ts) cache.removeAt(cache.lastIndex)
                cache += s
            }
        }
        loaded = true
    }

    @Synchronized
    fun add(s: Sample) {
        load()
        while (cache.isNotEmpty() && cache.last().ts > s.ts) cache.removeAt(cache.lastIndex)
        cache += s
        helper.writableDatabase.insert("sample", null, ContentValues().apply {
            put("ts", s.ts); put("elapsed", s.elapsed); put("uptime", s.uptime); put("level", s.level)
            put("charge", s.chargeUah); put("ma", s.currentMa); put("mv", s.mv); put("temp", s.temp)
            put("plugged", s.plugged); put("screen", if (s.screenOn) 1 else 0); put("bright", s.brightness)
            put("sig", s.signal); put("gap", if (s.gap) 1 else 0)
        })
        _version.value++
    }

    @Synchronized
    fun samples(): List<Sample> { load(); return ArrayList(cache) }

    @Synchronized
    fun last(): Sample? { load(); return cache.lastOrNull() }

    /** Corregge le letture già salvate quando si scopre che la corrente era di una cella sola. */
    @Synchronized
    fun doubleCurrent() {
        load()
        helper.writableDatabase.execSQL("UPDATE sample SET ma = ma * 2")
        for (i in cache.indices) cache[i] = cache[i].let { it.copy(currentMa = it.currentMa * 2) }
        _version.value++
    }

    fun addCapacity(sessionStart: Long, mah: Double) {
        helper.writableDatabase.insertWithOnConflict(
            "capacity", null,
            ContentValues().apply { put("start", sessionStart); put("mah", mah) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun capacities(): List<Pair<Long, Double>> =
        helper.readableDatabase.rawQuery("SELECT start, mah FROM capacity ORDER BY start", null).use { c ->
            List(c.count) { c.moveToNext(); c.getLong(0) to c.getDouble(1) }
        }

    @Synchronized
    fun clear() {
        helper.writableDatabase.apply { delete("sample", null, null); delete("capacity", null, null) }
        cache.clear()
        loaded = true
        _version.value++
    }

    private companion object { const val KEEP_MS = 45L * 86_400_000 }
}
