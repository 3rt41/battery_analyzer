package app.pila.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.pila.MainActivity
import app.pila.PilaApp
import app.pila.R
import app.pila.core.Analyzer
import app.pila.core.Busy
import app.pila.core.CapacityMeasure
import app.pila.core.CellScale
import app.pila.core.Cells
import app.pila.core.DozeMark
import app.pila.core.DrainStats
import app.pila.core.Fmt
import app.pila.core.History
import app.pila.core.LevelCheck
import app.pila.core.LiveLevel
import app.pila.core.Sample
import app.pila.core.Screen
import kotlin.math.roundToInt

/**
 * Registra una lettura quando cambia qualcosa (livello, schermo, spina, doze), ogni 2 minuti a schermo acceso e ogni 30
 * secondi in carica. Non tiene wakelock e non mette sveglie: col telefono addormentato dorme anche lui.
 */
class MonitorService : Service() {
    private val app get() = application as PilaApp
    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var last: Sample? = null
    private var fullMah: Double? = null
    private var fullAt = 0L
    private var fullScale: CellScale? = null
    /** Watt dedotti dal livello, quando la corrente dichiarata non è credibile. */
    private var levelW: Double? = null
    private var limitNotified = false
    private var heatNotified = false
    private var dozeMode = 0
    /** Ultima notifica mostrata, e livello a batteria a cui si riferisce. */
    private var shown: Pair<String, String>? = null
    private var shownLevel = -1
    /** Livello e carica disegnati sull'icona della Home. */
    private var icon: Pair<Int, Boolean>? = null
    /** Da quando il telefono è a schermo spento e a batteria. */
    private var pauseAt: Long? = null
    private var litAt = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> {
                    litAt = SystemClock.elapsedRealtime()
                    record(Screen.ON, force = true)
                    // Collegando l'auto Android manda lo stesso avviso, ma il display del telefono resta spento.
                    handler.removeCallbacks(look)
                    handler.postDelayed(look, SETTLE + 1000)
                }
                Intent.ACTION_SCREEN_OFF -> record(Screen.OFF, force = true)
                Intent.ACTION_BATTERY_CHANGED -> if (worth(i)) record(screen(), force = false)
                PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED, LIGHT_DOZE -> doze(start = false)
                NETWORK -> if (app.battery.net() != last?.net) record(screen(), force = true)
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> if (app.battery.saver() != last?.saver) record(screen(), force = true)
                else -> record(screen(), force = false)
            }
        }
    }
    private val look = Runnable { screen().let { if ((it == Screen.ON) != last?.screenOn) record(it, force = true) } }
    private val tick = object : Runnable {
        override fun run() {
            record(screen(), force = false)
            schedule()
        }
    }

    /** Android manda questo avviso anche ogni pochi secondi: si decide da quello che contiene, senza interrogare nessuno. */
    private fun worth(i: Intent): Boolean {
        val p = last ?: return true
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val level = (i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100f / scale).roundToInt()
        return level != p.level || i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != p.plugged
    }

    private fun doze(start: Boolean) {
        val m = app.battery.dozeMode()
        if (!start && m == dozeMode) return
        dozeMode = m
        app.store.addDoze(DozeMark(System.currentTimeMillis(), m, start))
        // Una lettura a ogni passaggio, per sapere quanto cala la batteria durante il doze.
        if (!start) record(screen(), force = true)
    }

    /** Appena acceso il display può risultare ancora spento: per qualche secondo vale l'avviso di Android. */
    private fun screen() = app.battery.screen().let { if (it == Screen.DARK && SystemClock.elapsedRealtime() - litAt < SETTLE) Screen.ON else it }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm.createNotificationChannel(
            NotificationChannel(STATUS, "Stato in tempo reale", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        nm.createNotificationChannel(NotificationChannel(ALERTS, "Avvisi batteria", NotificationManager.IMPORTANCE_HIGH))
        ServiceCompat.startForeground(
            this, 1, status("Pila", "Monitoraggio attivo"),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        thread = HandlerThread("monitor").apply { start() }
        handler = Handler(thread.looper)
        handler.post {
            app.settle()
            runCatching { app.keepYesterday() }.onFailure { Log.w("Pila", "giorno", it) }
            val prev = app.store.last()
            // Un riavvio rapido del servizio non interrompe la serie.
            val gap = prev != null && System.currentTimeMillis() - prev.ts > 3 * 60_000
            app.battery.read(gap = gap)?.let { store(it) }
            doze(start = true)
            schedule()
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED); addAction(LIGHT_DOZE)
            addAction(NETWORK); addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        ContextCompat.registerReceiver(this, receiver, f, null, handler, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        unregisterReceiver(receiver)
        thread.quitSafely()
        super.onDestroy()
    }

    /** Tutto gira sul thread del monitor: niente concorrenza da gestire. */
    private fun record(screen: Int, force: Boolean) {
        val raw = app.battery.read(screen) ?: return
        val s = app.battery.scale().apply(raw)
        val p = last
        val changed = p == null || p.level != s.level || p.plugged != s.plugged || p.screenOn != s.screenOn || p.dark != s.dark
        if (!force && !changed && s.elapsed - p!!.elapsed < 20_000) return
        store(raw)
        if (!s.onBattery && p?.level != s.level) checkCharge()
        if (p != null && !p.onBattery && s.onBattery) chargeEnded()
        alerts(p, s)
        if (p != null && Analyzer.midnight(p.ts) != Analyzer.midnight(s.ts)) runCatching { app.keepYesterday(s.ts) }.onFailure { Log.w("Pila", "giorno", it) }
        pauseAt = if (s.screenOn || s.dark || !s.onBattery) null else pauseAt ?: s.elapsed
        if (p == null || p.screenOn != s.screenOn || p.dark != s.dark || p.plugged != s.plugged) schedule()
    }

    private fun store(raw: Sample) {
        app.store.add(raw)
        val s = app.battery.scale().apply(raw)
        last = s
        // A schermo spento nessuno la vede: si ridisegna alla riaccensione, e solo se è cambiato qualcosa.
        if (s.screenOn && icon != s.level to !s.onBattery) { icon = s.level to !s.onBattery; IconWidget.show(this, s.level, !s.onBattery) }
        runCatching { updateStatus(s) }.onFailure { Log.w("Pila", "notifica", it) }
    }

    private fun schedule() {
        handler.removeCallbacks(tick)
        val s = last ?: return
        // A schermo spento nessuno guarda: gli scatti di livello li annuncia già Android, e a carica finita non c'è più niente da misurare.
        if (!s.onBattery) handler.postDelayed(tick, if (s.screenOn) 30_000 else if (s.level < 100) 90_000 else 300_000) else if (s.screenOn || s.dark) handler.postDelayed(tick, 120_000)
    }

    /** Confronta le letture del telefono con la salita del livello: decide se raddoppiarle, e se fidarsene. */
    private fun checkCharge() {
        val design = app.battery.designMah() ?: return
        fun check() = LevelCheck.of(LevelCheck.lastCharge(app.store.samples(System.currentTimeMillis() - 86_400_000L)), full() ?: design)
        val c = check()?.takeIf { it.ready } ?: return
        val k = app.battery.scale()
        app.prefs.currentFactor = Cells.factor(c.currentRatio?.div(k.current), k.current)
        app.prefs.counterFactor = Cells.factor(c.counterRatio?.div(k.counter), k.counter)
        val now = if (app.battery.scale() == k) c else check() ?: return
        levelW = if (now.sensorOk == false) now.recentW else null
    }

    private fun lastSession() =
        Analyzer.sessions(app.store.samples(System.currentTimeMillis() - 2 * 86_400_000L)).lastOrNull()

    private fun chargeEnded() {
        val c = lastSession() ?: return
        checkCharge()
        levelW = null
        if (c.gained < 25) return
        // c è calcolata con la correzione in vigore prima del controllo: si rilegge per tornare ai valori grezzi.
        val now = lastSession() ?: return
        val k = app.battery.scale()
        app.store.addMeasure(CapacityMeasure(now.start, now.gained, now.addedMah / k.counter, now.currentMah / k.current))
        app.settle()
    }

    private fun full(): Double? {
        val now = System.currentTimeMillis()
        val k = app.battery.scale()
        if (now - fullAt > 6 * 3_600_000L || k != fullScale) {
            fullScale = k
            fullMah = app.health().run { fullMah ?: designMah }
            fullAt = now
        }
        return fullMah
    }

    private fun updateStatus(s: Sample) {
        if (!s.screenOn) return // nessuno la vede, si aggiorna alla riaccensione
        // A batteria si rifà solo quando scatta la percentuale.
        if (s.onBattery && s.level == shownLevel) return
        shownLevel = if (s.onBattery) s.level else -1
        val (title, text) = if (!s.onBattery) {
            val w = levelW ?: maxOf(0.0, s.watts)
            val left = if (app.stalled(s)) "non sale" + (if (app.battery.inCar()) ", Android Auto usa quasi tutto" else "")
                else app.msToFull(s)?.let { "piena tra ${Fmt.duration(it)}" }
            if (s.level >= 100) "100%" to "Carica completa"
            else "${LiveLevel.of(app.store.samples(s.ts - 3 * 3_600_000L), full())?.let { Fmt.dec2(it.percent) } ?: s.level}%, in carica a ${Fmt.watts(w)} W" to
                listOfNotNull(Fmt.chargeSpeed(w), left, "${Fmt.dec(s.temp / 10.0)} °C").joinToString(" · ")
        } else {
            val all = app.store.samples(s.ts - 5 * 86_400_000L)
            val d = Analyzer.lastDischarge(all)?.let { Analyzer.drain(Analyzer.slice(all, it.first, it.last), full()) }
            val left = Analyzer.hoursLeft(s.level, d?.mixedRate)?.let { ", dura ancora circa ${Fmt.roughly(it)}" } ?: ""
            "${s.level}%$left" to listOfNotNull(
                d?.let { "Schermo acceso ${Fmt.duration(it.onMs)}" },
                d?.onRate?.let { "${Fmt.dec(it)}%/h in uso" },
                d?.offRate?.let { "${Fmt.dec(it)}%/h a riposo" },
            ).joinToString(" · ")
        }
        if (shown == title to text) return
        shown = title to text
        nm.notify(1, status(title, text))
    }

    private fun alerts(p: Sample?, s: Sample) {
        if (s.onBattery) limitNotified = false
        val limit = app.prefs.chargeLimit
        if (limit > 0 && !s.onBattery && s.level >= limit && !limitNotified) {
            limitNotified = true
            alert(2, "Carica al ${s.level}%", "Hai raggiunto il limite che ti sei dato: puoi staccare il caricatore.")
        }
        if (s.temp < 420) heatNotified = false
        if (app.prefs.heatAlert && s.temp >= 450 && !heatNotified) {
            heatNotified = true
            alert(
                3, "Batteria a ${Fmt.dec(s.temp / 10.0)} °C",
                if (s.onBattery) "Chiudi le app pesanti e togli il telefono dal sole." else "Stacca il caricatore e lascia raffreddare il telefono.",
            )
        }
        if (app.prefs.drainAlert && p != null && !p.screenOn && s.screenOn && s.elapsed - (pauseAt ?: s.elapsed) >= DrainStats.JUDGE_OFF && s.ts - app.prefs.lastDrainAlert > 12 * 3_600_000L) {
            standbyDrain(s)
        }
    }

    /** Alla riaccensione controlla l'ultima pausa a schermo spento. */
    private fun standbyDrain(now: Sample) {
        val recent = app.store.samples(now.ts - 16 * 3_600_000L)
        val from = recent.subList(0, recent.lastIndex).indexOfLast { it.screenOn || !it.onBattery } + 1
        val pause = recent.subList(from, recent.size)
        if (!Analyzer.standbyAnomaly(Analyzer.drain(pause, full()))) return
        // Chi ascolta musica a schermo spento consuma, ed è giusto così: quel tempo non conta.
        val normal = app.prefs.normal
        val week = now.ts - History.DAYS * History.DAY
        val skip = if (normal.isEmpty() || !app.usage.granted()) Busy() else app.usage.timeline(week, now.ts).run {
            Analyzer.lenient(pause, full(), busy(normal, Analyzer.alwaysOn(app.store.samples(week), service.filterKeys { it in normal })))
        }
        val d = Analyzer.drain(pause, full(), skip)
        // Una pausa storta capita: si disturba solo se succede da giorni.
        if (Analyzer.standbyAnomaly(d) && Analyzer.history(app.store.samples(), now.ts, full(), skip).offDays >= History.REPEATED) {
            app.prefs.lastDrainAlert = now.ts
            alert(4, "Consumo anomalo a schermo spento", "${Fmt.dec(d.offPct)}% in ${Fmt.duration(d.offMs)}. Apri Pila per vedere la causa.")
        }
    }

    private fun open() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun status(title: String, text: String): Notification =
        NotificationCompat.Builder(this, STATUS).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setContentIntent(open())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()

    private fun alert(id: Int, title: String, text: String) = nm.notify(
        id,
        NotificationCompat.Builder(this, ALERTS).setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(open()).build(),
    )

    companion object {
        private const val STATUS = "status"
        private const val SETTLE = 5_000L
        /** Un avviso solo per ogni cambio di rete: un NetworkCallback ne manderebbe uno anche a ogni variazione del Wi-Fi. */
        @Suppress("DEPRECATION")
        private const val NETWORK = android.net.ConnectivityManager.CONNECTIVITY_ACTION
        /** Costante pubblica solo da Android 13. */
        private const val LIGHT_DOZE = "android.os.action.LIGHT_DEVICE_IDLE_MODE_CHANGED"
        private const val ALERTS = "alerts"

        fun start(c: Context) {
            runCatching { ContextCompat.startForegroundService(c, Intent(c, MonitorService::class.java)) }
                .onFailure { Log.w("Pila", "avvio rifiutato", it) }
        }
    }
}
