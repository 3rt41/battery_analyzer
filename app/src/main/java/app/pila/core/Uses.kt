package app.pila.core

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Quanto è stata sullo schermo ogni app in un periodo: un giorno contato da Pila, o un riassunto di Android per quelli prima. */
data class UseChunk(val start: Long, val end: Long, val apps: Map<String, Long>) {
    val ms get() = end - start
    fun share(a: Long, b: Long): Double = if (ms <= 0) 0.0 else (min(b, end) - max(a, start)).coerceAtLeast(0).toDouble() / ms
}

enum class UseSpan { WEEK, MONTH, ALL }

/** @param apps dalla più usata; [perDay] è la media sui giorni di cui si sa qualcosa */
data class UsePeriod(val start: Long, val end: Long, val apps: List<Pair<String, Long>>, val perDay: Long) {
    val total get() = apps.sumOf { it.second }
}

/** L'uso delle app nel tempo. */
object Uses {
    private const val DAY = 86_400_000L

    /**
     * Riempie con i riassunti di Android i periodi che non si conoscono. Un riassunto lungo, come quello di un anno, contiene anche
     * i giorni già noti: si tolgono, e quello che avanza è del tempo scoperto.
     * @param android dal più preciso: giorni, settimane, mesi, anni
     * @return solo i pezzi nuovi
     */
    fun fill(known: List<UseChunk>, android: List<UseChunk>): List<UseChunk> {
        val out = ArrayList<UseChunk>()
        for (b in android) {
            val seen = (known + out).filter { it.start < b.end && it.end > b.start }.sortedBy { it.start }
            val free = ArrayList<LongRange>()
            var at = b.start
            for (x in seen) { if (x.start > at) free += at..x.start; at = max(at, x.end) }
            if (at < b.end) free += at..b.end
            val open = free.sumOf { it.last - it.first }
            if (open <= 0) continue
            val had = HashMap<String, Double>()
            for (x in seen) x.share(b.start, b.end).let { k -> for ((p, ms) in x.apps) had.merge(p, ms * k, Double::plus) }
            // Lo schermo non può essere stato acceso più del tempo che c'era.
            val left = b.apps.mapValues { (p, ms) -> min(ms - (had[p] ?: 0.0), open.toDouble()) }.filterValues { it >= 1000 }
            for (f in free) {
                val k = (f.last - f.first).toDouble() / open
                out += UseChunk(f.first, f.last, left.mapValues { (_, ms) -> (ms * k).roundToLong() }.filterValues { it > 0 })
            }
        }
        return out.filter { it.ms >= 60_000 }
    }

    /** Settimane dal lunedì e mesi di calendario, [back] periodi fa. */
    fun bounds(span: UseSpan, back: Int, now: Long, tz: TimeZone = TimeZone.getDefault()): Pair<Long, Long> {
        if (span == UseSpan.ALL) return 0L to Long.MAX_VALUE
        val c = Calendar.getInstance(tz).apply { timeInMillis = Analyzer.midnight(now, 0, tz) }
        val unit = if (span == UseSpan.WEEK) {
            c.add(Calendar.DAY_OF_YEAR, -((c.get(Calendar.DAY_OF_WEEK) + 5) % 7)); Calendar.WEEK_OF_YEAR
        } else { c.set(Calendar.DAY_OF_MONTH, 1); Calendar.MONTH }
        c.add(unit, -back)
        val a = c.timeInMillis
        c.add(unit, 1)
        return a to c.timeInMillis
    }

    fun period(all: List<UseChunk>, span: UseSpan, back: Int, now: Long, tz: TimeZone = TimeZone.getDefault()): UsePeriod {
        val (a, b) = bounds(span, back, now, tz)
        val sum = HashMap<String, Double>()
        var time = 0.0
        var from = Long.MAX_VALUE
        for (x in all) {
            val k = x.share(a, b)
            if (k <= 0) continue
            from = min(from, max(a, x.start))
            time += x.ms * k
            for ((p, ms) in x.apps) sum.merge(p, ms * k, Double::plus)
        }
        val apps = sum.map { it.key to it.value.roundToLong() }.filter { it.second >= 1000 }.sortedByDescending { it.second }
        val days = max(1.0, time / DAY)
        return UsePeriod(if (from == Long.MAX_VALUE) a else from, min(b, now), apps, (apps.sumOf { it.second } / days).roundToLong())
    }

    /** Di quanti periodi si può tornare indietro: un riassunto di un anno non dice niente di una singola settimana. */
    fun depth(all: List<UseChunk>, span: UseSpan, now: Long, tz: TimeZone = TimeZone.getDefault()): Int {
        if (span == UseSpan.ALL) return 0
        val limit = if (span == UseSpan.WEEK) 8 * DAY else 32 * DAY
        val first = all.filter { it.ms <= limit && it.apps.isNotEmpty() }.minOfOrNull { it.start } ?: return 0
        var n = 0
        while (n < 600 && bounds(span, n, now, tz).first > first) n++
        return n
    }
}
