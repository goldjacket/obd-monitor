package com.obdmonitor

import java.util.Locale

/** Live values read from the car. pid = mode 01 PID; VOLTAGE is read from the adapter (ATRV). */
enum class Sig(
    val label: String,
    val pid: String?,
    val unit: String,
    val fast: Boolean,
    private val calc: (IntArray) -> Double,
) {
    SPEED("Speed", "0D", "km/h", true, { it[0].toDouble() }),
    RPM("RPM", "0C", "rpm", true, { (it[0] * 256 + it[1]) / 4.0 }),
    THROTTLE("Throttle", "11", "%", true, { it[0] * 100.0 / 255 }),
    LOAD("Engine load", "04", "%", true, { it[0] * 100.0 / 255 }),
    COOLANT("Coolant", "05", "°C", false, { it[0] - 40.0 }),
    OIL("Oil temp", "5C", "°C", false, { it[0] - 40.0 }),
    INTAKE("Intake air", "0F", "°C", false, { it[0] - 40.0 }),
    FUEL("Fuel level", "2F", "%", false, { it[0] * 100.0 / 255 }),
    VOLTAGE("Battery", null, "V", false, { 0.0 }),
    STFT1("Short fuel trim B1", "06", "%", false, { (it[0] - 128) * 100.0 / 128 }),
    LTFT1("Long fuel trim B1", "07", "%", false, { (it[0] - 128) * 100.0 / 128 }),
    LTFT2("Long fuel trim B2", "09", "%", false, { (it[0] - 128) * 100.0 / 128 });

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
            "V" -> String.format(Locale.US, "%.1f V", v)
            "rpm" -> String.format(Locale.US, "%.0f rpm", v)
            else -> if (s.name.contains("FT")) String.format(Locale.US, "%+.1f %%", v)
            else String.format(Locale.US, "%.0f %%", v)
        }
    }
}
