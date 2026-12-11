package com.obdmonitor.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.obdmonitor.AlertEngine
import com.obdmonitor.MonitorService
import com.obdmonitor.Prefs
import com.obdmonitor.Sig
import com.obdmonitor.Units
import com.obdmonitor.VehicleState

/** The app's screen on the Android Auto display. */
class ObdCarAppService : CarAppService() {
    // Sideloaded personal app: accept any Android Auto host.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    override fun onCreateSession(): Session = ObdSession()
}

class ObdSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        if (!VehicleState.running && Prefs.adapter(carContext) != null) MonitorService.start(carContext, byCar = true)
        return DashboardScreen(carContext)
    }
}

class DashboardScreen(ctx: CarContext) : Screen(ctx) {
    private var lastDraw = 0L
    private val listener: () -> Unit = {
        // Android Auto limits how often a template can refresh, so redraw at most every 2 s.
        val now = System.currentTimeMillis()
        if (now - lastDraw > 2000) { lastDraw = now; invalidate() }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { VehicleState.addListener(listener) }
            override fun onStop(owner: LifecycleOwner) { VehicleState.removeListener(listener) }
        })
    }

    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val imp = Prefs.imperial(carContext)
        val v = VehicleState.values
        fun f(s: Sig) = Units.fmt(s, v[s], imp)
        val list = ItemList.Builder()

        val alerts = VehicleState.alerts
        if (alerts.isEmpty()) {
            list.addItem(Row.Builder()
                .setTitle(if (VehicleState.connected) "All clear" else "Status")
                .addText(if (VehicleState.running) VehicleState.status else "Not monitoring").build())
        } else {
            for (a in alerts.take(2)) {
                val mark = if (a.level == AlertEngine.Level.CRITICAL) "‼ " else "⚠ "
                list.addItem(Row.Builder().setTitle(mark + a.title).addText(a.speech).build())
            }
        }
        list.addItem(row("Coolant ${f(Sig.COOLANT)}", "Trans ${f(Sig.TRANS_PAN)}  ·  Oil ${f(Sig.OIL)}  ·  Intake ${f(Sig.INTAKE)}"))
        list.addItem(row("Battery ${f(Sig.VOLTAGE)}", "Fuel ${f(Sig.FUEL)}"))
        list.addItem(row("${f(Sig.SPEED)}  ·  ${f(Sig.RPM)}", "Load ${f(Sig.LOAD)}  ·  Throttle ${f(Sig.THROTTLE)}"))
        list.addItem(row("Fuel trim B1 ${f(Sig.LTFT1)}", "B2 ${f(Sig.LTFT2)}"))
        val codes = VehicleState.stored + VehicleState.pending
        list.addItem(row(if (codes.isEmpty()) "No trouble codes" else "Codes: ${codes.joinToString(", ")}",
            when (VehicleState.mil) { true -> "Check engine light ON"; false -> "Check engine light off"; null -> "—" }))

        val action = if (VehicleState.running) {
            Action.Builder().setTitle("Stop").setOnClickListener {
                MonitorService.stop(carContext); invalidate()
            }.build()
        } else {
            Action.Builder().setTitle("Start").setOnClickListener {
                MonitorService.start(carContext, byCar = true); invalidate()
            }.build()
        }

        return ListTemplate.Builder()
            .setTitle("OBD Monitor")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(list.build())
            .setActionStrip(ActionStrip.Builder().addAction(action).build())
            .build()
    }

    private fun row(title: String, text: String) = Row.Builder().setTitle(title).addText(text).build()
}
