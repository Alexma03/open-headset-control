package com.example.bosealexcontrol.bmap

import java.io.IOException

class BmapOperationException(
  val fblock: Int,
  val function: Int,
  val errorCode: Int?,
) : IOException("BMAP [$fblock.$function] error=$errorCode")

/** Cliente BMAP de alto nivel para QC Ultra 2 (wolverine). */
class BmapClient(private val transport: ByteTransport) : AutoCloseable {
  private val exchange = BmapExchange(transport)

  fun connect() = transport.connect()

  override fun close() = transport.close()

  fun battery(): Int? {
    val payload = get(WolverineAddrs.BATTERY)
    return payload.firstOrNull()?.toInt()?.and(0xFF)?.takeIf { it in 0..100 }
  }

  fun productName(): String? {
    val payload = get(WolverineAddrs.PRODUCT_NAME)
    if (payload.isEmpty()) return null
    val start = if (payload.size > 1) 1 else 0
    return payload
      .copyOfRange(start, payload.size)
      .toString(Charsets.UTF_8)
      .trim { it <= ' ' || it == '\u0000' }
      .takeIf { it.isNotBlank() }
  }

  fun firmware(): String? {
    val payload = get(WolverineAddrs.FIRMWARE)
    return payload
      .toString(Charsets.US_ASCII)
      .trim { it <= ' ' || it == '\u0000' }
      .takeIf { it.isNotBlank() }
  }

  fun currentModeIndex(): Int? {
    val payload = get(WolverineAddrs.CURRENT_MODE)
    val idx = payload.firstOrNull()?.toInt()?.and(0xFF) ?: return null
    // 0xFF / valores altos = sin modo valido / placeholder
    return idx.takeIf { it in 0..31 }
  }

  fun audioSettings(): AudioSettings? {
    val payload = get(WolverineAddrs.AUDIO_SETTINGS)
    return AudioSettings.fromPayload(payload)
  }

  fun eq(): EqBands? = EqBands.fromPayload(get(WolverineAddrs.EQ))

  fun multipointEnabled(): Boolean? {
    val payload = get(WolverineAddrs.MULTIPOINT)
    return payload.firstOrNull()?.let { (it.toInt() and 0x02) != 0 }
  }

  fun volume(): VolumeInfo? {
    val payload = get(WolverineAddrs.VOLUME)
    if (payload.size < 5) return null
    // SimpleVolumeInfo-like: target, actual, muted...
    val level =
      when {
        payload.size >= 2 -> payload[1].toInt() and 0xFF
        else -> payload[0].toInt() and 0xFF
      }
    val muted = payload.size >= 3 && payload[2].toInt() != 0
    val max = payload[4].toInt() and 0xFF
    if (max <= 0 || level !in 0..max) return null
    return VolumeInfo(level, max, muted)
  }

  fun shortcut(): ButtonMapping? {
    val (fb, fn) = WolverineAddrs.BUTTONS
    val packets =
      exchange.transact(
        request = BmapProtocol.packet(fb, fn, BmapProtocol.OP_GET),
        fblock = fb,
        function = fn,
        completion = BmapExchange.Completion.UntilQuiet,
      )
    val candidates =
      packets
        .filter { it.fblock == fb && it.func == fn && it.payload.size >= 3 }
        .map { it.payload }
    val chosen =
      candidates.firstOrNull { (it[0].toInt() and 0xFF) == 0x80 }
        ?: candidates.firstOrNull()
        ?: return null
    val action = chosen[2].toInt() and 0xFF
    val supported = parseSupportedActions(chosen)
    return ButtonMapping(
      buttonId = chosen[0].toInt() and 0xFF,
      event = chosen[1].toInt() and 0xFF,
      action = action,
      actionName = ShortcutActions.name(action),
      supportedActions = supported,
    )
  }

