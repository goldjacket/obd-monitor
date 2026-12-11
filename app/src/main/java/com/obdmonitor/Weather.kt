package com.obdmonitor

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Outdoor temperature and today's forecast from Open-Meteo (free, no account needed),
 * for the phone's last known location.
 */
object Weather {
    data class Now(val tempC: Double, val feelsC: Double?, val hiC: Double?, val loC: Double?, val desc: String?)

    /** Saves the phone's last known location for later, when the app may be in the background. */
    @SuppressLint("MissingPermission")
    fun refreshLocation(c: Context): Boolean {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return false
        val lm = c.getSystemService(LocationManager::class.java) ?: return false
        val best = try {
            lm.getProviders(true).mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } }
                .maxByOrNull { it.time }
        } catch (_: Exception) { null } ?: return false
        Prefs.setWeatherLocation(c, best.latitude, best.longitude)
        return true
    }

    fun fetch(c: Context): Now? {
        refreshLocation(c)
        val (lat, lon) = Prefs.weatherLocation(c) ?: return null
        return try {
            val url = URL(String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f" +
                    "&current=temperature_2m,apparent_temperature,weather_code" +
                    "&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1", lat, lon))
            val conn = (url.openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 8000 }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val o = JSONObject(body)
            val cur = o.getJSONObject("current")
            val daily = o.optJSONObject("daily")
            Now(
                cur.getDouble("temperature_2m"),
                cur.optDouble("apparent_temperature").takeIf { !it.isNaN() },
                daily?.optJSONArray("temperature_2m_max")?.optDouble(0)?.takeIf { !it.isNaN() },
                daily?.optJSONArray("temperature_2m_min")?.optDouble(0)?.takeIf { !it.isNaN() },
                describe(cur.optInt("weather_code", -1)),
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun describe(code: Int): String? = when (code) {
        0 -> "clear skies"
        1, 2 -> "partly cloudy"
        3 -> "cloudy"
        45, 48 -> "fog"
        51, 53, 55 -> "drizzle"
        56, 57 -> "freezing drizzle"
        61, 63, 65 -> "rain"
        66, 67 -> "freezing rain"
        71, 73, 75, 77 -> "snow"
        80, 81, 82 -> "rain showers"
        85, 86 -> "snow showers"
        95, 96, 99 -> "thunderstorms"
        else -> null
    }

    private fun t(c: Double, imperial: Boolean): String {
        val v = if (imperial) c * 9 / 5 + 32 else c
        val n = Math.round(v).toInt()
        return if (n < 0) "minus ${-n}" else "$n"
    }

    fun speech(n: Now, imperial: Boolean): String {
        val sb = StringBuilder("Outside it's ${t(n.tempC, imperial)} degrees")
        if (n.feelsC != null && Math.abs(n.feelsC - n.tempC) >= 3) sb.append(", feels like ${t(n.feelsC, imperial)}")
        if (n.desc != null) sb.append(", with ${n.desc}")
        sb.append(".")
        if (n.hiC != null && n.loC != null) sb.append(" Today's high ${t(n.hiC, imperial)}, low ${t(n.loC, imperial)}.")
        when {
            n.tempC <= -25 -> sb.append(" Extreme cold. Plug in the block heater if you can, let the engine idle a minute or two, and drive gently until it warms up.")
            n.tempC <= -15 -> sb.append(" Cold start. Give the engine a minute and drive gently until it warms up.")
        }
        if (n.desc != null && (n.desc.contains("freezing") || (n.tempC <= 1 && (n.desc.contains("snow") || n.desc.contains("rain") || n.desc.contains("drizzle")))))
            sb.append(" Roads may be slippery.")
        return sb.toString()
    }

    fun short(n: Now, imperial: Boolean): String {
        val v = if (imperial) n.tempC * 9 / 5 + 32 else n.tempC
        return String.format(Locale.US, "%.0f°%s outside", v, if (imperial) "F" else "C") + (n.desc?.let { ", $it" } ?: "")
    }
}
