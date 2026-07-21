package com.example.bosealexcontrol.ui.main

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import com.example.bosealexcontrol.HeadsetApplication
import com.example.bosealexcontrol.runtime.HeadsetRuntime
import com.example.bosealexcontrol.shell.ShellIntent
import com.example.bosealexcontrol.shell.ShellModel
import kotlinx.coroutines.flow.StateFlow

/** Adapter Android: observa el runtime de proceso; no posee ni cierra la sesión BMAP. */
class HeadsetViewModel(application: Application) : AndroidViewModel(application) {
  private val runtime: HeadsetRuntime =
    (application as HeadsetApplication).headsetRuntime

  val model: StateFlow<ShellModel> = runtime.model

  fun dispatch(intent: ShellIntent) = runtime.dispatch(intent)

  fun companionSupported(): Boolean = runtime.companionPresence().isSupported()

  fun requestCompanionAssociation(
    activity: Activity,
    onChooser: (IntentSender) -> Unit,
    onFailure: (CharSequence?) -> Unit,
  ) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
      onFailure("Requiere Android 8+")
      return
    }
    val address = runtime.selectedAddress()
    if (address.isNullOrBlank()) {
      onFailure("Elige un dispositivo bonded")
      return
    }
    runtime.companionPresence().requestAssociation(activity, address, onChooser, onFailure)
  }

  fun onCompanionAssociationResult(data: Intent?) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val address =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        data
          ?.getParcelableExtra(
            android.companion.CompanionDeviceManager.EXTRA_ASSOCIATION,
            android.companion.AssociationInfo::class.java,
          )
          ?.deviceMacAddress
          ?.toString()
      } else {
        @Suppress("DEPRECATION")
        data
          ?.getParcelableExtra<android.bluetooth.BluetoothDevice>(
            android.companion.CompanionDeviceManager.EXTRA_DEVICE,
          )
          ?.address
      }
    val fallback = runtime.selectedAddress()
    runtime.companionPresence().onAssociationResult(address ?: fallback)
    runtime.refreshCompanionReady()
  }

  fun refreshLocalMediaAccess() = runtime.refreshLocalMediaAccess()

  fun localMediaAccessSettingsIntent() = runtime.localMediaAccessSettingsIntent()
}
