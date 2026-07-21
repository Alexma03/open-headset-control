package com.example.bosealexcontrol.runtime

import android.app.Application
import android.content.Intent
import android.os.Build
import com.example.bosealexcontrol.HeadsetApplication
import com.example.bosealexcontrol.bluetooth.AndroidDeviceDirectory
import com.example.bosealexcontrol.bluetooth.CompanionPresence
import com.example.bosealexcontrol.data.AndroidSessionSettings
import com.example.bosealexcontrol.data.DevicePreferences
import com.example.bosealexcontrol.headset.HeadsetSession
import com.example.bosealexcontrol.headset.TransportAction
import com.example.bosealexcontrol.media.LocalNowPlayingSource
import com.example.bosealexcontrol.service.HeadsetConnectionService
import com.example.bosealexcontrol.shell.ConnectionPhase
import com.example.bosealexcontrol.shell.DefaultHeadsetControlShell
import com.example.bosealexcontrol.shell.ShellEnvironment
import com.example.bosealexcontrol.shell.ShellIntent
import com.example.bosealexcontrol.shell.ShellModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Posee la sesion a nivel de proceso y expone solo el seam de presentacion. */
class HeadsetRuntime(private val app: Application) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val prefs = DevicePreferences(app)
  private val companion = CompanionPresence(app)
  private val localMedia = LocalNowPlayingSource(app)

  private val backgroundEnabled = kotlinx.coroutines.flow.MutableStateFlow(prefs.backgroundSession)
  private val companionReady = kotlinx.coroutines.flow.MutableStateFlow(companion.isObservingSelected())

  private val session =
    HeadsetSession(
      directory = AndroidDeviceDirectory(app),
      settings = AndroidSessionSettings(app),
      scope = scope,
    )

  private val shellEnvironment: StateFlow<ShellEnvironment> =
    combine(
        backgroundEnabled,
        companionReady,
        localMedia.track,
        localMedia.accessGranted,
      ) { background, companionOk, track, mediaAccess ->
        ShellEnvironment(
          backgroundSession = background,
          companionReady = companionOk,
          localMediaAccess = mediaAccess,
          localTitle = track?.title,
          localArtist = track?.artist,
        )
      }
      .stateIn(
        scope,
        SharingStarted.Eagerly,
        ShellEnvironment(
          backgroundSession = backgroundEnabled.value,
          companionReady = companionReady.value,
          localMediaAccess = localMedia.accessGranted.value,
        ),
      )

  private val shell =
    DefaultHeadsetControlShell(
      session = session,
      scope = scope,
      environment = shellEnvironment,
      onBackgroundSessionChanged = ::setBackgroundSession,
    )

  val model: StateFlow<ShellModel> = shell.model

  init {
    localMedia.start()
    scope.launch {
      session.state.collect { state ->
        when {
          backgroundEnabled.value && state.connected -> HeadsetConnectionService.start(app)
          !state.connected && !state.connecting -> HeadsetConnectionService.stop(app)
          !backgroundEnabled.value -> HeadsetConnectionService.stop(app)
        }
      }
    }
  }

  fun dispatch(intent: ShellIntent) = shell.dispatch(intent)

  fun connectPreferred() {
    val address = model.value.connection.selectedAddress ?: prefs.lastAddress ?: return
    session.connect(address)
  }

  fun disconnectSession() = dispatch(ShellIntent.Disconnect)

  fun onHeadphonesConnected(address: String) {
    if (!backgroundEnabled.value || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val selected = model.value.connection.selectedAddress ?: prefs.lastAddress
    if (selected != null && !selected.equals(address, ignoreCase = true)) return
    session.selectDevice(address)
    session.connect(address)
  }

  fun onHeadphonesDisconnected(address: String) {
    val selected = model.value.connection.selectedAddress ?: return
    if (!selected.equals(address, ignoreCase = true)) return
    if (model.value.connection.phase == ConnectionPhase.Connected ||
      model.value.connection.phase == ConnectionPhase.Connecting
    ) {
      session.disconnect()
    }
  }

  fun refreshCompanionReady() {
    companionReady.value = companion.isObservingSelected()
  }

  fun refreshLocalMediaAccess() = localMedia.refreshAccess()

  fun refreshPlayback() = session.refreshPlayback()

  fun localMediaAccessSettingsIntent(): Intent = localMedia.openAccessSettings()

  fun companionPresence(): CompanionPresence = companion

  fun selectedAddress(): String? = model.value.connection.selectedAddress ?: prefs.lastAddress

  fun cycleMode() {
    val quick = model.value.quick
    val options = quick.modeOptions
    if (options.isEmpty()) return
    val index = options.indexOfFirst { it.id == quick.modeIndex }.let { if (it < 0) 0 else it }
    dispatch(ShellIntent.SetMode(options[(index + 1) % options.size].id))
  }

  fun toggleAnc() {
    val current = model.value.quick.ancOn ?: return
    dispatch(ShellIntent.SetAnc(!current))
  }

  fun transport(action: TransportAction) {
    dispatch(
      when (action) {
        TransportAction.Play -> ShellIntent.Play
        TransportAction.Pause -> ShellIntent.Pause
        TransportAction.Next -> ShellIntent.Next
        TransportAction.Previous -> ShellIntent.Previous
      },
    )
  }

  fun togglePlayPause() {
    dispatch(if (model.value.connection.transportPlaying == true) ShellIntent.Pause else ShellIntent.Play)
  }

  private fun setBackgroundSession(enabled: Boolean) {
    prefs.backgroundSession = enabled
    backgroundEnabled.value = enabled
    if (!enabled) {
      HeadsetConnectionService.stop(app)
    } else {
      if (model.value.connection.phase == ConnectionPhase.Connected) {
        HeadsetConnectionService.start(app)
      }
      val address = selectedAddress()
      if (address != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        companion.startObserving(address)
      }
    }
    refreshCompanionReady()
  }

  companion object {
    fun from(app: Application): HeadsetRuntime =
      (app as HeadsetApplication).headsetRuntime
  }
}
