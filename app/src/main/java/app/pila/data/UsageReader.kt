package app.pila.data

import android.annotation.SuppressLint
import android.Manifest
import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Process
import android.os.SystemClock
import app.pila.core.BackgroundUse
import app.pila.core.Busy
import app.pila.core.EventLog
import app.pila.core.Fmt
import app.pila.core.Span
import app.pila.core.UseEvent
import java.util.concurrent.TimeUnit

data class UsageTimeline(
    val foreground: List<Span>,
    val screen: List<LongRange>,
    /** Quando ogni app aveva un servizio attivo in primo piano. */
    val service: Map<String, List<LongRange>>,
    /** Da quando lo schermo è noto: Android dimentica gli eventi più vecchi di qualche giorno. */
    val screenFrom: Long? = null,
    /** Tratti in cui il telefono si è spento di colpo: Android non sa quando lo schermo ha smesso di essere acceso. */
    val unsure: List<LongRange> = emptyList(),
) {
    /** @param always app sempre attive: il loro tempo in background non si toglie */
    fun busy(pkgs: Set<String>, always: Set<String>) =
        Busy(foreground.filter { it.pkg in pkgs }.map { it.start..it.end }, service.filterKeys { it in pkgs && it !in always }.values.flatten())
}

/** I conti ufficiali di Android e da quando valgono. */
data class Accounts(val since: Long?, val list: List<BackgroundUse>)

/** Chi stava usando il telefono, e quando. Tutto passa da "Accesso ai dati di utilizzo". */
class UsageReader(private val ctx: Context) {
    private val pm = ctx.packageManager
    private val labels = HashMap<String, String>()

