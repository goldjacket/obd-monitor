package com.obdmonitor

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Talks to a Bluetooth LE ELM327 adapter. Finds the serial-style characteristic pair
 * (one notify, one write) on whatever service the adapter uses, so it works with
 * FFF0, FFE0, 18F0, Nordic UART and similar layouts.
 * send() blocks until the adapter's ">" prompt, so call it from a worker thread.
 */
@SuppressLint("MissingPermission")
class ElmBle(private val ctx: Context, private val address: String) : ElmLink {
    private var gatt: BluetoothGatt? = null
    private var tx: BluetoothGattCharacteristic? = null
    private val buf = StringBuilder()
    private val responses = LinkedBlockingQueue<String>()
    private val ready = CountDownLatch(1)
    private val writeLock = Any()

    @Volatile var connected = false
        private set

    override fun isConnected() = connected

    override fun connect(timeoutMs: Long): Boolean {
        val mgr = ctx.getSystemService(BluetoothManager::class.java) ?: return false
        val adapter = mgr.adapter ?: return false
        if (!adapter.isEnabled) return false
        val dev = try { adapter.getRemoteDevice(address) } catch (e: IllegalArgumentException) { return false }
        gatt = dev.connectGatt(ctx, false, callback, BluetoothDevice.TRANSPORT_LE)
        val ok = ready.await(timeoutMs, TimeUnit.MILLISECONDS) && connected
        if (!ok) close()
        return ok
    }

    override fun close() {
        connected = false
        try { gatt?.disconnect() } catch (_: Exception) {}
        try { gatt?.close() } catch (_: Exception) {}
        gatt = null
        responses.offer(DISCONNECTED)
        ready.countDown()
    }

    /** Sends one command and returns the reply text (without the ">" prompt), or null on timeout/disconnect. */
    override fun send(cmd: String, timeoutMs: Long): String? = synchronized(writeLock) {
        val g = gatt ?: return null
        val c = tx ?: return null
        if (!connected) return null
        responses.clear()
        synchronized(buf) { buf.setLength(0) }
        val data = (cmd + "\r").toByteArray(Charsets.US_ASCII)
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, data, type)
            } else {
                @Suppress("DEPRECATION")
                run { c.writeType = type; c.value = data; g.writeCharacteristic(c) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "write failed", e); return null
        }
        val r = try { responses.poll(timeoutMs, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) {
            Thread.currentThread().interrupt(); null
        }
        if (r == null || r == DISCONNECTED) null else r
    }

    private fun onBytes(bytes: ByteArray) {
        synchronized(buf) {
            buf.append(String(bytes, Charsets.ISO_8859_1))
            val i = buf.indexOf(">")
            if (i >= 0) {
                val out = buf.substring(0, i).trim()
                buf.delete(0, i + 1)
                responses.offer(out)
            }
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                connected = false
                responses.offer(DISCONNECTED)
                ready.countDown()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            var notifyChar: BluetoothGattCharacteristic? = null
            var writeChar: BluetoothGattCharacteristic? = null
            for (s in g.services) {
                val n = s.characteristics.firstOrNull {
                    it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                }
                val w = s.characteristics.firstOrNull {
                    it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                }
                // Skip the standard GAP/GATT/device-info services
                val std = s.uuid.toString().startsWith("00001800") || s.uuid.toString().startsWith("00001801") ||
                    s.uuid.toString().startsWith("0000180a")
                if (n != null && w != null && !std) { notifyChar = n; writeChar = w; break }
            }
            if (notifyChar == null || writeChar == null) {
                Log.w(TAG, "No serial characteristic pair found")
                ready.countDown(); return
            }
            tx = writeChar
            g.setCharacteristicNotification(notifyChar, true)
            val cccd = notifyChar.getDescriptor(CCCD)
            if (cccd == null) { connected = true; ready.countDown(); return }
            val value = if (notifyChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd, value)
            } else {
                @Suppress("DEPRECATION")
                run { cccd.value = value; g.writeDescriptor(cccd) }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            connected = status == BluetoothGatt.GATT_SUCCESS
            ready.countDown()
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            onBytes(value)
        }

        @Deprecated("Used on Android 12")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                c.value?.let { onBytes(it) }
            }
        }
    }

    companion object {
        private const val TAG = "ElmBle"
        private const val DISCONNECTED = "\u0000DISCONNECTED"
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

/** Parsing helpers for ELM327 replies. */
object Elm {
    private val noise = Regex("SEARCHING\\.\\.\\.|BUS INIT:?|\\.\\.\\.OK", RegexOption.IGNORE_CASE)
    private val ws = Regex("\\s")

    fun clean(r: String): String = r.replace(noise, "").replace(ws, "").uppercase()

    /** Joins a multi-frame CAN reply ("012", "0: 61 82 ..", "1: ..") into one hex string. */
    fun joinFrames(r: String?): String {
        if (r == null) return ""
        return r.uppercase().split(Regex("[\\r\\n]+"))
            .map { it.replace(ws, "").replace(Regex("^[0-9A-F]:"), "") }
            .filter { it.isNotEmpty() && !Regex("^[0-9A-F]{3}$").matches(it) && !it.contains("SEARCH") }
            .joinToString("")
    }

    /** Data bytes after "41 <pid>" in a mode 01 reply. */
    fun pidBytes(resp: String?, pid: String): IntArray? {
        if (resp == null) return null
        val h = clean(resp)
        val i = h.indexOf("41$pid")
        if (i < 0) return null
        val rest = h.substring(i + 4)
        val out = ArrayList<Int>()
        var j = 0
        while (j + 2 <= rest.length) {
            val v = rest.substring(j, j + 2).toIntOrNull(16) ?: break
            out.add(v); j += 2
        }
        return if (out.isEmpty()) null else out.toIntArray()
    }

    private fun decodeDtc(c: String): String? {
        if (c.length != 4 || c == "0000" || c.any { it !in "0123456789ABCDEF" }) return null
        val n = c[0].digitToInt(16)
        return "PCBU"[n shr 2].toString() + (n and 3).toString() + c.substring(1)
    }

    /** Trouble codes from a mode 03 (header "43") or mode 07 (header "47") reply. */
    fun parseDtcs(resp: String?, header: String, isCan: Boolean): List<String> {
        if (resp == null) return emptyList()
        val lines = resp.uppercase().split(Regex("[\\r\\n]+"))
            .map { it.replace(ws, "").replace(Regex("^[0-9A-F]:"), "") }
            .filter { it.isNotEmpty() && !Regex("^[0-9A-F]{3}$").matches(it) && !it.contains("SEARCH") && !it.contains("NODATA") }
        val out = LinkedHashSet<String>()
        if (isCan) {
            val joined = lines.joinToString("")
            var p = joined.indexOf(header)
            while (p >= 0 && p + 4 <= joined.length) {
                val n = joined.substring(p + 2, p + 4).toIntOrNull(16) ?: break
                var q = p + 4
                repeat(n) {
                    if (q + 4 <= joined.length) { decodeDtc(joined.substring(q, q + 4))?.let { out.add(it) }; q += 4 }
                }
                p = joined.indexOf(header, q)
            }
        } else {
            for (l in lines) if (l.startsWith(header)) {
                var q = 2
                while (q + 4 <= l.length) { decodeDtc(l.substring(q, q + 4))?.let { out.add(it) }; q += 4 }
            }
        }
        return out.toList()
    }
}
