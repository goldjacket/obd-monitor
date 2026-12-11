package com.obdmonitor

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import java.util.Locale

/**
 * Foreground service that stays connected to the OBD adapter, polls the car,
 * and hands every reading to the AlertEngine. Reconnects on its own.
 */
class MonitorService : Service() {
    companion object {
        const val ACTION_STOP = "com.obdmonitor.STOP"
        private const val EXTRA_BY_CAR = "byCar"
        private const val TAG = "MonitorService"

        fun start(ctx: Context, byCar: Boolean) {
            val i = Intent(ctx, MonitorService::class.java).putExtra(EXTRA_BY_CAR, byCar)
            try { ctx.startForegroundService(i) } catch (e: Exception) { Log.w(TAG, "Could not start", e) }
        }

        fun stop(ctx: Context) {
            Prefs.setStartedByCar(ctx, false)
            ctx.stopService(Intent(ctx, MonitorService::class.java))
        }
    }

    private var worker: Thread? = null
    @Volatile private var stopping = false
    @Volatile private var elm: ElmLink? = null
    private lateinit var alerts: AlertEngine
    private var isCan = true
    private var supported: Set<Int>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notifs.ensureChannels(this)
        Prefs.loadVehicle(this)
        alerts = AlertEngine(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.setStartedByCar(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(Notifs.ONGOING_ID, Notifs.ongoing(this, "Starting…"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed (Bluetooth permission missing?)", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent != null && intent.hasExtra(EXTRA_BY_CAR)) {
            Prefs.setStartedByCar(this, intent.getBooleanExtra(EXTRA_BY_CAR, false))
        }
        if (worker == null) {
            stopping = false
            VehicleState.running = true
            worker = Thread({ runLoop() }, "obd-monitor").also { it.start() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopping = true
        worker?.interrupt()
        elm?.close()
        worker = null
        alerts.shutdown()
        VehicleState.reset()
        super.onDestroy()
    }

    private fun status(text: String) {
        VehicleState.status = text
        if (stopping) return
        getSystemService(NotificationManager::class.java).notify(Notifs.ONGOING_ID, Notifs.ongoing(this, text))
        VehicleState.notifyChanged()
    }

    private fun runLoop() {
        try {
            val addr = Prefs.adapter(this)
            if (addr == null) {
                status("Choose your OBD adapter in the app first")
                alerts.say("Choose your O B D adapter in the app first.")
                Thread.sleep(5000)
                stopSelf()
                return
            }
            var everConnected = false
            var lostAt = 0L
            var lostAnnounced = false
            while (!stopping) {
                status("Connecting to ${Prefs.adapterName(this) ?: "adapter"}…")
                val e: ElmLink = if (Prefs.adapterType(this) == "classic") ElmClassic(this, addr) else ElmBle(this, addr)
                elm = e
                if (e.connect(15_000) && initElm(e)) {
                    lostAt = 0L
                    if (lostAnnounced) { alerts.clear("lost"); alerts.say("O B D adapter reconnected."); lostAnnounced = false }
                    if (!everConnected) { alerts.say("Car monitoring is on."); announceWeather() }
                    everConnected = true
                    VehicleState.connected = true
                    pollLoop(e)
                }
                e.close()
                elm = null
                VehicleState.connected = false
                VehicleState.values.clear()
                VehicleState.notifyChanged()
                if (stopping) break
                val now = System.currentTimeMillis()
                if (lostAt == 0L) lostAt = now
                // Started automatically and the adapter has been gone for 10 minutes: the truck is off
                if (Prefs.startedByCar(this) && now - lostAt > 10 * 60_000) {
                    status("Truck seems to be off. Monitoring stopped.")
                    stopSelf(); return
                }
                if (everConnected && !lostAnnounced && now - lostAt > 30_000) {
                    alerts.adapterLost(); lostAnnounced = true
                }
                status(if (everConnected) "Adapter disconnected, reconnecting…"
                    else if (Prefs.adapterType(this) == "classic") "Can't reach the adapter. Is it plugged in and paired in your phone's Bluetooth settings? Retrying…"
                    else "Can't reach the adapter. Is it plugged in and the car on? Retrying…")
                Thread.sleep(5000)
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            Log.e(TAG, "Monitor loop crashed", e)
            status("Stopped after an error: ${e.message}")
        }
    }

    private fun initElm(e: ElmLink): Boolean {
        e.send("ATZ", 5000) ?: return false
        Thread.sleep(300)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")) e.send(c, 3000) ?: return false
        supported = null
        return true
    }

    /** Asks the car which PIDs it supports. False if no ECU answers (ignition off). */
    private fun probeEcu(e: ElmLink): Boolean {
        val b = Elm.pidBytes(e.send("0100", 12_000), "00") ?: return false
        val sup = HashSet<Int>()
        addMask(sup, 0x00, b)
        var base = 0x00
        while (sup.contains(base + 0x20) && base < 0x60) {
            base += 0x20
            val hex = String.format(Locale.US, "%02X", base)
            val bb = Elm.pidBytes(e.send("01$hex", 4000), hex) ?: break
            addMask(sup, base, bb)
        }
        supported = sup
        // Hide readings this truck doesn't provide (and the duplicate air-fuel sensor style)
        val hide = Sig.values().filter { it.pidInt != null && it.pidInt !in sup }.toMutableSet()
        if (0x34 in sup) { hide += Sig.AF1V } ; if (0x38 in sup) { hide += Sig.AF2V }
        transFails = 0; toyotaFuelFails = 0
        VehicleState.hidden = hide
        val dp = Elm.clean(e.send("ATDPN", 3000) ?: "")
        isCan = dp.isEmpty() || dp.last() in "6789ABC"
        return true
    }

    private fun addMask(set: MutableSet<Int>, base: Int, b: IntArray) {
        for (i in 0 until minOf(4, b.size)) for (bit in 0 until 8) {
            if (b[i] and (0x80 shr bit) != 0) set.add(base + i * 8 + bit + 1)
        }
    }

    private fun pollLoop(e: ElmLink) {
        var ecuOk = false
        var cycle = 0
        var lastCodes = 0L
        var missing = 0
        while (!stopping && e.isConnected()) {
            if (!ecuOk) {
                status("Waiting for the car to answer (ignition on?)…")
                ecuOk = probeEcu(e)
                if (!ecuOk) {
                    if (!e.isConnected()) return
                    Thread.sleep(4000); continue
                }
                status("Monitoring")
                cycle = 0; lastCodes = 0L; missing = 0
            }
            if (VehicleState.clearRequested) {
                VehicleState.clearRequested = false
                val r = e.send("04", 6000)
                VehicleState.message = if (r != null && Elm.clean(r).contains("44")) "Codes cleared."
                else "The car didn't confirm. Engine off, ignition on, then try again."
                alerts.resetCodes()
                lastCodes = 0L
            }
            for (s in Sig.values()) {
                if (s.fast || cycle % 5 == 0) read(e, s)
                if (!e.isConnected() || stopping) return
            }
            if (cycle % 5 == 0) readMil(e)
            val now = System.currentTimeMillis()
            if (now - lastCodes > Prefs.codeCheckMin(this) * 60_000L || VehicleState.readRequested) {
                VehicleState.readRequested = false
                readCodes(e)
                lastCodes = now
            }
            if (VehicleState.values[Sig.RPM] == null && VehicleState.values[Sig.SPEED] == null) {
                if (++missing >= 3) { ecuOk = false; VehicleState.values.clear(); VehicleState.notifyChanged(); continue }
            } else missing = 0
            alerts.evaluate()
            VehicleState.notifyChanged()
            cycle++
        }
    }

    private fun read(e: ElmLink, s: Sig) {
        if (s == Sig.VOLTAGE) {
            val m = Regex("(\\d+(\\.\\d+)?)\\s*V", RegexOption.IGNORE_CASE).find(e.send("ATRV", 3000) ?: "")
            val v = m?.groupValues?.get(1)?.toDoubleOrNull()
            if (v != null) VehicleState.values[s] = v else VehicleState.values.remove(s)
            return
        }
        if (s == Sig.TRANS_PAN) { toyotaTrans(e); return }
        if (s == Sig.TRANS_CONV) return   // read together with TRANS_PAN
        val pid = s.pid ?: return
        val sup = supported
        var v: Double? = null
        if (sup == null || s.pidInt in sup) v = Elm.pidBytes(e.send("01$pid", 3000), pid)?.let { s.decode(it) }
        if (s == Sig.FUEL) {
            // Many 2007-2014 Toyotas (incl. the 2010 Tundra) don't report fuel level on standard OBD.
            // Ask the instrument cluster instead.
            val litres = if (v == null) toyotaFuelLitres(e) else v * Prefs.tankLitres(this) / 100
            VehicleState.fuelLitres = litres
            if (v == null && litres != null) v = (litres / Prefs.tankLitres(this) * 100).coerceIn(0.0, 100.0)
        }
        if (v != null) VehicleState.values[s] = v else VehicleState.values.remove(s)
    }

    private var toyotaFuelFails = 0

    /** Fuel from the Toyota combination meter (header 7C0, request 21 29). Reply A/2 = US gallons. */
    private fun toyotaFuelLitres(e: ElmLink): Double? {
        if (!isCan || Vehicle.current != Vehicle.TUNDRA_2010_57 || toyotaFuelFails >= 3) return null
        return try {
            e.send("ATSH7C0", 2000) ?: return null
            val h = Elm.joinFrames(e.send("2129", 3000))
            val i = h.indexOf("6129")
            val a = if (i >= 0 && h.length >= i + 6) h.substring(i + 4, i + 6).toIntOrNull(16) else null
            if (a == null) { toyotaFuelFails++; null } else { toyotaFuelFails = 0; a / 2.0 * 3.78541 }
        } finally {
            e.send("ATSH7DF", 2000)
            e.send("ATAR", 2000)
        }
    }

    private var transFails = 0

    /**
     * Transmission fluid temperatures from the Toyota transmission computer (header 7E1, request 21 82).
     * First value: oil pan sensor, second: torque converter outlet. Temp (°C) = raw × 0.007 − 40.
     */
    private fun toyotaTrans(e: ElmLink) {
        if (!isCan || Vehicle.current != Vehicle.TUNDRA_2010_57 || transFails >= 3) {
            VehicleState.values.remove(Sig.TRANS_PAN); VehicleState.values.remove(Sig.TRANS_CONV)
            VehicleState.hidden = VehicleState.hidden + Sig.TRANS_PAN + Sig.TRANS_CONV
            return
        }
        try {
            e.send("ATSH7E1", 2000) ?: return
            val h = Elm.joinFrames(e.send("2182", 4000))
            val i = h.indexOf("6182")
            val d = if (i >= 0) h.substring(i + 4) else ""
            fun temp(k: Int): Double? = (if (d.length >= k * 4 + 4) d.substring(k * 4, k * 4 + 4).toIntOrNull(16) else null)
                ?.let { it * 0.007 - 40 }?.takeIf { it in -40.0..200.0 }
            val pan = temp(0)
            val conv = temp(1)
            if (pan == null) { transFails++; VehicleState.values.remove(Sig.TRANS_PAN) } else { transFails = 0; VehicleState.values[Sig.TRANS_PAN] = pan }
            if (conv == null) VehicleState.values.remove(Sig.TRANS_CONV) else VehicleState.values[Sig.TRANS_CONV] = conv
        } finally {
            e.send("ATSH7DF", 2000)
            e.send("ATAR", 2000)
        }
    }

    private fun announceWeather() {
        if (!Prefs.weatherOn(this)) return
        Thread({
            val n = Weather.fetch(this) ?: return@Thread
            val imp = Prefs.imperial(this)
            VehicleState.weather = Weather.short(n, imp)
            VehicleState.notifyChanged()
            alerts.say(Weather.speech(n, imp))
        }, "weather").start()
    }

    private fun readMil(e: ElmLink) {
        val b = Elm.pidBytes(e.send("0101", 3000), "01")
        VehicleState.mil = b?.let { it[0] and 0x80 != 0 }
    }

    private fun readCodes(e: ElmLink) {
        val stored = Elm.parseDtcs(e.send("03", 6000), "43", isCan)
        val pending = Elm.parseDtcs(e.send("07", 6000), "47", isCan).filter { it !in stored }
        val permanent = Elm.parseDtcs(e.send("0A", 6000), "4A", isCan).filter { it !in stored && it !in pending }
        readMil(e)
        VehicleState.stored = stored
        VehicleState.pending = pending
        VehicleState.permanent = permanent
        VehicleState.lastCheck = System.currentTimeMillis()
        alerts.onCodes(VehicleState.mil, stored, pending, permanent)
    }
}