  fun pairedDevices(): List<PairedBtDevice> {
    val (fb, fn) = WolverineAddrs.LIST_DEVICES
    val packets =
      exchange.transact(
        request = BmapProtocol.packet(fb, fn, BmapProtocol.OP_GET),
        fblock = fb,
        function = fn,
        completion = BmapExchange.Completion.UntilQuiet,
      )
    val macs = linkedSetOf<String>()
    for (pkt in packets) {
      if (pkt.fblock != fb || pkt.func != fn) continue
      if (pkt.isError) continue
      macs += extractMacList(pkt.payload)
    }
    return macs.map { mac ->
      try {
        deviceInfo(mac)
      } catch (_: BmapOperationException) {
        null
      } ?: PairedBtDevice(mac, mac, connected = false)
    }
  }

  /** GET DeviceManagement.Info [4.5] con MAC → nombre + flags. */
  fun deviceInfo(mac: String): PairedBtDevice? {
    val macBytes = macToBytes(mac) ?: return null
    val (fb, fn) = WolverineAddrs.DEVICE_INFO
    val packets =
      exchange.transact(
        request = BmapProtocol.packet(fb, fn, BmapProtocol.OP_GET, macBytes),
        fblock = fb,
        function = fn,
        completion = BmapExchange.Completion.UntilQuiet,
      )
    val payload =
      packets
        .firstOrNull {
          it.fblock == fb && it.func == fn && !it.isError && it.payload.size >= 9
        }
        ?.payload
        ?: return null
    return parseDeviceInfoPayload(payload)
  }

  fun activeSourceMac(): String? {
    val payload = get(WolverineAddrs.SOURCE)
    if (payload.size < 3) return null
    // [sup_hi, sup_lo, active_type, mac...]
    if ((payload[2].toInt() and 0xFF) != 1) return null
    if (payload.size < 9) return null
    return formatMac(payload.copyOfRange(3, 9))
  }

  /**
   * Envía un control de transporte a la fuente activa (los cascos lo reenvían por AVRCP).
   * Payload: un byte `AudioControlValue` con operador START.
   */
  fun sendTransportControl(value: Int) {
    val (fb, fn) = WolverineAddrs.AUDIO_CONTROL
    val payload = byteArrayOf((value and 0xFF).toByte())
    val resp = request(fb, fn, BmapProtocol.OP_START, payload)
    if (resp.isError) {
      val code = resp.payload.firstOrNull()?.toInt()?.and(0xFF)
      // Algunos firmwares aceptan SETGET donde START está gated.
      if (code == 5) {
        val resp2 = request(fb, fn, BmapProtocol.OP_SETGET, payload)
        if (!resp2.isError) return
      }
      throw IOException("AudioControl [$value] error=$code")
    }
  }

  /**
   * Estado de reproducción (`AudioManagementStatus` GET `[5.4]`).
   * Payload: `[status:u8][positionHi][positionLo]` (BE), como Bose Music.
   */
  fun fetchAudioStatus(): AudioPlaybackStatus? {
    val payload = get(WolverineAddrs.AUDIO_STATUS)
    if (payload.isEmpty()) return null
    if (payload.size < 3) throw IOException("Audio status truncado: ${payload.size} bytes")
    val status = payload[0].toInt() and 0xFF
    val position = ((payload[1].toInt() and 0xFF) shl 8) or (payload[2].toInt() and 0xFF)
    return AudioPlaybackStatus(status = status, trackPosition = position)
  }

  /**
   * Now playing vía el mismo camino que Bose Music: START `[5.6]`, acumula STATUS
   * (`attr` + UTF-8) hasta RESULT. Null si no hay título/artista o el firmware falla.
   */
  /** Solicita y acumula metadatos de pista (`AudioManagementNowPlaying`). */
  fun fetchNowPlaying(): BmapTrackInfo? {
    val (fb, fn) = WolverineAddrs.NOW_PLAYING
    val packets =
      exchange.transact(
        request = BmapProtocol.packet(fb, fn, BmapProtocol.OP_START),
        fblock = fb,
        function = fn,
        completion = BmapExchange.Completion.UntilResult,
      )
    return parseNowPlayingExchange(packets)
  }

