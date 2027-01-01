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
import app.pila.core.UseChunk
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
    private val helper = object : SQLiteOpenHelper(context, "pila.db", null, 6) {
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
            db.execSQL(USES)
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
            if (old < 5) db.execSQL("ALTER TABLE sample ADD COLUMN saver INTEGER DEFAULT 0")
            db.execSQL(USES)
        }
    }

    /** Letture corrette per le celle, con i silenzi già riparati. */
    private val cache = ArrayList<Sample>()
    private var loaded = false
    private var applied = CellScale()
    /** C'è stata almeno una lettura senza data: prima della prossima c'è un vuoto. */
    private var lost = false
    private val _version = MutableStateFlow(0)

    /** Cambia a ogni nuova lettura. */
    val version: StateFlow<Int> = _version

    @Synchronized
    private fun load() {
        val wanted = scale()
        if (loaded && wanted == applied) return
        cache.clear()
        marked = null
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

    /** @param raw lettura grezza: nel database resta com'è, in memoria va corretta per le celle. */
    @Synchronized
    fun add(raw: Sample) {
        load()
        // Dopo una batteria scollegata l'orologio riparte da anni fa: una lettura così cancellerebbe tutto lo storico.
        if (raw.ts < CLOCK) { lost = true; return }
        val s = if (lost) raw.copy(gap = true) else raw
        lost = false
        append(applied.apply(s))
        if (s.ts - cache.first().ts > KEEP_MS + DAY) cache.subList(0, cache.indexOfFirst { it.ts >= s.ts - KEEP_MS }).clear()
        helper.writableDatabase.insert("sample", null, ContentValues().apply {
            put("ts", s.ts); put("elapsed", s.elapsed); put("uptime", s.uptime); put("level", s.level)
            put("charge", s.chargeUah); put("ma", s.currentMa); put("mv", s.mv); put("temp", s.temp)
            put("plugged", s.plugged); put("screen", if (s.screenOn) Screen.ON else if (s.dark) Screen.DARK else Screen.OFF); put("bright", s.brightness)
            put("sig", s.signal); put("gap", if (s.gap) 1 else 0); put("net", s.net); put("saver", if (s.saver) 1 else 0)
        })
        _version.update { it + 1 }
    }

    private fun append(s: Sample) {
        marked = null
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

    /** Tutto lo storico con i ricalcoli segnati: una copia, buona fino alla prossima lettura. */
    private var marked: List<Sample>? = null

    @Synchronized
    fun samples(from: Long = 0): List<Sample> {
        load()
        marked?.let { return Analyzer.slice(it, from) }
        if (from <= 0) return Slips.mark(ArrayList(cache), reference()).also { marked = it }
        // Un ricalcolo si riconosce solo guardando la pausa intera: si parte dal suo inizio, e poi si ritaglia.
        val x = Analyzer.slice(cache, from)
        var a = cache.size - x.size
        while (a in 1..cache.lastIndex && !cache[a].gap && cache[a - 1].onBattery && !cache[a - 1].screenOn) a--
        return Analyzer.slice(Slips.mark(ArrayList(cache.subList(a, cache.size)), reference()), from)
    }

    fun addDoze(m: DozeMark) {
        helper.writableDatabase.insert("doze", null, ContentValues().apply { put("ts", m.ts); put("mode", m.mode); put("start", if (m.start) 1 else 0) })
        _version.update { it + 1 }
    }

    /** I cambi di doze da [from] in poi, e quello prima: dice com'era il telefono in quel momento. */
    fun doze(from: Long = 0): List<DozeMark> =
        helper.readableDatabase.rawQuery(
            "SELECT ts, mode, start FROM doze WHERE ts >= (SELECT COALESCE(MAX(ts), 0) FROM doze WHERE ts <= ?) ORDER BY ts", arrayOf(from.toString()),
        ).use { c ->
            List(c.count) { c.moveToNext(); DozeMark(c.getLong(0), c.getInt(1), c.getInt(2) == 1) }
        }

    @Synchronized
    fun last(): Sample? { load(); return cache.lastOrNull() }

    private var measured: List<CapacityMeasure>? = null

    /** @param m valori grezzi: la correzione per le celle si applica in lettura. */
    @Synchronized
    fun addMeasure(m: CapacityMeasure) {
        helper.writableDatabase.insertWithOnConflict(
            "measure", null,
            ContentValues().apply { put("start", m.start); put("points", m.points); put("counter", m.counterMah); put("current", m.currentMah) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        measured = null
    }

    @Synchronized
    fun rawMeasures(): List<CapacityMeasure> = measured ?:
        helper.readableDatabase.rawQuery("SELECT start, points, counter, current FROM measure ORDER BY start", null).use { c ->
            List(c.count) { c.moveToNext(); CapacityMeasure(c.getLong(0), c.getInt(1), c.getDouble(2), c.getDouble(3)) }
        }.also { measured = it }

    fun measures(): List<CapacityMeasure> = scale().let { k -> rawMeasures().map { it.scaled(k) } }

    private var used: List<UseChunk>? = null

    /** L'uso delle app da sempre, in ordine di tempo. */
    @Synchronized
    fun uses(): List<UseChunk> = used ?: helper.readableDatabase.rawQuery("SELECT start, until, pkg, ms FROM uses ORDER BY start", null).use { c ->
        val out = LinkedHashMap<Pair<Long, Long>, HashMap<String, Long>>()
        while (c.moveToNext()) out.getOrPut(c.getLong(0) to c.getLong(1)) { HashMap() }.let { if (!c.isNull(2) && c.getLong(3) > 0) it[c.getString(2)] = c.getLong(3) }
        out.map { (k, v) -> UseChunk(k.first, k.second, v) }
    }.also { used = it }

    /** I nomi al momento del salvataggio: servono per le app disinstallate dopo. */
    fun useNames(): Map<String, String> = helper.readableDatabase.rawQuery("SELECT pkg, MAX(label) FROM uses GROUP BY pkg", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1) ?: c.getString(0)) }
    }

    /** Un pezzo nuovo sostituisce quelli che stanno tutti al suo interno: il giorno contato da Pila vale più del riassunto di Android. */
    @Synchronized
    fun addUses(l: List<UseChunk>, label: (String) -> String) {
        if (l.isEmpty()) return
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for (x in l) {
                db.delete("uses", "start >= ? AND until <= ?", arrayOf("${x.start}", "${x.end}"))
                // Anche un periodo senza app è un periodo conosciuto.
                for ((pkg, ms) in x.apps.ifEmpty { mapOf("" to 0L) }) db.insertWithOnConflict("uses", null, ContentValues().apply {
                    put("start", x.start); put("until", x.end); put("pkg", pkg); put("ms", ms); put("label", if (pkg.isEmpty()) "" else label(pkg))
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        used = null
    }

    /** @param uses anche l'uso delle app: non riguarda la batteria, quindi cambiandola resta */
    @Synchronized
    fun clear(uses: Boolean = false) {
        if (uses) { helper.writableDatabase.delete("uses", null, null); used = null }
        helper.writableDatabase.apply { delete("sample", null, null); delete("measure", null, null); delete("doze", null, null) }
        prefs.forget()
        cache.clear()
        marked = null
        measured = null
        fullAge = 0
        loaded = true
        _version.update { it + 1 }
    }

    private companion object {
        const val DAY = 86_400_000L
        const val KEEP_MS = 45 * DAY

        /** 1 gennaio 2025: prima Pila non esisteva. */
        const val CLOCK = 1_735_689_600_000L

        /** Una riga per ricarica lunga: resta anche quando i campioni vecchi vengono eliminati. */
        const val USES = "CREATE TABLE uses(start INTEGER, until INTEGER, pkg TEXT, ms INTEGER, label TEXT, PRIMARY KEY(start, pkg))"
        const val MEASURE = "CREATE TABLE measure(start INTEGER PRIMARY KEY, points INTEGER, counter REAL, current REAL)"

        /** Una riga per ogni cambio di stato del doze. */
        const val DOZE = "CREATE TABLE doze(ts INTEGER NOT NULL, mode INTEGER, start INTEGER)"
    }
}
