package com.obdmonitor

import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/** Shared live state between the monitor service, the phone screen and the Android Auto screen. */
object VehicleState {
    val values = ConcurrentHashMap<Sig, Double>()
    @Volatile var running = false
    @Volatile var connected = false
    @Volatile var status = "Not monitoring"
    @Volatile var message = ""
    @Volatile var mil: Boolean? = null
    @Volatile var stored: List<String> = emptyList()
    @Volatile var pending: List<String> = emptyList()
    @Volatile var permanent: List<String> = emptyList()
    @Volatile var lastCheck = 0L
    @Volatile var fuelLitres: Double? = null
    /** Readings this truck doesn't provide; hidden on screen. */
    @Volatile var hidden: Set<Sig> = emptySet()
    @Volatile var weather: String? = null
    @Volatile var alerts: List<AlertEngine.Alert> = emptyList()

    @Volatile var clearRequested = false
    @Volatile var readRequested = false

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun notifyChanged() {
        main.post { for (l in listeners) try { l() } catch (_: Exception) {} }
    }

    fun reset() {
        running = false; connected = false
        values.clear(); alerts = emptyList(); mil = null; fuelLitres = null
        status = "Not monitoring"
        notifyChanged()
    }
}

object Dtc {
    private val known = mapOf(
        "P0101" to "Mass air flow sensor range or performance",
        "P0113" to "Intake air temperature sensor high input",
        "P0117" to "Coolant temperature sensor low input",
        "P0118" to "Coolant temperature sensor high input",
        "P0128" to "Coolant below thermostat temperature",
        "P0135" to "Oxygen sensor heater, bank 1 sensor 1",
        "P0141" to "Oxygen sensor heater, bank 1 sensor 2",
        "P0171" to "System too lean, bank 1",
        "P0172" to "System too rich, bank 1",
        "P0174" to "System too lean, bank 2",
        "P0175" to "System too rich, bank 2",
        "P0217" to "Engine overheat condition",
        "P0300" to "Random or multiple cylinder misfire",
        "P0301" to "Cylinder 1 misfire", "P0302" to "Cylinder 2 misfire",
        "P0303" to "Cylinder 3 misfire", "P0304" to "Cylinder 4 misfire",
        "P0305" to "Cylinder 5 misfire", "P0306" to "Cylinder 6 misfire",
        "P0307" to "Cylinder 7 misfire", "P0308" to "Cylinder 8 misfire",
        "P0335" to "Crankshaft position sensor circuit",
        "P0340" to "Camshaft position sensor circuit",
        "P0401" to "EGR flow insufficient",
        "P0420" to "Catalytic converter efficiency below threshold, bank 1",
        "P0430" to "Catalytic converter efficiency below threshold, bank 2",
        "P0440" to "Evaporative emission system malfunction",
        "P0442" to "Evaporative system small leak",
        "P0455" to "Evaporative system large leak",
        "P0456" to "Evaporative system very small leak",
        "P0500" to "Vehicle speed sensor",
        "P0505" to "Idle air control system",
        "P0507" to "Idle speed higher than expected",
        "P0520" to "Oil pressure sensor circuit",
        "P0521" to "Oil pressure sensor range or performance",
        "P0524" to "Engine oil pressure too low",
        "P0562" to "System voltage low",
        "P0563" to "System voltage high",
        "P0700" to "Transmission control system fault",
        "P0715" to "Transmission input speed sensor",
        "P0740" to "Torque converter clutch circuit",
    )

    fun describe(code: String): String = Vehicle.lookup(code)?.desc ?: known[code] ?: when (code.firstOrNull()) {
        'P' -> "Powertrain"; 'C' -> "Chassis"; 'B' -> "Body"; 'U' -> "Network"; else -> "Unknown"
    } + if (code.getOrNull(1) == '0') " code" else " manufacturer code"

    /** Vehicle-specific advice for a code, if the current vehicle profile has any. */
    fun tip(code: String): String? = Vehicle.lookup(code)?.tip

    /** "P0301" -> "P 0 3 0 1" so text-to-speech reads it clearly. */
    fun spoken(code: String) = code.toCharArray().joinToString(" ")

    /** Codes that mean "stop driving soon". */
    fun isSerious(code: String) = code in setOf("P0217", "P0524", "P0300", "P0335", "U0100") ||
        (code.startsWith("P030") && code != "P0300")
}