  internal fun parseNowPlayingExchange(packets: List<BmapPacket>): BmapTrackInfo? {
    val fields = LinkedHashMap<Int, String>()
    var sawError = false
    for (packet in packets) {
      when (packet.operator) {
        BmapProtocol.OP_PROCESSING -> fields.clear()
        BmapProtocol.OP_STATUS -> {
          val parsed = parseNowPlayingStatusPayload(packet.payload) ?: continue
          fields[parsed.first] = parsed.second
        }
        BmapProtocol.OP_ERROR -> {
          sawError = true
          break
        }
      }
    }
    if (sawError) return null
    val title = fields[NowPlayingAttribute.SONG_TITLE]?.takeIf { it.isNotBlank() }
    val artist = fields[NowPlayingAttribute.ARTIST]?.takeIf { it.isNotBlank() }
    if (title == null && artist == null) return null
    return BmapTrackInfo(
      title = title,
      artist = artist,
      functionId = WolverineAddrs.NOW_PLAYING.second,
    )
  }

  /** Payload STATUS: `[attr:u8][metadata UTF-8…]` (APK `AudioManagementNowPlayingStatusResponse`). */
  private fun parseNowPlayingStatusPayload(payload: ByteArray): Pair<Int, String>? {
    if (payload.isEmpty()) return null
    val attr = payload[0].toInt() and 0xFF
    if (payload.size == 1) return attr to ""
    val text =
      payload
        .copyOfRange(1, payload.size)
        .toString(Charsets.UTF_8)
        .trim { it <= ' ' || it == '\u0000' }
    return attr to text
  }

  fun setMode(index: Int, announce: Boolean = false) {
    require(index in 0..31) { "mode index out of range" }
    val (fb, fn) = WolverineAddrs.CURRENT_MODE
    val resp =
      request(fb, fn, BmapProtocol.OP_START, byteArrayOf(index.toByte(), if (announce) 1 else 0))
    if (resp.isError) throw IOException("Cambio de modo fallo")
  }

  fun setAudioSettings(settings: AudioSettings) {
    val (fb, fn) = WolverineAddrs.AUDIO_SETTINGS
    val resp = request(fb, fn, BmapProtocol.OP_SETGET, settings.toPayload())
    if (resp.isError) throw IOException("No se pudo aplicar audio settings")
  }

  fun setCnc(level: Int, known: AudioSettings? = null) {
    require(level in 0..10) { "CNC level out of range" }
    val current = requireAudioSettings(known)
    setAudioSettings(current.copy(cncLevel = level, autoCnc = false))
  }

  fun setAnc(enabled: Boolean, known: AudioSettings? = null) {
    val current = requireAudioSettings(known)
    setAudioSettings(current.copy(ancOn = enabled))
  }

  fun setWind(enabled: Boolean, known: AudioSettings? = null) {
    val current = requireAudioSettings(known)
    setAudioSettings(current.copy(windBlock = enabled))
  }

  fun setSpatial(mode: Int, known: AudioSettings? = null) {
    require(mode in 0..2) { "spatial mode out of range" }
    val current = requireAudioSettings(known)
    setAudioSettings(current.copy(spatial = mode))
  }

  fun setEq(bass: Int, mid: Int, treble: Int) {
    require(listOf(bass, mid, treble).all { it in -10..10 }) { "EQ band out of range" }
    val (fb, fn) = WolverineAddrs.EQ
    listOf(bass to 0, mid to 1, treble to 2).forEach { (value, band) ->
      val v = value
      val resp =
        request(fb, fn, BmapProtocol.OP_SETGET, byteArrayOf((v and 0xFF).toByte(), band.toByte()))
      if (resp.isError) throw IOException("EQ banda $band fallo")
    }
  }

  fun setMultipoint(enabled: Boolean) {
    val (fb, fn) = WolverineAddrs.MULTIPOINT
    val resp = request(fb, fn, BmapProtocol.OP_SETGET, byteArrayOf(if (enabled) 1 else 0))
    if (resp.isError) throw IOException("Multipoint fallo")
  }

