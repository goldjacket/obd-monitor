package com.obdmonitor

import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Android Auto (wired or wireless) always links the phone to the car over Bluetooth.
 * When that car connects, start monitoring; when it disconnects, stop.
 */
class CarEventReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val dev: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
        }) ?: return

        if (dev.address == Prefs.adapter(ctx)) return   // our own OBD adapter, not the car
        if (!isCar(ctx, dev)) return

        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED ->
                if (Prefs.autoStart(ctx) && !VehicleState.running) MonitorService.start(ctx, byCar = true)
            BluetoothDevice.ACTION_ACL_DISCONNECTED ->
                if (Prefs.startedByCar(ctx)) MonitorService.stop(ctx)
        }
    }

    @SuppressLint("MissingPermission")
    private fun isCar(ctx: Context, dev: BluetoothDevice): Boolean {
        Prefs.car(ctx)?.let { return dev.address == it }
        return try {
            val cls = dev.bluetoothClass?.deviceClass
            cls == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO || cls == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE
        } catch (_: SecurityException) {
            false
        }
    }
}
