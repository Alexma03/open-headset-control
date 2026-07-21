package com.example.bosealexcontrol.media

import android.service.notification.NotificationListenerService

/**
 * Listener vacío: solo desbloquea [android.media.session.MediaSessionManager.getActiveSessions]
 * para leer título/artista locales cuando este teléfono es la fuente de audio.
 */
class HeadsetNotificationListener : NotificationListenerService()
