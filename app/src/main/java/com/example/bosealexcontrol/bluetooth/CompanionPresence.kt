package com.example.bosealexcontrol.bluetooth

import android.annotation.SuppressLint
import android.app.Activity
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import com.example.bosealexcontrol.data.DevicePreferences
import java.util.concurrent.Executor
import java.util.regex.Pattern

/**
 * Adapter Companion Device Manager: asociación + observe presence para Classic BT.
 * Presence fiable desde API 31.
 */
class CompanionPresence(context: Context) {
  private val appContext = context.applicationContext
  private val prefs = DevicePreferences(appContext)
  private val manager: CompanionDeviceManager? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      appContext.getSystemService(CompanionDeviceManager::class.java)
    } else {
      null
    }

  fun isSupported(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && manager != null

  fun isObservingSelected(): Boolean {
    if (!isSupported()) return false
    val address = prefs.lastAddress ?: return false
    return associatedAddresses().any { it.equals(address, ignoreCase = true) }
  }

  @SuppressLint("MissingPermission")
  fun associatedAddresses(): List<String> {
    val cdm = manager ?: return emptyList()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      cdm.myAssociations.mapNotNull { it.deviceMacAddress?.toString() }
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      @Suppress("DEPRECATION")
      cdm.associations
    } else {
      emptyList()
    }
  }

  /**
   * Lanza el chooser del sistema para asociar [address] (bonded Classic).
   * El [Activity] debe usar StartIntentSenderForResult y luego [onAssociationResult].
   */
  @RequiresApi(Build.VERSION_CODES.O)
  fun requestAssociation(
    activity: Activity,
    address: String,
    onChooser: (IntentSender) -> Unit,
    onFailure: (CharSequence?) -> Unit,
  ) {
    val cdm = manager ?: run {
      onFailure("Companion Device Manager no disponible")
      return
    }
    val filter =
      BluetoothDeviceFilter.Builder()
        .setAddress(address)
        .setNamePattern(Pattern.compile(".*"))
        .build()
    val request =
      AssociationRequest.Builder()
        .addDeviceFilter(filter)
        .setSingleDevice(true)
        .build()
    val callback =
      object : CompanionDeviceManager.Callback() {
        @Deprecated("Deprecated in Java")
        override fun onDeviceFound(chooserLauncher: IntentSender) {
          onChooser(chooserLauncher)
        }

        override fun onAssociationPending(chooserLauncher: IntentSender) {
          onChooser(chooserLauncher)
        }

        override fun onFailure(error: CharSequence?) {
          onFailure(error)
        }
      }
    val executor = Executor { command -> Handler(Looper.getMainLooper()).post(command) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      cdm.associate(request, executor, callback)
    } else {
      @Suppress("DEPRECATION")
      cdm.associate(request, callback, null)
    }
  }

  @RequiresApi(Build.VERSION_CODES.S)
  fun startObserving(address: String) {
    val cdm = manager ?: return
    try {
      cdm.startObservingDevicePresence(address)
      prefs.lastAddress = address
    } catch (_: Exception) {
      // Asociación inexistente o OEM sin soporte: la UI lo refleja vía isObservingSelected.
    }
  }

  @RequiresApi(Build.VERSION_CODES.S)
  fun stopObserving(address: String) {
    val cdm = manager ?: return
    try {
      cdm.stopObservingDevicePresence(address)
    } catch (_: Exception) {
    }
  }

  fun onAssociationResult(address: String?) {
    if (address.isNullOrBlank()) return
    prefs.lastAddress = address
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      startObserving(address)
    }
  }
}
