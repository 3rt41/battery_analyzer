package app.pila

import app.pila.core.UseChunk
import app.pila.core.UseSpan
import app.pila.core.Uses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class UsesTest {
    private val rome = TimeZone.getTimeZone("Europe/Rome")
    private val h = 3_600_000L
    private val d = 24 * h
    private fun at(y: Int, m: Int, day: Int, hour: Int = 0) = Calendar.getInstance(rome).apply { clear(); set(y, m - 1, day, hour, 0) }.timeInMillis

    @Test fun `un anno di Android riempie solo il tempo scoperto`() {
        val known = listOf(UseChunk(90 * d, 100 * d, mapOf("a" to 20 * h)))
        val got = Uses.fill(known, listOf(UseChunk(0, 100 * d, mapOf("a" to 110 * h, "b" to 9 * h)))).single()
        assertEquals(0L to 90 * d, got.start to got.end)
        assertEquals(mapOf("a" to 90 * h, "b" to 9 * h), got.apps)
    }

    @Test fun `giorni settimane e anni non si contano due volte`() {
        val day = UseChunk(13 * d, 14 * d, mapOf("a" to 2 * h))
        val week = UseChunk(7 * d, 14 * d, mapOf("a" to 14 * h))
        val year = UseChunk(0, 14 * d, mapOf("a" to 30 * h))
        val got = Uses.fill(emptyList(), listOf(day, week, year))
        assertEquals(30 * h, got.sumOf { it.apps["a"] ?: 0 })
        assertEquals(14 * d, got.sumOf { it.ms })
        // Rifatto il giorno dopo non aggiunge niente.
        assertEquals(emptyList<UseChunk>(), Uses.fill(got, listOf(day, week, year)))
    }

    @Test fun `un buco in mezzo si divide in proporzione e non supera il tempo che c'era`() {
        val got = Uses.fill(listOf(UseChunk(2 * d, 3 * d, emptyMap())), listOf(UseChunk(0, 4 * d, mapOf("a" to 90 * h))))
        assertEquals(listOf(48 * h, 24 * h), got.map { it.apps["a"] })
    }

    @Test fun `settimane dal lunedi e mesi di calendario anche a capodanno e con l'ora legale`() {
        val now = at(2027, 1, 1, 13)
        assertEquals(at(2026, 12, 28) to at(2027, 1, 4), Uses.bounds(UseSpan.WEEK, 0, now, rome))
        assertEquals(at(2026, 12, 21) to at(2026, 12, 28), Uses.bounds(UseSpan.WEEK, 1, now, rome))
        assertEquals(at(2026, 12, 1) to at(2027, 1, 1), Uses.bounds(UseSpan.MONTH, 1, now, rome))
        assertEquals(at(2026, 2, 1) to at(2026, 3, 1), Uses.bounds(UseSpan.MONTH, 1, at(2026, 3, 31, 9), rome))
        assertEquals(at(2026, 3, 23) to at(2026, 3, 30), Uses.bounds(UseSpan.WEEK, 0, at(2026, 3, 29, 20), rome))
    }

    @Test fun `somma il periodo ordina le app e media sui giorni conosciuti`() {
        val now = at(2027, 1, 1, 12)
        val all = listOf(
            UseChunk(at(2026, 12, 1), at(2026, 12, 29), mapOf("z" to 28 * h)),
            UseChunk(at(2026, 12, 30), at(2026, 12, 31), mapOf("a" to h, "b" to 3 * h)),
            UseChunk(at(2026, 12, 31), at(2027, 1, 1), mapOf("a" to 4 * h)),
            UseChunk(at(2027, 1, 1), now, mapOf("b" to h)),
        )
        val w = Uses.period(all, UseSpan.WEEK, 0, now, rome)
        // Del periodo lungo entra solo lunedì 28.
        assertEquals(listOf("a" to 5 * h, "b" to 4 * h, "z" to h), w.apps)
        assertEquals((10 * h / 3.5).toLong() / 1000, w.perDay / 1000)
        assertEquals(h, Uses.period(all, UseSpan.MONTH, 0, now, rome).total)
        assertEquals(at(2026, 12, 1), Uses.period(all, UseSpan.ALL, 0, now, rome).start)
        assertEquals(37 * h, Uses.period(all, UseSpan.ALL, 0, now, rome).total)
        assertEquals(1, Uses.depth(all, UseSpan.MONTH, now, rome))
        // Un mese intero in blocco non basta a parlare delle sue settimane.
        assertEquals(0, Uses.depth(all, UseSpan.WEEK, now, rome))
        assertTrue(Uses.period(emptyList(), UseSpan.WEEK, 0, now, rome).apps.isEmpty())
    }
}
