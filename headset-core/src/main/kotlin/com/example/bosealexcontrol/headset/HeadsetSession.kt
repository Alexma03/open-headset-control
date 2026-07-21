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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
  val errorMessage: String? = null,
  val snapshot: DeviceSnapshot? = null,
  val busy: Boolean = false,
  val autoConnect: Boolean = true,
)

private class MutationPlan(
  val key: String?,
  val status: String,
  val successStatus: String = "Estado confirmado por el auricular",
  val settleBeforeConfirmMs: Long = 0L,
  val reconnectOnFailure: Boolean = false,
  val write: (BmapClient, DeviceSnapshot?) -> Unit,
  val confirm: (BmapClient, DeviceSnapshot?) -> DeviceSnapshot?,
  val optimistic: (DeviceSnapshot) -> DeviceSnapshot = { it },
)

private data class PendingMutation(
  val id: Long,
  val plan: MutationPlan,
)

/**
 * Deep module de sesion: posee transporte, estado, lifecycle y politica de mutaciones.
 *
 * La UI se actualiza optimistamente al recibir un comando. Toda operacion fisica queda serializada
 * y cada write se confirma en segundo plano con la lectura minima correspondiente. Un fallo revierte
 * al ultimo snapshot confirmado y conserva por encima cualquier mutacion posterior aun pendiente.
 */
