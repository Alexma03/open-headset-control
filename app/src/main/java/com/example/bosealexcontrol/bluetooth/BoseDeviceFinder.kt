package com.example.bosealexcontrol.bluetooth

import android.annotation.SuppressLint
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** Acceso de bajo nivel al adapter Classic Android. */
class BoseDeviceFinder(private val context: Context) {
  private val adapter: BluetoothAdapter?
    get() =
      (context.getSystemService(BluetoothManager::class.java))?.adapter
        ?: @Suppress("DEPRECATION") BluetoothAdapter.getDefaultAdapter()

  @SuppressLint("MissingPermission")
  fun bondedDevices(): List<BluetoothDevice> {
    val bt = adapter ?: return emptyList()
    if (!bt.isEnabled) return emptyList()
    return bt.bondedDevices?.toList().orEmpty().sortedBy { it.name ?: it.address }
  }

  fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

  @SuppressLint("MissingPermission")
  fun cancelDiscovery() {
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      return
    }
    adapter?.cancelDiscovery()
  }
}
