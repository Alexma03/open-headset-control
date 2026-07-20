package com.example.bosealexcontrol.ui.main

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.bosealexcontrol.bluetooth.AndroidDeviceDirectory
import com.example.bosealexcontrol.data.AndroidSessionSettings
import com.example.bosealexcontrol.headset.HeadsetSession
import com.example.bosealexcontrol.shell.DefaultHeadsetControlShell
import com.example.bosealexcontrol.shell.HeadsetControlShell
import com.example.bosealexcontrol.shell.ShellIntent
import com.example.bosealexcontrol.shell.ShellModel
import kotlinx.coroutines.flow.StateFlow

/** Adapter Android: sesión + shell de presentación. */
class HeadsetViewModel(application: Application) : AndroidViewModel(application) {
  private val session =
    HeadsetSession(
      directory = AndroidDeviceDirectory(application),
      settings = AndroidSessionSettings(application),
      scope = viewModelScope,
    )

  private val shell: HeadsetControlShell =
    DefaultHeadsetControlShell(session = session, scope = viewModelScope)

  val model: StateFlow<ShellModel> = shell.model

  fun dispatch(intent: ShellIntent) = shell.dispatch(intent)

  override fun onCleared() {
    shell.close()
    session.close()
    super.onCleared()
  }
}
