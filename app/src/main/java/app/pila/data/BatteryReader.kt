package app.pila.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.KeyguardManager
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.Uri
import android.view.Display
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telephony.TelephonyManager
import app.pila.core.CellLayout
import app.pila.core.CellScale
import app.pila.core.CapacityMeasure
import app.pila.core.ChargeSession
import app.pila.core.Fmt
import app.pila.core.LevelCheck
import app.pila.core.Net
import app.pila.core.PhoneSpec
import app.pila.core.Phones
import app.pila.core.Protocol
import app.pila.core.Sample
import app.pila.core.Screen
import kotlin.math.abs
import kotlin.math.roundToInt

/** Dati che il sistema dichiara sulla batteria e che non serve registrare nel tempo. */
data class BatteryFacts(
    val designMah: Double?,
    val cycles: Int?,
    val officialHealth: Int?,
    val condition: Int,
    val phone: PhoneSpec? = null,
)

private val DARK_STATES = setOf(Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND)

class BatteryReader(private val ctx: Context, private val prefs: Prefs) {
    private val bm = ctx.getSystemService(BatteryManager::class.java)
    private val pm = ctx.getSystemService(PowerManager::class.java)
    private val dm = ctx.getSystemService(DisplayManager::class.java)
    private val km = ctx.getSystemService(KeyguardManager::class.java)
    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private val tm = ctx.getSystemService(TelephonyManager::class.java)

    private fun intent(): Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    /** Il risparmio energetico di Android, acceso a mano o da solo sotto una certa percentuale. */
    fun saver(): Boolean = pm.isPowerSaveMode

    /** 0 = sveglio, 1 = doze leggero (visibile da Android 13), 2 = profondo. */
    fun dozeMode(): Int = when {
        pm.isDeviceIdleMode -> 2
        Build.VERSION.SDK_INT >= 33 && pm.isDeviceLightIdleMode -> 1
        else -> 0
    }

    /**
     * Android considera il telefono "in uso" anche quando lo è solo lo schermo dell'auto: conta il display del telefono. Con
     * Android Auto e il telefono bloccato nessuno lo sta usando, anche se il display restasse formalmente acceso.
     */
    fun screen(): Int = when {
        !pm.isInteractive -> Screen.OFF
        dm.getDisplay(Display.DEFAULT_DISPLAY)?.state in DARK_STATES || km.isKeyguardLocked && inCar() -> Screen.DARK
        else -> Screen.ON
    }

    /** Android Auto attivo, dal punto d'accesso pubblico che usa anche la libreria CarConnection. */
    private fun inCar(): Boolean = runCatching {
        ctx.contentResolver.query(Uri.parse("content://androidx.car.app.connection"), arrayOf("CarConnectionState"), null, null, null)
            ?.use { it.moveToFirst() && it.getInt(0) == 2 }
    }.getOrNull() == true

