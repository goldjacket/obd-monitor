package com.obdmonitor

import java.util.Locale

/**
 * Live values read from the car, in display order. pid = standard mode 01 PID.
 * pid = null means a special reading: VOLTAGE comes from the adapter (ATRV), TRANS_* from the
 * Toyota transmission computer. A reading the truck doesn't support is hidden on screen.
 */
enum class Sig(
    val label: String,
    val pid: String?,
    val unit: String,
    val fast: Boolean,
    val group: String,
    private val calc: (IntArray) -> Double,
) {
    SPEED("Speed", "0D", "km/h", true, "Engine", { it[0].toDouble() }),
    RPM("RPM", "0C", "rpm", true, "Engine", { (it[0] * 256 + it[1]) / 4.0 }),
    LOAD("Engine load", "04", "%", true, "Engine", { it[0] * 100.0 / 255 }),
    ABS_LOAD("Absolute load", "43", "%", false, "Engine", { (it[0] * 256 + it[1]) * 100.0 / 255 }),
    THROTTLE("Throttle position", "11", "%", true, "Engine", { it[0] * 100.0 / 255 }),
    PEDAL("Accelerator pedal", "49", "%", false, "Engine", { it[0] * 100.0 / 255 }),
    TIMING("Ignition timing", "0E", "°", false, "Engine", { it[0] / 2.0 - 64 }),
    RUNTIME("Running time", "1F", "s", false, "Engine", { (it[0] * 256 + it[1]).toDouble() }),

    COOLANT("Coolant", "05", "°C", false, "Temperatures", { it[0] - 40.0 }),
    OIL("Engine oil", "5C", "°C", false, "Temperatures", { it[0] - 40.0 }),
    TRANS_PAN("Transmission (pan)", null, "°C", false, "Temperatures", { 0.0 }),
    TRANS_CONV("Transmission (converter out)", null, "°C", false, "Temperatures", { 0.0 }),
    INTAKE("Intake air", "0F", "°C", false, "Temperatures", { it[0] - 40.0 }),
    AMBIENT("Outside air (truck sensor)", "46", "°C", false, "Temperatures", { it[0] - 40.0 }),
    CAT1("Catalytic converter, bank 1", "3C", "°C", false, "Temperatures", { (it[0] * 256 + it[1]) / 10.0 - 40 }),
    CAT2("Catalytic converter, bank 2", "3E", "°C", false, "Temperatures", { (it[0] * 256 + it[1]) / 10.0 - 40 }),

    FUEL("Fuel level", "2F", "%", false, "Fuel and air", { it[0] * 100.0 / 255 }),
    MAF("Mass air flow", "10", "g/s", false, "Fuel and air", { (it[0] * 256 + it[1]) / 100.0 }),
    MAP("Intake manifold pressure", "0B", "kPa", false, "Fuel and air", { it[0].toDouble() }),
    BARO("Barometric pressure", "33", "kPa", false, "Fuel and air", { it[0].toDouble() }),
    LAMBDA_CMD("Commanded air-fuel ratio", "44", "λ", false, "Fuel and air", { (it[0] * 256 + it[1]) / 32768.0 }),
    STFT1("Short fuel trim B1", "06", "%", false, "Fuel and air", { (it[0] - 128) * 100.0 / 128 }),
    STFT2("Short fuel trim B2", "08", "%", false, "Fuel and air", { (it[0] - 128) * 100.0 / 128 }),
    LTFT1("Long fuel trim B1", "07", "%", false, "Fuel and air", { (it[0] - 128) * 100.0 / 128 }),
    LTFT2("Long fuel trim B2", "09", "%", false, "Fuel and air", { (it[0] - 128) * 100.0 / 128 }),
    PURGE("Evap purge", "2E", "%", false, "Fuel and air", { it[0] * 100.0 / 255 }),

    // Upstream wide-band air-fuel sensors (Toyota uses current-type, PID 34/38; some report 24/28)
    AF1("Air-fuel sensor B1S1", "34", "λ", false, "Oxygen sensors", { (it[0] * 256 + it[1]) / 32768.0 }),
    AF2("Air-fuel sensor B2S1", "38", "λ", false, "Oxygen sensors", { (it[0] * 256 + it[1]) / 32768.0 }),
    AF1V("Air-fuel sensor B1S1", "24", "λ", false, "Oxygen sensors", { (it[0] * 256 + it[1]) / 32768.0 }),
    AF2V("Air-fuel sensor B2S1", "28", "λ", false, "Oxygen sensors", { (it[0] * 256 + it[1]) / 32768.0 }),
    // Downstream (after the catalytic converters) narrow-band sensors
    O2B1S2("Rear O2 sensor B1S2", "15", "V", false, "Oxygen sensors", { it[0] / 200.0 }),
    O2B2S2("Rear O2 sensor B2S2", "19", "V", false, "Oxygen sensors", { it[0] / 200.0 }),

    VOLTAGE("Battery (at plug)", null, "V", false, "Electrical", { 0.0 }),
    ECU_VOLT("Computer supply voltage", "42", "V", false, "Electrical", { (it[0] * 256 + it[1]) / 1000.0 }),

    DIST_CLEAR("Distance since codes cleared", "31", "km", false, "Trip", { (it[0] * 256 + it[1]).toDouble() }),
    DIST_MIL("Distance with check engine light on", "21", "km", false, "Trip", { (it[0] * 256 + it[1]).toDouble() }),
    WARMUPS("Warm-ups since codes cleared", "30", "", false, "Trip", { it[0].toDouble() });

    val pidInt: Int? get() = pid?.toInt(16)

    fun decode(b: IntArray): Double? = try {
        calc(b)
    } catch (e: IndexOutOfBoundsException) {
        null
    }
}

object Units {
    fun temp(c: Double, imperial: Boolean): String =
        if (imperial) String.format(Locale.US, "%.0f degrees Fahrenheit", c * 9 / 5 + 32)
        else String.format(Locale.US, "%.0f degrees", c)

    fun fmt(s: Sig, v: Double?, imperial: Boolean): String {
        if (v == null) return "—"
        return when (s.unit) {
            "°C" -> if (imperial) String.format(Locale.US, "%.0f °F", v * 9 / 5 + 32)
            else String.format(Locale.US, "%.0f °C", v)
            "km/h" -> if (imperial) String.format(Locale.US, "%.0f mph", v * 0.621371)
            else String.format(Locale.US, "%.0f km/h", v)
            "V" -> if (s == Sig.O2B1S2 || s == Sig.O2B2S2) String.format(Locale.US, "%.2f V", v) else String.format(Locale.US, "%.1f V", v)
            "rpm" -> String.format(Locale.US, "%.0f rpm", v)
            "λ" -> String.format(Locale.US, "%.2f λ", v)
            "g/s" -> String.format(Locale.US, "%.1f g/s", v)
            "kPa" -> if (imperial) String.format(Locale.US, "%.1f psi", v * 0.145038) else String.format(Locale.US, "%.0f kPa", v)
            "°" -> String.format(Locale.US, "%.1f° advance", v)
            "s" -> String.format(Locale.US, "%d:%02d", v.toInt() / 60, v.toInt() % 60)
            "km" -> if (imperial) String.format(Locale.US, "%.0f mi", v * 0.621371) else String.format(Locale.US, "%.0f km", v)
            "" -> String.format(Locale.US, "%.0f", v)
            else -> if (s.name.contains("FT")) String.format(Locale.US, "%+.1f %%", v)
            else String.format(Locale.US, "%.0f %%", v)
        }
    }
}
