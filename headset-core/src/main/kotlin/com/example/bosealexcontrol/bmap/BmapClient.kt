package com.example.bosealexcontrol.bmap

import java.io.IOException

/** Cliente BMAP de alto nivel para QC Ultra 2 (wolverine). */
class BmapClient(private val transport: ByteTransport) : AutoCloseable {

  fun connect() = transport.connect()

  override fun close() = transport.close()

  fun battery(): Int {
    val payload = get(WolverineAddrs.BATTERY)
    return if (payload.isNotEmpty()) payload[0].toInt() and 0xFF else -1
  }

  fun productName(): String {
    val payload = get(WolverineAddrs.PRODUCT_NAME)
    if (payload.isEmpty()) return ""
    val start = if (payload.size > 1) 1 else 0
    return payload.copyOfRange(start, payload.size).toString(Charsets.UTF_8).trim {
      it <= ' ' || it == '\u0000'
    }
  }

  fun firmware(): String {
    val payload = get(WolverineAddrs.FIRMWARE)
    return payload.toString(Charsets.US_ASCII).trim { it <= ' ' || it == '\u0000' }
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

  fun eq(): EqBands = EqBands.fromPayload(get(WolverineAddrs.EQ))

  fun multipointEnabled(): Boolean {
    val payload = get(WolverineAddrs.MULTIPOINT)
    return payload.isNotEmpty() && (payload[0].toInt() and 0x02) != 0
  }

  fun volume(): VolumeInfo {
    val payload = get(WolverineAddrs.VOLUME)
    if (payload.isEmpty()) return VolumeInfo(0, 31, false)
    // SimpleVolumeInfo-like: target, actual, muted...
    val level =
      when {
        payload.size >= 2 -> payload[1].toInt() and 0xFF
        else -> payload[0].toInt() and 0xFF
      }
    val muted = payload.size >= 3 && payload[2].toInt() != 0
    val max =
      when {
        payload.size >= 5 -> payload[4].toInt() and 0xFF
        else -> 31
      }.coerceAtLeast(1)
    return VolumeInfo(level.coerceIn(0, max), max, muted)
  }

  fun shortcut(): ButtonMapping? {
    val (fb, fn) = WolverineAddrs.BUTTONS
    val raw = transport.sendRecv(BmapProtocol.packet(fb, fn, BmapProtocol.OP_GET), drain = true)
    val packets = BmapProtocol.parseAll(raw)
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
      supportedActions = supported.ifEmpty { ShortcutActions.OPTIONS },
    )
  }

  fun pairedDevices(): List<PairedBtDevice> {
    val (fb, fn) = WolverineAddrs.LIST_DEVICES
    val raw =
      transport.sendRecv(
        BmapProtocol.packet(fb, fn, BmapProtocol.OP_GET),
        drain = true,
      )
    val packets = BmapProtocol.parseAll(raw)
    val macs = linkedSetOf<String>()
    for (pkt in packets) {
      if (pkt.fblock != fb || pkt.func != fn) continue
      if (pkt.isError) continue
      macs += extractMacList(pkt.payload)
    }
    return macs.map { mac ->
      runCatching { deviceInfo(mac) }.getOrNull()
        ?: PairedBtDevice(mac, mac, connected = false)
    }
  }

