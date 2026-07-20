package com.example.bosealexcontrol.bmap

/**
 * Seam de bytes request/response para BMAP.
 * Adapters: Android RFCOMM, futuro Windows RFCOMM, FakeTransport en tests.
 */
interface ByteTransport : AutoCloseable {
  val isConnected: Boolean

  fun connect()

  fun sendRecv(packet: ByteArray, drain: Boolean = false): ByteArray
}