    fun granted(): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val m = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return m == AppOpsManager.MODE_ALLOWED ||
            (m == AppOpsManager.MODE_DEFAULT && has(Manifest.permission.PACKAGE_USAGE_STATS))
    }

    fun preciseGranted() = has(Manifest.permission.BATTERY_STATS) && has(Manifest.permission.DUMP) &&
        has("android.permission.INTERACT_ACROSS_USERS") && granted()

    private fun has(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    @Synchronized
    fun label(pkg: String): String = labels.getOrPut(pkg) {
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    }

    fun installed(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0).enabled }.getOrDefault(false)

    private val log = EventLog(::read)

    /** Solo i tipi che servono a [timeline]. */
    private fun read(from: Long, to: Long): List<UseEvent>? {
        val l = ctx.getSystemService(UsageStatsManager::class.java).queryEvents(from, to) ?: return null
        val e = UsageEvents.Event()
        val out = ArrayList<UseEvent>()
        // Gli stessi pochi nomi si ripetono migliaia di volte: se ne tiene uno solo.
        val names = HashMap<String, String>()
        fun one(s: String?) = (s ?: "").let { names.getOrPut(it) { it } }
        while (l.hasNextEvent()) {
            l.getNextEvent(e)
            if (e.eventType in USED) out += UseEvent(e.eventType, e.timeStamp, one(e.packageName), one(e.className))
        }
        return out
    }

    /** Ciò che si ricava dal registro già letto coincide con una lettura da capo? Solo per i dati tecnici. */
    fun faithful(from: Long): Boolean {
        val to = System.currentTimeMillis()
        return timeline(from, to) == timeline(read(from, to), from, to)
    }

    fun timeline(from: Long, to: Long): UsageTimeline = timeline(log.get(from, to, System.currentTimeMillis(), SystemClock.elapsedRealtime()), from, to)

    private fun timeline(events: List<UseEvent>?, from: Long, to: Long): UsageTimeline {
        val fg = ArrayList<Span>()
        val screen = ArrayList<LongRange>()
        val service = HashMap<String, ArrayList<LongRange>>()
        val running = HashMap<String, HashSet<String>>()
        val started = HashMap<String, Long>()
        var pkg: String? = null
        var cls: String? = null
        var since = 0L
        var lit = 0L
        var known: Long? = null
        val unsure = ArrayList<LongRange>()

        fun close(at: Long) {
            pkg?.let { if (at > since) fg += Span(it, since, at) }
            pkg = null
        }
        fun dark(at: Long) {
            if (lit > 0 && at > lit) screen += lit..at
            lit = 0
        }

        fun stopped(p: String, at: Long) {
            val a = started.remove(p) ?: return
            if (at > a) service.getOrPut(p) { ArrayList() } += a..at
        }

        for (e in events ?: return UsageTimeline(fg, screen, service)) {
            val t = e.ts
            when (e.type) {
                ACTIVITY_RESUMED -> {
                    close(t); pkg = e.pkg; cls = e.cls; since = t
                }
                // Chiusa l'ultima aperta non si torna a quella di prima: Android non sempre avvisa quando finisce, e un'app
                // rimasta in sospeso si prenderebbe ore di schermo che nessuno ha guardato.
                ACTIVITY_PAUSED -> if (e.pkg == pkg && e.cls == cls) close(t)
                SCREEN_ON -> { known = known ?: t; if (lit > 0) unsure += lit..t; lit = t }
                SCREEN_OFF -> { known = known ?: t; close(t); dark(t) }
                SHUTDOWN -> { close(t); dark(t); started.keys.toList().forEach { stopped(it, t) }; running.clear() }
                SERVICE_START -> {
                    running.getOrPut(e.pkg) { HashSet() } += e.cls
                    started.getOrPut(e.pkg) { t }
                }
                SERVICE_STOP -> {
                    // Mai vista partire: era già attiva all'inizio del periodo.
                    val m = running.getOrPut(e.pkg) { started[e.pkg] = from; HashSet() }
                    m.remove(e.cls)
                    // Conta l'app una volta sola anche con più servizi attivi insieme.
                    if (m.isEmpty()) stopped(e.pkg, t)
                }
            }
        }
        close(to)
        dark(to)
        started.keys.toList().forEach { stopped(it, to) }
        service.remove(ctx.packageName)
        return UsageTimeline(fg, screen, service, known, unsure)
    }

    /** Indizi sul background: servizi attivi e traffico di rete, le due attività che impediscono il riposo. */
    fun background(from: Long, to: Long, service: Map<String, List<LongRange>>): List<BackgroundUse> {
        val bytes = HashMap<String, Long>()
        // Ogni app compare in molte righe: il nome si chiede una volta sola.
        val owner = HashMap<Int, String>()
        val nsm = ctx.getSystemService(NetworkStatsManager::class.java)
        @Suppress("DEPRECATION")
        for (type in intArrayOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) {
            runCatching {
                nsm.querySummary(type, null, from, to).use { stats ->
                    val b = NetworkStats.Bucket()
                    while (stats.hasNextBucket()) {
                        stats.getNextBucket(b)
                        if (b.state == NetworkStats.Bucket.STATE_FOREGROUND) continue
                        val p = owner.getOrPut(b.uid) { packageOf(b.uid) ?: "" }.ifEmpty { null } ?: continue
                        bytes.merge(p, b.rxBytes + b.txBytes, Long::plus)
                    }
                }
            }
        }
        bytes.remove(ctx.packageName)
        return (bytes.keys + service.keys)
            .map { BackgroundUse(it, label(it), bytes[it] ?: 0) }
            .filter { it.pkg in service || it.bytes >= 5_000_000 }
    }

    /** Traffico per app, compreso il sistema e l'hotspot, dal più grande. */
    fun traffic(from: Long, to: Long): List<Pair<String, Long>> {
        val by = HashMap<Int, Long>()
        val nsm = ctx.getSystemService(NetworkStatsManager::class.java)
        @Suppress("DEPRECATION")
        for (type in intArrayOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE)) runCatching {
            nsm.querySummary(type, null, from, to).use { stats ->
                val b = NetworkStats.Bucket()
                while (stats.hasNextBucket()) { stats.getNextBucket(b); by.merge(b.uid, b.rxBytes + b.txBytes, Long::plus) }
            }
        }
        return by.map { (uid, n) ->
            val name = when (uid) {
                NetworkStats.Bucket.UID_TETHERING -> "Hotspot"
                NetworkStats.Bucket.UID_REMOVED -> "App rimosse"
                else -> packageOf(uid)?.let(::label) ?: "Sistema ($uid)"
            }
            name to n
        }.sortedByDescending { it.second }
    }

    /** Le app con un servizio in primo piano usato da [from] in poi: vede anche quelli attivi da giorni, che non danno eventi. */
    fun servicesSince(from: Long): List<String> {
        if (android.os.Build.VERSION.SDK_INT < 29) return emptyList()
        return ctx.getSystemService(UsageStatsManager::class.java).queryUsageStats(UsageStatsManager.INTERVAL_DAILY, from - 86_400_000L, System.currentTimeMillis())
            .orEmpty().filter { it.lastTimeForegroundServiceUsed >= from }.map { it.packageName }.distinct().sorted()
    }

    /** Il registro di Android, una riga per evento. */
    fun events(from: Long, to: Long): List<String> {
        val l = ctx.getSystemService(UsageStatsManager::class.java).queryEvents(from, to) ?: return emptyList()
        val e = UsageEvents.Event()
        val out = ArrayList<String>()
        while (l.hasNextEvent()) {
            l.getNextEvent(e)
            val name = NAMES[e.eventType] ?: continue
            out += "${Fmt.timeSec(e.timeStamp)} $name" + if (e.packageName == "android") "" else " ${e.packageName} ${e.className?.substringAfterLast('.').orEmpty()}".trimEnd()
        }
        return out
    }

    private fun packageOf(uid: Int): String? {
        if (uid % 100_000 < Process.FIRST_APPLICATION_UID) return null
        return pm.getPackagesForUid(uid)?.firstOrNull()
    }

    /** I conti ufficiali di Android dall'ultima carica completa. Null se non accessibili. */
    fun precise(): Accounts? {
        if (!preciseGranted()) return null
        return runCatching {
            val proc = ProcessBuilder("/system/bin/dumpsys", "batterystats", "-c").redirectErrorStream(true).start()
            val stats = try {
                proc.inputStream.bufferedReader().useLines(BatteryStatsParser::parse)
            } finally {
                if (!proc.waitFor(2, TimeUnit.SECONDS)) proc.destroy()
            }
            val now = System.currentTimeMillis()
            val list = stats.uids.map { u ->
                val pkg = packageOf(u.uid)
                BackgroundUse(pkg ?: "", pkg?.let(::label) ?: BatteryStatsParser.systemName(u.uid), mah = u.mah, wakeMs = u.wakeMs)
            }.filter { it.mah!! >= 1 }
                .groupBy { it.label }
                .map { (_, l) -> l.first().copy(mah = l.sumOf { it.mah!! }, wakeMs = l.sumOf { it.wakeMs }) }
                .sortedByDescending { it.mah }
            Accounts(stats.since?.takeIf { it in now - 45 * 86_400_000L..now }, list)
        }.getOrNull()?.takeIf { it.list.isNotEmpty() }
    }

    // Costanti di UsageEvents.Event: alcune sono pubbliche solo da API 28/29, i valori sono sempre gli stessi.
    @SuppressLint("InlinedApi")
    private companion object {
        const val ACTIVITY_RESUMED = 1
        const val ACTIVITY_PAUSED = 2
        const val SCREEN_ON = 15
        const val SCREEN_OFF = 16
        const val SERVICE_START = 19
        const val SERVICE_STOP = 20
        const val SHUTDOWN = 26
        val USED = setOf(ACTIVITY_RESUMED, ACTIVITY_PAUSED, SCREEN_ON, SCREEN_OFF, SERVICE_START, SERVICE_STOP, SHUTDOWN)
        val NAMES = mapOf(
            ACTIVITY_RESUMED to "apre", ACTIVITY_PAUSED to "chiude", 7 to "tocco", 10 to "notifica vista", 12 to "notifica", SCREEN_ON to "SCHERMO ACCESO",
            SCREEN_OFF to "SCHERMO SPENTO", 17 to "blocco", 18 to "sblocco", SERVICE_START to "servizio avviato", SERVICE_STOP to "servizio fermato",
            SHUTDOWN to "SPEGNIMENTO", 27 to "AVVIO",
        )
    }
}
