package com.example.bosealexcontrol.bmap

/** Adapter in-memory para tests del cliente BMAP / sesión. */
class FakeByteTransport(
  private val splitResponse: (ByteArray) -> List<ByteArray> = { listOf(it) },
  private val handler: (ByteArray) -> ByteArray = { request ->
    // Echo STATUS vacío con mismo fblock/func
    if (request.size < 4) ByteArray(0)
    else byteArrayOf(request[0], request[1], BmapProtocol.OP_STATUS.toByte(), 0)
  },
) : ByteTransport {
  private var open = false
  val sent = mutableListOf<ByteArray>()
  private val pendingReads = ArrayDeque<ByteArray>()

  override val isConnected: Boolean
    get() = open

  override fun connect() {
    open = true
  }

  override fun write(bytes: ByteArray) {
    check(open) { "No conectado" }
    sent += bytes.copyOf()
    splitResponse(handler(bytes)).filter { it.isNotEmpty() }.forEach(pendingReads::addLast)
  }

  override fun read(timeoutMs: Long): ByteArray {
    check(open) { "No conectado" }
    return pendingReads.removeFirstOrNull() ?: ByteArray(0)
  }

  /** Permite inyectar chunks espontaneos o tardios en tests del intercambio. */
  fun enqueueRead(bytes: ByteArray) {
    if (bytes.isNotEmpty()) pendingReads.addLast(bytes.copyOf())
  }

  override fun close() {
    open = false
    pendingReads.clear()
  }
}
