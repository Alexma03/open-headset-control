package com.example.bosealexcontrol.headset

import com.example.bosealexcontrol.bmap.BmapClient
import com.example.bosealexcontrol.bmap.ByteTransport
import com.example.bosealexcontrol.bmap.DeviceSnapshot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

    if (triggerAutoConnect && settings.autoConnect && !autoConnectAttempted && preferred != null) {
      autoConnectAttempted = true
      connect(preferred)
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
        _state.update {
          it.copy(
            connecting = false,
            connected = true,
            busy = false,
            snapshot = snap,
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

  fun apply(command: HeadsetCommand) {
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
      }
    mutate(status) { client ->
      when (command) {
        is HeadsetCommand.SetMode -> client.setMode(command.index)
        is HeadsetCommand.SetCnc -> client.setCnc(command.level)
        is HeadsetCommand.SetAnc -> client.setAnc(command.enabled)
        is HeadsetCommand.SetVolume -> client.setVolume(command.level)
        is HeadsetCommand.SetWind -> client.setWind(command.enabled)
        is HeadsetCommand.SetSpatial -> client.setSpatial(command.mode)
        is HeadsetCommand.SetEq -> client.setEq(command.bass, command.mid, command.treble)
        is HeadsetCommand.SetMultipoint -> client.setMultipoint(command.enabled)
        is HeadsetCommand.SetShortcut -> client.setShortcut(command.action)
        is HeadsetCommand.ConnectPaired -> client.connectPairedDevice(command.mac)
        is HeadsetCommand.DisconnectPaired -> client.disconnectPairedDevice(command.mac)
        HeadsetCommand.EnterPairing -> client.enterPairing()
      }
    }
  }

  private fun mutate(status: String, block: (BmapClient) -> Unit) {
    val bmap = client ?: return
    scope.launch {
      _state.update { it.copy(busy = true, statusMessage = status) }
      try {
        withContext(io) { block(bmap) }
        val snap = withContext(io) { bmap.snapshot() }
        _state.update { it.copy(busy = false, snapshot = snap, statusMessage = "OK") }
      } catch (e: Exception) {
        _state.update { it.copy(busy = false, statusMessage = "Error: ${e.message}") }
      }
    }
  }

  private fun withClient(status: String, block: (BmapClient) -> DeviceSnapshot) {
    val bmap = client ?: return
    scope.launch {
      _state.update { it.copy(busy = true, statusMessage = status) }
      try {
        val snap = withContext(io) { block(bmap) }
        _state.update {
          it.copy(busy = false, snapshot = snap, statusMessage = "Estado actualizado", connected = true)
        }
      } catch (e: Exception) {
        _state.update {
          it.copy(busy = false, statusMessage = "Error al leer: ${e.message}", connected = false)
        }
        disconnectInternal()
      }
    }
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
}