  fun setVolume(level: Int, known: VolumeInfo? = null) {
    val info = known ?: volume() ?: throw IOException("Volumen actual no disponible")
    require(level in 0..info.max) { "volume level out of range" }
    val v = level
    val (fb, fn) = WolverineAddrs.VOLUME
    // Prefer SETGET with target volume byte
    val resp = request(fb, fn, BmapProtocol.OP_SETGET, byteArrayOf(v.toByte()))
    if (resp.isError) {
      // fallback SET
      val resp2 = request(fb, fn, BmapProtocol.OP_SET, byteArrayOf(v.toByte()))
      if (resp2.isError) throw IOException("Volumen fallo")
    }
  }

  fun setShortcut(action: Int, event: Int = 9) {
    require(action in 0..255 && event in 0..255) { "shortcut value out of range" }
    // Shortcut button 0x80, default long_press (9)
    val (fb, fn) = WolverineAddrs.BUTTONS
    val resp =
      request(
        fb,
        fn,
        BmapProtocol.OP_SETGET,
        byteArrayOf(0x80.toByte(), event.toByte(), action.toByte()),
      )
    if (resp.isError) throw IOException("Shortcut fallo")
  }

  fun connectPairedDevice(mac: String) {
    val macBytes = macToBytes(mac) ?: throw IOException("MAC invalida")
    val (fb, fn) = WolverineAddrs.CONNECT_DEVICE
    // DeviceManagement.Connect START: [0x00, MAC…]
    val payload = byteArrayOf(0x00) + macBytes
    val resp =
      request(
        fb,
        fn,
        BmapProtocol.OP_START,
        payload,
        completion = BmapExchange.Completion.UntilQuiet,
      )
    if (resp.isError) throw IOException("Connect dispositivo fallo")
  }

  fun disconnectPairedDevice(mac: String) {
    val macBytes = macToBytes(mac) ?: throw IOException("MAC invalida")
    val (fb, fn) = WolverineAddrs.DISCONNECT_DEVICE
    // DeviceManagement.Disconnect START: payload = MAC (6 bytes)
    val resp =
      request(
        fb,
        fn,
        BmapProtocol.OP_START,
        macBytes,
        completion = BmapExchange.Completion.UntilQuiet,
      )
    if (resp.isError) throw IOException("Disconnect dispositivo fallo")
  }

  fun enterPairing() {
    val (fb, fn) = WolverineAddrs.PAIRING
    val resp =
      request(
        fb,
        fn,
        BmapProtocol.OP_START,
        byteArrayOf(0x01),
        completion = BmapExchange.Completion.UntilResult,
      )
    if (resp.isError) throw IOException("Pairing mode fallo")
  }

  fun snapshot(): DeviceSnapshot {
    val modeIdx = optionalCapability { currentModeIndex() }
    val settings = optionalCapability { audioSettings() }
    val eq = optionalCapability { eq() }
    val vol = optionalCapability { volume() }
    val shortcut = optionalCapability { shortcut() }
    val multipoint = optionalCapability { multipointEnabled() }
    val paired = optionalCapability { pairedDevices() }
    val sourceMac = optionalCapability { activeSourceMac() }
    val playback = optionalCapability { fetchAudioStatus() }
    return DeviceSnapshot(
      name = optionalCapability { productName() },
      firmware = optionalCapability { firmware() },
      batteryPercent = optionalCapability { battery() },
      modeIndex = modeIdx,
      modeName = modeIdx?.let { ModeNames.name(it) },
      cncLevel = settings?.cncLevel,
      autoCnc = settings?.autoCnc,
      ancOn = settings?.ancOn,
      windBlock = settings?.windBlock,
      spatial = settings?.spatial,
      eq = eq,
      volume = vol,
      multipoint = multipoint,
      shortcut = shortcut,
      pairedDevices = paired,
      activeSourceMac = sourceMac,
      track = null,
      transportPlaying = playback?.isPlaying,
    )
  }

  private fun parseSupportedActions(payload: ByteArray): List<Pair<Int, String>> {
    if (payload.size < 7) return emptyList()
    val out = ArrayList<Pair<Int, String>>()
    val maskBytes = payload.copyOfRange(3, minOf(7, payload.size))
    maskBytes.forEachIndexed { byteIdx, b ->
      val value = b.toInt() and 0xFF
      for (bit in 0 until 8) {
        val modeId = byteIdx * 8 + bit
        if (value and (1 shl bit) != 0 && modeId > 0) {
          out += modeId to ShortcutActions.name(modeId)
        }
      }
    }
    return out
  }

