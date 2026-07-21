package com.example.bosealexcontrol.shell

import com.example.bosealexcontrol.bmap.SpatialModes
import com.example.bosealexcontrol.headset.HeadsetCommand
import com.example.bosealexcontrol.headset.HeadsetSession
import com.example.bosealexcontrol.headset.HeadsetState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class DefaultHeadsetControlShell(
  private val session: HeadsetSession,
  private val scope: CoroutineScope,
) : HeadsetControlShell {
  private val _model = MutableStateFlow(ShellModel())
  override val model: StateFlow<ShellModel> = _model.asStateFlow()

  private var sheetNav = SheetChrome()
  private var modal: ModalChrome? = null
  private var sourceRefreshJob: Job? = null

  init {
    scope.launch {
      session.state.collect { state ->
        _model.value = project(state)
      }
    }
  }

  override fun dispatch(intent: ShellIntent) {
    when (intent) {
      is ShellIntent.SetVolume -> session.apply(HeadsetCommand.SetVolume(intent.level))
      is ShellIntent.SetMode -> session.apply(HeadsetCommand.SetMode(intent.index))
      is ShellIntent.SetAnc -> session.apply(HeadsetCommand.SetAnc(intent.enabled))
      is ShellIntent.SetCnc -> session.apply(HeadsetCommand.SetCnc(intent.level))
      is ShellIntent.Apply -> session.apply(intent.command)
      ShellIntent.Connect -> session.connect()
      ShellIntent.Disconnect -> session.disconnect()
      ShellIntent.Refresh -> session.refreshStatus()
      is ShellIntent.RefreshBonded ->
        session.refreshBonded(triggerAutoConnect = intent.triggerAutoConnect)
      is ShellIntent.SelectDevice -> session.selectDevice(intent.address)
      is ShellIntent.SetAutoConnect -> session.setAutoConnect(intent.enabled)
      is ShellIntent.SetBackgroundSession -> Unit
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
    _model.update { project(session.state.value) }
  }

  private fun project(state: HeadsetState): ShellModel {
    val snap = state.snapshot
    val phase =
      when {
        !state.bluetoothEnabled -> ConnectionPhase.BluetoothOff
        state.connecting -> ConnectionPhase.Connecting
        state.connected -> ConnectionPhase.Connected
        state.statusMessage.startsWith("Error") -> ConnectionPhase.Error
        else -> ConnectionPhase.Idle
      }
    val nowPlaying =
      NowPlayingProjector.project(
        activeSourceMac = snap?.activeSourceMac,
        pairedDevices = snap?.pairedDevices.orEmpty(),
        localTitle = null,
        localArtist = null,
        bmapTitle = snap?.track?.title,
        bmapArtist = snap?.track?.artist,
      )
    val tiles =
      ShellTileId.defaultTiles().map { tile ->
        when (tile.id) {
          ShellTileId.Modes ->
            tile.copy(
              badge =
                snap?.modeName
                  ?: "Personalizado".takeIf { snap != null && state.connected },
            )
          ShellTileId.Noise ->
            tile.copy(
              badge =
                when {
                  snap?.ancOn == true -> "ANC · ${snap.cncLevel ?: "-"}"
                  snap?.ancOn == false -> "Off"
                  else -> null
                },
            )
          ShellTileId.Immersive ->
            tile.copy(badge = snap?.spatial?.let { SpatialModes.name(it) })
          ShellTileId.Eq ->
            tile.copy(
              badge = snap?.eq?.let { "${it.bass} · ${it.mid} · ${it.treble}" },
            )
          ShellTileId.Source ->
            tile.copy(
              badge =
                nowPlaying?.displayLine()
                  ?: snap?.pairedDevices
                    ?.count { it.connected }
                    ?.takeIf { it > 0 }
                    ?.let { count -> "$count conectada${if (count == 1) "" else "s"}" },
            )
          ShellTileId.Shortcut -> tile.copy(badge = snap?.shortcut?.actionName)
          ShellTileId.Calibration -> tile.copy(badge = "Próximamente")
        }
      }
    return ShellModel(
      connection =
        ConnectionChrome(
          phase = phase,
          bluetoothEnabled = state.bluetoothEnabled,
          bonded = state.bonded,
          selectedAddress = state.selectedAddress,
          autoConnect = state.autoConnect,
        ),
      product =
        ProductChrome(
          name = snap?.name?.ifBlank { "Bose Headphones" } ?: "Bose Headphones",
          firmware = snap?.firmware.orEmpty(),
          batteryPercent = snap?.batteryPercent?.takeIf { it in 0..100 },
        ),
      quick =
        QuickControlsChrome(
          volumeLevel = snap?.volume?.level ?: 0,
          volumeMax = snap?.volume?.max ?: 31,
          modeIndex = snap?.modeIndex,
          modeName = snap?.modeName,
          ancOn = snap?.ancOn,
          cncLevel = snap?.cncLevel,
          spatial = snap?.spatial,
        ),
      full =
        FullControlsChrome(
          windBlock = snap?.windBlock,
          eq = snap?.eq,
          multipoint = snap?.multipoint,
          shortcut = snap?.shortcut,
          pairedDevices = snap?.pairedDevices.orEmpty(),
          activeSourceMac = snap?.activeSourceMac,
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
