package com.example.bosealexcontrol.headset

import com.example.bosealexcontrol.bmap.ByteTransport

data class BondedDevice(
  val name: String,
  val address: String,
  val preferred: Boolean = false,
)

/** Seam de descubrimiento / apertura de transporte por plataforma. */
interface DeviceDirectory {
  fun isBluetoothEnabled(): Boolean

  fun bondedDevices(): List<BondedDevice>

  fun openTransport(address: String): ByteTransport
}

/** Preferencias de sesión portables (SharedPreferences / archivo / registry). */
interface SessionSettings {
  var lastAddress: String?
  var autoConnect: Boolean
}

object PreferredHeadset {
  fun isPreferred(name: String?): Boolean =
    name?.contains("Bose", ignoreCase = true) == true
}
