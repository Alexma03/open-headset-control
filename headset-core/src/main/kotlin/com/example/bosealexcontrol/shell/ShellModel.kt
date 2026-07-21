package com.example.bosealexcontrol.shell

import kotlinx.coroutines.flow.StateFlow

/** Presentación phone (proyección futura Wear/tray). No es dominio BMAP. */
data class ShellModel(
  val connection: ConnectionChrome = ConnectionChrome(),
  val product: ProductChrome = ProductChrome(),
  val quick: QuickControlsChrome = QuickControlsChrome(),
  val full: FullControlsChrome = FullControlsChrome(),
  val nowPlaying: NowPlayingChrome? = null,
  val sheet: SheetChrome = SheetChrome(),
  val modal: ModalChrome? = null,
  val tiles: List<ShellTile> = ShellTileId.defaultTiles(),
  val busy: Boolean = false,
  val statusMessage: String = "",
)

data class ConnectionChrome(
  val phase: ConnectionPhase = ConnectionPhase.Idle,
  val bluetoothEnabled: Boolean = false,
  val bonded: List<BondedDeviceChrome> = emptyList(),
  val selectedAddress: String? = null,
  val selectedDeviceName: String? = null,
  val autoConnect: Boolean = true,
  /** Mantener BMAP en FGS con card de controles en segundo plano. */
  val backgroundSession: Boolean = true,
  /** Asociación Companion lista para presence (API 31+). */
  val companionReady: Boolean = false,
  /** Notification Listener concedido para leer MediaSession local. */
  val localMediaAccess: Boolean = false,
  /** true si GET `[5.4]` / último comando indica reproducción activa. */
  val transportPlaying: Boolean? = null,
)

data class BondedDeviceChrome(
  val name: String,
  val address: String,
  val preferred: Boolean = false,
)

enum class ConnectionPhase {
  BluetoothOff,
  Idle,
  Connecting,
  Connected,
  Error,
}

data class ProductChrome(
  val name: String = "Bose Headphones",
  val firmware: String = "",
  /** Clave de asset de hero (Compose resuelve el drawable). */
  val heroImageKey: String = "headphones_hero",
  val batteryPercent: Int? = null,
)

data class QuickControlsChrome(
  val volumeLevel: Int? = null,
  val volumeMax: Int? = null,
  val modeIndex: Int? = null,
  val modeName: String? = null,
  val ancOn: Boolean? = null,
  val cncLevel: Int? = null,
  val spatial: Int? = null,
  val modeOptions: List<ChoiceChrome> = emptyList(),
  val spatialOptions: List<ChoiceChrome> = emptyList(),
)

data class FullControlsChrome(
  val windBlock: Boolean? = null,
  val eq: EqChrome? = null,
  val multipoint: Boolean? = null,
  val shortcut: ShortcutChrome? = null,
  val pairedDevices: List<SourceDeviceChrome> = emptyList(),
  val activeSourceMac: String? = null,
)

data class ChoiceChrome(val id: Int, val label: String)

data class EqChrome(val bass: Int, val mid: Int, val treble: Int)

data class ShortcutChrome(
  val action: Int,
  val actionName: String,
  val options: List<ChoiceChrome>,
)

data class SourceDeviceChrome(
  val address: String,
  val name: String,
  val connected: Boolean,
)

data class SheetChrome(
  val destination: SheetDestination = SheetDestination.None,
  val anchor: SheetAnchor = SheetAnchor.Peek,
)

enum class SheetAnchor {
  Peek,
  Expanded,
}

sealed class SheetDestination {
  data object None : SheetDestination()

  data object Modes : SheetDestination()

  data object NoiseControl : SheetDestination()

  data object Immersive : SheetDestination()

  data object Equalizer : SheetDestination()

  data object Source : SheetDestination()

  data object Shortcut : SheetDestination()

  data object Calibration : SheetDestination()
}

sealed class ModalDestination {
  data object Pairing : ModalDestination()

  data class DevicePicker(val devices: List<BondedDeviceChrome>) : ModalDestination()
}

data class ModalChrome(val destination: ModalDestination)

enum class ShellTileId {
  Modes,
  Noise,
  Immersive,
  Eq,
  Source,
  Shortcut,
  Calibration,
  ;

  companion object {
    fun defaultTiles(): List<ShellTile> =
      entries.map { id ->
        ShellTile(
          id = id,
          badge = if (id == Calibration) "stub" else null,
        )
      }
  }
}

data class ShellTile(
  val id: ShellTileId,
  val enabled: Boolean = true,
  val badge: String? = null,
)

sealed class ShellIntent {
  data class SetVolume(val level: Int) : ShellIntent()

  data class SetMode(val index: Int) : ShellIntent()

  data class SetAnc(val enabled: Boolean) : ShellIntent()

  data class SetCnc(val level: Int) : ShellIntent()

  data class OpenTile(val id: ShellTileId) : ShellIntent()

  data class SetSheetAnchor(val anchor: SheetAnchor) : ShellIntent()

  data object CollapseSheet : ShellIntent()

  data class OpenModal(val destination: ModalDestination) : ShellIntent()

  data object DismissModal : ShellIntent()

  data class SetWind(val enabled: Boolean) : ShellIntent()

  data class SetSpatial(val mode: Int) : ShellIntent()

  data class SetEq(val bass: Int, val mid: Int, val treble: Int) : ShellIntent()

  data class SetMultipoint(val enabled: Boolean) : ShellIntent()

  data class SetShortcut(val action: Int) : ShellIntent()

  data class SetPairedConnection(val address: String, val connected: Boolean) : ShellIntent()

  data object EnterPairing : ShellIntent()

  data object Play : ShellIntent()

  data object Pause : ShellIntent()

  data object Next : ShellIntent()

  data object Previous : ShellIntent()

  data object Connect : ShellIntent()

  data object Disconnect : ShellIntent()

  data object Refresh : ShellIntent()

  data class RefreshBonded(val triggerAutoConnect: Boolean = false) : ShellIntent()

  data class SelectDevice(val address: String) : ShellIntent()

  data class SetAutoConnect(val enabled: Boolean) : ShellIntent()

  data class SetBackgroundSession(val enabled: Boolean) : ShellIntent()
}

fun ShellTileId.toDestination(): SheetDestination =
  when (this) {
    ShellTileId.Modes -> SheetDestination.Modes
    ShellTileId.Noise -> SheetDestination.NoiseControl
    ShellTileId.Immersive -> SheetDestination.Immersive
    ShellTileId.Eq -> SheetDestination.Equalizer
    ShellTileId.Source -> SheetDestination.Source
    ShellTileId.Shortcut -> SheetDestination.Shortcut
    ShellTileId.Calibration -> SheetDestination.Calibration
  }

interface HeadsetControlShell : AutoCloseable {
  val model: StateFlow<ShellModel>

  fun dispatch(intent: ShellIntent)
}
