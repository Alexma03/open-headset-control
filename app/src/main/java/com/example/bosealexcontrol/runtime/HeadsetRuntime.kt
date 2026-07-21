package com.example.bosealexcontrol.runtime

import android.app.Application
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.bosealexcontrol.HeadsetApplication
import com.example.bosealexcontrol.bmap.ModeNames
import com.example.bosealexcontrol.bluetooth.AndroidDeviceDirectory
import com.example.bosealexcontrol.bluetooth.CompanionPresence
import com.example.bosealexcontrol.data.AndroidSessionSettings
import com.example.bosealexcontrol.data.DevicePreferences
import com.example.bosealexcontrol.headset.HeadsetCommand
import com.example.bosealexcontrol.headset.HeadsetSession
import com.example.bosealexcontrol.headset.TransportAction
import com.example.bosealexcontrol.media.LocalNowPlayingSource
import com.example.bosealexcontrol.media.LocalTrack
import com.example.bosealexcontrol.service.HeadsetConnectionService
import com.example.bosealexcontrol.shell.DefaultHeadsetControlShell
import com.example.bosealexcontrol.shell.NowPlayingProjector
import com.example.bosealexcontrol.shell.ShellIntent
import com.example.bosealexcontrol.shell.ShellModel
import com.example.bosealexcontrol.shell.ShellTileId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Posee la sesión BMAP a nivel de proceso: sobrevive al cierre de la Activity
 * y coordina FGS / Companion / card de controles.
 */
