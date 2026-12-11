package com.obdmonitor

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.car.app.notification.CarAppExtender
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Locale
import kotlin.math.abs

/**
 * Watches live values and trouble codes, and warns the driver out loud
 * (through the car speakers when Android Auto is connected) and with a notification.
 */
class AlertEngine(private val ctx: Context) : TextToSpeech.OnInitListener {
    enum class Level { INFO, WARN, CRITICAL }
    data class Alert(val key: String, val level: Level, val title: String, val speech: String)

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs).build()

    private var tts: TextToSpeech? = TextToSpeech(ctx.applicationContext, this)
    @Volatile private var ttsReady = false
    private val queued = ArrayList<String>()
    private var utter = 0

    private val active = LinkedHashMap<String, Alert>()
    private val firstSeen = HashMap<String, Long>()
    private val lastSpoken = HashMap<String, Long>()
    private var knownCodes: MutableSet<String>? = null
    private var milWas: Boolean? = null

    override fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) return
        t.language = Locale.getDefault()
        t.setAudioAttributes(attrs)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { if (tts?.isSpeaking != true) audio.abandonAudioFocusRequest(focus) }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { audio.abandonAudioFocusRequest(focus) }
        })
        synchronized(queued) {
            ttsReady = true
            queued.forEach { speakNow(it) }
            queued.clear()
        }
    }

    fun say(text: String) {
        synchronized(queued) { if (!ttsReady) { queued.add(text); return } }
        speakNow(text)
    }

    private fun speakNow(text: String) {
        audio.requestAudioFocus(focus)
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "obd${utter++}")
    }

    fun shutdown() {
        tts?.stop(); tts?.shutdown(); tts = null
        audio.abandonAudioFocusRequest(focus)
    }

    // ---------------- rules ----------------

    @Synchronized
    fun evaluate() {
        val v = VehicleState.values
        val imp = Prefs.imperial(ctx)
        fun t(x: Threshold) = Prefs.num(ctx, x)
        val rpm = v[Sig.RPM]
        val running = (rpm ?: 0.0) > 400

        val cool = v[Sig.COOLANT]
        if (cool != null) {
            val crit = t(Threshold.COOLANT_CRIT); val warn = t(Threshold.COOLANT_WARN)
            check("cool_crit", cool >= crit, cool < crit - 3, 3, Level.CRITICAL, "Engine overheating",
                { "Warning. Engine overheating. Coolant is at ${Units.temp(cool, imp)}. Pull over when it's safe and turn the engine off." },
                repeatMin = 2)
            check("cool_warn", cool >= warn && cool < crit, cool < warn - 3 || cool >= crit, 10, Level.WARN, "Coolant running hot",
                { "Coolant temperature is high, ${Units.temp(cool, imp)}. Keep an eye on it." }, cooldownMin = 10)
        } else clearKeys("cool_crit", "cool_warn")

        val oil = v[Sig.OIL]
        if (oil != null) check("oil_hot", oil >= t(Threshold.OIL_HIGH), oil < t(Threshold.OIL_HIGH) - 5, 10, Level.WARN,
            "Oil temperature high", { "Engine oil temperature is high, ${Units.temp(oil, imp)}." }, cooldownMin = 10)

        val volt = v[Sig.VOLTAGE]
        if (volt != null) {
            val low = t(Threshold.VOLT_LOW_RUN)
            check("volt_low_run", running && volt < low, !running || volt >= low + 0.3, 30, Level.WARN, "Battery not charging",
                { "Battery voltage is ${fmt1(volt)} volts with the engine running. The alternator may not be charging." }, cooldownMin = 15)
            check("volt_high", volt > t(Threshold.VOLT_HIGH), volt <= t(Threshold.VOLT_HIGH) - 0.3, 10, Level.WARN, "Voltage too high",
                { "Charging voltage is high, ${fmt1(volt)} volts. The battery may be overcharging." }, cooldownMin = 15)
            check("volt_low_off", rpm != null && !running && volt < 11.8, running || volt >= 12.1, 20, Level.INFO, "Battery low",
                { "Battery is low, ${fmt1(volt)} volts." }, cooldownMin = 30)
        }

        val fuel = v[Sig.FUEL]
        if (fuel != null) check("fuel_low", fuel <= t(Threshold.FUEL_LOW), fuel > t(Threshold.FUEL_LOW) + 3, 15, Level.INFO,
            "Fuel low", { "Fuel is low, about ${fuel.toInt()} percent left." }, cooldownMin = 20)

        if (rpm != null) check("rpm_high", rpm >= t(Threshold.RPM_MAX), rpm < t(Threshold.RPM_MAX) - 300, 2, Level.WARN,
            "RPM very high", { "Engine speed is very high, ${(rpm / 100).toInt() * 100} RPM." }, cooldownMin = 2)

        val trimMax = t(Threshold.TRIM_MAX)
        for ((sig, bank) in listOf(Sig.LTFT1 to 1, Sig.LTFT2 to 2)) {
            val x = v[sig] ?: continue
            check("trim$bank", running && abs(x) >= trimMax, abs(x) < trimMax - 3, 60, Level.WARN,
                "Fuel trim ${if (x > 0) "lean" else "rich"} (bank $bank)",
                { "Long term fuel trim on bank $bank is ${if (x > 0) "plus" else "minus"} ${abs(x).toInt()} percent. " +
                    "The engine is running ${if (x > 0) "lean, possibly a vacuum leak or weak fuel delivery" else "rich"}." },
                cooldownMin = 30)
        }

        val iat = v[Sig.INTAKE]
        if (iat != null) check("iat_hot", iat >= 75, iat < 70, 60, Level.INFO, "Intake air very hot",
            { "Intake air temperature is very high, ${Units.temp(iat, imp)}." }, cooldownMin = 30)

        publish()
    }

    /** Call after each read of stored (mode 03) and pending (mode 07) codes. */
    @Synchronized
    fun onCodes(mil: Boolean?, stored: List<String>, pending: List<String>) {
        val all = stored + pending
        val known = knownCodes
        if (known == null) {
            knownCodes = all.toMutableSet()
            for (c in all) active["dtc_$c"] = codeAlert(c, c in pending)
            if (stored.isNotEmpty()) {
                val n = stored.size
                val first = stored.take(3).joinToString(". ") { "${Dtc.spoken(it)}, ${Dtc.describe(it)}" }
                announce(Alert("codes_start", Level.WARN, "$n stored trouble code${if (n > 1) "s" else ""}",
                    "Heads up. Your car has ${if (n == 1) "one stored trouble code" else "$n stored trouble codes"}. $first."))
            }
        } else {
            for (c in all.filter { it !in known }) {
                known.add(c)
                val a = codeAlert(c, c in pending)
                active[a.key] = a
                announce(a)
            }
            known.retainAll(all.toSet())
        }
        if (mil == true && milWas == false) {
            announce(Alert("mil", Level.WARN, "Check engine light on", "The check engine light just came on."))
        }
        milWas = mil
        active.keys.filter { it.startsWith("dtc_") && it.removePrefix("dtc_") !in all }.forEach { active.remove(it) }
        publish()
    }

    @Synchronized
    fun resetCodes() { knownCodes = null; milWas = null }

    @Synchronized
    fun adapterLost() {
        val a = Alert("lost", Level.WARN, "Lost connection to OBD adapter",
            "Lost connection to the O B D adapter. Car monitoring is paused until it reconnects.")
        active[a.key] = a; announce(a); publish()
    }

    @Synchronized
    fun clear(key: String) { active.remove(key); publish() }

    fun test() = say("O B D Monitor test. This is how a warning will sound, for example: coolant temperature is high.")

    // ---------------- internals ----------------

    private fun codeAlert(c: String, pending: Boolean): Alert {
        val level = if (Dtc.isSerious(c)) Level.CRITICAL else if (pending) Level.INFO else Level.WARN
        val p = if (pending) "pending " else ""
        val extra = if (Dtc.isSerious(c)) " Avoid hard driving and get it checked soon." else ""
        return Alert("dtc_$c", level, "New ${p}code $c: ${Dtc.describe(c)}",
            "New ${p}trouble code, ${Dtc.spoken(c)}. ${Dtc.describe(c)}.$extra")
    }

    private fun clearKeys(vararg keys: String) { keys.forEach { active.remove(it); firstSeen.remove(it) } }

    private fun check(
        key: String, on: Boolean, off: Boolean, sustainSec: Int, level: Level, title: String,
        speech: () -> String, repeatMin: Int = 0, cooldownMin: Int = 5,
    ) {
        val now = System.currentTimeMillis()
        if (on) {
            val since = firstSeen.getOrPut(key) { now }
            val cur = active[key]
            if (cur == null) {
                if (now - since >= sustainSec * 1000L) {
                    val a = Alert(key, level, title, speech())
                    active[key] = a
                    if (now - (lastSpoken[key] ?: 0L) >= cooldownMin * 60_000L) announce(a)
                }
            } else if (repeatMin > 0 && now - (lastSpoken[key] ?: 0L) >= repeatMin * 60_000L) {
                announce(cur.copy(speech = speech()))
            }
        } else {
            firstSeen.remove(key)
            if (off) active.remove(key)
        }
    }

    private fun announce(a: Alert) {
        lastSpoken[a.key] = System.currentTimeMillis()
        say(a.speech)
        notify(a)
    }

    @SuppressLint("MissingPermission")
    private fun notify(a: Alert) {
        val car = CarAppExtender.Builder()
            .setContentTitle(a.title)
            .setContentText(a.speech)
            .setSmallIcon(R.drawable.ic_stat)
            .setImportance(NotificationManager.IMPORTANCE_HIGH)
            .build()
        val n = NotificationCompat.Builder(ctx, Notifs.CH_ALERTS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(a.title)
            .setContentText(a.speech)
            .setStyle(NotificationCompat.BigTextStyle().bigText(a.speech))
            .setPriority(if (a.level == Level.INFO) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setContentIntent(Notifs.openApp(ctx))
            .setAutoCancel(true)
            .extend(car)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(a.key.hashCode(), n) } catch (_: SecurityException) {}
    }

    private fun publish() {
        VehicleState.alerts = active.values.sortedByDescending { it.level.ordinal }
    }

    private fun fmt1(x: Double) = String.format(Locale.US, "%.1f", x)
}
