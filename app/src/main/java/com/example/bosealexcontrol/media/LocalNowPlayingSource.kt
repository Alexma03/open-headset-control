package com.example.bosealexcontrol.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LocalTrack(
  val title: String?,
  val artist: String?,
)

/**
 * Adapter Android: lee metadatos de MediaSession cuando el usuario concede
 * acceso a notificaciones (Notification Listener).
 */
class LocalNowPlayingSource(context: Context) {
  private val appContext = context.applicationContext
  private val component = ComponentName(appContext, HeadsetNotificationListener::class.java)
  private val mainHandler = Handler(Looper.getMainLooper())

  private val _track = MutableStateFlow<LocalTrack?>(null)
  val track: StateFlow<LocalTrack?> = _track.asStateFlow()

  private val _accessGranted = MutableStateFlow(isAccessGranted())
  val accessGranted: StateFlow<Boolean> = _accessGranted.asStateFlow()

  private var registered = false

  private val sessionsListener =
    MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
      _track.value = pickPlaying(controllers)
    }

  fun isAccessGranted(): Boolean {
    val flat =
      Settings.Secure.getString(
        appContext.contentResolver,
        "enabled_notification_listeners",
      )
        ?: return false
    return flat.split(':').any { ComponentName.unflattenFromString(it) == component }
  }

  fun refreshAccess() {
    val granted = isAccessGranted()
    _accessGranted.value = granted
    if (granted) {
      ensureRegistered()
      _track.value = readNow()
    } else {
      unregister()
      _track.value = null
    }
  }

  fun start() {
    refreshAccess()
  }

  fun stop() {
    unregister()
  }

  fun openAccessSettings(): Intent =
    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  private fun ensureRegistered() {
    if (registered) return
    val manager =
      appContext.getSystemService(MediaSessionManager::class.java) ?: return
    runCatching {
      manager.addOnActiveSessionsChangedListener(sessionsListener, component, mainHandler)
      registered = true
      _track.value = pickPlaying(manager.getActiveSessions(component))
    }
  }

  private fun unregister() {
    if (!registered) return
    val manager = appContext.getSystemService(MediaSessionManager::class.java)
    runCatching { manager?.removeOnActiveSessionsChangedListener(sessionsListener) }
    registered = false
  }

  private fun readNow(): LocalTrack? {
    if (!isAccessGranted()) return null
    val manager =
      appContext.getSystemService(MediaSessionManager::class.java) ?: return null
    return runCatching { pickPlaying(manager.getActiveSessions(component)) }.getOrNull()
  }

  private fun pickPlaying(controllers: List<MediaController>?): LocalTrack? {
    val playing =
      controllers?.firstOrNull { controller ->
        controller.playbackState?.state == PlaybackState.STATE_PLAYING
      }
        ?: return null
    val meta = playing.metadata ?: return null
    val title = meta.string(MediaMetadata.METADATA_KEY_TITLE)
    val artist = meta.string(MediaMetadata.METADATA_KEY_ARTIST)
      ?: meta.string(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
    if (title == null && artist == null) return null
    return LocalTrack(title = title, artist = artist)
  }

  private fun MediaMetadata.string(key: String): String? =
    getString(key)?.takeIf { it.isNotBlank() }
}
