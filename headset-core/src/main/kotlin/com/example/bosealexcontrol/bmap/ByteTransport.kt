package com.example.bosealexcontrol.bmap

/**
 * Seam de bytes para BMAP.
 *
 * La interface no conoce framing, correlacion ni terminalidad BMAP. Esas reglas pertenecen a
 * [BmapExchange]; los adapters solo abren el stream, escriben bytes y entregan chunks leidos.
 */
interface ByteTransport : AutoCloseable {
  val isConnected: Boolean

  fun connect()

  fun write(bytes: ByteArray)

  /** Devuelve los bytes disponibles antes de [timeoutMs], o un array vacio al vencer el plazo. */
  fun read(timeoutMs: Long): ByteArray
}