    /** Lettura grezza, così come la dà il telefono. */
    fun read(screen: Int = screen(), gap: Boolean = false): Sample? {
        val screenOn = screen == Screen.ON
        val i = intent() ?: return null
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val raw = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        if (raw < 0) return null
        val level = (raw * 100f / scale).roundToInt()
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
        val charge = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        var mv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        if (mv in 1..20) mv *= 1000 // qualche telefono risponde in volt
        return Sample(
            ts = System.currentTimeMillis(),
            elapsed = SystemClock.elapsedRealtime(),
            uptime = SystemClock.uptimeMillis(),
            level = level,
            chargeUah = if (charge in 1..40_000_000) charge else 0,
            currentMa = current(status, screenOn),
            mv = mv,
            temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0),
            plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
            screenOn = screenOn,
            brightness = brightness(),
            signal = signal(),
            gap = gap,
            net = net(),
            dark = screen == Screen.DARK,
            saver = saver(),
        )
    }

    /** In aereo il modem è spento: non è un segnale assente, che invece costa perché lo si cerca di continuo. */
    private fun signal(): Int = runCatching {
        val plane = Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        if (Build.VERSION.SDK_INT >= 28 && !plane) tm?.signalStrength?.level else null
    }.getOrNull() ?: -1

    /**
     * Si guardano tutte le reti e non quella attiva: durante il doze Android la nasconde alle app, e sembrerebbe di essere
     * senza rete.
     */
    @Suppress("DEPRECATION")
    fun net(): Int = runCatching {
        val on = cm.allNetworks.mapNotNull(cm::getNetworkCapabilities).filter { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
        when {
            on.any { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } -> Net.WIFI
            on.any { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } -> Net.MOBILE
            on.isEmpty() -> Net.OFFLINE
            else -> Net.UNKNOWN
        }
    }.getOrDefault(Net.UNKNOWN)

    /** Correzione da applicare alle letture, secondo le celle impostate e ciò che le ricariche hanno mostrato. */
    fun scale(): CellScale {
        val base = if (series()) 2 else 1
        return CellScale(prefs.currentFactor.takeIf { it > 0 } ?: base, prefs.counterFactor.takeIf { it > 0 } ?: base)
    }

    fun series(): Boolean = when (prefs.cells) {
        CellLayout.SERIES -> true
        CellLayout.SINGLE, CellLayout.PARALLEL -> false
        CellLayout.AUTO -> knownPhone?.series == true
    }

    fun designMah(): Double? =
        prefs.designMah.takeIf { it > 0 }?.toDouble() ?: knownPhone?.designMah?.toDouble() ?: profileCapacity

    /**
     * La specifica dice µA, negativi in uscita, ma unità e segno cambiano da un produttore all'altro.
     * Il segno si prende dallo stato di carica; l'unità dall'ordine di grandezza: nessun telefono assorbe 20 A.
     */
    private fun current(status: Int, screenOn: Boolean): Int {
        fun usable(v: Int) = v != 0 && v != Int.MIN_VALUE
        val raw = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).takeIf(::usable)
            ?: bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE).takeIf(::usable) ?: return 0
        val a = abs(raw.toLong())
        if (a >= 20_000 && !prefs.microAmps) prefs.microAmps = true
        // A schermo spento pochi mA reali sono poche migliaia di µA: senza conferme non si può distinguere.
        if (!prefs.microAmps && a > 6_000 && !screenOn) return 0
        val ma = if (prefs.microAmps) a / 1000.0 else a.toDouble()
        return (if (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL) ma else -ma).roundToInt()
    }

    private fun brightness(): Int {
        val v = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        return if (v in 0..255) v * 100 / 255 else -1 // scale diverse: meglio ignorarla
    }

    fun msToFull(): Long? =
        if (Build.VERSION.SDK_INT >= 28) bm.computeChargeTimeRemaining().takeIf { it > 0 } else null

    fun facts(): BatteryFacts {
        val i = intent()
        return BatteryFacts(
            designMah = designMah(),
            cycles = i?.getIntExtra("android.os.extra.CYCLE_COUNT", 0)?.takeIf { it > 0 },
            officialHealth = officialHealth(),
            condition = i?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0) ?: 0,
            phone = phone(),
        )
    }

    /** Watt negoziati col caricatore: extra non documentati ma presenti in AOSP, in µA e µV. */
    fun offeredWatts(): Double? {
        val i = intent() ?: return null
        val ua = i.getIntExtra("max_charging_current", -1)
        val uv = i.getIntExtra("max_charging_voltage", -1)
        if (ua <= 0 || uv <= 0) return null
        return (ua / 1e6 * (uv / 1e6)).takeIf { it in 2.0..300.0 }
    }

    /** Tutto quello che serve per capire da lontano cosa dichiara davvero questo telefono. */
    fun diagnostics(measures: List<CapacityMeasure>, current: ChargeSession?, check: LevelCheck?): String {
        val i = intent()
        val k = scale()
        return buildString {
            appendLine("Pila, dati tecnici")
            appendLine("Modello: ${Build.BRAND} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, riconosciuto: ${knownPhone?.name ?: "no"}")
            appendLine("Livello: ${i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)}%, stato ${i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)}, spina ${i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)}")
            appendLine("CURRENT_NOW: ${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)}")
            appendLine("CURRENT_AVERAGE: ${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)}")
            appendLine("CHARGE_COUNTER: ${bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)}")
            appendLine("Tensione: ${i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)}")
            appendLine("Cicli: ${i?.getIntExtra("android.os.extra.CYCLE_COUNT", -1)}, salute di sistema: ${officialHealth()}")
            appendLine("Capacità: profilo $profileCapacity, in uso ${designMah()}")
            appendLine("Celle: ${prefs.cells}, corrente x${k.current}, carica x${k.counter}, unità µA ${prefs.microAmps}")
            current?.let {
                appendLine("Ultima ricarica: ${it.fromLevel}-${it.toLevel}%, contatore ${(it.addedMah / k.counter).roundToInt()}, corrente ${(it.currentMah / k.current).roundToInt()}, picco ${it.maxW.roundToInt()} W")
            }
            check?.let {
                fun r(v: Double?) = v?.let(Fmt::dec2) ?: "n/d"
                appendLine("Controllo sul livello: ${it.points} punti, ${it.levelW.roundToInt()} W contro ${it.sensorW.roundToInt()} W, corrente ${r(it.currentRatio)}, contatore ${r(it.counterRatio)}, decisi ${prefs.currentFactor}/${prefs.counterFactor}")
            }
            measures.takeLast(5).forEach { appendLine("Misura: ${it.points} punti, contatore ${it.counterMah.roundToInt()}, corrente ${it.currentMah.roundToInt()}") }
        }
    }

    private val knownPhone: PhoneSpec? by lazy {
        // Xiaomi, OnePlus, realme e altri mettono in MODEL un codice: il nome commerciale sta in queste proprietà.
        val props = listOf("ro.product.marketname", "ro.vendor.oplus.market.name", "ro.vivo.market.name", "ro.config.marketing_name")
            .mapNotNull { p ->
                runCatching { ProcessBuilder("getprop", p).start().inputStream.bufferedReader().use { it.readText().trim() } }.getOrNull()
            }
        val device = runCatching { Settings.Global.getString(ctx.contentResolver, "device_name") }.getOrNull()
        Phones.find(Build.BRAND, (listOf(Build.MODEL) + props + device).filterNot { it.isNullOrBlank() }.map { it!! })
    }

    fun phone(): PhoneSpec? {
        val w = prefs.maxChargeW
        val k = knownPhone
        return if (w == 0) k else PhoneSpec(k?.name ?: Build.MODEL, w, k?.protocol ?: Protocol.UNKNOWN, k?.designMah, k?.series == true)
    }

    /** BATTERY_PROPERTY_STATE_OF_HEALTH: Android 14+, solo con il permesso della modalità precisa. */
    private fun officialHealth(): Int? {
        if (Build.VERSION.SDK_INT < 34) return null
        return runCatching { bm.getIntProperty(10) }.getOrNull()?.takeIf { it in 1..100 }
    }

    /** Capacità nominale dichiarata dal produttore nel profilo energetico; 1000 è il segnaposto di AOSP. */
    val profileCapacity: Double? by lazy {
        runCatching {
            @SuppressLint("PrivateApi")
            val c = Class.forName("com.android.internal.os.PowerProfile")
            val o = c.getConstructor(Context::class.java).newInstance(ctx)
            c.getMethod("getBatteryCapacity").invoke(o) as Double
        }.getOrNull()?.takeIf { it > 1000 }
    }
}
