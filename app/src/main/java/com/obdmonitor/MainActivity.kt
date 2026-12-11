package com.obdmonitor

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged

private val OBD_NAMES = Regex("OBD|ELM|V-?LINK|VLINKER|VGATE|VEEPEAK|ICAR|KONNWEI|BAFX|CARISTA|KIWI", RegexOption.IGNORE_CASE)

class MainActivity : Activity() {
    private lateinit var statusTv: TextView
    private lateinit var toggleBtn: Button
    private lateinit var adapterTv: TextView
    private lateinit var vehicleTv: TextView
    private lateinit var notifWarn: Button
    private lateinit var logTv: TextView
    private lateinit var autoTv: TextView
    private lateinit var weatherTv: TextView
    private var linkingAddr: String? = null
    private lateinit var carTv: TextView
    private lateinit var alertsTv: TextView
    private lateinit var codesTv: TextView
    private val valueTvs = HashMap<Sig, TextView>()
    private val rowViews = HashMap<Sig, LinearLayout>()
    private val groupHeaders = HashMap<String, TextView>()
    private var tester: AlertEngine? = null
    private val listener: () -> Unit = { refresh() }

    private val accent = Color.parseColor("#FF5A1F")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notifs.ensureChannels(this)
        Prefs.loadVehicle(this)
        // Screen stays on while this screen is showing; normal again when you leave the app or press power
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        askPermissions()
    }

    override fun onResume() {
        super.onResume()
        VehicleState.addListener(listener)
        Thread { Weather.refreshLocation(this) }.start()
        refresh()
    }
    override fun onPause() { VehicleState.removeListener(listener); super.onPause() }
    override fun onDestroy() { tester?.shutdown(); super.onDestroy() }

    // ---------------- UI ----------------

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float = 16f, bold: Boolean = false, color: Int? = null) = TextView(this).apply {
        text = s; textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        color?.let { setTextColor(it) }
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; setOnClickListener { onClick() }
    }

    private fun heading(root: LinearLayout, s: String) {
        root.addView(text(s, 20f, bold = true).apply { setPadding(0, dp(22), 0, dp(6)) })
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(40))
        }
        root.addView(text("OBD Monitor", 28f, bold = true))
        statusTv = text("", 16f).also { root.addView(it) }
        notifWarn = button("⚠ Notifications are off for this app. Tap to turn them on") {
            try { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) } catch (_: Exception) {}
        }.also { it.setTextColor(accent); root.addView(it) }
        weatherTv = text("", 15f).also { root.addView(it) }
        toggleBtn = button("Start monitoring") {
            if (VehicleState.running) MonitorService.stop(this)
            else if (Prefs.adapter(this) == null) toast("Choose your OBD adapter first")
            else if (!hasPermissions()) askPermissions()
            else MonitorService.start(this, byCar = false)
            refresh()
        }.also { root.addView(it) }

        heading(root, "Warnings")
        alertsTv = text("None").also { root.addView(it) }

        heading(root, "Live data")
        root.addView(text("Readings your truck doesn't provide are hidden once it's connected.", 13f, color = Color.GRAY))
        for ((group, sigs) in Sig.values().groupBy { it.group }) {
            val gh = text(group, 15f, bold = true, color = accent).apply { setPadding(0, dp(12), 0, dp(2)) }
            root.addView(gh)
            groupHeaders[group] = gh
            for (s in sigs) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(text(s.label), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                val v = text("—", 18f, bold = true).apply { gravity = Gravity.END }
                valueTvs[s] = v
                rowViews[s] = row
                row.addView(v)
                root.addView(row)
            }
        }

        heading(root, "Trouble codes")
        codesTv = text("").also { root.addView(it) }
        val everyRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        everyRow.addView(text("Full engine check every (minutes)"), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        everyRow.addView(EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(Prefs.codeCheckMin(this@MainActivity).toString())
            minWidth = dp(90); gravity = Gravity.END
            doAfterTextChanged { e -> e?.toString()?.toIntOrNull()?.let { Prefs.setCodeCheckMin(this@MainActivity, it) } }
        })
        root.addView(everyRow)
        root.addView(Switch(this).apply {
            text = "Also say \"everything looks okay\" after every check (otherwise only at the start of a drive and when there's a problem)"
            isChecked = Prefs.sayAllClear(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setSayAllClear(this@MainActivity, on) }
            setPadding(0, dp(6), 0, dp(6))
        })
        val codeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        codeRow.addView(button("Read now") {
            if (!VehicleState.connected) toast("Start monitoring with the car on first")
            else { VehicleState.readRequested = true; toast("Reading codes…") }
        })
        codeRow.addView(button("Clear codes") { confirmClear() })
        root.addView(codeRow)

        heading(root, "Alarm log")
        logTv = text("").also { root.addView(it) }
        val logRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        logRow.addView(button("Full log") {
            val tv = text(AlarmLog.asText(this), 14f).apply { setPadding(dp(20), dp(10), dp(20), dp(10)); setTextIsSelectable(true) }
            AlertDialog.Builder(this).setTitle("Alarm log").setView(ScrollView(this).apply { addView(tv) })
                .setPositiveButton("Close", null).show()
        })
        logRow.addView(button("Share") {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "OBD Monitor alarm log")
                .putExtra(Intent.EXTRA_TEXT, AlarmLog.asText(this)), "Share alarm log"))
        })
        logRow.addView(button("Clear") {
            AlertDialog.Builder(this).setTitle("Clear the alarm log?").setMessage("This deletes every logged alarm.")
                .setPositiveButton("Clear") { _, _ -> AlarmLog.clear(this); refresh() }
                .setNegativeButton("Cancel", null).show()
        })
        root.addView(logRow)

        heading(root, "Setup")
        root.addView(text("Your vehicle", 17f, bold = true))
        vehicleTv = text("").also { root.addView(it) }
        root.addView(text("Trouble codes are explained for this vehicle, with advice on common problems for it.", 14f, color = Color.GRAY))
        root.addView(button("Change vehicle") {
            val ids = listOf(Vehicle.TUNDRA_2010_57, Vehicle.GENERIC)
            AlertDialog.Builder(this).setTitle("Which vehicle?")
                .setItems(ids.map { Vehicle.name(it) }.toTypedArray()) { _, i -> Prefs.setVehicle(this, ids[i]); refresh() }
                .setNegativeButton("Cancel", null).show()
        })
        val tankRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tankRow.addView(text("Fuel tank size (litres)"), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tankRow.addView(EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(Prefs.tankLitres(this@MainActivity).toInt().toString())
            minWidth = dp(90); gravity = Gravity.END
            doAfterTextChanged { e -> e?.toString()?.toDoubleOrNull()?.takeIf { it > 10 }?.let { Prefs.setTankLitres(this@MainActivity, it) } }
        })
        root.addView(tankRow)
        root.addView(text("Standard 2010 Tundra tank is 100 L (26.4 gal). Some long-bed trucks have the 144 L (38 gal) tank.", 13f, color = Color.GRAY))
        root.addView(android.view.View(this), LinearLayout.LayoutParams(1, dp(14)))
        root.addView(text("Step 1 — Your OBD adapter (required)", 17f, bold = true))
        root.addView(text("The small plug you put in the diagnostic port under your dashboard. " +
            "The app reads your car's data through it. Its Bluetooth name usually looks like " +
            "OBDII, OBD2, ELM327, V-LINK, Vgate, vLinker, Veepeak or OBDLink.", 14f, color = Color.GRAY))
        adapterTv = text("").also { root.addView(it) }
        root.addView(button("Choose OBD adapter") { pickAdapter() })

        root.addView(text("Step 2 — Your car's stereo (optional)", 17f, bold = true).apply { setPadding(0, dp(18), 0, dp(4)) })
        root.addView(text("NOT the OBD adapter. This is the Bluetooth your phone connects to for music, calls " +
            "and Android Auto. When your phone connects to it, monitoring starts by itself. " +
            "If you're not sure, leave it on \"Any car stereo\".", 14f, color = Color.GRAY))
        carTv = text("").also { root.addView(it) }
        root.addView(button("Choose car stereo") { pickCar() })
        root.addView(text("Start automatically", 17f, bold = true).apply { setPadding(0, dp(18), 0, dp(4)) })
        autoTv = text("", 14f).also { root.addView(it) }
        root.addView(button("Turn on auto-start for my OBD adapter") {
            val a = Prefs.adapter(this)
            if (a == null) toast("Choose your OBD adapter first (Step 1)")
            else { linkingAddr = a; AutoStart.link(this, a, Prefs.adapterType(this) == "ble") }
        })
        root.addView(Switch(this).apply {
            text = "Open this screen when the truck starts"
            isChecked = Prefs.openOnDetect(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setOpenOnDetect(this@MainActivity, on) }
            setPadding(0, dp(6), 0, dp(6))
        })
        root.addView(Switch(this).apply {
            text = "Say the outdoor temperature and forecast when the truck starts"
            isChecked = Prefs.weatherOn(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setWeatherOn(this@MainActivity, on) }
            setPadding(0, dp(6), 0, dp(6))
        })
        root.addView(button("Hear the outdoor temperature now") {
            if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) { askPermissions(); return@button }
            toast("Checking the forecast…")
            Thread {
                val n = Weather.fetch(this)
                runOnUiThread {
                    if (n == null) toast("Couldn't get the weather. Check location is on and you have internet.")
                    else {
                        val imp = Prefs.imperial(this)
                        VehicleState.weather = Weather.short(n, imp); refresh()
                        (tester ?: AlertEngine(this).also { tester = it }).say(Weather.speech(n, imp))
                    }
                }
            }.start()
        })
        root.addView(Switch(this).apply {
            text = "Start automatically when the car / Android Auto connects"
            isChecked = Prefs.autoStart(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setAutoStart(this@MainActivity, on) }
            setPadding(0, dp(10), 0, dp(10))
        })
        root.addView(Switch(this).apply {
            text = "Imperial units (mph, °F)"
            isChecked = Prefs.imperial(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setImperial(this@MainActivity, on); refresh() }
            setPadding(0, dp(10), 0, dp(10))
        })
        root.addView(button("Let it run in the background (battery setting)") { askBatteryExemption() })
        root.addView(button("Test voice warning and notification") {
            val t = tester ?: AlertEngine(this).also { tester = it }
            t.test()
        })

        heading(root, "Warning limits")
        root.addView(text("Temperatures are in °C.", 14f))
        for (t in Threshold.values()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(text("${t.label} (${t.unit})"), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val et = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setText(Prefs.num(this@MainActivity, t).let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() })
                minWidth = dp(90)
                gravity = Gravity.END
                doAfterTextChanged { e -> e?.toString()?.toDoubleOrNull()?.let { Prefs.setNum(this@MainActivity, t, it) } }
            }
            row.addView(et)
            root.addView(row)
        }
        root.addView(text("\nDon't use the app while driving. Warnings are spoken through the car speakers.", 14f))

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun refresh() {
        val imp = Prefs.imperial(this)
        statusTv.text = if (VehicleState.running) VehicleState.status else "Not monitoring"
        statusTv.setTextColor(if (VehicleState.connected) Color.parseColor("#2E9E6A") else Color.GRAY)
        toggleBtn.text = if (VehicleState.running) "Stop monitoring" else "Start monitoring"
        for ((s, tv) in valueTvs) tv.text = Units.fmt(s, VehicleState.values[s], imp)
        val hidden = VehicleState.hidden
        for ((s, row) in rowViews) {
            row.visibility = if (s in hidden && VehicleState.values[s] == null) android.view.View.GONE else android.view.View.VISIBLE
        }
        for ((g, h) in groupHeaders) {
            h.visibility = if (rowViews.any { (s, r) -> s.group == g && r.visibility == android.view.View.VISIBLE }) android.view.View.VISIBLE else android.view.View.GONE
        }
        VehicleState.fuelLitres?.let { l ->
            valueTvs[Sig.FUEL]?.append(if (imp) String.format(java.util.Locale.US, "  (%.1f gal)", l / 3.78541) else String.format(java.util.Locale.US, "  (%.0f L)", l))
        }

        val al = VehicleState.alerts
        alertsTv.text = if (al.isEmpty()) (if (VehicleState.connected) "All clear" else "None") else
            al.joinToString("\n") { "• ${it.title}" }
        alertsTv.setTextColor(if (al.isEmpty()) Color.GRAY else accent)

        val st = VehicleState.stored; val pd = VehicleState.pending
        fun withTip(c: String) = Dtc.tip(c)?.let { "\n    $it" } ?: ""
        val lines = st.map { "$it  ${Dtc.describe(it)}${withTip(it)}" } + pd.map { "$it  ${Dtc.describe(it)} (pending)${withTip(it)}" } +
            VehicleState.permanent.map { "$it  ${Dtc.describe(it)} (permanent, clears by itself)" }
        val last = if (VehicleState.lastCheck > 0) "Last check: " + java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(VehicleState.lastCheck)) + "\n" else ""
        val mil = last + when (VehicleState.mil) { true -> "Check engine light: ON\n"; false -> "Check engine light: off\n"; null -> "" }
        codesTv.text = when {
            lines.isNotEmpty() -> mil + lines.joinToString("\n")
            VehicleState.connected -> mil + "No codes stored."
            else -> "Checked every ${Prefs.codeCheckMin(this)} minutes while monitoring."
        } + if (VehicleState.message.isNotEmpty()) "\n${VehicleState.message}" else ""

        vehicleTv.text = Vehicle.name()
        notifWarn.visibility = if (androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) android.view.View.GONE else android.view.View.VISIBLE
        weatherTv.text = VehicleState.weather ?: ""
        weatherTv.visibility = if (VehicleState.weather == null) android.view.View.GONE else android.view.View.VISIBLE
        val recent = AlarmLog.read(this, 5)
        logTv.text = if (recent.isEmpty()) "No alarms yet. Every alarm is saved here with the time and readings."
            else recent.joinToString("\n") { "${AlarmLog.when_(it.time)}  ${it.title}" }
        val ad = Prefs.adapter(this)
        autoTv.text = when {
            ad == null -> "Choose your OBD adapter first."
            AutoStart.isLinked(this, ad) -> "On: the app starts by itself when the truck is turned on and the adapter powers up." +
                (if (Prefs.adapterType(this) == "classic") " Classic adapters are only detected once something connects to them, so the car-stereo option below is the main trigger." else "")
            else -> "Off. Tap below and approve so the app starts when the truck starts."
        }
        adapterTv.text = Prefs.adapterName(this)?.let {
            "Chosen: $it (" + (if (Prefs.adapterType(this) == "classic") "classic Bluetooth" else "Bluetooth LE") + ")"
        } ?: "Not chosen yet"
        adapterTv.setTextColor(if (Prefs.adapter(this) == null) accent else Color.parseColor("#2E9E6A"))
        carTv.text = "Chosen: " + (Prefs.carName(this) ?: "Any car stereo (automatic)")
    }

    // ---------------- actions ----------------

    private fun confirmClear() {
        if (!VehicleState.connected) { toast("Start monitoring with the car on first"); return }
        AlertDialog.Builder(this)
            .setTitle("Clear trouble codes?")
            .setMessage("This turns off the check engine light and resets emissions readiness. Only clear once the problem is fixed. Engine off, ignition on.")
            .setPositiveButton("Clear") { _, _ -> VehicleState.clearRequested = true }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private data class Found(val addr: String, val name: String, val type: String, val paired: Boolean) {
        val likely get() = OBD_NAMES.containsMatchIn(name)
        fun label() = (if (likely) "★ " else "") + name + "\n" +
            (if (paired) "Paired" else "Nearby") + " · " + (if (type == "classic") "classic Bluetooth" else "Bluetooth LE") +
            (if (likely) " · looks like an OBD adapter" else "")
    }

    private fun dialogTitle(title: String, body: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(18), dp(22), dp(6))
        addView(text(title, 19f, bold = true))
        addView(text(body, 14f, color = Color.GRAY))
    }

    @SuppressLint("MissingPermission")
    private fun pickAdapter() {
        if (!hasPermissions()) { askPermissions(); return }
        val bt = getSystemService(BluetoothManager::class.java)?.adapter
        if (bt == null || !bt.isEnabled) { toast("Turn Bluetooth on first"); return }
        val items = ArrayList<Found>()
        val list = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, ArrayList())
        fun add(f: Found) {
            if (items.any { it.addr == f.addr }) return
            // Likely OBD adapters go to the top of the list
            val pos = if (f.likely) items.indexOfFirst { !it.likely }.let { if (it < 0) items.size else it } else items.size
            items.add(pos, f); list.insert(f.label(), pos)
        }
        // Classic adapters only show up once they're paired in the phone's Bluetooth settings
        for (d in bt.bondedDevices) {
            add(Found(d.address, d.name ?: d.address, if (d.type == BluetoothDevice.DEVICE_TYPE_LE) "ble" else "classic", true))
        }
        val scanner = bt.bluetoothLeScanner
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, r: ScanResult) {
                val name = r.scanRecord?.deviceName ?: r.device.name ?: return
                add(Found(r.device.address, name, "ble", false))
            }
        }
        val dlg = AlertDialog.Builder(this)
            .setCustomTitle(dialogTitle("Step 1: Pick your OBD adapter",
                "Plug the adapter in and turn the ignition on. Pick the one marked ★ if you see it.\n\n" +
                "Don't see it? Classic adapters (most \"ELM327\" / \"OBDII\" plugs) must be paired first: " +
                "tap Bluetooth settings below, pair it (PIN 1234 or 0000), then come back and open this list again.\n\n" +
                "Don't pick your car stereo or headphones here."))
            .setAdapter(list) { _, i ->
                val f = items[i]
                Prefs.setAdapter(this, f.addr, f.name, f.type)
                linkingAddr = f.addr
                AutoStart.link(this, f.addr, f.type == "ble")
                if (Prefs.car(this) == f.addr) Prefs.setCar(this, null, null)
                refresh()
                toast("OBD adapter saved: ${f.name}")
            }
            .setNeutralButton("Bluetooth settings") { _, _ ->
                try { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (_: Exception) {}
            }
            .setNegativeButton("Cancel", null)
            .create()
        dlg.setOnDismissListener { try { scanner?.stopScan(cb) } catch (_: Exception) {} }
        dlg.show()
        try { scanner?.startScan(cb) } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    private fun pickCar() {
        if (!hasPermissions()) { askPermissions(); return }
        val bt = getSystemService(BluetoothManager::class.java)?.adapter ?: return
        fun isStereo(d: BluetoothDevice) = try {
            val c = d.bluetoothClass?.deviceClass
            c == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO || c == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE
        } catch (_: Exception) { false }
        val devices = bt.bondedDevices
            .filter { it.address != Prefs.adapter(this) && !OBD_NAMES.containsMatchIn(it.name ?: "") }
            .sortedWith(compareByDescending<BluetoothDevice> { isStereo(it) }.thenBy { it.name ?: "" })
        val labels = listOf("Any car stereo (automatic, recommended if unsure)") +
            devices.map { (if (isStereo(it)) "🚗 " else "") + (it.name ?: "Unnamed") + if (isStereo(it)) "\nLooks like a car stereo" else "" }
        AlertDialog.Builder(this)
            .setCustomTitle(dialogTitle("Step 2: Pick your car stereo",
                "This is the Bluetooth your phone uses for music, calls and Android Auto in the car. " +
                "It's NOT the OBD adapter (that was Step 1). Monitoring starts by itself when your phone connects to it."))
            .setItems(labels.toTypedArray()) { _, i ->
                if (i == 0) Prefs.setCar(this, null, null)
                else devices[i - 1].let { Prefs.setCar(this, it.address, it.name ?: it.address) }
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @SuppressLint("BatteryLife")
    private fun askBatteryExemption() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) { toast("Already allowed"); return }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    // ---------------- permissions ----------------

    private fun neededPermissions(): Array<String> {
        val p = mutableListOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
        return p.toTypedArray()
    }

    private fun hasPermissions() = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun askPermissions() {
        val missing = neededPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 7)
    }

    @Deprecated("Activity result for the auto-start approval dialog")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == AutoStart.REQUEST && resultCode == RESULT_OK) {
            linkingAddr?.let { AutoStart.observe(this, it) }
            toast("Auto-start is on")
            refresh()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (!hasPermissions()) toast("Bluetooth permission is needed to talk to the adapter")
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
