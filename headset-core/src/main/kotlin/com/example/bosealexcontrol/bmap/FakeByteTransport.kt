package com.example.bosealexcontrol.bmap

/** Adapter in-memory para tests del cliente BMAP / sesión. */
class FakeByteTransport(
  private val handler: (ByteArray) -> ByteArray = { request ->
    // Echo STATUS vacío con mismo fblock/func
    if (request.size < 4) ByteArray(0)
    else byteArrayOf(request[0], request[1], BmapProtocol.OP_STATUS.toByte(), 0)
  },
) : ByteTransport {
  private var open = false
  val sent = mutableListOf<ByteArray>()
  val drainRequests = mutableListOf<Boolean>()

  override val isConnected: Boolean
    get() = open

  override fun connect() {
    open = true
  }

  override fun sendRecv(packet: ByteArray, drain: Boolean): ByteArray {
    check(open) { "No conectado" }
    sent += packet.copyOf()
    drainRequests += drain
    return handler(packet)
  }

  override fun close() {
    open = false
  }
}
