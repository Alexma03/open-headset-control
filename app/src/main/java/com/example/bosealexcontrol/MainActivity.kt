package com.example.bosealexcontrol

import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import com.example.bosealexcontrol.data.DevicePreferences
import com.example.bosealexcontrol.theme.AppThemeMode
import com.example.bosealexcontrol.theme.BoseAlexControlTheme
import com.example.bosealexcontrol.ui.main.MainScreen

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val systemDark = isSystemInDarkTheme()
      val preferences = remember { DevicePreferences(applicationContext) }
      var themeMode by remember { mutableStateOf(preferences.themeMode) }
      val useDarkTheme =
        when (themeMode) {
          AppThemeMode.System -> systemDark
          AppThemeMode.Light -> false
          AppThemeMode.Dark -> true
        }

      BoseAlexControlTheme(darkTheme = useDarkTheme) {
        val systemBarColor = MaterialTheme.colorScheme.background.toArgb()
        SideEffect {
          enableEdgeToEdge(
            statusBarStyle =
              if (useDarkTheme) {
                SystemBarStyle.dark(systemBarColor)
              } else {
                SystemBarStyle.light(systemBarColor, systemBarColor)
              },
            navigationBarStyle =
              if (useDarkTheme) {
                SystemBarStyle.dark(systemBarColor)
              } else {
                SystemBarStyle.light(systemBarColor, systemBarColor)
              },
          )
        }
        Surface(modifier = Modifier.fillMaxSize()) {
          MainScreen(
            modifier = Modifier.fillMaxSize(),
            themeMode = themeMode,
            onThemeModeChange = { selected ->
              preferences.themeMode = selected
              themeMode = selected
            },
          )
        }
      }
    }
  }
}
