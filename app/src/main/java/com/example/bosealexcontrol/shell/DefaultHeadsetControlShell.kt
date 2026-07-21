package com.example.bosealexcontrol.shell

import com.example.bosealexcontrol.bmap.ModeNames
import com.example.bosealexcontrol.bmap.SpatialModes
import com.example.bosealexcontrol.headset.HeadsetCommand
import com.example.bosealexcontrol.headset.HeadsetSession
import com.example.bosealexcontrol.headset.HeadsetState
import com.example.bosealexcontrol.headset.TransportAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ShellEnvironment(
  val backgroundSession: Boolean = true,
  val companionReady: Boolean = false,
  val localMediaAccess: Boolean = false,
  val localTitle: String? = null,
  val localArtist: String? = null,
)

/** Unica implementation que proyecta estado de sesion + entorno Android a presentacion. */
class DefaultHeadsetControlShell(
  private val session: HeadsetSession,
  private val scope: CoroutineScope,
  private val environment: StateFlow<ShellEnvironment> = MutableStateFlow(ShellEnvironment()),
  private val onBackgroundSessionChanged: (Boolean) -> Unit = {},
) : HeadsetControlShell {
  private val _model = MutableStateFlow(ShellModel())
  override val model: StateFlow<ShellModel> = _model.asStateFlow()

  private var sheetNav = SheetChrome()
  private var modal: ModalChrome? = null
  private var sourceRefreshJob: Job? = null
  private val projectionJob: Job

  init {
    projectionJob =
      scope.launch {
        combine(session.state, environment) { state, env -> project(state, env) }
          .collect { _model.value = it }
      }
  }

  override fun dispatch(intent: ShellIntent) {
    when (intent) {
      is ShellIntent.SetVolume -> session.apply(HeadsetCommand.SetVolume(intent.level))
      is ShellIntent.SetMode -> session.apply(HeadsetCommand.SetMode(intent.index))
      is ShellIntent.SetAnc -> session.apply(HeadsetCommand.SetAnc(intent.enabled))
      is ShellIntent.SetCnc -> session.apply(HeadsetCommand.SetCnc(intent.level))
      is ShellIntent.SetWind -> session.apply(HeadsetCommand.SetWind(intent.enabled))
      is ShellIntent.SetSpatial -> session.apply(HeadsetCommand.SetSpatial(intent.mode))
      is ShellIntent.SetEq -> session.apply(HeadsetCommand.SetEq(intent.bass, intent.mid, intent.treble))
      is ShellIntent.SetMultipoint -> session.apply(HeadsetCommand.SetMultipoint(intent.enabled))
      is ShellIntent.SetShortcut -> session.apply(HeadsetCommand.SetShortcut(intent.action))
      is ShellIntent.SetPairedConnection ->
        session.apply(
          if (intent.connected) HeadsetCommand.ConnectPaired(intent.address)
          else HeadsetCommand.DisconnectPaired(intent.address),
        )
      ShellIntent.EnterPairing -> session.apply(HeadsetCommand.EnterPairing)
      ShellIntent.Play -> session.apply(HeadsetCommand.Transport(TransportAction.Play))
      ShellIntent.Pause -> session.apply(HeadsetCommand.Transport(TransportAction.Pause))
      ShellIntent.Next -> session.apply(HeadsetCommand.Transport(TransportAction.Next))
      ShellIntent.Previous -> session.apply(HeadsetCommand.Transport(TransportAction.Previous))
      ShellIntent.Connect -> session.connect()
      ShellIntent.Disconnect -> session.disconnect()
      ShellIntent.Refresh -> session.refreshStatus()
      is ShellIntent.RefreshBonded ->
        session.refreshBonded(triggerAutoConnect = intent.triggerAutoConnect)
      is ShellIntent.SelectDevice -> session.selectDevice(intent.address)
      is ShellIntent.SetAutoConnect -> session.setAutoConnect(intent.enabled)
      is ShellIntent.SetBackgroundSession -> onBackgroundSessionChanged(intent.enabled)
      is ShellIntent.OpenTile -> {
        sheetNav =
          SheetChrome(
            destination = intent.id.toDestination(),
            anchor = SheetAnchor.Expanded,
          )
        republish()
        updateSourceRefresh()
      }
      is ShellIntent.SetSheetAnchor -> {
        sheetNav = sheetNav.copy(anchor = intent.anchor)
        republish()
        updateSourceRefresh()
      }
      ShellIntent.CollapseSheet -> {
        sheetNav = sheetNav.copy(anchor = SheetAnchor.Peek)
        republish()
        updateSourceRefresh()
      }
      is ShellIntent.OpenModal -> {
        modal = ModalChrome(intent.destination)
        republish()
      }
      ShellIntent.DismissModal -> {
        modal = null
        republish()
      }
    }
  }

  override fun close() {
    sourceRefreshJob?.cancel()
    projectionJob.cancel()
  }

  private fun updateSourceRefresh() {
    sourceRefreshJob?.cancel()
    if (sheetNav.destination != SheetDestination.Source || sheetNav.anchor != SheetAnchor.Expanded) {
      sourceRefreshJob = null
      return
    }
    sourceRefreshJob =
      scope.launch {
        while (true) {
          delay(SOURCE_REFRESH_INTERVAL_MS)
          if (!session.state.value.busy) session.refreshSources()
        }
      }
  }

  private fun republish() {
    _model.update { project(session.state.value, environment.value) }
  }

  private fun project(state: HeadsetState, env: ShellEnvironment): ShellModel {
    val snapshot = state.snapshot
    val sources =
      snapshot?.pairedDevices.orEmpty().map { device ->
        SourceDeviceChrome(
          address = device.mac,
          name =
            device.name.takeUnless { it.equals(device.mac, ignoreCase = true) }
              ?: "Dispositivo Bluetooth",
          connected = device.connected,
        )
      }
    val phase =
      when {
        !state.bluetoothEnabled -> ConnectionPhase.BluetoothOff
        state.connecting -> ConnectionPhase.Connecting
        state.connected -> ConnectionPhase.Connected
        state.errorMessage != null -> ConnectionPhase.Error
        else -> ConnectionPhase.Idle
      }
    val nowPlaying =
      NowPlayingProjector.project(
        activeSourceMac = snapshot?.activeSourceMac,
        pairedDevices = sources,
        localTitle = env.localTitle,
        localArtist = env.localArtist,
        bmapTitle = snapshot?.track?.title,
        bmapArtist = snapshot?.track?.artist,
      )
    val tiles =
      ShellTileId.defaultTiles().map { tile ->
        when (tile.id) {
          ShellTileId.Modes ->
            tile.copy(
              badge =
                snapshot?.modeName
                  ?: "Personalizado".takeIf { snapshot != null && state.connected },
            )
          ShellTileId.Noise ->
            tile.copy(
              badge =
                when (snapshot?.ancOn) {
                  true -> "ANC · ${snapshot.cncLevel ?: "-"}"
                  false -> "Off"
                  null -> null
                },
            )
          ShellTileId.Immersive ->
            tile.copy(badge = snapshot?.spatial?.let(SpatialModes::name))
          ShellTileId.Eq ->
            tile.copy(
              badge = snapshot?.eq?.let { "${it.bass} · ${it.mid} · ${it.treble}" },
            )
          ShellTileId.Source ->
            tile.copy(
              badge =
                nowPlaying?.displayLine()
                  ?: sources.count { it.connected }
                    .takeIf { it > 0 }
                    ?.let { count -> "$count conectada${if (count == 1) "" else "s"}" },
            )
          ShellTileId.Shortcut -> tile.copy(badge = snapshot?.shortcut?.actionName)
          ShellTileId.Calibration -> tile.copy(badge = "Próximamente")
        }
      }

    return ShellModel(
      connection =
        ConnectionChrome(
          phase = phase,
          bluetoothEnabled = state.bluetoothEnabled,
          bonded =
            state.bonded.map {
              BondedDeviceChrome(it.name, it.address, it.preferred)
            },
          selectedAddress = state.selectedAddress,
          selectedDeviceName =
            state.bonded
              .firstOrNull { it.address.equals(state.selectedAddress, ignoreCase = true) }
              ?.name,
          autoConnect = state.autoConnect,
          backgroundSession = env.backgroundSession,
          companionReady = env.companionReady,
          localMediaAccess = env.localMediaAccess,
          transportPlaying = snapshot?.transportPlaying,
        ),
      product =
        ProductChrome(
          name = snapshot?.name ?: "Bose Headphones",
          firmware = snapshot?.firmware.orEmpty(),
          batteryPercent = snapshot?.batteryPercent?.takeIf { it in 0..100 },
        ),
      quick =
        QuickControlsChrome(
          volumeLevel = snapshot?.volume?.level,
          volumeMax = snapshot?.volume?.max,
          modeIndex = snapshot?.modeIndex,
          modeName = snapshot?.modeName,
          ancOn = snapshot?.ancOn,
          cncLevel = snapshot?.cncLevel,
          spatial = snapshot?.spatial,
          modeOptions = ModeNames.OPTIONS.map { ChoiceChrome(it.first, it.second) },
          spatialOptions = SpatialModes.OPTIONS.map { ChoiceChrome(it.first, it.second) },
        ),
      full =
        FullControlsChrome(
          windBlock = snapshot?.windBlock,
          eq = snapshot?.eq?.let { EqChrome(it.bass, it.mid, it.treble) },
          multipoint = snapshot?.multipoint,
          shortcut =
            snapshot?.shortcut?.let { shortcut ->
              ShortcutChrome(
                action = shortcut.action,
                actionName = shortcut.actionName,
                options =
                  shortcut.supportedActions
                    .map { ChoiceChrome(it.first, it.second) },
              )
            },
          pairedDevices = sources,
          activeSourceMac = snapshot?.activeSourceMac,
        ),
      nowPlaying = nowPlaying,
      sheet = sheetNav,
      modal = modal,
      tiles = tiles,
      busy = state.busy,
      statusMessage = state.statusMessage,
    )
  }

  private companion object {
    const val SOURCE_REFRESH_INTERVAL_MS = 10_000L
  }
}
