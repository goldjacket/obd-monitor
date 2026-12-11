package com.obdmonitor

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Keeps every alarm, with the time and the car's readings at that moment, in a file on the phone. */
object AlarmLog {
    data class Entry(val time: Long, val level: String, val title: String, val text: String, val readings: String)

    private const val MAX_LINES = 3000
    private fun file(c: Context) = File(c.filesDir, "alarm_log.jsonl")

    @Synchronized
    fun add(c: Context, a: AlertEngine.Alert) {
        val readings = Sig.values().mapNotNull { s ->
            VehicleState.values[s]?.let { "${s.label} ${Units.fmt(s, it, false)}" }
        }.joinToString(", ")
        val o = JSONObject()
            .put("t", System.currentTimeMillis())
            .put("level", a.level.name)
            .put("title", a.title)
            .put("text", a.speech)
            .put("readings", readings)
        try {
            val f = file(c)
            f.appendText(o.toString() + "\n")
            // Keep the file from growing forever
            val lines = f.readLines()
            if (lines.size > MAX_LINES) f.writeText(lines.takeLast(MAX_LINES).joinToString("\n") + "\n")
        } catch (_: Exception) {
        }
    }

    /** Newest first. */
    @Synchronized
    fun read(c: Context, limit: Int = Int.MAX_VALUE): List<Entry> = try {
        file(c).takeIf { it.exists() }?.readLines().orEmpty().asReversed().asSequence()
            .mapNotNull { line ->
                try {
                    val o = JSONObject(line)
                    Entry(o.getLong("t"), o.optString("level"), o.optString("title"), o.optString("text"), o.optString("readings"))
                } catch (_: Exception) { null }
            }.take(limit).toList()
    } catch (_: Exception) {
        emptyList()
    }

    @Synchronized
    fun clear(c: Context) { try { file(c).delete() } catch (_: Exception) {} }

    fun when_(t: Long): String = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(t))

    fun asText(c: Context): String = read(c).joinToString("\n\n") { e ->
        "${when_(e.time)}  [${e.level}]  ${e.title}\n${e.text}" + if (e.readings.isNotEmpty()) "\nReadings: ${e.readings}" else ""
    }.ifEmpty { "No alarms logged yet." }
}
