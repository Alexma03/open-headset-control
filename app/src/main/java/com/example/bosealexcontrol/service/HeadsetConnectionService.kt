package com.example.bosealexcontrol.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.example.bosealexcontrol.HeadsetApplication
import com.example.bosealexcontrol.R
import com.example.bosealexcontrol.runtime.HeadsetRuntime
import com.example.bosealexcontrol.shell.ConnectionPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service `connectedDevice`: mantiene el proceso vivo con BMAP
 * y publica la card MediaStyle de controles rápidos.
 */
class HeadsetConnectionService : Service() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private lateinit var runtime: HeadsetRuntime
  private lateinit var media: HeadsetMediaControls

  override fun onCreate() {
    super.onCreate()
    runtime = (application as HeadsetApplication).headsetRuntime
    media = HeadsetMediaControls(this, runtime::toggleAnc, runtime::cycleMode)
    ensureChannel()
    scope.launch {
      runtime.model
        .map { model ->
          PublishKey(
            connected = model.connection.phase == ConnectionPhase.Connected,
            headsetName = model.product.name,
            modeName = model.quick.modeName,
            modeIndex = model.quick.modeIndex,
            ancOn = model.quick.ancOn,
            battery = model.product.batteryPercent,
            nowPlayingLine = model.nowPlaying?.displayLine(),
            nowTitle = model.nowPlaying?.title,
            nowArtist = model.nowPlaying?.artist,
            nowSource = model.nowPlaying?.sourceLabel,
            transportPlaying = model.connection.transportPlaying,
          )
        }
        .distinctUntilChanged()
        .collect { key ->
          if (key.connected) {
            val notification = media.publish(runtime.model.value)
            ServiceCompat.startForeground(
              this@HeadsetConnectionService,
              NOTIFICATION_ID,
              notification,
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
              } else {
                0
              },
            )
          } else {
            media.release()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
          }
        }
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_TOGGLE_ANC -> runtime.toggleAnc()
      ACTION_CYCLE_MODE -> runtime.cycleMode()
      ACTION_TRANSPORT_PREV -> runtime.transport(com.example.bosealexcontrol.headset.TransportAction.Previous)
      ACTION_TRANSPORT_PLAY_PAUSE -> runtime.togglePlayPause()
      ACTION_TRANSPORT_NEXT -> runtime.transport(com.example.bosealexcontrol.headset.TransportAction.Next)
      ACTION_STOP -> {
        runtime.disconnectSession()
        stopSelf()
      }
      else -> {
        if (runtime.model.value.connection.phase == ConnectionPhase.Connected) {
          val notification = media.publish(runtime.model.value)
          ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
              ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
              0
            },
          )
        } else {
          stopSelf()
        }
      }
    }
    return START_STICKY
  }

  override fun onDestroy() {
    scope.cancel()
    media.release()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun ensureChannel() {
    val manager = getSystemService(NotificationManager::class.java) ?: return
    val channel =
      NotificationChannel(
        CHANNEL_ID,
        getString(R.string.notification_channel_name),
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = getString(R.string.notification_channel_description)
        setShowBadge(false)
      }
    manager.createNotificationChannel(channel)
  }

  private data class PublishKey(
    val connected: Boolean,
    val headsetName: String?,
    val modeName: String?,
    val modeIndex: Int?,
    val ancOn: Boolean?,
    val battery: Int?,
    val nowPlayingLine: String?,
    val nowTitle: String?,
    val nowArtist: String?,
    val nowSource: String?,
    val transportPlaying: Boolean?,
  )

  companion object {
    const val CHANNEL_ID = "headset_session"
    const val NOTIFICATION_ID = 42
    const val ACTION_TOGGLE_ANC = "com.example.bosealexcontrol.action.TOGGLE_ANC"
    const val ACTION_CYCLE_MODE = "com.example.bosealexcontrol.action.CYCLE_MODE"
    const val ACTION_TRANSPORT_PREV = "com.example.bosealexcontrol.action.TRANSPORT_PREV"
    const val ACTION_TRANSPORT_PLAY_PAUSE = "com.example.bosealexcontrol.action.TRANSPORT_PLAY_PAUSE"
    const val ACTION_TRANSPORT_NEXT = "com.example.bosealexcontrol.action.TRANSPORT_NEXT"
    const val ACTION_STOP = "com.example.bosealexcontrol.action.STOP"

    fun start(context: Context) {
      val intent = Intent(context, HeadsetConnectionService::class.java)
      context.startForegroundService(intent)
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, HeadsetConnectionService::class.java))
    }
  }
}
