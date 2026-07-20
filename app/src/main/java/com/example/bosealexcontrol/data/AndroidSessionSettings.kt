package com.example.bosealexcontrol.data

import android.content.Context
import com.example.bosealexcontrol.headset.SessionSettings

/** Adapter SharedPreferences para SessionSettings. */
class AndroidSessionSettings(context: Context) : SessionSettings {
  private val prefs = DevicePreferences(context)

  override var lastAddress: String?
    get() = prefs.lastAddress
    set(value) {
      prefs.lastAddress = value
    }

  override var autoConnect: Boolean
    get() = prefs.autoConnect
    set(value) {
      prefs.autoConnect = value
    }
}
