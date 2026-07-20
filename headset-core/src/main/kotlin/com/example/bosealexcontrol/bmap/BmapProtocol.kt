package com.example.bosealexcontrol.bmap

/** Framing BMAP compartido (bosectl / app Bose). */
object BmapProtocol {
  const val OP_SET = 0
  const val OP_GET = 1
  const val OP_SETGET = 2
  const val OP_STATUS = 3
  const val OP_ERROR = 4
  const val OP_START = 5
  const val OP_RESULT = 6
  const val OP_PROCESSING = 7

  fun packet(fblock: Int, func: Int, operator: Int, payload: ByteArray = ByteArray(0)): ByteArray {
    require(payload.size <= 255) { "payload too large" }
    return byteArrayOf(
      fblock.toByte(),
      func.toByte(),
      (operator and 0x0F).toByte(),
      payload.size.toByte(),
    ) + payload
  }

  fun parseAll(data: ByteArray): List<BmapPacket> {
    val out = ArrayList<BmapPacket>()
    var pos = 0
    while (pos + 4 <= data.size) {
      val fblock = data[pos].toInt() and 0xFF
      val func = data[pos + 1].toInt() and 0xFF
      val op = data[pos + 2].toInt() and 0x0F
      val len = data[pos + 3].toInt() and 0xFF
      if (pos + 4 + len > data.size) break
      out += BmapPacket(fblock, func, op, data.copyOfRange(pos + 4, pos + 4 + len))
      pos += 4 + len
    }
    return out
  }
}

data class BmapPacket(
  val fblock: Int,
  val func: Int,
  val operator: Int,
  val payload: ByteArray,
) {
  val isError: Boolean get() = operator == BmapProtocol.OP_ERROR

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is BmapPacket) return false
    return fblock == other.fblock &&
      func == other.func &&
      operator == other.operator &&
      payload.contentEquals(other.payload)
  }

  override fun hashCode(): Int {
    var result = fblock
    result = 31 * result + func
    result = 31 * result + operator
    result = 31 * result + payload.contentHashCode()
    return result
  }
}

/** Direcciones QC Ultra 2 (wolverine). */
object WolverineAddrs {
  val FIRMWARE = 0 to 5
  val PRODUCT_NAME = 1 to 2
  val EQ = 1 to 7
  val BUTTONS = 1 to 9
  val MULTIPOINT = 1 to 10
  val BATTERY = 2 to 2
  val CONNECT_DEVICE = 4 to 1
  val DISCONNECT_DEVICE = 4 to 2
  val LIST_DEVICES = 4 to 4
  val DEVICE_INFO = 4 to 5
  val ROUTING = 4 to 12
  val PAIRING = 4 to 8
  val SOURCE = 5 to 1
  val VOLUME = 5 to 5
  val CURRENT_MODE = 31 to 3
  val AUDIO_SETTINGS = 31 to 10
}

data class AudioSettings(
  val cncLevel: Int,
  val autoCnc: Boolean,
  val spatial: Int,
  val windBlock: Boolean,
  val ancOn: Boolean,
) {
  fun toPayload(): ByteArray =
    byteArrayOf(
      cncLevel.coerceIn(0, 10).toByte(),
      if (autoCnc) 1 else 0,
      spatial.coerceIn(0, 2).toByte(),
      if (windBlock) 1 else 0,
      if (ancOn) 1 else 0,
    )

  companion object {
    fun fromPayload(payload: ByteArray): AudioSettings? {
      if (payload.size < 5) return null
      return AudioSettings(
        cncLevel = payload[0].toInt() and 0xFF,
        autoCnc = payload[1].toInt() != 0,
        spatial = payload[2].toInt() and 0xFF,
        windBlock = payload[3].toInt() != 0,
        ancOn = payload[4].toInt() != 0,
      )
    }
  }
}

data class EqBands(val bass: Int, val mid: Int, val treble: Int) {
  companion object {
    fun fromPayload(payload: ByteArray): EqBands {
      var bass = 0
      var mid = 0
      var treble = 0
      var i = 0
      while (i + 3 < payload.size) {
        val cur = payload[i + 2].toInt()
        val signed = if (cur < 128) cur else cur - 256
        when (payload[i + 3].toInt() and 0xFF) {
          0 -> bass = signed
          1 -> mid = signed
          2 -> treble = signed
        }
        i += 4
      }
      return EqBands(bass, mid, treble)
    }
  }
}

data class ButtonMapping(
  val buttonId: Int,
  val event: Int,
  val action: Int,
  val actionName: String,
  val supportedActions: List<Pair<Int, String>>,
)

data class PairedBtDevice(
  val mac: String,
  val name: String,
  val connected: Boolean,
)

data class VolumeInfo(
  val level: Int,
  val max: Int,
  val muted: Boolean,
)

data class DeviceSnapshot(
  val name: String,
  val firmware: String,
  val batteryPercent: Int,
  val modeIndex: Int?,
  val modeName: String?,
  val cncLevel: Int?,
  val ancOn: Boolean?,
  val windBlock: Boolean?,
  val spatial: Int?,
  val eq: EqBands? = null,
  val volume: VolumeInfo? = null,
  val multipoint: Boolean? = null,
  val shortcut: ButtonMapping? = null,
  val pairedDevices: List<PairedBtDevice> = emptyList(),
  val activeSourceMac: String? = null,
)

object ModeNames {
  /** Modos base cuyos indices estan confirmados para esta familia. */
  val OPTIONS =
    listOf(
      0 to "Quiet",
      1 to "Aware",
      2 to "Immersion",
    )

  /** Cinema se reconoce al leerlo, pero no se ofrece para escritura sin capacidades del firmware. */
  fun name(index: Int): String =
    when (index) {
      3 -> "Cinema"
      else -> OPTIONS.firstOrNull { it.first == index }?.second ?: "Modo $index"
    }
}

object ShortcutActions {
  /** Acciones utiles para el boton Shortcut (0x80) en Ultra 2. */
  val OPTIONS =
    listOf(
      2 to "Ciclo ANC",
      3 to "Bateria",
      4 to "Play/Pause",
      8 to "Cambiar dispositivo",
      9 to "Conversacion",
      10 to "Pista siguiente",
      11 to "Pista anterior",
      14 to "Desactivado",
      17 to "Carrusel modos",
      19 to "Audio espacial",
    )

  fun name(id: Int): String = OPTIONS.firstOrNull { it.first == id }?.second ?: "Accion $id"
}

object SpatialModes {
  val OPTIONS = listOf(0 to "Stereo", 1 to "Sala", 2 to "Cabeza")

  fun name(id: Int): String = OPTIONS.firstOrNull { it.first == id }?.second ?: "Spatial $id"
}