  /** GET DeviceManagement.Info [4.5] con MAC → nombre + flags. */
  fun deviceInfo(mac: String): PairedBtDevice? {
    val macBytes = macToBytes(mac) ?: return null
    val (fb, fn) = WolverineAddrs.DEVICE_INFO
    val raw =
      transport.sendRecv(
        BmapProtocol.packet(fb, fn, BmapProtocol.OP_GET, macBytes),
        drain = true,
      )
    val packets = BmapProtocol.parseAll(raw)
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
   * Now playing vía el mismo camino que Bose Music: START `[5.6]`, acumula STATUS
   * (`attr` + UTF-8) hasta RESULT. Null si no hay título/artista o el firmware falla.
   */
  fun probeNowPlaying(): BmapTrackInfo? = fetchNowPlaying()

  /**
   * Solicita metadatos de pista (`AudioManagementNowPlaying`).
   * Bose: `sendCommandForResponse(StartPacket, Result.class)` mientras el handler
   * acumula STATUS por atributo.
   */
  fun fetchNowPlaying(): BmapTrackInfo? {
    val (fb, fn) = WolverineAddrs.NOW_PLAYING
    val raw =
      transport.sendRecv(
        BmapProtocol.packet(fb, fn, BmapProtocol.OP_START),
        drain = true,
      )
    return parseNowPlayingExchange(BmapProtocol.parseAll(raw).filter { it.fblock == fb && it.func == fn })
  }

  /** Resumen anonimizado del intercambio START `[5.6]` (sin texto de pista). */
  fun probeNowPlayingSummary(): String {
    val (fb, fn) = WolverineAddrs.NOW_PLAYING
    val raw =
      runCatching {
          transport.sendRecv(
            BmapProtocol.packet(fb, fn, BmapProtocol.OP_START),
            drain = true,
          )
        }
        .getOrNull()
        ?: return "[$fb.$fn] START timeout/empty"
    val packets = BmapProtocol.parseAll(raw).filter { it.fblock == fb && it.func == fn }
    if (packets.isEmpty()) return "[$fb.$fn] START no matching frames"
    val ops =
      packets.joinToString(",") { p ->
        when (p.operator) {
          BmapProtocol.OP_PROCESSING -> "PROC"
          BmapProtocol.OP_STATUS -> "STATUS(len=${p.payload.size},attr=${p.payload.firstOrNull()?.toInt()?.and(0xFF)})"
          BmapProtocol.OP_RESULT -> "RESULT"
          BmapProtocol.OP_ERROR ->
            "ERROR(code=${p.payload.firstOrNull()?.toInt()?.and(0xFF)})"
          else -> "op=${p.operator}"
        }
      }
    val track = parseNowPlayingExchange(packets)
    val titleLen = track?.title?.length ?: 0
    val artistLen = track?.artist?.length ?: 0
    return "[$fb.$fn] frames=${packets.size} $ops titleChars=$titleLen artistChars=$artistLen"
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
    val current = known ?: audioSettings() ?: AudioSettings(level, false, 0, false, true)
    setAudioSettings(current.copy(cncLevel = level.coerceIn(0, 10), autoCnc = false))
  }

  fun setAnc(enabled: Boolean, known: AudioSettings? = null) {
    val current = known ?: audioSettings() ?: AudioSettings(5, false, 0, false, enabled)
    setAudioSettings(current.copy(ancOn = enabled, autoCnc = false))
  }

  fun setWind(enabled: Boolean, known: AudioSettings? = null) {
    val current = known ?: audioSettings() ?: AudioSettings(5, false, 0, enabled, true)
    setAudioSettings(current.copy(windBlock = enabled, autoCnc = false))
  }

  fun setSpatial(mode: Int, known: AudioSettings? = null) {
    val current = known ?: audioSettings() ?: AudioSettings(5, false, mode, false, true)
    setAudioSettings(current.copy(spatial = mode.coerceIn(0, 2), autoCnc = false))
  }

  fun setEq(bass: Int, mid: Int, treble: Int) {
    val (fb, fn) = WolverineAddrs.EQ
    listOf(bass to 0, mid to 1, treble to 2).forEach { (value, band) ->
      val v = value.coerceIn(-10, 10)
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
    val info = known ?: runCatching { volume() }.getOrDefault(VolumeInfo(level, 31, false))
    val v = level.coerceIn(0, info.max)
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
    val resp = request(fb, fn, BmapProtocol.OP_START, payload, drain = true)
    if (resp.isError) throw IOException("Connect dispositivo fallo")
  }

  fun disconnectPairedDevice(mac: String) {
    val macBytes = macToBytes(mac) ?: throw IOException("MAC invalida")
    val (fb, fn) = WolverineAddrs.DISCONNECT_DEVICE
    // DeviceManagement.Disconnect START: payload = MAC (6 bytes)
    val resp = request(fb, fn, BmapProtocol.OP_START, macBytes, drain = true)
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
        drain = true,
        requireTerminal = true,
      )
    if (resp.isError) throw IOException("Pairing mode fallo")
  }

  fun snapshot(): DeviceSnapshot {
    val modeIdx = runCatching { currentModeIndex() }.getOrNull()
    val settings = runCatching { audioSettings() }.getOrNull()
    val eq = runCatching { eq() }.getOrNull()
    val vol = runCatching { volume() }.getOrNull()
    val shortcut = runCatching { shortcut() }.getOrNull()
    val multipoint = runCatching { multipointEnabled() }.getOrNull()
    val paired = runCatching { pairedDevices() }.getOrDefault(emptyList())
    val sourceMac = runCatching { activeSourceMac() }.getOrNull()
    return DeviceSnapshot(
      name = runCatching { productName() }.getOrDefault(""),
      firmware = runCatching { firmware() }.getOrDefault(""),
      batteryPercent = runCatching { battery() }.getOrDefault(-1),
      modeIndex = modeIdx,
      modeName = modeIdx?.let { ModeNames.name(it) },
      cncLevel = settings?.cncLevel,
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
      throw IOException("GET [${addr.first}.${addr.second}] error=$code")
    }
    return resp.payload
  }

  private fun request(
    fblock: Int,
    func: Int,
    operator: Int,
    payload: ByteArray = ByteArray(0),
    deviceId: Int = 0,
    portNum: Int = 0,
    drain: Boolean = false,
    requireTerminal: Boolean = false,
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
    val raw = transport.sendRecv(packet, drain = drain)
    val parsed = BmapProtocol.parseAll(raw)
    if (parsed.isEmpty()) throw IOException("Respuesta BMAP vacia/truncada")
    val matching = parsed.filter { it.fblock == fblock && it.func == func }
    if (matching.isEmpty()) throw IOException("Respuesta BMAP no correlacionada")
    // Prefer RESULT/STATUS/ERROR over PROCESSING when several frames arrive.
    val terminal = matching.lastOrNull { it.operator != BmapProtocol.OP_PROCESSING }
    if (requireTerminal && terminal == null) {
      throw IOException("Operacion BMAP sin resultado final")
    }
    return terminal ?: matching.last()
  }
}
