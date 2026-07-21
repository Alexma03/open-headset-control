package com.example.bosealexcontrol.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.example.bosealexcontrol.MainActivity
import com.example.bosealexcontrol.R
import com.example.bosealexcontrol.shell.NowPlayingChrome
import com.example.bosealexcontrol.shell.ShellModel

/**
 * Deep module de publicacion: posee MediaSession, metadata, acciones y render de la notificacion.
 * El lifecycle adapter solo decide cuando entrar o salir de foreground.
 */
class HeadsetMediaControls(
  private val context: Context,
  private val onToggleAnc: () -> Unit,
  private val onCycleMode: () -> Unit,
) {
  private var session: MediaSessionCompat? = null

  fun publish(model: ShellModel): Notification {
    val media = ensureSession()
    val presentation = project(model)

    media.setMetadata(
      MediaMetadataCompat.Builder()
        .putString(MediaMetadataCompat.METADATA_KEY_TITLE, presentation.title)
        .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, presentation.subtitle)
        .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, presentation.title)
        .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, presentation.subtitle)
        .build(),
    )

    val ancLabel =
      if (model.quick.ancOn == true) {
        context.getString(R.string.notification_action_anc_off)
      } else {
        context.getString(R.string.notification_action_anc_on)
      }
    val playback =
      PlaybackStateCompat.Builder()
        .setState(
          PlaybackStateCompat.STATE_NONE,
          PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN,
          0f,
        )
        .setActions(0)
        .addCustomAction(
          PlaybackStateCompat.CustomAction.Builder(
              ACTION_ANC,
              ancLabel,
              R.drawable.ic_anc,
            )
            .build(),
        )
        .addCustomAction(
          PlaybackStateCompat.CustomAction.Builder(
              ACTION_MODE,
              context.getString(R.string.notification_action_mode),
              R.drawable.ic_mode,
            )
            .build(),
        )
        .build()
    media.setPlaybackState(playback)
    // El token se usa para MediaStyle, pero la sesion no suplanta al reproductor del sistema.
    media.isActive = false

    return buildNotification(presentation, media.sessionToken)
  }

  fun release() {
    session?.isActive = false
    session?.release()
    session = null
  }

  private fun ensureSession(): MediaSessionCompat =
    session
      ?: MediaSessionCompat(context, SESSION_TAG).also { created ->
        created.setSessionActivity(
          PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
          ),
        )
        created.setCallback(
          object : MediaSessionCompat.Callback() {
            override fun onCustomAction(action: String?, extras: Bundle?) {
              when (action) {
                ACTION_ANC -> onToggleAnc()
                ACTION_MODE -> onCycleMode()
              }
            }

            override fun onPlay() = Unit

            override fun onPause() = Unit
          },
        )
        session = created
      }

  private fun project(model: ShellModel): NotificationPresentation {
    val headsetName =
      model.product.name.ifBlank { context.getString(R.string.notification_title_default) }
    val mode = model.quick.modeName ?: "—"
    val anc =
      when (model.quick.ancOn) {
        true -> context.getString(R.string.notification_anc_on)
        false -> context.getString(R.string.notification_anc_off)
        null -> "—"
      }
    val battery = model.product.batteryPercent?.takeIf { it in 0..100 }?.let { "$it%" } ?: "—"
    val statusLine = context.getString(R.string.notification_subtitle, mode, anc, battery)
    val (title, subtitle) = notificationLines(model.nowPlaying, headsetName, statusLine)
    return NotificationPresentation(title, subtitle, model.connection.transportPlaying)
  }

  private fun buildNotification(
    presentation: NotificationPresentation,
    token: MediaSessionCompat.Token,
  ): Notification {
    val playing = presentation.playing == true
    val playPauseIcon = if (playing) R.drawable.ic_pause else R.drawable.ic_play_pause
    val playPauseLabel =
      context.getString(
        if (playing) R.string.notification_action_pause else R.string.notification_action_play,
      )
    fun actionIntent(requestCode: Int, action: String): PendingIntent =
      PendingIntent.getService(
        context,
        requestCode,
        Intent(context, HeadsetConnectionService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    return NotificationCompat.Builder(context, HeadsetConnectionService.CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_headset_notification)
      .setContentTitle(presentation.title)
      .setContentText(presentation.subtitle)
      .setContentIntent(
        PendingIntent.getActivity(
          context,
          0,
          Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ),
      )
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .addAction(
        R.drawable.ic_skip_previous,
        context.getString(R.string.notification_action_prev),
        actionIntent(3, HeadsetConnectionService.ACTION_TRANSPORT_PREV),
      )
      .addAction(
        playPauseIcon,
        playPauseLabel,
        actionIntent(4, HeadsetConnectionService.ACTION_TRANSPORT_PLAY_PAUSE),
      )
      .addAction(
        R.drawable.ic_skip_next,
        context.getString(R.string.notification_action_next),
        actionIntent(5, HeadsetConnectionService.ACTION_TRANSPORT_NEXT),
      )
      .addAction(
        R.drawable.ic_anc,
        context.getString(R.string.notification_action_anc),
        actionIntent(1, HeadsetConnectionService.ACTION_TOGGLE_ANC),
      )
      .addAction(
        R.drawable.ic_mode,
        context.getString(R.string.notification_action_mode),
        actionIntent(2, HeadsetConnectionService.ACTION_CYCLE_MODE),
      )
      .setStyle(MediaStyle().setMediaSession(token).setShowActionsInCompactView(0, 1, 2))
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
      .build()
  }

  private data class NotificationPresentation(
    val title: String,
    val subtitle: String,
    val playing: Boolean?,
  )

  companion object {
    private const val SESSION_TAG = "OpenHeadsetControl"
    const val ACTION_ANC = "com.example.bosealexcontrol.media.ANC"
    const val ACTION_MODE = "com.example.bosealexcontrol.media.MODE"

    fun notificationLines(
      nowPlaying: NowPlayingChrome?,
      headsetName: String,
      statusLine: String,
    ): Pair<String, String> {
      val trackTitle = nowPlaying?.title?.takeIf { it.isNotBlank() }
      val trackArtist = nowPlaying?.artist?.takeIf { it.isNotBlank() }
      val source = nowPlaying?.sourceLabel?.takeIf { it.isNotBlank() }
      val fromSource = source?.let { "Desde: $it" }
      return when {
        trackTitle != null ->
          trackTitle to listOfNotNull(trackArtist, fromSource, statusLine).joinToString(" · ")
        fromSource != null -> headsetName to listOf(fromSource, statusLine).joinToString(" · ")
        else -> headsetName to statusLine
      }
    }
  }
}
