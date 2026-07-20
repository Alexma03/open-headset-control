package com.example.bosealexcontrol.bluetooth

import android.annotation.SuppressLint
import android.content.Context
import com.example.bosealexcontrol.bmap.ByteTransport
import com.example.bosealexcontrol.bmap.SppTransport
import com.example.bosealexcontrol.headset.BondedDevice
import com.example.bosealexcontrol.headset.DeviceDirectory

/** Adapter Android: bonded Classic + RFCOMM/SPP. */
class AndroidDeviceDirectory(context: Context) : DeviceDirectory {
  private val finder = BoseDeviceFinder(context)

  override fun isBluetoothEnabled(): Boolean = finder.isBluetoothEnabled()

  @SuppressLint("MissingPermission")
  override fun bondedDevices(): List<BondedDevice> =
    finder.bondedDevices().map {
      BondedDevice(
        name = it.name ?: "(sin nombre)",
        address = it.address,
      )
    }

  @SuppressLint("MissingPermission")
  override fun openTransport(address: String): ByteTransport {
    val device =
      finder.bondedDevices().firstOrNull { it.address.equals(address, ignoreCase = true) }
        ?: error("El dispositivo seleccionado no esta emparejado")
    return SppTransport(device, cancelDiscovery = finder::cancelDiscovery)
  }
}
