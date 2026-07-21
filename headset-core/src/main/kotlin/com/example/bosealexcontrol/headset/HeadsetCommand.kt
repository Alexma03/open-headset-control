package com.example.bosealexcontrol.headset

/** Comandos de dominio hacia el casco (QuickControls + extendidos). */
sealed class HeadsetCommand {
  // QuickControls — Wear / bandeja Windows
  data class SetMode(val index: Int) : HeadsetCommand() {
    init { require(index in 0..31) { "mode index out of range" } }
  }

  data class SetCnc(val level: Int) : HeadsetCommand() {
    init { require(level in 0..10) { "CNC level out of range" } }
  }

  data class SetAnc(val enabled: Boolean) : HeadsetCommand()

  data class SetVolume(val level: Int) : HeadsetCommand() {
    init { require(level >= 0) { "volume must be non-negative" } }
  }

  // FullControls — teléfono
  data class SetWind(val enabled: Boolean) : HeadsetCommand()

  data class SetSpatial(val mode: Int) : HeadsetCommand() {
    init { require(mode in 0..2) { "spatial mode out of range" } }
  }

  data class SetEq(val bass: Int, val mid: Int, val treble: Int) : HeadsetCommand() {
    init {
      require(listOf(bass, mid, treble).all { it in -10..10 }) { "EQ band out of range" }
    }
  }

  data class SetMultipoint(val enabled: Boolean) : HeadsetCommand()

  data class SetShortcut(val action: Int) : HeadsetCommand() {
    init { require(action in 0..255) { "shortcut action out of range" } }
  }

  /** Conecta un dispositivo bonded ya conocido vía DeviceManagement.Connect. */
  data class ConnectPaired(val mac: String) : HeadsetCommand() {
    init { require(MAC_PATTERN.matches(mac)) { "invalid device address" } }
  }

  /** Desconecta un dispositivo bonded vía DeviceManagement.Disconnect. */
  data class DisconnectPaired(val mac: String) : HeadsetCommand() {
    init { require(MAC_PATTERN.matches(mac)) { "invalid device address" } }
  }

  data object EnterPairing : HeadsetCommand()

  /** Controles de transporte AVRCP vía AudioManagement `[5.3]` (fuente activa multipunto). */
  data class Transport(val action: TransportAction) : HeadsetCommand()

  private companion object {
    val MAC_PATTERN = Regex("^(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")
  }
}

enum class TransportAction {
  Play,
  Pause,
  Next,
  Previous,
}
