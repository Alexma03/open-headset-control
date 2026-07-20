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

  data class RouteTo(val mac: String) : HeadsetCommand()

  data class ConnectSource(val mac: String) : HeadsetCommand()

  data class DisconnectSource(val mac: String) : HeadsetCommand()

  data object EnterPairing : HeadsetCommand()
}
