package com.example.bosealexcontrol.service

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.example.bosealexcontrol.MainActivity
import com.example.bosealexcontrol.R
import com.example.bosealexcontrol.headset.HeadsetState
import com.example.bosealexcontrol.runtime.HeadsetRuntime
import com.example.bosealexcontrol.shell.NowPlayingChrome
import com.example.bosealexcontrol.shell.ShellModel

/**
 * MediaSession con custom actions (sin playback real) para la card de System UI.
 */
class HeadsetMediaControls(
  private val context: Context,
  private val runtime: HeadsetRuntime,
) {
  private var session: MediaSessionCompat? = null

  val sessionToken: MediaSessionCompat.Token?
    get() = session?.sessionToken

  fun publish(state: HeadsetState, model: ShellModel = runtime.model.value) {
    val media =
      session
        ?: MediaSessionCompat(context, SESSION_TAG).also { created ->
          created.setSessionActivity(
            android.app.PendingIntent.getActivity(
              context,
              0,
              Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
              android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                android.app.PendingIntent.FLAG_IMMUTABLE,
            ),
          )
          created.setCallback(
            object : MediaSessionCompat.Callback() {
              override fun onCustomAction(action: String?, extras: Bundle?) {
                when (action) {
                  ACTION_ANC -> runtime.toggleAnc()
                  ACTION_MODE -> runtime.cycleMode()
                }
              }

              override fun onPlay() {
                // No es un reproductor: ignorar play del sistema.
              }

              override fun onPause() {
                // No es un reproductor: ignorar pause del sistema.
              }
            },
          )
          session = created
        }

    val snap = state.snapshot
    val headsetName =
      snap?.name?.ifBlank { null } ?: context.getString(R.string.notification_title_default)
    val mode = snap?.modeName ?: "—"
    val anc =
      when (snap?.ancOn) {
        true -> context.getString(R.string.notification_anc_on)
        false -> context.getString(R.string.notification_anc_off)
        null -> "—"
      }
    val battery = snap?.batteryPercent?.takeIf { it in 0..100 }?.let { "$it%" } ?: "—"
    val statusLine = context.getString(R.string.notification_subtitle, mode, anc, battery)
    val (title, subtitle) = notificationLines(model.nowPlaying, headsetName, statusLine)

    media.setMetadata(
      MediaMetadataCompat.Builder()
        .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
        .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
        .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
        .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
        .build(),
    )

    val ancLabel =
      if (snap?.ancOn == true) {
        context.getString(R.string.notification_action_anc_off)
      } else {
        context.getString(R.string.notification_action_anc_on)
      }
    // STATE_NONE: card de controles sin fingir un reproductor activo.
    // STATE_PLAYING hacía que el sistema tomara esta sesión como media principal
    // y los botones play/pause del SO / cascos dejaran de llegar a Spotify/YTM.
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
    // Inactiva: la notificación MediaStyle sigue usando el token, pero el SO no debe
    // elegir esta sesión como reproductor principal (play/pause / cascos AVRCP).
    media.isActive = false
  }

  fun release() {
    session?.isActive = false
    session?.release()
    session = null
  }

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
        trackTitle != null -> {
          val subtitle =
            listOfNotNull(trackArtist, fromSource, statusLine).joinToString(" · ")
          trackTitle to subtitle
        }
        // Mantener el nombre del casco como título: no aparentar ser el MacBook/Spotify.
        fromSource != null -> headsetName to listOf(fromSource, statusLine).joinToString(" · ")
        else -> headsetName to statusLine
      }
    }
  }
}
