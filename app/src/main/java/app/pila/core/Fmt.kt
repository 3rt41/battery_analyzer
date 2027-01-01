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

    /** Al secondo: "8 s", "3m 05s", "1h 31m 05s". */
    fun exact(ms: Long): String {
        val s = ms / 1000
        val two = { v: Long -> v.toString().padStart(2, '0') }
        return if (s < 60) "$s s" else if (s < 3600) "${s / 60}m ${two(s % 60)}s" else "${s / 3600}h ${two(s / 60 % 60)}m ${two(s % 60)}s"
    }
    fun timeSec(ts: Long): String = SimpleDateFormat("HH:mm:ss", it).format(Date(ts))

    fun duration(ms: Long): String {
        val m = (ms / 60_000.0).roundToInt()
        return when {
            ms in 1 until 60_000 -> "meno di 1 min"
            m < 60 -> "$m min"
            m < 48 * 60 -> "${m / 60}h ${(m % 60).toString().padStart(2, '0')}m"
            else -> "${m / 1440}g ${m % 1440 / 60}h"
        }
    }

    /** Somme di molti giorni: restano in ore, "112h" e non "4g 16h". */
    fun hours(ms: Long): String {
        val m = (ms / 60_000.0).roundToInt()
        return if (m >= 100 * 60) int(m / 60.0) + "h" else if (m >= 60) "${m / 60}h ${(m % 60).toString().padStart(2, '0')}m" else if (ms in 1 until 60_000) "<1 min" else "$m min"
    }
    fun date(ts: Long): String = SimpleDateFormat("d MMM yyyy", it).format(Date(ts))
    fun month(ts: Long): String = SimpleDateFormat("MMMM yyyy", it).format(Date(ts)).replaceFirstChar { c -> c.uppercase() }
    fun dayMonth(ts: Long): String = SimpleDateFormat("d MMM", it).format(Date(ts))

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
