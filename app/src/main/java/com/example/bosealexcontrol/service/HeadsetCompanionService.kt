package com.example.bosealexcontrol.service

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.os.Build
import androidx.annotation.RequiresApi
import com.example.bosealexcontrol.HeadsetApplication

/**
 * Presence Companion: Classic BT connected/disconnected → sesión BMAP.
 * API 31+.
 */
@RequiresApi(Build.VERSION_CODES.S)
class HeadsetCompanionService : CompanionDeviceService() {
  private val runtime
    get() = (application as HeadsetApplication).headsetRuntime

  @Deprecated("Deprecated in Java")
  override fun onDeviceAppeared(address: String) {
    runtime.onHeadphonesConnected(address)
  }

  @Deprecated("Deprecated in Java")
  override fun onDeviceDisappeared(address: String) {
    runtime.onHeadphonesDisconnected(address)
  }

  @Deprecated("Deprecated in Java")
  override fun onDeviceAppeared(associationInfo: AssociationInfo) {
    val address = associationAddress(associationInfo) ?: return
    runtime.onHeadphonesConnected(address)
  }

  @Deprecated("Deprecated in Java")
  override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
    val address = associationAddress(associationInfo) ?: return
    runtime.onHeadphonesDisconnected(address)
  }

  private fun associationAddress(info: AssociationInfo): String? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      return info.deviceMacAddress?.toString()
    }
    return null
  }
}
