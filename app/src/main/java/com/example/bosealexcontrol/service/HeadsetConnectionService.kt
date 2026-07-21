package com.example.bosealexcontrol.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.example.bosealexcontrol.HeadsetApplication
import com.example.bosealexcontrol.MainActivity
import com.example.bosealexcontrol.R
import com.example.bosealexcontrol.runtime.HeadsetRuntime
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
    media = HeadsetMediaControls(this, runtime)
    ensureChannel()
    scope.launch {
      runtime.model
        .map { model ->
          val state = runtime.session.state.value
          PublishKey(
            connected = state.connected,
            headsetName = state.snapshot?.name,
            modeName = state.snapshot?.modeName,
            modeIndex = state.snapshot?.modeIndex,
            ancOn = state.snapshot?.ancOn,
            battery = state.snapshot?.batteryPercent,
            nowPlayingLine = model.nowPlaying?.displayLine(),
            nowTitle = model.nowPlaying?.title,
            nowArtist = model.nowPlaying?.artist,
            nowSource = model.nowPlaying?.sourceLabel,
          )
        }
        .distinctUntilChanged()
        .collect { key ->
          if (key.connected) {
            media.publish(runtime.session.state.value, runtime.model.value)
            val notification = buildNotification()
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
        if (runtime.session.state.value.connected) {
          media.publish(runtime.session.state.value, runtime.model.value)
          val notification = buildNotification()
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

  private fun buildNotification(): Notification {
    val state = runtime.session.state.value
    val model = runtime.model.value
    val snap = state.snapshot
    val headsetName = snap?.name?.ifBlank { null } ?: getString(R.string.notification_title_default)
    val mode = snap?.modeName ?: "—"
    val anc =
      when (snap?.ancOn) {
        true -> getString(R.string.notification_anc_on)
        false -> getString(R.string.notification_anc_off)
        null -> "—"
      }
    val battery = snap?.batteryPercent?.takeIf { it in 0..100 }?.let { "$it%" } ?: "—"
    val statusLine = getString(R.string.notification_subtitle, mode, anc, battery)
    val (title, text) =
      HeadsetMediaControls.notificationLines(model.nowPlaying, headsetName, statusLine)

    val openApp =
      PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val ancIntent =
      PendingIntent.getService(
        this,
        1,
        Intent(this, HeadsetConnectionService::class.java).setAction(ACTION_TOGGLE_ANC),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val modeIntent =
      PendingIntent.getService(
        this,
        2,
        Intent(this, HeadsetConnectionService::class.java).setAction(ACTION_CYCLE_MODE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val prevIntent =
      PendingIntent.getService(
        this,
        3,
        Intent(this, HeadsetConnectionService::class.java).setAction(ACTION_TRANSPORT_PREV),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val playPauseIntent =
      PendingIntent.getService(
        this,
        4,
        Intent(this, HeadsetConnectionService::class.java).setAction(ACTION_TRANSPORT_PLAY_PAUSE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    val nextIntent =
      PendingIntent.getService(
        this,
        5,
        Intent(this, HeadsetConnectionService::class.java).setAction(ACTION_TRANSPORT_NEXT),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val builder =
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_headset_notification)
        .setContentTitle(title)
        .setContentText(text)
        .setContentIntent(openApp)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .addAction(R.drawable.ic_skip_previous, getString(R.string.notification_action_prev), prevIntent)
        .addAction(
          R.drawable.ic_play_pause,
          getString(R.string.notification_action_play_pause),
          playPauseIntent,
        )
        .addAction(R.drawable.ic_skip_next, getString(R.string.notification_action_next), nextIntent)
        .addAction(R.drawable.ic_anc, getString(R.string.notification_action_anc), ancIntent)
        .addAction(R.drawable.ic_mode, getString(R.string.notification_action_mode), modeIntent)
        .apply {
          val token = media.sessionToken
          if (token != null) {
            setStyle(
              MediaStyle()
                .setMediaSession(token)
                .setShowActionsInCompactView(0, 1, 2),
            )
          }
        }
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

    return builder.build()
  }

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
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
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, HeadsetConnectionService::class.java))
    }
  }
}
