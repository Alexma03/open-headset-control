package com.example.bosealexcontrol

import android.app.Application
import com.example.bosealexcontrol.runtime.HeadsetRuntime

class HeadsetApplication : Application() {
  lateinit var headsetRuntime: HeadsetRuntime
    private set

  override fun onCreate() {
    super.onCreate()
    headsetRuntime = HeadsetRuntime(this)
  }
}
