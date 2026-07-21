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

  fun packet(
    fblock: Int,
    func: Int,
    operator: Int,
    payload: ByteArray = ByteArray(0),
    deviceId: Int = 0,
    portNum: Int = 0,
  ): ByteArray {
    require(payload.size <= 255) { "payload too large" }
    // flags = (deviceId << 6) | (portNum << 4) | operator
    val flags = (operator and 0x0F) or ((deviceId and 0x03) shl 6) or ((portNum and 0x03) shl 4)
    return byteArrayOf(
      fblock.toByte(),
      func.toByte(),
      flags.toByte(),
      payload.size.toByte(),
    ) + payload
  }

  fun parseAll(data: ByteArray): List<BmapPacket> {
    return parseAvailable(data).packets
  }

  /** Parsea todas las tramas completas y conserva el sufijo parcial para el siguiente read. */
  fun parseAvailable(data: ByteArray): BmapParseResult {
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
    return BmapParseResult(out, data.copyOfRange(pos, data.size))
  }
}

data class BmapParseResult(
  val packets: List<BmapPacket>,
  val remaining: ByteArray,
)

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
  val PAIRING = 4 to 8
  val SOURCE = 5 to 1
  /** Transport AVRCP relay: play/pause/skip (`AudioControlValue`). */
  val AUDIO_CONTROL = 5 to 3
  /**
   * Playback status: `AudioManagementStatus` (APK Bose Music).
   * GET → `[status:u8][position:u16 BE]`.
   */
  val AUDIO_STATUS = 5 to 4
  /**
   * Now playing: `AudioManagementNowPlaying` (APK Bose Music).
   * Request = START vacío; respuesta = PROCESSING + N×STATUS(`[attr][utf8…]`) + RESULT.
   */
  val NOW_PLAYING = 5 to 6
  val VOLUME = 5 to 5
  val CURRENT_MODE = 31 to 3
  val AUDIO_SETTINGS = 31 to 10
}

/**
 * Primer byte del payload STATUS de `[5.6]` (`NowPlayingAttribute` en Bose Music).
 * Valores 0/1/2 usan UTF-8; 3/4/6 usan ASCII en el APK.
 */
object NowPlayingAttribute {
  const val SONG_TITLE: Int = 0
  const val ARTIST: Int = 1
  const val ALBUM: Int = 2
  const val TRACK_NUMBER: Int = 3
  const val TOTAL_TRACKS: Int = 4
  const val GENRE: Int = 5
  const val PLAYING_TIME: Int = 6
  const val CONTAINER_NAME: Int = 7
}

/** Valores START de `[5.3]` (`AudioControlValue.java` vía bosectl NOTES). */
object AudioControlValue {
  const val STOP: Int = 0x00
  const val PLAY: Int = 0x01
  const val PAUSE: Int = 0x02
  const val TRACK_FORWARD: Int = 0x03
  const val TRACK_BACK: Int = 0x04
}

/** Primer byte STATUS de `[5.4]` (`AudioStatusValue` en Bose Music). */
object AudioStatusValue {
  const val STOP: Int = 0x00
  const val PLAY: Int = 0x01
  const val PAUSE: Int = 0x02
  const val FAST_FORWARD: Int = 0x03
  const val REWIND: Int = 0x04
}

/** Estado de reproducción leído por GET `[5.4]`. */
data class AudioPlaybackStatus(
  val status: Int,
  /** Posición de pista en unidades del firmware (u16 BE); informativo. */
  val trackPosition: Int = 0,
) {
  val isPlaying: Boolean?
    get() =
      when (status) {
        AudioStatusValue.PLAY,
        AudioStatusValue.FAST_FORWARD,
        AudioStatusValue.REWIND -> true
        AudioStatusValue.STOP,
        AudioStatusValue.PAUSE -> false
        else -> null
      }
}

/** Pista leída por BMAP si el firmware expone metadatos (puede ser null). */
data class BmapTrackInfo(
  val title: String?,
  val artist: String?,
  /** Function ID de AudioManagement que devolvió el payload, o null. */
  val functionId: Int? = null,
)

data class AudioSettings(
  val cncLevel: Int,
  val autoCnc: Boolean,
  val spatial: Int,
  val windBlock: Boolean,
  val ancOn: Boolean,
) {
  init {
    require(cncLevel in 0..10) { "CNC level out of range" }
    require(spatial in 0..2) { "spatial mode out of range" }
  }

  fun toPayload(): ByteArray =
    byteArrayOf(
      cncLevel.toByte(),
      if (autoCnc) 1 else 0,
      spatial.toByte(),
      if (windBlock) 1 else 0,
      if (ancOn) 1 else 0,
    )

  companion object {
    fun fromPayload(payload: ByteArray): AudioSettings? {
      if (payload.size < 5) return null
      val cnc = payload[0].toInt() and 0xFF
      val spatial = payload[2].toInt() and 0xFF
      if (cnc !in 0..10 || spatial !in 0..2) return null
      return AudioSettings(
        cncLevel = cnc,
        autoCnc = payload[1].toInt() != 0,
        spatial = spatial,
        windBlock = payload[3].toInt() != 0,
        ancOn = payload[4].toInt() != 0,
      )
    }
  }
}

data class EqBands(val bass: Int, val mid: Int, val treble: Int) {
  init {
    require(listOf(bass, mid, treble).all { it in -10..10 }) { "EQ band out of range" }
  }

  companion object {
    fun fromPayload(payload: ByteArray): EqBands? {
      var bass: Int? = null
      var mid: Int? = null
      var treble: Int? = null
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
      return if (
        bass != null && mid != null && treble != null &&
          listOf(bass, mid, treble).all { it in -10..10 }
      ) {
        EqBands(bass, mid, treble)
      } else {
        null
      }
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
) {
  init {
    require(max > 0) { "volume max must be positive" }
    require(level in 0..max) { "volume level out of range" }
  }
}

data class DeviceSnapshot(
  val name: String?,
  val firmware: String?,
  val batteryPercent: Int?,
  val modeIndex: Int?,
  val modeName: String?,
  val cncLevel: Int?,
  val autoCnc: Boolean?,
  val ancOn: Boolean?,
  val windBlock: Boolean?,
  val spatial: Int?,
  val eq: EqBands? = null,
  val volume: VolumeInfo? = null,
  val multipoint: Boolean? = null,
  val shortcut: ButtonMapping? = null,
  val pairedDevices: List<PairedBtDevice>? = null,
  val activeSourceMac: String? = null,
  /** Metadatos de pista vía BMAP si el sondeo encuentra texto; null si no hay Function ID útil. */
  val track: BmapTrackInfo? = null,
  /** true/false desde GET `[5.4]`; null si aún no se ha leído. */
  val transportPlaying: Boolean? = null,
)

object ModeNames {
  val OPTIONS =
    listOf(
      0 to "Quiet",
      1 to "Aware",
      2 to "Immersion",
      3 to "Cinema",
      4 to "Home",
    )

  fun name(index: Int): String = OPTIONS.firstOrNull { it.first == index }?.second ?: "Modo $index"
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
