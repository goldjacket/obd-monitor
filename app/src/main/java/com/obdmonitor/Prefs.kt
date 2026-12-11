package com.obdmonitor

import android.content.Context

/** Alert thresholds. Stored in metric units. */
enum class Threshold(val key: String, val label: String, val def: Double, val unit: String) {
    COOLANT_WARN("coolWarn", "Coolant warning", 105.0, "°C"),
    COOLANT_CRIT("coolCrit", "Coolant overheating", 112.0, "°C"),
    OIL_HIGH("oilHigh", "Oil temperature high", 130.0, "°C"),
    VOLT_LOW_RUN("voltLow", "Low voltage, engine running", 12.8, "V"),
    VOLT_HIGH("voltHigh", "High voltage (overcharging)", 15.2, "V"),
    FUEL_LOW("fuelLow", "Low fuel", 10.0, "%"),
    RPM_MAX("rpmMax", "High RPM", 6500.0, "rpm"),
    TRIM_MAX("trimMax", "Fuel trim limit (±)", 20.0, "%"),
    TRANS_HIGH("transHigh", "Transmission temperature high", 120.0, "°C"),
    CAT_HIGH("catHigh", "Catalytic converter too hot", 900.0, "°C"),
}

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("obd", Context.MODE_PRIVATE)

    fun adapter(c: Context): String? = sp(c).getString("adapter", null)
    fun adapterName(c: Context): String? = sp(c).getString("adapterName", null)
    /** "ble" (Bluetooth LE) or "classic" (paired, serial-port ELM327). */
    fun adapterType(c: Context): String = sp(c).getString("adapterType", "ble") ?: "ble"
    fun setAdapter(c: Context, addr: String, name: String, type: String) =
        sp(c).edit().putString("adapter", addr).putString("adapterName", name).putString("adapterType", type).apply()

    /** Car head unit Bluetooth address. Null means: any device that reports itself as a car. */
    fun car(c: Context): String? = sp(c).getString("car", null)
    fun carName(c: Context): String? = sp(c).getString("carName", null)
    fun setCar(c: Context, addr: String?, name: String?) =
        sp(c).edit().putString("car", addr).putString("carName", name).apply()

    fun autoStart(c: Context) = sp(c).getBoolean("autoStart", true)
    fun setAutoStart(c: Context, v: Boolean) = sp(c).edit().putBoolean("autoStart", v).apply()

    fun imperial(c: Context) = sp(c).getBoolean("imperial", false)
    fun setImperial(c: Context, v: Boolean) = sp(c).edit().putBoolean("imperial", v).apply()

    fun startedByCar(c: Context) = sp(c).getBoolean("startedByCar", false)
    fun setStartedByCar(c: Context, v: Boolean) = sp(c).edit().putBoolean("startedByCar", v).apply()

    /** Minutes between full trouble-code checks while monitoring. */
    fun codeCheckMin(c: Context): Int = sp(c).getInt("codeCheckMin", 5).coerceIn(1, 120)
    fun setCodeCheckMin(c: Context, v: Int) = sp(c).edit().putInt("codeCheckMin", v.coerceIn(1, 120)).apply()
    /** Speak "everything looks okay" after every check, not just the first one of a drive. */
    fun sayAllClear(c: Context) = sp(c).getBoolean("sayAllClear", false)
    fun setSayAllClear(c: Context, v: Boolean) = sp(c).edit().putBoolean("sayAllClear", v).apply()

    fun num(c: Context, t: Threshold): Double =
        sp(c).getFloat(t.key, (Vehicle.defaultFor(t) ?: t.def).toFloat()).toDouble()

    /** Fuel tank size in litres (2010 Tundra standard tank is 26.4 US gal = 100 L). */
    fun tankLitres(c: Context): Double = sp(c).getFloat("tankL", 100f).toDouble()
    fun setTankLitres(c: Context, v: Double) = sp(c).edit().putFloat("tankL", v.toFloat()).apply()

    fun weatherOn(c: Context) = sp(c).getBoolean("weatherOn", true)
    fun setWeatherOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("weatherOn", v).apply()
    fun weatherLocation(c: Context): Pair<Double, Double>? {
        val p = sp(c)
        if (!p.contains("wLat")) return null
        return p.getFloat("wLat", 0f).toDouble() to p.getFloat("wLon", 0f).toDouble()
    }
    fun setWeatherLocation(c: Context, lat: Double, lon: Double) =
        sp(c).edit().putFloat("wLat", lat.toFloat()).putFloat("wLon", lon.toFloat()).apply()

    /** Bring the app's screen up when the adapter is detected. */
    fun openOnDetect(c: Context) = sp(c).getBoolean("openOnDetect", true)
    fun setOpenOnDetect(c: Context, v: Boolean) = sp(c).edit().putBoolean("openOnDetect", v).apply()

    fun vehicle(c: Context): String = sp(c).getString("vehicle", Vehicle.TUNDRA_2010_57) ?: Vehicle.TUNDRA_2010_57
    fun setVehicle(c: Context, id: String) { sp(c).edit().putString("vehicle", id).apply(); Vehicle.current = id }
    /** Call once at startup so code descriptions use the right vehicle. */
    fun loadVehicle(c: Context) { Vehicle.current = vehicle(c) }
    fun setNum(c: Context, t: Threshold, v: Double) = sp(c).edit().putFloat(t.key, v.toFloat()).apply()
}
