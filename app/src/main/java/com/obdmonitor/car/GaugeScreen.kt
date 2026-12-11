package com.obdmonitor.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.obdmonitor.MonitorService
import com.obdmonitor.Prefs
import com.obdmonitor.Sig
import com.obdmonitor.Threshold
import com.obdmonitor.Units
import com.obdmonitor.VehicleState

/**
 * Android Auto gauge panel: round dials drawn as images, coloured against the alert thresholds.
 * Item titles stay the same between redraws so Android Auto treats updates as refreshes,
 * not new screens (which it limits).
 */
class GaugeScreen(ctx: CarContext) : Screen(ctx) {
    private enum class Zone { OK, WARN, BAD, NONE }

    private class Gauge(
        val title: String,
        val sig: Sig,
        val min: Double,
        val max: Double,
        val read: () -> Double?,
        val zone: (Double) -> Zone,
    )

    private var lastDraw = 0L
    private val listener: () -> Unit = {
        val now = System.currentTimeMillis()
        if (now - lastDraw > 2000) { lastDraw = now; invalidate() }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { VehicleState.addListener(listener) }
            override fun onStop(owner: LifecycleOwner) { VehicleState.removeListener(listener) }
        })
    }

    private fun t(x: Threshold) = Prefs.num(carContext, x)
    private fun v(s: Sig) = VehicleState.values[s]

    private fun gauges(): List<Gauge> {
        val running = (v(Sig.RPM) ?: 0.0) > 400
        val all = listOf(
            Gauge("Coolant", Sig.COOLANT, 40.0, 130.0, { v(Sig.COOLANT) }) {
                when { it >= t(Threshold.COOLANT_CRIT) -> Zone.BAD; it >= t(Threshold.COOLANT_WARN) -> Zone.WARN; else -> Zone.OK }
            },
            Gauge("Transmission", Sig.TRANS_PAN, 40.0, 150.0,
                { listOfNotNull(v(Sig.TRANS_PAN), v(Sig.TRANS_CONV)).maxOrNull() }) {
                val hi = t(Threshold.TRANS_HIGH)
                when { it >= hi + 15 -> Zone.BAD; it >= hi -> Zone.WARN; else -> Zone.OK }
            },
            Gauge("Engine oil", Sig.OIL, 40.0, 150.0, { v(Sig.OIL) }) {
                val hi = t(Threshold.OIL_HIGH)
                when { it >= hi + 10 -> Zone.BAD; it >= hi -> Zone.WARN; else -> Zone.OK }
            },
            Gauge("Battery", Sig.VOLTAGE, 10.0, 16.0, { v(Sig.VOLTAGE) }) {
                when {
                    it > t(Threshold.VOLT_HIGH) || it < 11.8 -> Zone.BAD
                    running && it < t(Threshold.VOLT_LOW_RUN) -> Zone.WARN
                    else -> Zone.OK
                }
            },
            Gauge("RPM", Sig.RPM, 0.0, 7000.0, { v(Sig.RPM) }) {
                val max = t(Threshold.RPM_MAX)
                when { it >= max -> Zone.BAD; it >= max - 1000 -> Zone.WARN; else -> Zone.OK }
            },
            Gauge("Fuel", Sig.FUEL, 0.0, 100.0, { v(Sig.FUEL) }) {
                val low = t(Threshold.FUEL_LOW)
                when { it <= low -> Zone.BAD; it <= low + 10 -> Zone.WARN; else -> Zone.OK }
            },
            // Spares, used when the truck doesn't report one of the above
            Gauge("Intake air", Sig.INTAKE, -20.0, 80.0, { v(Sig.INTAKE) }) {
                if (it >= 75) Zone.WARN else Zone.OK
            },
            Gauge("Engine load", Sig.LOAD, 0.0, 100.0, { v(Sig.LOAD) }) { Zone.OK },
        )
        return all.filter { it.sig !in VehicleState.hidden }.take(6)
    }

    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val imp = Prefs.imperial(carContext)
        val list = ItemList.Builder()
        for (g in gauges()) {
            val value = g.read()
            val zone = if (value == null) Zone.NONE else g.zone(value)
            val text = Units.fmt(g.sig, value, imp)
            list.addItem(
                GridItem.Builder()
                    .setTitle(g.title)
                    .setText(when (zone) { Zone.BAD -> "Check now"; Zone.WARN -> "High"; else -> " " })
                    .setImage(CarIcon.Builder(IconCompat.createWithBitmap(draw(g, value, zone, text))).build(),
                        GridItem.IMAGE_TYPE_LARGE)
                    .setOnClickListener { screenManager.push(DashboardScreen(carContext)) }
                    .build()
            )
        }

        val power = if (VehicleState.running) {
            Action.Builder().setTitle("Stop").setOnClickListener { MonitorService.stop(carContext); invalidate() }.build()
        } else {
            Action.Builder().setTitle("Start").setOnClickListener { MonitorService.start(carContext, byCar = true); invalidate() }.build()
        }
        val details = Action.Builder().setTitle("Details")
            .setOnClickListener { screenManager.push(DashboardScreen(carContext)) }.build()

        return GridTemplate.Builder()
            .setTitle("Gauges")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(list.build())
            .setActionStrip(ActionStrip.Builder().addAction(details).addAction(power).build())
            .build()
    }

    private fun draw(g: Gauge, value: Double?, zone: Zone, text: String): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val stroke = 26f
        val box = RectF(stroke, stroke, size - stroke, size - stroke)
        val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND
        }
        // 270° dial with the gap at the bottom
        arc.color = Color.rgb(60, 64, 72)
        c.drawArc(box, 135f, 270f, false, arc)

        val col = when (zone) {
            Zone.OK -> Color.rgb(46, 204, 113)
            Zone.WARN -> Color.rgb(255, 176, 32)
            Zone.BAD -> Color.rgb(255, 69, 58)
            Zone.NONE -> Color.rgb(120, 124, 132)
        }
        if (value != null) {
            val frac = ((value - g.min) / (g.max - g.min)).coerceIn(0.0, 1.0).toFloat()
            arc.color = col
            c.drawArc(box, 135f, maxOf(270f * frac, 1f), false, arc)
        }

        // Value in the middle, unit underneath
        val parts = text.split(" ", limit = 2)
        val num = parts[0]
        val unit = parts.getOrElse(1) { "" }
        val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (zone == Zone.BAD) col else Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = if (num.length <= 3) 84f else 64f
        }
        c.drawText(num, size / 2f, size / 2f + big.textSize / 3, big)
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(190, 194, 200); textAlign = Paint.Align.CENTER; textSize = 30f
        }
        c.drawText(unit, size / 2f, size / 2f + big.textSize / 3 + 44f, small)
        return bmp
    }
}
