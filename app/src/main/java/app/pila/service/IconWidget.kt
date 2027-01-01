package app.pila.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.util.Log
import android.widget.RemoteViews
import androidx.core.graphics.createBitmap
import app.pila.MainActivity
import app.pila.PilaApp
import app.pila.R
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Un'icona per la schermata Home che si riempie come la batteria e ne scrive il livello. Android non lascia cambiare l'icona
 * vera di un'app. Non si aggiorna da sola: la ridisegna il monitoraggio quando scatta la percentuale.
 */
class IconWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        val s = (c.applicationContext as PilaApp).battery.read() ?: return
        m.updateAppWidget(ids, view(c, s.level, !s.onBattery))
    }

    companion object {
        private fun me(c: Context) = ComponentName(c, IconWidget::class.java)

        /** Se l'icona non è sulla Home non si disegna nulla. */
        fun show(c: Context, level: Int, charging: Boolean) {
            runCatching {
                val m = AppWidgetManager.getInstance(c) ?: return
                val ids = m.getAppWidgetIds(me(c))
                if (ids.isNotEmpty()) m.updateAppWidget(ids, view(c, level, charging))
            }.onFailure { Log.w("Pila", "icona", it) }
        }

        fun canPin(c: Context) = runCatching { AppWidgetManager.getInstance(c)?.isRequestPinAppWidgetSupported }.getOrNull() == true

        fun pin(c: Context) = runCatching { AppWidgetManager.getInstance(c).requestPinAppWidget(me(c), null, null) }.getOrDefault(false)

        private fun view(c: Context, level: Int, charging: Boolean) = RemoteViews(c.packageName, R.layout.icon_widget).apply {
            setImageViewBitmap(R.id.icon, cell(c, level, charging))
            setContentDescription(R.id.icon, "Pila, batteria al $level%")
            setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }

        /**
         * La cella intera: icona e nome, come li mette la Home. Un widget la riempirebbe tutta e accanto alle app sembrerebbe più
         * grande e più in basso. Le proporzioni sono misurate su ColorOS: cella larga 206, icona 162, nome a 37 sotto l'icona.
         */
        fun cell(c: Context, level: Int, charging: Boolean, scale: Int = 2): Bitmap {
            val k = scale.toFloat()
            val b = createBitmap(206 * scale, 226 * scale)
            val g = Canvas(b)
            g.drawBitmap(draw(c, level, charging, 162 * scale), 22 * k, 0f, null)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = 0xFFFFFFFF.toInt()
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            p.textAlign = Paint.Align.CENTER
            p.textSize = 36 * k
            p.setShadowLayer(3 * k, 0f, k, 0x66000000)
            g.drawText("Pila", 103 * k, 213.5f * k, p)
            return b
        }

        /** La pila del logo: si svuota col livello, ha bollicine finché c'è carica e diventa rossa quando sta finendo. */
        fun draw(c: Context, level: Int, charging: Boolean, size: Int = 216): Bitmap {
            val b = createBitmap(size, size)
            val g = Canvas(b)
            g.scale(size / 162f, size / 162f) // disegnata su 162, la misura di un'icona
            val low = level <= 15 && !charging
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            fun fade(y0: Float, y1: Float, a: Long, z: Long) { p.shader = LinearGradient(0f, y0, 0f, y1, a.toInt(), z.toInt(), Shader.TileMode.CLAMP) }
            fun plain(color: Long) { p.shader = null; p.color = color.toInt() }

            fade(0f, 162f, 0xFF343C72, 0xFF171C38)
            g.drawRoundRect(0f, 0f, 162f, 162f, 35f, 35f, p)
            // Polo, guscio e interno.
            plain(0xFFFFFFFF)
            g.drawRoundRect(62f, 17f, 100f, 40f, 8f, 8f, p)
            g.drawRoundRect(29f, 29f, 133f, 147f, 31f, 31f, p)
            plain(0xFF1B2145)
            g.drawRoundRect(34.5f, 34.5f, 127.5f, 141.5f, 25.5f, 25.5f, p)

            val box = Path().apply { addRoundRect(38f, 38f, 124f, 138f, 22f, 22f, Path.Direction.CW) }
            val f = level.coerceIn(0, 100) / 100f
            // Quasi piena o quasi vuota non c'è spazio per l'onda.
            val amp = 4f * min(1f, min(f, 1 - f) * 8)
            val top = 138 - 100 * f
            fun wave(phase: Double, up: Float) = Path().apply {
                moveTo(38f, 138f)
                for (x in 38..124 step 2) lineTo(x.toFloat(), top - up + amp * sin((x - 38) / 86.0 * 2 * PI + phase).toFloat())
                lineTo(124f, 138f)
                close()
                op(box, Path.Op.INTERSECT)
            }
            if (amp > 0) { plain(if (low) 0xFF7E2F45 else 0xFF1F6F6B); g.drawPath(wave(PI, amp / 2), p) }
            if (low) fade(top, 138f, 0xFFFF6F78, 0xFFB93248) else fade(top, 138f, 0xFF2DB893, 0xFF0B6A5D)
            g.drawPath(wave(0.0, 0f), p)
            plain(0x59FFFFFF)
            for ((x, y, r) in listOf(Triple(51f, 126f, 3.6f), Triple(112f, 118f, 2.8f), Triple(104f, 129f, 2f), Triple(47f, 62f, 2.4f), Triple(114f, 54f, 3.2f)))
                if (y - r > top + amp + 3) g.drawCircle(x, y, r, p)

            plain(0xFFFFFFFF)
            p.typeface = runCatching { c.resources.getFont(R.font.display_800) }.getOrNull()
            p.textAlign = Paint.Align.CENTER
            p.textSize = if (level >= 100) 42f else if (charging) 52f else 58f
            p.letterSpacing = -.03f
            p.setShadowLayer(5f, 0f, 1.5f, 0x66062A30)
            g.drawText("$level", 80.5f, (if (charging) 103f else 88f) - (p.ascent() + p.descent()) / 2, p)
            if (charging) g.drawPath(Path().apply {
                moveTo(83.5f, 45f); lineTo(71f, 62f); lineTo(80f, 62f); lineTo(77.5f, 75f); lineTo(91f, 57.5f); lineTo(82f, 57.5f); close()
            }, p)
            return b
        }
    }
}
