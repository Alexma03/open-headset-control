package com.example.bosealexcontrol.bmap

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.withLock

/**
 * Transporte RFCOMM/SPP para BMAP.
 * Primero SDP (UUID SPP), luego canal fijo 2 (QC Ultra 2 / wolverine).
 */
class SppTransport(
  private val device: BluetoothDevice,
  private val readTimeoutMs: Long = 3_000L,
  private val cancelDiscovery: () -> Unit = {},
) : ByteTransport {
  private var socket: BluetoothSocket? = null
  private var input: InputStream? = null
  private var output: OutputStream? = null
  private val lock = java.util.concurrent.locks.ReentrantLock()

  override val isConnected: Boolean
    get() = socket?.isConnected == true

  @SuppressLint("MissingPermission")
  override fun connect() {
    close()
    val errors = ArrayList<String>()

    tryConnect("SDP SPP") {
      device.createRfcommSocketToServiceRecord(SPP_UUID)
    }?.let { return }

    tryConnect("SDP SPP insecure") {
      @Suppress("DEPRECATION")
      device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
    }?.let { return }

    tryConnect("channel $RFCOMM_CHANNEL") {
      createReflectionSocket(device, RFCOMM_CHANNEL)
    }?.let { return }

    throw IOException(
      "No se pudo abrir RFCOMM: ${errors.joinToString("; ")}",
    )
  }

  @SuppressLint("MissingPermission")
  private fun tryConnect(label: String, factory: () -> BluetoothSocket): Unit? {
    var sock: BluetoothSocket? = null
    return try {
      try {
        cancelDiscovery()
      } catch (e: SecurityException) {
        // BLUETOOTH_SCAN is intentionally not requested for the bonded-only path.
        Log.d(TAG, "Discovery cancellation skipped: ${e.javaClass.simpleName}")
      }
      sock = factory()
      sock.connect()
      socket = sock
      input = sock.inputStream
      output = sock.outputStream
      Log.i(TAG, "Connected via $label")
      Unit
    } catch (e: Exception) {
      Log.w(TAG, "Connect failed ($label): ${e.javaClass.simpleName}")
      try {
        sock?.close()
      } catch (_: Exception) {
      }
      null
    }
  }

  override fun sendRecv(packet: ByteArray, drain: Boolean): ByteArray {
    lock.withLock {
      val out = output ?: throw IOException("No conectado")
      val inp = input ?: throw IOException("No conectado")
      discardPending(inp)
      out.write(packet)
      out.flush()
      Thread.sleep(200)
      val buffer = ByteArray(4096)
      val first = readWithDeadline(inp, buffer, readTimeoutMs)
      if (first <= 0) throw IOException("Sin respuesta BMAP (timeout)")
      var data = buffer.copyOf(first)
      if (drain) {
        val end = System.currentTimeMillis() + DRAIN_WINDOW_MS
        while (System.currentTimeMillis() < end) {
          val remaining = end - System.currentTimeMillis()
          val n = readWithDeadline(inp, buffer, minOf(DRAIN_POLL_MS, remaining))
          if (n > 0) data += buffer.copyOf(n)
        }
      }
      return data
    }
  }

  private fun discardPending(inp: InputStream) {
    val buffer = ByteArray(4096)
    while (inp.available() > 0) {
      inp.read(buffer, 0, minOf(inp.available(), buffer.size))
    }
  }

  private fun readWithDeadline(inp: InputStream, buffer: ByteArray, timeoutMs: Long): Int {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
      val available = inp.available()
      if (available > 0) {
        return inp.read(buffer, 0, minOf(available, buffer.size))
      }
      Thread.sleep(20)
    }
    // último intento bloqueante corto si el stream soporta
    return try {
      if (inp.available() > 0) inp.read(buffer) else -1
    } catch (_: Exception) {
      -1
    }
  }

  override fun close() {
    try {
      input?.close()
    } catch (_: Exception) {
    }
    try {
      output?.close()
    } catch (_: Exception) {
    }
    try {
      socket?.close()
    } catch (_: Exception) {
    }
    input = null
    output = null
    socket = null
  }

  companion object {
    private const val TAG = "SppTransport"
    val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    const val RFCOMM_CHANNEL = 2
    private const val DRAIN_WINDOW_MS = 2_000L
    private const val DRAIN_POLL_MS = 200L

    @SuppressLint("DiscouragedPrivateApi")
    private fun createReflectionSocket(device: BluetoothDevice, channel: Int): BluetoothSocket {
      val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
      return method.invoke(device, channel) as BluetoothSocket
    }
  }
}
