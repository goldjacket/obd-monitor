package com.obdmonitor

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** One connection to an ELM327-style adapter, whatever kind of Bluetooth it uses. */
interface ElmLink {
    fun connect(timeoutMs: Long): Boolean
    /** Sends one command and returns the reply (without the ">" prompt), or null on timeout/disconnect. */
    fun send(cmd: String, timeoutMs: Long): String?
    fun isConnected(): Boolean
    fun close()
}

/**
 * Classic Bluetooth ELM327 adapters (the common "OBDII" / "OBD2" / "V-LINK" dongles that are
 * paired in the phone's Bluetooth settings with a PIN such as 1234 or 0000).
 * They act as a serial port (SPP). Several connection methods are tried because cheap clones vary.
 */
@SuppressLint("MissingPermission")
class ElmClassic(private val ctx: Context, private val address: String) : ElmLink {
    private var socket: BluetoothSocket? = null
    private var out: OutputStream? = null
    private val buf = StringBuilder()
    private val responses = LinkedBlockingQueue<String>()
    private val writeLock = Any()
    @Volatile private var connected = false

    override fun isConnected() = connected

    override fun connect(timeoutMs: Long): Boolean {
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return false
        if (!adapter.isEnabled) return false
        val dev: BluetoothDevice = try { adapter.getRemoteDevice(address) } catch (e: IllegalArgumentException) { return false }
        try { adapter.cancelDiscovery() } catch (_: Exception) {}

        val makers = listOf<() -> BluetoothSocket>(
            { dev.createRfcommSocketToServiceRecord(SPP) },
            { dev.createInsecureRfcommSocketToServiceRecord(SPP) },
            { dev.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(dev, 1) as BluetoothSocket },
        )
        for (make in makers) {
            val s = try { make() } catch (e: Exception) { continue }
            try {
                s.connect()
                socket = s
                break
            } catch (e: Exception) {
                Log.w(TAG, "connect attempt failed: ${e.message}")
                try { s.close() } catch (_: Exception) {}
            }
        }
        val s = socket ?: return false
        return try {
            out = s.outputStream
            val input = s.inputStream
            connected = true
            Thread({
                val b = ByteArray(512)
                try {
                    while (connected) {
                        val n = input.read(b)
                        if (n < 0) break
                        if (n > 0) onBytes(b, n)
                    }
                } catch (_: Exception) {
                }
                connected = false
                responses.offer(DISCONNECTED)
            }, "elm-classic-reader").apply { isDaemon = true; start() }
            true
        } catch (e: Exception) {
            close(); false
        }
    }

    private fun onBytes(b: ByteArray, n: Int) {
        synchronized(buf) {
            buf.append(String(b, 0, n, Charsets.ISO_8859_1))
            while (true) {
                val i = buf.indexOf(">")
                if (i < 0) break
                responses.offer(buf.substring(0, i).trim())
                buf.delete(0, i + 1)
            }
        }
    }

    override fun send(cmd: String, timeoutMs: Long): String? = synchronized(writeLock) {
        val o = out ?: return null
        if (!connected) return null
        responses.clear()
        synchronized(buf) { buf.setLength(0) }
        try {
            o.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
            o.flush()
        } catch (e: Exception) {
            connected = false
            return null
        }
        val r = try { responses.poll(timeoutMs, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) {
            Thread.currentThread().interrupt(); null
        }
        if (r == null || r == DISCONNECTED) null else r
    }

    override fun close() {
        connected = false
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        out = null
        responses.offer(DISCONNECTED)
    }

    companion object {
        private const val TAG = "ElmClassic"
        private const val DISCONNECTED = "\u0000DISCONNECTED"
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
