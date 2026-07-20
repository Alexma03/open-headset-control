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
    return payload.isNotEmpty() && (payload[0].toInt() and 0x01) != 0
  }

  fun volume(): VolumeInfo {
    val payload = get(WolverineAddrs.VOLUME)
    if (payload.isEmpty()) return VolumeInfo(0, ANDROID_VOLUME_MAX, false)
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
    val nativeLevel = level.coerceIn(0, max)
    return if (max == BMAP_VOLUME_MAX) {
      VolumeInfo(bmapVolumeToAndroid(nativeLevel), ANDROID_VOLUME_MAX, muted)
    } else {
      VolumeInfo(nativeLevel, max, muted)
    }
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
      )
    val packets = BmapProtocol.parseAll(raw)
    val payload =
      packets
        .lastOrNull {
          it.fblock == fb &&
            it.func == fn &&
            !it.isError &&
            it.payload.size >= 9 &&
            it.payload.copyOfRange(0, 6).contentEquals(macBytes)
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

  fun setMode(index: Int, announce: Boolean = false) {
    val (fb, fn) = WolverineAddrs.CURRENT_MODE
    val resp =
      request(
        fb,
        fn,
        BmapProtocol.OP_START,
        byteArrayOf(index.toByte(), if (announce) 1 else 0),
        drain = true,
      )
    if (resp.isError) throw IOException("Cambio de modo fallo")
  }

  fun setAudioSettings(settings: AudioSettings) {
    val (fb, fn) = WolverineAddrs.AUDIO_SETTINGS
    val resp = request(fb, fn, BmapProtocol.OP_SETGET, settings.toPayload())
    if (resp.isError) throw IOException("No se pudo aplicar audio settings")
  }

  fun setCnc(level: Int) {
    val current = audioSettings() ?: AudioSettings(level, false, 0, false, true)
    setAudioSettings(current.copy(cncLevel = level.coerceIn(0, 10), autoCnc = false))
  }

  fun setAnc(enabled: Boolean) {
    val current = audioSettings() ?: AudioSettings(5, false, 0, false, enabled)
    setAudioSettings(current.copy(ancOn = enabled, autoCnc = false))
  }

  fun setWind(enabled: Boolean) {
    val current = audioSettings() ?: AudioSettings(5, false, 0, enabled, true)
    setAudioSettings(current.copy(windBlock = enabled, autoCnc = false))
  }

  fun setSpatial(mode: Int) {
    val current = audioSettings() ?: AudioSettings(5, false, mode, false, true)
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
    val resp = request(fb, fn, BmapProtocol.OP_SETGET, byteArrayOf(if (enabled) 0x01 else 0x00))
    if (resp.isError) throw IOException("Multipoint fallo")
  }

  fun setVolume(level: Int) {
    val info =
      runCatching { volume() }
        .getOrDefault(VolumeInfo(level, ANDROID_VOLUME_MAX, false))
    val v = level.coerceIn(0, info.max)
    val nativeValue = if (info.max == ANDROID_VOLUME_MAX) androidVolumeToBmap(v) else v
    val (fb, fn) = WolverineAddrs.VOLUME
    // Prefer SETGET with target volume byte
    val resp = request(fb, fn, BmapProtocol.OP_SETGET, byteArrayOf(nativeValue.toByte()))
    if (resp.isError) {
      // fallback SET
      val resp2 = request(fb, fn, BmapProtocol.OP_SET, byteArrayOf(nativeValue.toByte()))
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

  fun routeTo(mac: String) {
    val macBytes = macToBytes(mac) ?: throw IOException("MAC invalida")
    val (fb, fn) = WolverineAddrs.ROUTING
    val payload = byteArrayOf(0x82.toByte()) + macBytes
    val resp =
      request(
        fb,
        fn,
        BmapProtocol.OP_START,
        payload,
        drain = true,
        requireTerminal = true,
      )
    if (resp.isError) throw IOException("Routing fallo")
    val confirmedMac =
      when (resp.operator) {
        BmapProtocol.OP_RESULT -> resp.payload.takeIf { it.size >= 7 }?.copyOfRange(1, 7)
        BmapProtocol.OP_STATUS -> resp.payload.takeIf { it.size >= 8 }?.copyOfRange(2, 8)
        else -> null
      }
    if (confirmedMac == null || !confirmedMac.contentEquals(macBytes)) {
      throw IOException("El auricular no confirmo el cambio de fuente")
    }
  }

  fun connectDevice(mac: String) {
    val macBytes = macToBytes(mac) ?: throw IOException("MAC invalida")
    val (fb, fn) = WolverineAddrs.CONNECT_DEVICE
    val resp = request(fb, fn, BmapProtocol.OP_START, byteArrayOf(0) + macBytes, drain = true)
    if (resp.isError) throw IOException("Conexion de fuente fallo")
  }

  fun disconnectDevice(mac: String) {
    val macBytes = macToBytes(mac) ?: throw IOException("MAC invalida")
    val (fb, fn) = WolverineAddrs.DISCONNECT_DEVICE
    val resp = request(fb, fn, BmapProtocol.OP_START, macBytes, drain = true)
    if (resp.isError) throw IOException("Desconexion de fuente fallo")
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
    val nameStart = 9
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

  private fun bmapVolumeToAndroid(level: Int): Int =
    if (level == 0) 0 else (level - 1).coerceIn(0, ANDROID_VOLUME_MAX)

  private fun androidVolumeToBmap(level: Int): Int =
    if (level == 0) 0 else (level + 1).coerceIn(0, BMAP_VOLUME_MAX)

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
    drain: Boolean = false,
    requireTerminal: Boolean = false,
  ): BmapPacket {
    val packet = BmapProtocol.packet(fblock, func, operator, payload)
    val raw = transport.sendRecv(packet, drain = drain)
    val parsed = BmapProtocol.parseAll(raw)
    if (parsed.isEmpty()) throw IOException("Respuesta BMAP vacia/truncada")
    val matching = parsed.filter { it.fblock == fblock && it.func == func }
    if (matching.isEmpty()) throw IOException("Respuesta BMAP no correlacionada")
    val terminal = matching.lastOrNull { it.operator != BmapProtocol.OP_PROCESSING }
    if (requireTerminal && terminal == null) {
      throw IOException("Operacion BMAP sin resultado final")
    }
    return terminal ?: matching.last()
  }

  private companion object {
    const val BMAP_VOLUME_MAX = 31
    const val ANDROID_VOLUME_MAX = 30
  }
}
