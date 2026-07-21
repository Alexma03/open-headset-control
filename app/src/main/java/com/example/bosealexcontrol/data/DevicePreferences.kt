package com.example.bosealexcontrol.data

import android.content.Context
import androidx.core.content.edit
import com.example.bosealexcontrol.theme.AppThemeMode

/** Persiste el último dispositivo BMAP para auto-reconectar. */
class DevicePreferences(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  var lastAddress: String?
    get() = prefs.getString(KEY_ADDRESS, null)
    set(value) {
      prefs.edit { putString(KEY_ADDRESS, value) }
    }

  var autoConnect: Boolean
    get() = prefs.getBoolean(KEY_AUTO, true)
    set(value) {
      prefs.edit { putBoolean(KEY_AUTO, value) }
    }

  var themeMode: AppThemeMode
    get() =
      prefs.getString(KEY_THEME, null)
        ?.let { stored -> AppThemeMode.entries.firstOrNull { it.name == stored } }
        ?: AppThemeMode.System
    set(value) {
      prefs.edit { putString(KEY_THEME, value.name) }
    }

  /** FGS + card de controles + presence Companion cuando hay sesión BMAP. */
  var backgroundSession: Boolean
    get() = prefs.getBoolean(KEY_BACKGROUND, true)
    set(value) {
      prefs.edit { putBoolean(KEY_BACKGROUND, value) }
    }

  companion object {
    private const val PREFS = "bose_alex_control"
    private const val KEY_ADDRESS = "last_address"
    private const val KEY_AUTO = "auto_connect"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_BACKGROUND = "background_session"
  }
}