class HeadsetSession(
  private val directory: DeviceDirectory,
  private val settings: SessionSettings,
  scope: CoroutineScope,
  private val io: CoroutineDispatcher = Dispatchers.IO,
  private val clientFactory: (ByteTransport) -> BmapClient = { BmapClient(it) },
) : AutoCloseable {
  private val sessionJob = SupervisorJob()
  private val sessionScope = CoroutineScope(scope.coroutineContext + sessionJob)
  private val operationMutex = Mutex()
  private val generationLock = Any()
  private val pendingLock = Any()

  private var transport: ByteTransport? = null
  private var client: BmapClient? = null
  private var generation = 0L
  private var autoConnectAttempted = false
  @Volatile private var sourceRefreshInFlight = false

  private var confirmedSnapshot: DeviceSnapshot? = null
  private var nextMutationId = 0L
  private val pendingMutations = linkedMapOf<Long, PendingMutation>()

  private val _state = MutableStateFlow(HeadsetState(autoConnect = settings.autoConnect))
  val state: StateFlow<HeadsetState> = _state.asStateFlow()

  fun refreshBonded(triggerAutoConnect: Boolean = false) {
    sessionScope.launch {
      var autoConnectAddress: String? = null
      operationMutex.withLock {
        val (enabled, devices) =
          withContext(io) {
            val bluetoothEnabled = directory.isBluetoothEnabled()
            val bonded =
              directory.bondedDevices().map { device ->
                device.copy(preferred = PreferredHeadset.isPreferred(device.name))
              }
            bluetoothEnabled to bonded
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
                else -> "Listo para conectar"
              },
            errorMessage = if (keepStatus) current.errorMessage else null,
          )
        }

        if (
          triggerAutoConnect &&
            settings.autoConnect &&
            preferred != null &&
            !isLiveConnection(preferred) &&
            !autoConnectAttempted
        ) {
          autoConnectAttempted = true
          autoConnectAddress = preferred
        }
      }
      autoConnectAddress?.let(::connect)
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
      _state.update {
        it.copy(statusMessage = "Elige un dispositivo bonded", errorMessage = null)
      }
      return
    }
    if (isLiveConnection(address)) {
      if (_state.value.snapshot == null) refreshStatus()
      return
    }

    val requestedGeneration = bumpGeneration()
    sessionScope.launch {
      operationMutex.withLock {
        if (!isCurrentGeneration(requestedGeneration)) return@withLock
        _state.update {
          it.copy(
            connecting = true,
            connected = false,
            selectedAddress = address,
            statusMessage = "Abriendo SPP/BMAP…",
            errorMessage = null,
            busy = true,
          )
        }

        var openedTransport: ByteTransport? = null
        var openedClient: BmapClient? = null
        try {
          withContext(io) { disconnectInternal() }
          val result =
            withContext(io) {
              val newTransport = directory.openTransport(address)
              openedTransport = newTransport
              val newClient = clientFactory(newTransport)
              openedClient = newClient
              newClient.connect()
              val snapshot = newClient.snapshot()
              val track = runCatching { newClient.fetchNowPlaying() }.getOrNull()
              Triple(newTransport, newClient, snapshot.copy(track = track))
            }
          if (!isCurrentGeneration(requestedGeneration)) {
            withContext(io) { result.second.close() }
            return@withLock
          }

          transport = result.first
          client = result.second
          settings.lastAddress = address
          clearPendingAndConfirm(result.third)
          autoConnectAttempted = true
          _state.update {
            it.copy(
              connecting = false,
              connected = true,
              busy = false,
              snapshot = result.third,
              statusMessage = "Conectado por BMAP/SPP",
              errorMessage = null,
            )
          }
        } catch (error: Exception) {
          withContext(io) {
            runCatching { openedClient?.close() }
            if (openedClient == null) runCatching { openedTransport?.close() }
          }
          if (!isCurrentGeneration(requestedGeneration)) return@withLock
          withContext(io) { disconnectInternal() }
          clearPendingAndConfirm(null)
          autoConnectAttempted = false
          publishConnectionError(error)
        }
      }
    }
  }

  fun disconnect() {
    bumpGeneration()
    sessionScope.launch {
      operationMutex.withLock {
        withContext(io) { disconnectInternal() }
        clearPendingAndConfirm(null)
        autoConnectAttempted = false
        _state.update {
          it.copy(
            connecting = false,
            connected = false,
            snapshot = null,
            statusMessage = "Desconectado",
            errorMessage = null,
            busy = false,
          )
        }
      }
    }
  }

  fun refreshStatus() {
    val requestedGeneration = currentGeneration()
    sessionScope.launch {
      operationMutex.withLock {
        val bmap = currentClient(requestedGeneration) ?: return@withLock
        _state.update {
          it.copy(busy = true, statusMessage = "Actualizando…", errorMessage = null)
        }
        try {
          val snapshot = withContext(io) { bmap.snapshot() }
          if (!isCurrentGeneration(requestedGeneration)) return@withLock
          publishConfirmed(snapshot, "Estado actualizado")
        } catch (error: Exception) {
          handleReadFailure(error)
        }
      }
    }
  }

  fun refreshTrack() = refreshPlayback()

  fun refreshPlayback() {
    val requestedGeneration = currentGeneration()
    sessionScope.launch {
      operationMutex.withLock {
        val bmap = currentClient(requestedGeneration) ?: return@withLock
        try {
          val current = authoritativeSnapshot() ?: return@withLock
          val refreshed =
            withContext(io) {
              val track = runCatching { bmap.fetchNowPlaying() }.getOrNull()
              val playback = bmap.fetchAudioStatus()
              current.copy(
                track = track,
                transportPlaying = playback?.isPlaying,
              )
            }
          if (!isCurrentGeneration(requestedGeneration)) return@withLock
          publishConfirmed(refreshed, _state.value.statusMessage)
        } catch (error: Exception) {
          publishRecoverableError("Error al actualizar reproducción", error)
        }
      }
    }
  }

  /** Refresco ligero de multipunto/fuentes sin marcar la UI como busy. */
  fun refreshSources() {
    if (sourceRefreshInFlight) return
    sourceRefreshInFlight = true
    val requestedGeneration = currentGeneration()
    sessionScope.launch {
      try {
        operationMutex.withLock {
          val bmap = currentClient(requestedGeneration) ?: return@withLock
          val current = authoritativeSnapshot() ?: return@withLock
          try {
            val refreshed = withContext(io) { readSources(bmap, current, strict = false) }
            if (!isCurrentGeneration(requestedGeneration)) return@withLock
            publishConfirmed(refreshed, _state.value.statusMessage)
          } catch (error: Exception) {
            publishRecoverableError("Error al actualizar fuentes", error)
          }
        }
      } finally {
        sourceRefreshInFlight = false
      }
    }
  }

  fun apply(command: HeadsetCommand) {
    val plan = command.toPlan()
    val pending =
      synchronized(pendingLock) {
        if (plan.key != null) {
          val superseded = pendingMutations.values.filter { it.plan.key == plan.key }.map { it.id }
          superseded.forEach(pendingMutations::remove)
        }
        val item = PendingMutation(++nextMutationId, plan)
        pendingMutations[item.id] = item
        item
      }
    _state.update {
      it.copy(
        snapshot = projectedSnapshot(),
        statusMessage = plan.status,
        errorMessage = null,
        busy = false,
      )
    }

    val requestedGeneration = currentGeneration()
    sessionScope.launch {
      operationMutex.withLock {
        if (!isPending(pending.id)) return@withLock
        val bmap = currentClient(requestedGeneration)
        if (bmap == null) {
          failMutation(pending, IOException("No hay una sesion BMAP activa"))
          return@withLock
        }
        val base = authoritativeSnapshot()
        var writeCompleted = false
        try {
          withContext(io) { plan.write(bmap, base) }
          writeCompleted = true
          if (plan.settleBeforeConfirmMs > 0L) delay(plan.settleBeforeConfirmMs)
          if (!isCurrentGeneration(requestedGeneration)) {
            discardMutation(pending.id)
            return@withLock
          }
          val confirmed = withContext(io) { plan.confirm(bmap, authoritativeSnapshot()) }
          if (!isCurrentGeneration(requestedGeneration)) {
            discardMutation(pending.id)
            return@withLock
          }
          completeMutation(pending, confirmed)
        } catch (error: Exception) {
          if (!isCurrentGeneration(requestedGeneration)) {
            discardMutation(pending.id)
          } else {
            val reconciled =
              if (!writeCompleted) bestEffortConfirm(plan, bmap) else null
            failMutation(pending, error, reconciled)
          }
        }
      }
    }
  }

  private fun HeadsetCommand.toPlan(): MutationPlan =
    when (this) {
      is HeadsetCommand.SetMode ->
        MutationPlan(
          key = "mode",
          status = "Cambiando modo…",
          write = { client, _ -> client.setMode(index) },
          confirm = { client, current ->
            val confirmedIndex = client.currentModeIndex() ?: throw IOException("Modo no confirmado")
            current.requireSnapshot().copy(
              modeIndex = confirmedIndex,
              modeName = ModeNames.name(confirmedIndex),
            )
          },
          optimistic = { it.copy(modeIndex = index, modeName = ModeNames.name(index)) },
        )
      is HeadsetCommand.SetCnc ->
        audioSettingsPlan("Ajustando CNC…", "audio-settings:cnc", this)
      is HeadsetCommand.SetAnc ->
        audioSettingsPlan(
          if (enabled) "ANC on…" else "ANC off…",
          "audio-settings:anc",
          this,
        )
      is HeadsetCommand.SetWind ->
        audioSettingsPlan("Ajustando viento…", "audio-settings:wind", this)
      is HeadsetCommand.SetSpatial ->
        audioSettingsPlan("Ajustando audio espacial…", "audio-settings:spatial", this)
      is HeadsetCommand.SetVolume ->
        MutationPlan(
          key = "volume",
          status = "Ajustando volumen…",
          write = { client, current -> client.setVolume(level, current?.volume) },
          confirm = { client, current ->
            val confirmed = client.volume() ?: throw IOException("Volumen no confirmado")
            current.requireSnapshot().copy(volume = confirmed)
          },
          optimistic = { snapshot ->
            snapshot.copy(
              volume =
                snapshot.volume?.let { volume ->
                  if (level <= volume.max) volume.copy(level = level) else volume
                },
            )
          },
        )
      is HeadsetCommand.SetEq ->
        MutationPlan(
          key = "eq",
          status = "Aplicando EQ…",
          write = { client, _ -> client.setEq(bass, mid, treble) },
          confirm = { client, current ->
            val confirmed = client.eq() ?: throw IOException("EQ no confirmado")
            current.requireSnapshot().copy(eq = confirmed)
          },
          optimistic = {
            it.copy(eq = EqBands(bass, mid, treble))
          },
        )
      is HeadsetCommand.SetMultipoint ->
        sourceMutationPlan(
          key = "multipoint",
          status = if (enabled) "Activando multipunto…" else "Desactivando multipunto…",
          write = { client -> client.setMultipoint(enabled) },
          optimistic = { it.copy(multipoint = enabled) },
        )
      is HeadsetCommand.SetShortcut ->
        MutationPlan(
          key = "shortcut",
          status = "Actualizando acceso directo…",
          write = { client, _ -> client.setShortcut(action) },
          confirm = { client, current ->
            val confirmed = client.shortcut() ?: throw IOException("Acceso directo no confirmado")
            current.requireSnapshot().copy(shortcut = confirmed)
          },
          optimistic = { snapshot ->
            snapshot.copy(
              shortcut =
                snapshot.shortcut?.copy(
                  action = action,
                  actionName = ShortcutActions.name(action),
                ),
            )
          },
        )
      is HeadsetCommand.ConnectPaired ->
        sourceMutationPlan(
          key = "source:$mac",
          status = "Conectando dispositivo…",
          write = { client -> client.connectPairedDevice(mac) },
          optimistic = { snapshot ->
            snapshot.copy(
              pairedDevices =
                snapshot.pairedDevices?.map { device ->
                  if (device.mac.equals(mac, true)) device.copy(connected = true) else device
                },
            )
          },
        )
      is HeadsetCommand.DisconnectPaired ->
        sourceMutationPlan(
          key = "source:$mac",
          status = "Desconectando dispositivo…",
          write = { client -> client.disconnectPairedDevice(mac) },
          optimistic = { snapshot ->
            snapshot.copy(
              pairedDevices =
                snapshot.pairedDevices?.map { device ->
                  if (device.mac.equals(mac, true)) device.copy(connected = false) else device
                },
            )
          },
        )
      HeadsetCommand.EnterPairing ->
        MutationPlan(
          key = null,
          status = "Activando modo emparejamiento…",
          successStatus = "Modo emparejamiento activado",
          write = { client, _ -> client.enterPairing() },
          confirm = { _, current -> current },
        )
      is HeadsetCommand.Transport -> transportPlan(action)
    }

  private fun audioSettingsPlan(
    status: String,
    key: String,
    command: HeadsetCommand,
  ): MutationPlan =
    MutationPlan(
      key = key,
      status = status,
      write = { client, current ->
        val known = current.toAudioSettings()
        when (command) {
          is HeadsetCommand.SetCnc -> client.setCnc(command.level, known)
          is HeadsetCommand.SetAnc -> client.setAnc(command.enabled, known)
          is HeadsetCommand.SetWind -> client.setWind(command.enabled, known)
          is HeadsetCommand.SetSpatial -> client.setSpatial(command.mode, known)
          else -> error("Comando de audio inesperado")
        }
      },
      confirm = { client, current ->
        val confirmed = client.audioSettings() ?: throw IOException("Audio settings no confirmado")
        current.requireSnapshot().copy(
          cncLevel = confirmed.cncLevel,
          autoCnc = confirmed.autoCnc,
          ancOn = confirmed.ancOn,
          windBlock = confirmed.windBlock,
          spatial = confirmed.spatial,
        )
      },
      optimistic = { snapshot -> snapshot.applyAudioOptimistically(command) },
    )

  private fun sourceMutationPlan(
    key: String,
    status: String,
    write: (BmapClient) -> Unit,
    optimistic: (DeviceSnapshot) -> DeviceSnapshot,
  ): MutationPlan =
    MutationPlan(
      key = key,
      status = status,
      settleBeforeConfirmMs = SOURCE_MUTATION_SETTLE_MS,
      reconnectOnFailure = true,
      write = { client, _ -> write(client) },
      confirm = { client, current -> readSources(client, current.requireSnapshot(), strict = true) },
      optimistic = optimistic,
    )

  private fun transportPlan(action: TransportAction): MutationPlan =
    MutationPlan(
      key = null,
      status =
        when (action) {
          TransportAction.Play -> "Reproduciendo…"
          TransportAction.Pause -> "Pausando…"
          TransportAction.Next -> "Siguiente…"
          TransportAction.Previous -> "Anterior…"
        },
      settleBeforeConfirmMs = PLAYBACK_CONFIRM_DELAY_MS,
      write = { client, _ ->
        client.sendTransportControl(
          when (action) {
            TransportAction.Play -> AudioControlValue.PLAY
            TransportAction.Pause -> AudioControlValue.PAUSE
            TransportAction.Next -> AudioControlValue.TRACK_FORWARD
            TransportAction.Previous -> AudioControlValue.TRACK_BACK
          },
        )
      },
      confirm = { client, current ->
        val playback = client.fetchAudioStatus()
          ?: throw IOException("Estado de reproduccion no confirmado")
        val track =
          if (action == TransportAction.Next || action == TransportAction.Previous) {
            runCatching { client.fetchNowPlaying() }.getOrNull()
          } else {
            current?.track
          }
        current.requireSnapshot().copy(
          transportPlaying = playback.isPlaying,
          track = track,
        )
      },
      optimistic = { snapshot ->
        snapshot.copy(
          transportPlaying =
            when (action) {
              TransportAction.Play -> true
              TransportAction.Pause -> false
              TransportAction.Next,
              TransportAction.Previous -> snapshot.transportPlaying
            },
          track =
            if (action == TransportAction.Next || action == TransportAction.Previous) null
            else snapshot.track,
        )
      },
    )

  private fun completeMutation(pending: PendingMutation, confirmed: DeviceSnapshot?) {
    synchronized(pendingLock) {
      if (!pendingMutations.containsKey(pending.id)) return
      if (confirmed != null) confirmedSnapshot = confirmed
      pendingMutations.remove(pending.id)
    }
    _state.update {
      it.copy(
        snapshot = projectedSnapshot(),
        statusMessage = pending.plan.successStatus,
        errorMessage = null,
        connected = true,
        busy = false,
      )
    }
  }

  private suspend fun failMutation(
    pending: PendingMutation,
    error: Exception,
    reconciled: DeviceSnapshot? = null,
  ) {
    synchronized(pendingLock) {
      if (reconciled != null) confirmedSnapshot = reconciled
      pendingMutations.remove(pending.id)
    }
    val message = error.message ?: error.javaClass.simpleName
    _state.update {
      it.copy(
        snapshot = projectedSnapshot(),
        statusMessage = "Error: $message",
        errorMessage = message,
        busy = false,
      )
    }
    if (pending.plan.reconnectOnFailure && reconciled == null) {
      bumpGeneration()
      withContext(io) { disconnectInternal() }
      clearPendingAndConfirm(null)
      _state.update {
        it.copy(
          connecting = false,
          connected = false,
          snapshot = null,
          statusMessage = "Transporte interrumpido; reconectando…",
          errorMessage = message,
        )
      }
      sessionScope.launch {
        delay(RECONNECT_AFTER_MUTATION_MS)
        connect()
      }
    }
  }

  private suspend fun bestEffortConfirm(
    plan: MutationPlan,
    bmap: BmapClient,
  ): DeviceSnapshot? =
    try {
      withContext(io) { plan.confirm(bmap, authoritativeSnapshot()) }
    } catch (_: Exception) {
      null
    }

  private fun readSources(
    bmap: BmapClient,
    current: DeviceSnapshot,
    strict: Boolean,
  ): DeviceSnapshot {
    val devices = bmap.pairedDevices()
    if (strict && current.pairedDevices.orEmpty().isNotEmpty() && devices.isEmpty()) {
      throw IOException("Lista de fuentes temporalmente no disponible")
    }
    val multipoint = bmap.multipointEnabled()
    if (strict && multipoint == null) throw IOException("Multipunto no confirmado")
    return current.copy(
      multipoint = multipoint,
      pairedDevices = devices,
      activeSourceMac = bmap.activeSourceMac(),
    )
  }

  private fun DeviceSnapshot?.toAudioSettings(): AudioSettings? {
    val snapshot = this ?: return null
    val cncLevel = snapshot.cncLevel ?: return null
    val autoCnc = snapshot.autoCnc ?: return null
    val spatial = snapshot.spatial ?: return null
    val windBlock = snapshot.windBlock ?: return null
    val ancOn = snapshot.ancOn ?: return null
    return AudioSettings(
      cncLevel = cncLevel,
      autoCnc = autoCnc,
      spatial = spatial,
      windBlock = windBlock,
      ancOn = ancOn,
    )
  }

  private fun DeviceSnapshot.applyAudioOptimistically(command: HeadsetCommand): DeviceSnapshot =
    when (command) {
      is HeadsetCommand.SetCnc -> copy(cncLevel = command.level, autoCnc = false)
      is HeadsetCommand.SetAnc -> copy(ancOn = command.enabled)
      is HeadsetCommand.SetWind -> copy(windBlock = command.enabled)
      is HeadsetCommand.SetSpatial -> copy(spatial = command.mode)
      else -> this
    }

  private fun DeviceSnapshot?.requireSnapshot(): DeviceSnapshot =
    this ?: throw IOException("No hay estado previo del auricular")

  private fun projectedSnapshot(): DeviceSnapshot? =
    synchronized(pendingLock) {
      pendingMutations.values.fold(confirmedSnapshot) { snapshot, pending ->
        snapshot?.let(pending.plan.optimistic)
      }
    }

  private fun authoritativeSnapshot(): DeviceSnapshot? = synchronized(pendingLock) { confirmedSnapshot }

  private fun isPending(id: Long): Boolean =
    synchronized(pendingLock) { pendingMutations.containsKey(id) }

  private fun discardMutation(id: Long) {
    synchronized(pendingLock) { pendingMutations.remove(id) }
    _state.update { it.copy(snapshot = projectedSnapshot()) }
  }

  private fun clearPendingAndConfirm(snapshot: DeviceSnapshot?) {
    synchronized(pendingLock) {
      pendingMutations.clear()
      confirmedSnapshot = snapshot
    }
  }

  private fun publishConfirmed(snapshot: DeviceSnapshot, status: String) {
    synchronized(pendingLock) { confirmedSnapshot = snapshot }
    _state.update {
      it.copy(
        snapshot = projectedSnapshot(),
        connected = true,
        connecting = false,
        busy = false,
        statusMessage = status,
        errorMessage = null,
      )
    }
  }

  private fun publishConnectionError(error: Exception) {
    val message = error.message ?: error.javaClass.simpleName
    _state.update {
      it.copy(
        connecting = false,
        connected = false,
        busy = false,
        snapshot = null,
        statusMessage = "Error: $message",
        errorMessage = message,
      )
    }
  }

  private fun publishRecoverableError(prefix: String, error: Exception) {
    val message = error.message ?: error.javaClass.simpleName
    _state.update {
      it.copy(
        snapshot = projectedSnapshot(),
        busy = false,
        statusMessage = "$prefix: $message",
        errorMessage = message,
      )
    }
  }

  private suspend fun handleReadFailure(error: Exception) {
    withContext(io) { disconnectInternal() }
    clearPendingAndConfirm(null)
    val message = error.message ?: error.javaClass.simpleName
    _state.update {
      it.copy(
        connecting = false,
        connected = false,
        busy = false,
        snapshot = null,
        statusMessage = "Error al leer: $message",
        errorMessage = message,
      )
    }
  }

  private fun currentClient(expectedGeneration: Long): BmapClient? =
    client?.takeIf {
      isCurrentGeneration(expectedGeneration) &&
        transport?.isConnected == true &&
        _state.value.connected
    }

  private fun isLiveConnection(address: String): Boolean {
    val current = _state.value
    return current.connected &&
      !current.connecting &&
      client != null &&
      transport?.isConnected == true &&
      current.selectedAddress.equals(address, ignoreCase = true)
  }

  private fun bumpGeneration(): Long =
    synchronized(generationLock) {
      generation += 1
      generation
    }

  private fun currentGeneration(): Long = synchronized(generationLock) { generation }

  private fun isCurrentGeneration(expected: Long): Boolean =
    synchronized(generationLock) { generation == expected }

  private fun disconnectInternal() {
    runCatching { client?.close() }
    if (client == null) runCatching { transport?.close() }
    client = null
    transport = null
  }

  override fun close() {
    bumpGeneration()
    sessionJob.cancel()
    disconnectInternal()
    clearPendingAndConfirm(null)
  }

  private companion object {
    const val RECONNECT_AFTER_MUTATION_MS = 1_500L
    const val SOURCE_MUTATION_SETTLE_MS = 1_200L
    const val PLAYBACK_CONFIRM_DELAY_MS = 250L
  }
}
