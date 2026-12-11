package com.obdmonitor

import android.app.Activity
import android.bluetooth.le.ScanFilter
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.util.Log
import android.widget.Toast

/**
 * Starts the app by itself when the OBD adapter powers up with the truck.
 * Android's companion-device feature watches for the adapter in the background and wakes the app
 * when it shows up, without the app having to run all the time.
 */
object AutoStart {
    const val REQUEST = 4242
    private const val TAG = "AutoStart"

    fun isLinked(c: Context, addr: String): Boolean {
        val cdm = c.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= 33) cdm.myAssociations.any { it.deviceMacAddress?.toString().equals(addr, true) }
            else @Suppress("DEPRECATION") cdm.associations.any { it.equals(addr, true) }
        } catch (_: Exception) { false }
    }

    /** Shows Android's own "allow OBD Monitor to use this device" dialog for the chosen adapter. */
    fun link(act: Activity, addr: String, ble: Boolean) {
        val cdm = act.getSystemService(CompanionDeviceManager::class.java) ?: return
        if (isLinked(act, addr)) { observe(act, addr); return }
        val b = AssociationRequest.Builder().setSingleDevice(true)
        if (ble) b.addDeviceFilter(BluetoothLeDeviceFilter.Builder()
            .setScanFilter(ScanFilter.Builder().setDeviceAddress(addr).build()).build())
        else b.addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(addr).build())
        val cb = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) = launch(act, intentSender)
            @Deprecated("Used on Android 12")
            override fun onDeviceFound(intentSender: IntentSender) = launch(act, intentSender)
            override fun onAssociationCreated(associationInfo: AssociationInfo) { observe(act, addr) }
            override fun onFailure(error: CharSequence?) {
                Toast.makeText(act, "Couldn't find the adapter. Make sure it's plugged in with the ignition on.", Toast.LENGTH_LONG).show()
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) cdm.associate(b.build(), act.mainExecutor, cb)
            else @Suppress("DEPRECATION") cdm.associate(b.build(), cb, null)
        } catch (e: Exception) {
            Log.w(TAG, "associate failed", e)
        }
    }

    private fun launch(act: Activity, sender: IntentSender) {
        try { act.startIntentSenderForResult(sender, REQUEST, null, 0, 0, 0) } catch (e: Exception) { Log.w(TAG, "launch failed", e) }
    }

    fun observe(c: Context, addr: String) {
        val cdm = c.getSystemService(CompanionDeviceManager::class.java) ?: return
        try {
            @Suppress("DEPRECATION")
            cdm.startObservingDevicePresence(addr)
        } catch (e: Exception) {
            Log.w(TAG, "observe failed", e)
        }
    }
}

/** Woken by Android when the linked OBD adapter is detected (truck turned on). */
class AdapterPresenceService : CompanionDeviceService() {
    override fun onDeviceAppeared(associationInfo: AssociationInfo) = appeared()

    @Deprecated("Used on Android 12")
    override fun onDeviceAppeared(address: String) = appeared()

    private fun appeared() {
        if (!Prefs.autoStart(this)) return
        if (!VehicleState.running) MonitorService.start(this, byCar = true)
        if (Prefs.openOnDetect(this)) {
            try {
                startActivity(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            } catch (_: Exception) {
            }
        }
    }
}
