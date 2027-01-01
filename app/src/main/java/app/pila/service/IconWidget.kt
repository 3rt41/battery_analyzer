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

        /** Stessi colori del pannello nella pagina Ora. */
        fun draw(c: Context, level: Int, charging: Boolean, size: Int = 216): Bitmap {
            val b = createBitmap(size, size)
            val g = Canvas(b)
            val n = size.toFloat()
            val low = level <= 15 && !charging
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val box = Path().apply { addRoundRect(0f, 0f, n, n, n * .215f, n * .215f, Path.Direction.CW) }
            p.color = 0xFF222849.toInt()
            g.drawPath(box, p)
            // Quasi pieno o quasi vuoto non c'è spazio per l'onda.
            val f = level.coerceIn(0, 100) / 100f
            val amp = n * .03f * min(1f, min(f, 1 - f) * 8)
            val y = n * (1 - f)
            val liquid = Path().apply {
                moveTo(0f, n)
                var x = 0f
                while (x <= n) { lineTo(x, y + amp * sin(x / n * 2 * PI).toFloat()); x += 2 }
                lineTo(n, n)
                close()
                op(box, Path.Op.INTERSECT)
            }
            p.shader = LinearGradient(0f, y, 0f, n, if (low) 0xFFC23A4B.toInt() else 0xFF15866D.toInt(), if (low) 0xFF7E2036.toInt() else 0xFF0B5A56.toInt(), Shader.TileMode.CLAMP)
            g.drawPath(liquid, p)
            p.shader = null
            p.color = 0xFFFFFFFF.toInt()
            p.typeface = runCatching { c.resources.getFont(R.font.display_800) }.getOrNull()
            p.textAlign = Paint.Align.CENTER
            p.textSize = n * if (level >= 100) .44f else .54f
            val middle = n * if (charging) .60f else .5f
            g.drawText("$level", n / 2, middle - (p.ascent() + p.descent()) / 2, p)
            if (charging) g.drawPath(Path().apply {
                // Un fulmine piccolo sopra il numero.
                val u = n * .012f; val ox = n / 2; val oy = n * .08f
                moveTo(ox + 2 * u, oy); lineTo(ox - 6 * u, oy + 11 * u); lineTo(ox - 0.5f * u, oy + 11 * u); lineTo(ox - 2 * u, oy + 20 * u)
                lineTo(ox + 6 * u, oy + 8 * u); lineTo(ox + 0.5f * u, oy + 8 * u); close()
            }, p)
            return b
        }
    }
}
