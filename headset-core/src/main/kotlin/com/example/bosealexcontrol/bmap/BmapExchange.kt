package com.example.bosealexcontrol.bmap

import java.io.IOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Deep module de intercambio BMAP.
 *
 * Posee serializacion, buffering incremental, correlacion y criterios de finalizacion. Los callers
 * no deciden cuanto tiempo "drenar" un stream ni reconstruyen tramas entre reads.
 */
class BmapExchange(
  private val transport: ByteTransport,
  private val responseTimeoutMs: Long = DEFAULT_RESPONSE_TIMEOUT_MS,
  private val quietWindowMs: Long = DEFAULT_QUIET_WINDOW_MS,
) {
  enum class Completion {
    /** Primera respuesta correlacionada distinta de PROCESSING. */
    FirstResponse,

    /** Acumula respuestas correlacionadas hasta una ventana corta sin nuevos bytes. */
    UntilQuiet,

    /** Espera RESULT o ERROR y conserva PROCESSING/STATUS intermedios. */
    UntilResult,
  }

  private val lock = ReentrantLock()
  private var pendingBytes = ByteArray(0)
  private val unsolicited = ArrayDeque<BmapPacket>()

  fun transact(
    request: ByteArray,
    fblock: Int,
    function: Int,
    completion: Completion = Completion.FirstResponse,
  ): List<BmapPacket> =
    lock.withLock {
      collectAlreadyAvailable()
      transport.write(request)

      val deadlineNanos = System.nanoTime() + responseTimeoutMs * NANOS_PER_MILLI
      val matching = ArrayList<BmapPacket>()
      var sawResponse = false
      var sawUnrelated = false

      while (true) {
        val parsed = BmapProtocol.parseAvailable(pendingBytes)
        pendingBytes = parsed.remaining
        parsed.packets.forEach { packet ->
          if (packet.fblock == fblock && packet.func == function) {
            matching += packet
            sawResponse = true
          } else {
            unsolicited.addLast(packet)
            sawUnrelated = true
          }
        }

        if (isComplete(matching, completion)) return matching

        val remainingMs = remainingMillis(deadlineNanos)
        if (remainingMs <= 0L) {
          if (completion == Completion.UntilQuiet && sawResponse && pendingBytes.isEmpty()) {
            return matching
          }
          throw timeoutOrTruncated(fblock, function, sawUnrelated)
        }

        val readTimeout =
          if (completion == Completion.UntilQuiet && sawResponse) {
            minOf(quietWindowMs, remainingMs)
          } else {
            remainingMs
          }
        val chunk = transport.read(readTimeout)
        if (chunk.isEmpty()) {
          if (completion == Completion.UntilQuiet && sawResponse && pendingBytes.isEmpty()) {
            return matching
          }
          if (remainingMillis(deadlineNanos) <= 0L || readTimeout == remainingMs) {
            throw timeoutOrTruncated(fblock, function, sawUnrelated)
          }
        } else {
          pendingBytes += chunk
        }
      }
      @Suppress("UNREACHABLE_CODE")
      emptyList()
    }

  /** Eventos no correlacionados conservados en vez de descartados antes de la siguiente request. */
  fun takeUnsolicited(): List<BmapPacket> =
    lock.withLock {
      buildList {
        while (unsolicited.isNotEmpty()) add(unsolicited.removeFirst())
      }
    }

  private fun collectAlreadyAvailable() {
    while (true) {
      val chunk = transport.read(0)
      if (chunk.isEmpty()) break
      pendingBytes += chunk
      val parsed = BmapProtocol.parseAvailable(pendingBytes)
      pendingBytes = parsed.remaining
      parsed.packets.forEach(unsolicited::addLast)
    }
  }

  private fun isComplete(
    packets: List<BmapPacket>,
    completion: Completion,
  ): Boolean =
    when (completion) {
      Completion.FirstResponse -> packets.any { it.operator != BmapProtocol.OP_PROCESSING }
      Completion.UntilQuiet -> false
      Completion.UntilResult ->
        packets.any {
          it.operator == BmapProtocol.OP_RESULT || it.operator == BmapProtocol.OP_ERROR
        }
    }

  private fun timeoutOrTruncated(
    fblock: Int,
    function: Int,
    sawUnrelated: Boolean,
  ): IOException =
    when {
      pendingBytes.isNotEmpty() -> IOException("Respuesta BMAP truncada [$fblock.$function]")
      sawUnrelated -> IOException("Respuesta BMAP no correlacionada [$fblock.$function]")
      else -> IOException("Sin respuesta BMAP [$fblock.$function] (timeout)")
    }

  private fun remainingMillis(deadlineNanos: Long): Long {
    val nanos = deadlineNanos - System.nanoTime()
    if (nanos <= 0L) return 0L
    return (nanos / NANOS_PER_MILLI).coerceAtLeast(1L)
  }

  private companion object {
    const val DEFAULT_RESPONSE_TIMEOUT_MS = 3_000L
    const val DEFAULT_QUIET_WINDOW_MS = 180L
    const val NANOS_PER_MILLI = 1_000_000L
  }
}
