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
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.pila.MainActivity
import app.pila.PilaApp
import app.pila.R
import app.pila.core.Analyzer
import app.pila.core.DrainStats
import app.pila.core.Fmt
import app.pila.core.Sample

/**
 * Registra una lettura quando cambia qualcosa (livello, schermo, spina) e ogni 30 secondi mentre lo schermo è
 * acceso o si è in carica. Non tiene wakelock: col telefono addormentato dorme anche lui.
 */
class MonitorService : Service() {
    private val app get() = application as PilaApp
    private val nm by lazy { getSystemService(NotificationManager::class.java) }
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var last: Sample? = null
    private var fullMah: Double? = null
    private var fullAt = 0L
    private var limitNotified = false
    private var heatNotified = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> record(true, force = true)
                Intent.ACTION_SCREEN_OFF -> record(false, force = true)
                else -> record(interactive(), force = false)
            }
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            record(interactive(), force = false)
            schedule()
        }
    }

    private fun interactive() = getSystemService(PowerManager::class.java).isInteractive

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
            val prev = app.store.last()
            // Un riavvio rapido del servizio non interrompe la serie.
            val gap = prev != null && System.currentTimeMillis() - prev.ts > 3 * 60_000
            checkDualCell()
            app.battery.read(gap = gap)?.let(::store)
            schedule()
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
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
    private fun record(screenOn: Boolean, force: Boolean) {
        val s = app.battery.read(screenOn) ?: return
        val p = last
        val changed = p == null || p.level != s.level || p.plugged != s.plugged || p.screenOn != s.screenOn
        if (!force && !changed && s.elapsed - p!!.elapsed < 20_000) return
        store(s)
        if (!s.onBattery) checkDualCell()
        if (p != null && !p.onBattery && s.onBattery) chargeEnded()
        alerts(p, s)
        if (p == null || p.screenOn != s.screenOn || p.plugged != s.plugged) schedule()
    }

    private fun store(s: Sample) {
        app.store.add(s)
        last = s
        runCatching { updateStatus(s) }.onFailure { Log.w("Pila", "notifica", it) }
    }

    private fun schedule() {
        handler.removeCallbacks(tick)
        val s = last ?: return
        if (s.screenOn || !s.onBattery) handler.postDelayed(tick, 30_000)
    }

    /** Alla prima ricarica utile scopre da solo se i watt vanno raddoppiati. */
    private fun checkDualCell() {
        if (app.prefs.dualCellDecided || app.battery.phone()?.maybeDualCell != true) return
        val design = app.battery.designMah() ?: return
        val recent = Analyzer.slice(app.store.samples(), System.currentTimeMillis() - 2 * 86_400_000L)
        val halved = Analyzer.sessions(recent).lastOrNull()?.let { Analyzer.halvedCurrent(it, design) } ?: return
        app.prefs.dualCell = halved
        if (halved) app.store.doubleCurrent()
    }

    private fun chargeEnded() {
        val recent = Analyzer.slice(app.store.samples(), System.currentTimeMillis() - 2 * 86_400_000L)
        val c = Analyzer.sessions(recent).lastOrNull() ?: return
        c.capacityMah?.let { app.store.addCapacity(c.start, it) }
    }

    private fun full(): Double? {
        val now = System.currentTimeMillis()
        if (now - fullAt > 6 * 3_600_000L || fullMah == null) {
            fullMah = app.health().run { fullMah ?: designMah }
            fullAt = now
        }
        return fullMah
    }

    private fun updateStatus(s: Sample) {
        if (!s.screenOn) return // nessuno la vede, si aggiorna alla riaccensione
        val (title, text) = if (!s.onBattery) {
            val left = app.battery.msToFull()?.let { "piena tra ${Fmt.duration(it)}" }
            if (s.level >= 100) "100%" to "Carica completa"
            else "${s.level}%, in carica a ${Fmt.watts(maxOf(0.0, s.watts))} W" to
                listOfNotNull(Fmt.chargeSpeed(maxOf(0.0, s.watts)), left, "${Fmt.dec(s.temp / 10.0)} °C").joinToString(" · ")
        } else {
            val all = app.store.samples()
            val d = Analyzer.lastDischarge(all)?.let { Analyzer.drain(Analyzer.slice(all, it.first, it.last), full()) }
            val left = Analyzer.hoursLeft(s.level, d?.mixedRate)?.let { ", dura ancora circa ${Fmt.roughly(it)}" } ?: ""
            "${s.level}%$left" to listOfNotNull(
                d?.let { "Schermo acceso ${Fmt.duration(it.onMs)}" },
                d?.onRate?.let { "${Fmt.dec(it)}%/h in uso" },
                d?.offRate?.let { "${Fmt.dec(it)}%/h a riposo" },
            ).joinToString(" · ")
        }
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
        if (app.prefs.drainAlert && p != null && !p.screenOn && s.screenOn && s.ts - app.prefs.lastDrainAlert > 12 * 3_600_000L) {
            standbyDrain(s)
        }
    }

    /** Alla riaccensione controlla l'ultima pausa a schermo spento. */
    private fun standbyDrain(now: Sample) {
        val recent = Analyzer.slice(app.store.samples(), now.ts - 16 * 3_600_000L)
        val from = recent.subList(0, recent.lastIndex).indexOfLast { it.screenOn || !it.onBattery } + 1
        val d = Analyzer.drain(recent.subList(from, recent.size), full())
        val rate = d.offRate ?: return
        if (d.offMs >= 2 * DrainStats.HOUR && rate > Analyzer.OFF_LIMITS[2]) {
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
        private const val ALERTS = "alerts"

        fun start(c: Context) {
            runCatching { ContextCompat.startForegroundService(c, Intent(c, MonitorService::class.java)) }
                .onFailure { Log.w("Pila", "avvio rifiutato", it) }
        }
    }
}