  /**
   * ListDevices STATUS (app Bose): byte[0] = header/count, luego N×6 bytes MAC.
   * Si el payload es exactamente 6 bytes, se trata como un solo MAC.
   */
  private fun extractMacList(payload: ByteArray): List<String> {
    if (payload.isEmpty() || payload.size == 1) return emptyList()
    val body =
      when {
        payload.size % 6 == 0 -> payload
        payload.size >= 7 -> payload.copyOfRange(1, payload.size)
        else -> return emptyList()
      }
    if (body.size % 6 != 0) return emptyList()
    val out = ArrayList<String>()
    var i = 0
    while (i + 6 <= body.size) {
      val chunk = body.copyOfRange(i, i + 6)
      if (!chunk.all { it == 0.toByte() }) out += formatMac(chunk)
      i += 6
    }
    return out
  }

  /** Info [4.5] STATUS: MAC(6) + flags + class/product + nombre UTF-8. */
  private fun parseDeviceInfoPayload(payload: ByteArray): PairedBtDevice? {
    if (payload.size < 9) return null
    val mac = formatMac(payload.copyOfRange(0, 6))
    val flags = payload[6].toInt() and 0xFF
    val connected = flags and 0x01 != 0
    val isBose = (flags shr 2) and 0x01 != 0
    val nameStart = if (isBose) 10 else 9
    val name =
      if (payload.size > nameStart) {
        payload
          .copyOfRange(nameStart, payload.size)
          .toString(Charsets.UTF_8)
          .trim { it <= ' ' || it == '\u0000' }
          .take(40)
          .ifBlank { mac }
      } else {
        mac
      }
    return PairedBtDevice(mac, name, connected)
  }

  private fun formatMac(bytes: ByteArray): String =
    bytes.joinToString(":") { b -> "%02X".format(b.toInt() and 0xFF) }

  private fun macToBytes(mac: String): ByteArray? {
    val parts = mac.split(":")
    if (parts.size != 6) return null
    return try {
      parts.map { it.toInt(16).toByte() }.toByteArray()
    } catch (_: Exception) {
      null
    }
  }

  private fun get(addr: Pair<Int, Int>): ByteArray {
    val resp = request(addr.first, addr.second, BmapProtocol.OP_GET)
    if (resp.isError) {
      val code = resp.payload.firstOrNull()?.toInt()?.and(0xFF)
      throw BmapOperationException(addr.first, addr.second, code)
    }
    return resp.payload
  }

  private inline fun <T> optionalCapability(block: () -> T): T? =
    try {
      block()
    } catch (_: BmapOperationException) {
      null
    }

  private fun requireAudioSettings(known: AudioSettings?): AudioSettings =
    known ?: audioSettings() ?: throw IOException("Audio settings actuales no disponibles")

  private fun request(
    fblock: Int,
    func: Int,
    operator: Int,
    payload: ByteArray = ByteArray(0),
    deviceId: Int = 0,
    portNum: Int = 0,
    completion: BmapExchange.Completion = BmapExchange.Completion.FirstResponse,
  ): BmapPacket {
    val packet =
      BmapProtocol.packet(
        fblock = fblock,
        func = func,
        operator = operator,
        payload = payload,
        deviceId = deviceId,
        portNum = portNum,
      )
    val matching =
      exchange.transact(
        request = packet,
        fblock = fblock,
        function = func,
        completion = completion,
      )
    if (matching.isEmpty()) throw IOException("Respuesta BMAP no correlacionada")
    // Un ERROR invalida el intercambio aunque el firmware emita despues otro frame correlacionado.
    matching.lastOrNull { it.isError }?.let { return it }
    // Prefer RESULT/STATUS over PROCESSING when several frames arrive.
    val terminal = matching.lastOrNull { it.operator != BmapProtocol.OP_PROCESSING }
    if (completion == BmapExchange.Completion.UntilResult && terminal == null) {
      throw IOException("Operacion BMAP sin resultado final")
    }
    return terminal ?: matching.last()
  }
}
