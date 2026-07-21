package com.example.bosealexcontrol.headset

import com.example.bosealexcontrol.bmap.AudioControlValue
import com.example.bosealexcontrol.bmap.AudioSettings
import com.example.bosealexcontrol.bmap.BmapClient
import com.example.bosealexcontrol.bmap.ByteTransport
import com.example.bosealexcontrol.bmap.DeviceSnapshot
import com.example.bosealexcontrol.bmap.EqBands
import com.example.bosealexcontrol.bmap.ModeNames
import com.example.bosealexcontrol.bmap.ShortcutActions
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class HeadsetState(
  val bluetoothEnabled: Boolean = false,
  val bonded: List<BondedDevice> = emptyList(),
  val selectedAddress: String? = null,
  val connecting: Boolean = false,
  val connected: Boolean = false,
  val statusMessage: String = "Preparando…",
  val snapshot: DeviceSnapshot? = null,
  val busy: Boolean = false,
  val autoConnect: Boolean = true,
)

/**
 * Deep module: sesión de cascos detrás de connect / disconnect / state / apply.
 * Phone, Wear y tray Windows son adapters finos de este seam.
 */
class HeadsetSession(
  private val directory: DeviceDirectory,
  private val settings: SessionSettings,
  private val scope: CoroutineScope,
  private val io: CoroutineDispatcher = Dispatchers.IO,
  private val clientFactory: (ByteTransport) -> BmapClient = { BmapClient(it) },
) : AutoCloseable {
  private var transport: ByteTransport? = null
  private var client: BmapClient? = null
  private var autoConnectAttempted = false
  private var sourceRefreshInFlight = false
  private val mutationMutex = Mutex()
  private val optimisticLock = Any()
  private val optimisticCommands = mutableMapOf<String, HeadsetCommand>()

  private val _state = MutableStateFlow(HeadsetState(autoConnect = settings.autoConnect))
  val state: StateFlow<HeadsetState> = _state.asStateFlow()

  fun refreshBonded(triggerAutoConnect: Boolean = false) {
    val enabled = directory.isBluetoothEnabled()
    val devices =
      directory.bondedDevices().map { device ->
        device.copy(preferred = PreferredHeadset.isPreferred(device.name))
      }
    val saved = settings.lastAddress
    val preferred =
      devices.firstOrNull { it.address.equals(saved, ignoreCase = true) }?.address
        ?: devices.firstOrNull { it.preferred }?.address
        ?: devices.firstOrNull()?.address

    _state.update { current ->
      val keepStatus = current.connected || current.connecting
      current.copy(
        bluetoothEnabled = enabled,
        bonded = devices,
        selectedAddress = current.selectedAddress ?: preferred,
        autoConnect = settings.autoConnect,
        statusMessage =
          when {
            keepStatus -> current.statusMessage
            !enabled -> "Activa Bluetooth"
            devices.isEmpty() -> "No hay dispositivos emparejados."
            preferred != null -> "Listo · ${preferred.takeLast(8)}"
            else -> "Listo para conectar"
          },
      )
    }

    if (
      triggerAutoConnect &&
        settings.autoConnect &&
        preferred != null &&
        !isLiveConnection(preferred)
    ) {
      if (!autoConnectAttempted) {
        autoConnectAttempted = true
        connect(preferred)
      }
    }
  }

  fun selectDevice(address: String) {
    settings.lastAddress = address
    _state.update { it.copy(selectedAddress = address) }
  }

  fun setAutoConnect(enabled: Boolean) {
    settings.autoConnect = enabled
    _state.update { it.copy(autoConnect = enabled) }
  }

  fun connect(addressOverride: String? = null) {
    val address = addressOverride ?: _state.value.selectedAddress
    if (address.isNullOrBlank()) {
      _state.update { it.copy(statusMessage = "Elige un dispositivo bonded") }
      return
    }
    if (isLiveConnection(address)) {
      // Sesión SPP ya viva: no reabrir el transporte; refresca estado si hace falta.
      if (_state.value.snapshot == null) refreshStatus()
      return
    }
    scope.launch {
      _state.update {
        it.copy(
          connecting = true,
          selectedAddress = address,
          statusMessage = "Abriendo SPP/BMAP…",
          busy = true,
        )
      }
      try {
        disconnectInternal()
        val spp = directory.openTransport(address)
        val bmap = clientFactory(spp)
        withContext(io) { bmap.connect() }
        transport = spp
        client = bmap
        settings.lastAddress = address
        val snap = withContext(io) { bmap.snapshot() }
        val track = withContext(io) { runCatching { bmap.fetchNowPlaying() }.getOrNull() }
        _state.update {
          it.copy(
            connecting = false,
            connected = true,
            busy = false,
            snapshot = snap.copy(track = track),
            statusMessage = "Conectado por BMAP/SPP",
          )
        }
      } catch (e: Exception) {
        disconnectInternal()
        _state.update {
          it.copy(
            connecting = false,
            connected = false,
            busy = false,
            snapshot = null,
            statusMessage = "Error: ${e.message ?: e.javaClass.simpleName}",
          )
        }
      }
    }
  }

  fun disconnect() {
    scope.launch {
      disconnectInternal()
      _state.update {
        it.copy(connected = false, snapshot = null, statusMessage = "Desconectado", busy = false)
      }
    }
  }

  fun refreshStatus() = withClient("Actualizando…") { it.snapshot() }

  /** Sondeo anonimizado START `[5.6]` now playing (longitudes / operadores). */
  fun probeNowPlayingSummary(): String? {
    val bmap = client ?: return null
    return runCatching { bmap.probeNowPlayingSummary() }.getOrNull()
  }

  /** Relee pista BMAP (`START [5.6]`) y actualiza el snapshot. */
  fun refreshTrack() {
    val bmap = client ?: return
    scope.launch {
      val track = withContext(io) { runCatching { bmap.fetchNowPlaying() }.getOrNull() }
      _state.update { state ->
        val snap = state.snapshot ?: return@update state
        state.copy(snapshot = snap.copy(track = track))
      }
    }
  }

  /** Refresco ligero de multipunto/fuentes sin marcar la UI como busy. */
  fun refreshSources() {
    val bmap = client ?: return
    val current = _state.value.snapshot ?: return
    if (sourceRefreshInFlight) return
    sourceRefreshInFlight = true
    scope.launch {
      try {
        val refreshed =
          withContext(io) {
            current.copy(
              multipoint =
                runCatching { bmap.multipointEnabled() }.getOrNull() ?: current.multipoint,
              pairedDevices =
                runCatching { bmap.pairedDevices() }.getOrDefault(current.pairedDevices),
              activeSourceMac =
                runCatching { bmap.activeSourceMac() }.getOrNull() ?: current.activeSourceMac,
            )
          }
        _state.update { state -> state.copy(snapshot = refreshed) }
      } finally {
        sourceRefreshInFlight = false
      }
    }
  }

  fun apply(command: HeadsetCommand) {
    val optimisticKey = command.optimisticKey()
    if (optimisticKey != null) {
      synchronized(optimisticLock) { optimisticCommands[optimisticKey] = command }
      _state.update { state -> state.copy(snapshot = state.snapshot?.applyOptimistically(command)) }
    }
    val isSourceMutation =
      command is HeadsetCommand.SetMultipoint ||
        command is HeadsetCommand.ConnectPaired ||
        command is HeadsetCommand.DisconnectPaired
    val settleBeforeRefreshMs = if (isSourceMutation) SOURCE_MUTATION_SETTLE_MS else 0L
    val status =
      when (command) {
        is HeadsetCommand.SetMode -> "Cambiando modo…"
        is HeadsetCommand.SetCnc -> "Ajustando CNC…"
        is HeadsetCommand.SetAnc -> if (command.enabled) "ANC on…" else "ANC off…"
        is HeadsetCommand.SetVolume -> "Volumen…"
        is HeadsetCommand.SetWind -> "Wind…"
        is HeadsetCommand.SetSpatial -> "Spatial…"
        is HeadsetCommand.SetEq -> "EQ…"
        is HeadsetCommand.SetMultipoint ->
          if (command.enabled) "Multipoint on…" else "Multipoint off…"
        is HeadsetCommand.SetShortcut -> "Shortcut…"
        is HeadsetCommand.ConnectPaired -> "Conectando dispositivo…"
        is HeadsetCommand.DisconnectPaired -> "Desconectando dispositivo…"
        HeadsetCommand.EnterPairing -> "Modo emparejar…"
        is HeadsetCommand.Transport ->
          when (command.action) {
            TransportAction.Play -> "Play…"
            TransportAction.Pause -> "Pause…"
            TransportAction.Next -> "Siguiente…"
            TransportAction.Previous -> "Anterior…"
          }
      }
    val isTransport = command is HeadsetCommand.Transport
    mutate(
      command = command,
      status = status,
      refreshAfter = command != HeadsetCommand.EnterPairing && !isTransport,
      refreshSourcesStrictly = isSourceMutation,
      reconnectOnFailure = isSourceMutation,
      settleBeforeRefreshMs = settleBeforeRefreshMs,
      successStatus =
        when {
          command == HeadsetCommand.EnterPairing -> "Modo emparejamiento activado"
          settleBeforeRefreshMs > 0 -> "Estado confirmado por el auricular"
          else -> "OK"
        },
    )
  }

  private fun mutate(
    command: HeadsetCommand,
    status: String,
    refreshAfter: Boolean = true,
    refreshSourcesStrictly: Boolean = false,
    reconnectOnFailure: Boolean = false,
    settleBeforeRefreshMs: Long = 0,
    successStatus: String = "OK",
  ) {
    val bmap = client ?: return
    scope.launch {
      _state.update { it.copy(statusMessage = status) }
      try {
        mutationMutex.withLock {
          val key = command.optimisticKey()
          // Ventana corta al estilo Bose CNC: colapsa taps rápidos al último valor.
          if (key != null) {
            kotlinx.coroutines.delay(COALESCE_MS)
            val latest = synchronized(optimisticLock) { optimisticCommands[key] }
            if (latest == null || latest != command) {
              // Sustituido por un comando más reciente (u otro coroutine lo aplicará).
              return@withLock
            }
          }

          val known = _state.value.snapshot
          withContext(io) { execute(bmap, command, known) }
          if (settleBeforeRefreshMs > 0) kotlinx.coroutines.delay(settleBeforeRefreshMs)

          val confirmed =
            if (!refreshAfter) {
              _state.value.snapshot
            } else if (refreshSourcesStrictly) {
              withContext(io) { readSourcesStrictly(bmap) }
            } else {
              // Como Bose: no re-inventariar el dispositivo; el snapshot ya refleja el write.
              _state.value.snapshot
            }
          val pending =
            synchronized(optimisticLock) {
              if (key != null && optimisticCommands[key] == command) optimisticCommands.remove(key)
              optimisticCommands.values.toList()
            }
          val reconciled =
            pending.fold(confirmed) { snapshot, pendingCommand ->
              snapshot?.applyOptimistically(pendingCommand)
            }
          _state.update { it.copy(snapshot = reconciled, statusMessage = successStatus) }
        }
      } catch (e: Exception) {
        synchronized(optimisticLock) {
          val key = command.optimisticKey()
          if (key != null && optimisticCommands[key] == command) optimisticCommands.remove(key)
        }
        if (reconnectOnFailure) {
          disconnectInternal()
          _state.update {
            it.copy(
              connected = false,
              busy = false,
              statusMessage = "Transporte interrumpido; reconectando…",
            )
          }
          kotlinx.coroutines.delay(RECONNECT_AFTER_MUTATION_MS)
          connect()
        } else {
          _state.update { it.copy(busy = false, statusMessage = "Error: ${e.message}") }
        }
      }
    }
  }

  private fun execute(client: BmapClient, command: HeadsetCommand, known: DeviceSnapshot?) {
    val audio = known.toAudioSettings()
    when (command) {
      is HeadsetCommand.SetMode -> client.setMode(command.index)
      is HeadsetCommand.SetCnc -> client.setCnc(command.level, audio)
      is HeadsetCommand.SetAnc -> client.setAnc(command.enabled, audio)
      is HeadsetCommand.SetVolume -> client.setVolume(command.level, known?.volume)
      is HeadsetCommand.SetWind -> client.setWind(command.enabled, audio)
      is HeadsetCommand.SetSpatial -> client.setSpatial(command.mode, audio)
      is HeadsetCommand.SetEq -> client.setEq(command.bass, command.mid, command.treble)
      is HeadsetCommand.SetMultipoint -> client.setMultipoint(command.enabled)
      is HeadsetCommand.SetShortcut -> client.setShortcut(command.action)
      is HeadsetCommand.ConnectPaired -> client.connectPairedDevice(command.mac)
      is HeadsetCommand.DisconnectPaired -> client.disconnectPairedDevice(command.mac)
      HeadsetCommand.EnterPairing -> client.enterPairing()
      is HeadsetCommand.Transport ->
        client.sendTransportControl(
          when (command.action) {
            TransportAction.Play -> AudioControlValue.PLAY
            TransportAction.Pause -> AudioControlValue.PAUSE
            TransportAction.Next -> AudioControlValue.TRACK_FORWARD
            TransportAction.Previous -> AudioControlValue.TRACK_BACK
          },
        )
    }
  }

  private fun DeviceSnapshot?.toAudioSettings(): AudioSettings? {
    val snap = this ?: return null
    if (snap.cncLevel == null && snap.ancOn == null && snap.windBlock == null && snap.spatial == null) {
      return null
    }
    return AudioSettings(
      cncLevel = snap.cncLevel ?: 5,
      autoCnc = false,
      spatial = snap.spatial ?: 0,
      windBlock = snap.windBlock ?: false,
      ancOn = snap.ancOn ?: true,
    )
  }

  private fun HeadsetCommand.optimisticKey(): String? =
    when (this) {
      is HeadsetCommand.SetMode -> "mode"
      is HeadsetCommand.SetCnc,
      is HeadsetCommand.SetAnc,
      is HeadsetCommand.SetWind,
      is HeadsetCommand.SetSpatial -> "audio-settings"
      is HeadsetCommand.SetVolume -> "volume"
      is HeadsetCommand.SetEq -> "eq"
      is HeadsetCommand.SetMultipoint -> "multipoint"
      is HeadsetCommand.SetShortcut -> "shortcut"
      is HeadsetCommand.ConnectPaired,
      is HeadsetCommand.DisconnectPaired -> "source-connection"
      HeadsetCommand.EnterPairing,
      is HeadsetCommand.Transport -> null
    }

  private fun DeviceSnapshot.applyOptimistically(command: HeadsetCommand): DeviceSnapshot =
    when (command) {
      is HeadsetCommand.SetMode ->
        copy(modeIndex = command.index, modeName = ModeNames.name(command.index))
      is HeadsetCommand.SetCnc -> copy(cncLevel = command.level.coerceIn(0, 10))
      is HeadsetCommand.SetAnc -> copy(ancOn = command.enabled)
      is HeadsetCommand.SetVolume ->
        copy(volume = volume?.copy(level = command.level.coerceIn(0, volume.max)))
      is HeadsetCommand.SetWind -> copy(windBlock = command.enabled)
      is HeadsetCommand.SetSpatial -> copy(spatial = command.mode.coerceIn(0, 2))
      is HeadsetCommand.SetEq ->
        copy(
          eq =
            EqBands(
              command.bass.coerceIn(-10, 10),
              command.mid.coerceIn(-10, 10),
              command.treble.coerceIn(-10, 10),
            ),
        )
      is HeadsetCommand.SetMultipoint -> copy(multipoint = command.enabled)
      is HeadsetCommand.SetShortcut ->
        copy(
          shortcut =
            shortcut?.copy(
              action = command.action,
              actionName = ShortcutActions.name(command.action),
            ),
        )
      is HeadsetCommand.ConnectPaired ->
        copy(
          pairedDevices =
            pairedDevices.map {
              if (it.mac.equals(command.mac, true)) it.copy(connected = true) else it
            },
        )
      is HeadsetCommand.DisconnectPaired ->
        copy(
          pairedDevices =
            pairedDevices.map {
              if (it.mac.equals(command.mac, true)) it.copy(connected = false) else it
            },
        )
      HeadsetCommand.EnterPairing,
      is HeadsetCommand.Transport -> this
    }

  private fun readSourcesStrictly(bmap: BmapClient): DeviceSnapshot {
    val current = _state.value.snapshot ?: throw IOException("No hay estado previo del auricular")
    val devices = bmap.pairedDevices()
    if (current.pairedDevices.isNotEmpty() && devices.isEmpty()) {
      throw IOException("Lista de fuentes temporalmente no disponible")
    }
    return current.copy(
      multipoint = bmap.multipointEnabled(),
      pairedDevices = devices,
      activeSourceMac = bmap.activeSourceMac(),
    )
  }

  private fun withClient(status: String, block: (BmapClient) -> DeviceSnapshot) {
    val bmap = client ?: return
    scope.launch {
      _state.update { it.copy(busy = true, statusMessage = status) }
      try {
        val snap = withContext(io) { block(bmap) }
        _state.update {
          it.copy(
            busy = false,
            snapshot = snap,
            statusMessage = "Estado actualizado",
            connected = true,
          )
        }
      } catch (e: Exception) {
        _state.update {
          it.copy(busy = false, statusMessage = "Error al leer: ${e.message}", connected = false)
        }
        disconnectInternal()
      }
    }
  }

  private fun isLiveConnection(address: String): Boolean {
    val current = _state.value
    return current.connected &&
      !current.connecting &&
      client != null &&
      transport?.isConnected == true &&
      current.selectedAddress.equals(address, ignoreCase = true)
  }

  private fun disconnectInternal() {
    try {
      client?.close()
    } catch (_: Exception) {
    }
    try {
      transport?.close()
    } catch (_: Exception) {
    }
    client = null
    transport = null
  }

  override fun close() {
    disconnectInternal()
  }

  private companion object {
    const val RECONNECT_AFTER_MUTATION_MS = 1_500L
    const val SOURCE_MUTATION_SETTLE_MS = 1_200L
    const val COALESCE_MS = 100L
  }
}
