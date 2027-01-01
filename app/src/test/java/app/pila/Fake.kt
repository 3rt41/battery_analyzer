package app.pila

import app.pila.core.Analyzer
import app.pila.core.Sample

/** Costruisce serie di letture plausibili per una batteria da [full] mAh. */
class Fake(var ts: Long, var level: Double = 100.0, val full: Double = 4700.0) {
    val out = ArrayList<Sample>()
    private var up = 1_000_000L
    private val boot = ts - 5_000_000

    fun run(minutes: Int, pctPerHour: Double, screen: Boolean, plugged: Int = 0, awake: Double = if (screen || plugged > 0) 1.0 else 0.1,
            temp: Int = 310, bright: Int = 45, signal: Int = 3, step: Int = 1, watts: (Double) -> Double = { pctPerHour / 100 * full / 1000 * 3.9 }): Fake {
        var m = 0
        while (m < minutes) {
            add(screen, plugged, temp, bright, signal, watts(level))
            level = (level + (if (plugged > 0) 1 else -1) * pctPerHour * step / 60).coerceIn(0.0, 100.0)
            ts += step * 60_000L
            up += (step * 60_000L * awake).toLong()
            m += step
        }
        return this
    }

    fun add(screen: Boolean, plugged: Int = 0, temp: Int = 310, bright: Int = 45, signal: Int = 3, w: Double = 1.0, gap: Boolean = false): Fake {
        val mv = 3700 + (level * 6).toInt()
        val ma = (w / mv * 1e6).toInt() * if (plugged > 0) 1 else -1
        out += Sample(ts, ts - boot, up, level.toInt(), (level / 100 * full * 1000).toLong(), ma, mv, temp, plugged, screen, bright, signal, gap)
        return this
    }
}

/** Le letture con i silenzi riparati, come le tiene in memoria l'archivio. */
fun repair(s: List<Sample>): List<Sample> = s.fold(ArrayList()) { out, b -> out.lastOrNull()?.let { Analyzer.bridge(it, b) }?.let(out::add); out += b; out }
