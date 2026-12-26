package app.pila

import app.pila.core.Liquid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class LiquidTest {
    private val g = 9.81f
    private fun Liquid.run(seconds: Float, each: (Liquid) -> Unit = {}) = repeat((seconds * 60).toInt()) { step(1 / 60f); each(this) }
    private fun Liquid.lean(degrees: Double) = feel((g * sin(degrees * PI / 180)).toFloat(), (g * cos(degrees * PI / 180)).toFloat())

    @Test fun `la quantita di liquido resta quella della percentuale`() {
        val w = 1080f; val h = 900f
        for (deg in 0..350 step 25) for (fill in listOf(.03f, .2f, .5f, .83f, 1f)) {
            val a = (deg * PI / 180).toFloat()
            val d = Liquid.surface(w, h, a, fill)
            var inside = 0; val n = 200
            for (i in 0 until n) for (j in 0 until n) {
                val x = ((i + .5f) / n - .5f) * w; val y = ((j + .5f) / n - .5f) * h
                if (-x * sin(a) + y * cos(a) > d) inside++
            }
            assertEquals("$deg gradi, $fill", fill, inside / (n * n).toFloat(), .012f)
        }
    }

    @Test fun `gira, rimbalza oltre l'equilibrio e si calma`() {
        val l = Liquid()
        l.lean(90.0)
        var peak = 0f; var stir = 0f; var slosh = 0f
        l.run(3f) { peak = maxOf(peak, it.tilt); stir = maxOf(stir, it.stir); slosh = maxOf(slosh, abs(it.slosh)) }
        val quarter = (PI / 2).toFloat()
        assertTrue("$peak", peak > quarter * 1.2f); assertTrue(stir > .3f); assertTrue(slosh > .1f)
        l.run(6f)
        assertEquals(quarter, l.tilt, .02f); assertEquals(quarter, l.text, .02f)
        assertTrue(l.stir < .05f); assertTrue(abs(l.slosh) < .02f)
    }

    @Test fun `la scritta si gira a quarti, senza sfarfallare`() {
        val l = Liquid()
        l.lean(40.0); l.run(5f); assertEquals(0f, l.text, .01f); assertEquals((40 * PI / 180).toFloat(), l.tilt, .03f)
        l.lean(75.0); l.run(5f); assertEquals((PI / 2).toFloat(), l.text, .01f)
        l.lean(50.0); l.run(5f); assertEquals((PI / 2).toFloat(), l.text, .01f)
        l.lean(5.0); l.run(5f); assertEquals(0f, l.text, .01f)
    }

    @Test fun `gira dalla parte corta e resta fermo in piano`() {
        val l = Liquid()
        for (d in 0..360 step 15) { l.lean(d.toDouble()); l.run(.5f) }
        l.run(6f)
        assertEquals((2 * PI).toFloat(), l.tilt, .03f)
        l.feel(.3f, -.4f); l.run(3f)
        assertEquals((2 * PI).toFloat(), l.tilt, .03f)
    }

    @Test fun `un fotogramma lentissimo non la fa esplodere`() {
        val l = Liquid()
        l.lean(180.0); repeat(200) { l.step(5f) }
        assertTrue(abs(l.tilt) < 7f && !l.tilt.isNaN())
    }
}
