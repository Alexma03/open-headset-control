package com.example.bosealexcontrol.headset

/** Comandos de dominio hacia el casco (QuickControls + extendidos). */
sealed class HeadsetCommand {
  // QuickControls — Wear / bandeja Windows
  data class SetMode(val index: Int) : HeadsetCommand()

  data class SetCnc(val level: Int) : HeadsetCommand()

  data class SetAnc(val enabled: Boolean) : HeadsetCommand()

  data class SetVolume(val level: Int) : HeadsetCommand()

  // FullControls — teléfono
  data class SetWind(val enabled: Boolean) : HeadsetCommand()

  data class SetSpatial(val mode: Int) : HeadsetCommand()

  data class SetEq(val bass: Int, val mid: Int, val treble: Int) : HeadsetCommand()

  data class SetMultipoint(val enabled: Boolean) : HeadsetCommand()

  data class SetShortcut(val action: Int) : HeadsetCommand()

  /** Conecta un dispositivo bonded ya conocido vía DeviceManagement.Connect. */
  data class ConnectPaired(val mac: String) : HeadsetCommand()

  /** Desconecta un dispositivo bonded vía DeviceManagement.Disconnect. */
  data class DisconnectPaired(val mac: String) : HeadsetCommand()

  data object EnterPairing : HeadsetCommand()

  /** Controles de transporte AVRCP vía AudioManagement `[5.3]` (fuente activa multipunto). */
  data class Transport(val action: TransportAction) : HeadsetCommand()
}

enum class TransportAction {
  Play,
  Pause,
  Next,
  Previous,
}
