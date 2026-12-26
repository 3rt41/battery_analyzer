package app.pila.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Il liquido della batteria. Gli angoli sono in radianti, positivi in senso orario sullo schermo: zero è il telefono dritto.
 * La superficie è una molla poco smorzata che insegue la perpendicolare alla forza che il telefono sente davvero, scosse
 * comprese: per questo supera l'equilibrio, torna indietro e si calma da sola.
 */
class Liquid {
    /** Inclinazione della superficie. */
    var tilt = 0f; private set
    /** Onda stazionaria tra le pareti, da -1 a 1. */
    var slosh = 0f; private set
    /** Quanto è agitata la superficie, da 0 a 1. */
    var stir = 0f; private set
    /** Rotazione della scritta: va a quarti di giro. */
    var text = 0f; private set
    /** Fase dell'ondina a riposo, in giri. */
    var phase = 0.15f; private set

    private var target = 0f
    private var quarter = 0
    private var tiltV = 0f
    private var sloshV = 0f
    private var textV = 0f

    /** @param ax @param ay accelerometro in m/s², negli assi dello schermo */
    fun feel(ax: Float, ay: Float) {
        // Telefono in piano: non c'è un basso sullo schermo, si resta com'era.
        if (hypot(ax, ay) < FLAT) return
        target = near(atan2(ax, ay), target)
        // Si gira la scritta solo oltre i 60 gradi, così a metà strada non sfarfalla.
        if (abs(target - quarter * QUARTER) > PI.toFloat() / 3) quarter = round(target / QUARTER).toInt()
    }

    fun step(seconds: Float) {
        // Passi piccoli: la molla resta stabile anche se un fotogramma tarda.
        var left = seconds.coerceIn(0f, 0.1f)
        while (left > 0f) {
            val dt = min(left, 1f / 120)
            left -= dt
            val a = (target - tilt) * 42f - tiltV * 2.4f
            tiltV += a * dt
            tilt += tiltV * dt
            sloshV += (-slosh * 95f - sloshV * 2.2f - a * 0.55f) * dt
            slosh = (slosh + sloshV * dt).coerceIn(-1f, 1f)
            val want = min(1f, abs(tiltV) * 0.45f)
            stir += (want - stir) * (1 - exp(-dt * if (want > stir) 10f else 1.1f))
            textV += ((quarter * QUARTER - text) * 70f - textV * 12f) * dt
            text += textV * dt
            phase = (phase + dt * (0.22f + stir * 0.7f)) % 1000f
        }
    }

    companion object {
        private const val QUARTER = (PI / 2).toFloat()
        private const val FLAT = 2.5f

        /** L'angolo equivalente ad [a] più vicino a [to], per girare sempre dalla parte corta. */
        fun near(a: Float, to: Float): Float {
            val turn = (2 * PI).toFloat()
            return a + turn * round((to - a) / turn)
        }

        /**
         * Distanza della superficie dal centro, lungo la direzione del basso, perché il liquido inclinato di [tilt] occupi
         * sempre la quota [fill] di un riquadro [w] x [h].
         */
        fun surface(w: Float, h: Float, tilt: Float, fill: Float): Float {
            val x = abs(w * sin(tilt)); val y = abs(h * cos(tilt))
            val a = min(x, y); val b = maxOf(x, y)
            val f = fill.coerceIn(0f, 1f)
            val p = min(f, 1 - f)
            val depth = if (b <= 0f) 0f else if (p <= a / (2 * b)) sqrt(2 * a * b * p) else p * b + a / 2
            return ((a + b) / 2 - depth) * if (f <= .5f) 1 else -1
        }
    }
}