class HeadsetRuntime(private val app: Application) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val prefs = DevicePreferences(app)
  private val companion = CompanionPresence(app)
  private val localMedia = LocalNowPlayingSource(app)

  val session =
    HeadsetSession(
      directory = AndroidDeviceDirectory(app),
      settings = AndroidSessionSettings(app),
      scope = scope,
    )

  private val shell = DefaultHeadsetControlShell(session = session, scope = scope)

  private val backgroundEnabled = MutableStateFlow(prefs.backgroundSession)
  private val companionReady = MutableStateFlow(companion.isObservingSelected())
  private val transportPlaying = MutableStateFlow(true)

  private val _model = MutableStateFlow(ShellModel())
  val model: StateFlow<ShellModel> = _model.asStateFlow()

  init {
    localMedia.start()

    scope.launch {
      combine(
          shell.model,
          backgroundEnabled,
          companionReady,
          localMedia.track,
          localMedia.accessGranted,
        ) { base, background, companionOk, track, mediaAccess ->
          mergeModel(base, background, companionOk, track, mediaAccess, transportPlaying.value)
        }
        .collect { _model.value = it }
    }

    scope.launch {
      transportPlaying.collect {
        val base = shell.model.value
        _model.value =
          mergeModel(
            base,
            backgroundEnabled.value,
            companionReady.value,
            localMedia.track.value,
            localMedia.accessGranted.value,
            it,
          )
      }
    }

    scope.launch {
      var wasConnected = false
      session.state.collect { state ->
        val keepBackground = backgroundEnabled.value
        when {
          keepBackground && state.connected -> HeadsetConnectionService.start(app)
          !state.connected && !state.connecting -> HeadsetConnectionService.stop(app)
          !keepBackground -> HeadsetConnectionService.stop(app)
        }
        if (state.connected && !wasConnected) {
          // Log anonimizado del START [5.6] now-playing (longitudes / códigos, sin payloads).
          scope.launch(Dispatchers.IO) {
            val summary = session.probeNowPlayingSummary()
            if (!summary.isNullOrBlank()) {
              Log.i(TAG_PROBE, summary)
            }
            session.refreshTrack()
          }
        }
        wasConnected = state.connected
      }
    }
  }

  fun dispatch(intent: ShellIntent) {
    when (intent) {
      is ShellIntent.SetBackgroundSession -> {
        prefs.backgroundSession = intent.enabled
        backgroundEnabled.value = intent.enabled
        if (!intent.enabled) {
          HeadsetConnectionService.stop(app)
        } else {
          if (session.state.value.connected) HeadsetConnectionService.start(app)
          val address = selectedAddress()
          if (address != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            companion.startObserving(address)
          }
        }
        refreshCompanionReady()
      }
      is ShellIntent.Apply -> {
        val command = intent.command
        if (command is HeadsetCommand.Transport) {
          transport(command.action)
        } else {
          shell.dispatch(intent)
        }
      }
      else -> shell.dispatch(intent)
    }
  }

  fun connectPreferred() {
    val address = session.state.value.selectedAddress ?: prefs.lastAddress ?: return
    session.connect(address)
  }

  fun disconnectSession() {
    session.disconnect()
  }

  fun onHeadphonesConnected(address: String) {
    if (!backgroundEnabled.value) return
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val selected = session.state.value.selectedAddress ?: prefs.lastAddress
    if (selected != null && !selected.equals(address, ignoreCase = true)) return
    session.selectDevice(address)
    session.connect(address)
  }

  fun onHeadphonesDisconnected(address: String) {
    val selected = session.state.value.selectedAddress ?: return
    if (!selected.equals(address, ignoreCase = true)) return
    if (session.state.value.connected || session.state.value.connecting) {
      session.disconnect()
    }
  }

  fun refreshCompanionReady() {
    companionReady.value = companion.isObservingSelected()
  }

  fun refreshLocalMediaAccess() {
    localMedia.refreshAccess()
  }

  fun localMediaAccessSettingsIntent(): Intent = localMedia.openAccessSettings()

  fun companionPresence(): CompanionPresence = companion

  fun selectedAddress(): String? = session.state.value.selectedAddress ?: prefs.lastAddress

  fun cycleMode() {
    val current = session.state.value.snapshot?.modeIndex ?: 0
    val options = ModeNames.OPTIONS
    val idx = options.indexOfFirst { it.first == current }.let { if (it < 0) 0 else it }
    val next = options[(idx + 1) % options.size].first
    session.apply(HeadsetCommand.SetMode(next))
  }

  fun toggleAnc() {
    val current = session.state.value.snapshot?.ancOn ?: true
    session.apply(HeadsetCommand.SetAnc(!current))
  }

  fun transport(action: TransportAction) {
    session.apply(HeadsetCommand.Transport(action))
    when (action) {
      TransportAction.Play -> transportPlaying.value = true
      TransportAction.Pause -> transportPlaying.value = false
      TransportAction.Next,
      TransportAction.Previous -> Unit
    }
  }

  fun togglePlayPause() {
    if (transportPlaying.value) transport(TransportAction.Pause)
    else transport(TransportAction.Play)
  }

  private fun mergeModel(
    base: ShellModel,
    background: Boolean,
    companionOk: Boolean,
    track: LocalTrack?,
    mediaAccess: Boolean,
    playing: Boolean,
  ): ShellModel {
    val snap = session.state.value.snapshot
    val nowPlaying =
      NowPlayingProjector.project(
        activeSourceMac = snap?.activeSourceMac ?: base.full.activeSourceMac,
        pairedDevices =
          snap?.pairedDevices?.takeIf { it.isNotEmpty() } ?: base.full.pairedDevices,
        localTitle = track?.title,
        localArtist = track?.artist,
        bmapTitle = snap?.track?.title,
        bmapArtist = snap?.track?.artist,
      )
    return base.copy(
      connection =
        base.connection.copy(
          backgroundSession = background,
          companionReady = companionOk,
          localMediaAccess = mediaAccess,
          transportPlaying = playing,
        ),
      nowPlaying = nowPlaying,
      tiles =
        base.tiles.map { tile ->
          if (tile.id == ShellTileId.Source) {
            tile.copy(badge = nowPlaying?.displayLine() ?: tile.badge)
          } else {
            tile
          }
        },
    )
  }

  companion object {
    private const val TAG_PROBE = "BmapProbe"

    fun from(app: Application): HeadsetRuntime =
      (app as HeadsetApplication).headsetRuntime
  }
}
