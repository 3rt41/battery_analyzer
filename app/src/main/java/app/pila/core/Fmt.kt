package app.pila.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object Fmt {
    private val it = Locale.ITALY

    fun dec(v: Double): String = String.format(it, "%.1f", v)
    fun dec2(v: Double): String = String.format(it, "%.2f", v)
    fun int(v: Double): String = String.format(it, "%,d", v.roundToInt())

    fun watts(v: Double): String = if (v >= 100) int(v) else dec(v)

    fun duration(ms: Long): String {
        val m = (ms / 60_000.0).roundToInt()
        return when {
            ms in 1 until 60_000 -> "meno di 1 min"
            m < 60 -> "$m min"
            m < 48 * 60 -> "${m / 60}h ${(m % 60).toString().padStart(2, '0')}m"
            else -> "${m / 1440}g ${m % 1440 / 60}h"
        }
    }

    /** Durate brevi, coi secondi: 4:30 min. */
    fun minutes(ms: Long): String {
        val s = (ms / 1000.0).roundToInt()
        return if (s >= 3600) duration(ms) else "${s / 60}:${(s % 60).toString().padStart(2, '0')} min"
    }

    /** Una stima non merita il minuto esatto. */
    fun roughly(h: Double): String {
        val step = if (h >= 10) 60 else if (h >= 1) 10 else 5
        val m = maxOf(step, (h * 60 / step).roundToInt() * step)
        return if (h >= 10 && m < 48 * 60) "${m / 60} ore" else duration(m * 60_000L)
    }

    fun bytes(b: Long): String = when {
        b >= 1_000_000_000 -> dec(b / 1e9) + " GB"
        b >= 1_000_000 -> int(b / 1e6) + " MB"
        else -> int(b / 1e3) + " kB"
    }

    fun time(ts: Long): String = SimpleDateFormat("HH:mm", it).format(Date(ts))
    fun day(ts: Long): String = SimpleDateFormat("EEE", it).format(Date(ts))
    fun dayTime(ts: Long): String = SimpleDateFormat("EEE d MMM, HH:mm", it).format(Date(ts)).replaceFirstChar { c -> c.uppercase() }

    fun chargeSpeed(w: Double): String = when {
        w < 0.5 -> "Quasi ferma"
        w < 6 -> "Lenta"
        w < 13 -> "Normale"
        w < 25 -> "Veloce"
        w < 50 -> "Molto veloce"
        else -> "Ultra veloce"
    }
}
