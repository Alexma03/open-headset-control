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

    tryConnect("SDP SPP", errors) {
      device.createRfcommSocketToServiceRecord(SPP_UUID)
    }?.let { return }

    tryConnect("SDP SPP insecure", errors) {
      @Suppress("DEPRECATION")
      device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
    }?.let { return }

    tryConnect("channel $RFCOMM_CHANNEL", errors) {
      createReflectionSocket(device, RFCOMM_CHANNEL)
    }?.let { return }

    throw IOException(
      "No se pudo abrir RFCOMM: ${errors.joinToString("; ")}",
    )
  }

  @SuppressLint("MissingPermission")
  private fun tryConnect(
    label: String,
    errors: MutableList<String>,
    factory: () -> BluetoothSocket,
  ): Unit? {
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
      errors += "$label=${e.javaClass.simpleName}"
      try {
        sock?.close()
      } catch (_: Exception) {
      }
      null
    }
  }

  override fun write(bytes: ByteArray) {
    lock.withLock {
      val out = output ?: throw IOException("No conectado")
      out.write(bytes)
      out.flush()
    }
  }

  override fun read(timeoutMs: Long): ByteArray {
    lock.withLock {
      val inp = input ?: throw IOException("No conectado")
      val buffer = ByteArray(4096)
      val effectiveTimeout = if (timeoutMs > 0L) minOf(timeoutMs, readTimeoutMs) else 0L
      val read = readWithDeadline(inp, buffer, effectiveTimeout)
      return if (read > 0) buffer.copyOf(read) else ByteArray(0)
    }
  }

  private fun readWithDeadline(inp: InputStream, buffer: ByteArray, timeoutMs: Long): Int {
    val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MILLI
    do {
      val available = inp.available()
      if (available > 0) {
        return inp.read(buffer, 0, minOf(available, buffer.size))
      }
      if (timeoutMs <= 0L || System.nanoTime() >= deadline) return -1
      Thread.sleep(READ_POLL_MS)
    } while (true)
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
    private const val READ_POLL_MS = 10L
    private const val NANOS_PER_MILLI = 1_000_000L

    @SuppressLint("DiscouragedPrivateApi")
    private fun createReflectionSocket(device: BluetoothDevice, channel: Int): BluetoothSocket {
      val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
      return method.invoke(device, channel) as BluetoothSocket
    }
  }
}
