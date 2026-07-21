package com.example.bosealexcontrol.shell

import com.example.bosealexcontrol.bmap.PairedBtDevice

/** Metadatos de reproducción proyectados a la UI (no bytes BMAP). */
data class NowPlayingChrome(
  val title: String? = null,
  val artist: String? = null,
  /** Nombre del dispositivo fuente multipunto (`[5.1]`). */
  val sourceLabel: String? = null,
  val origin: NowPlayingOrigin = NowPlayingOrigin.ActiveSource,
) {
  fun displayLine(): String? {
    val track =
      when {
        !title.isNullOrBlank() && !artist.isNullOrBlank() -> "$title — $artist"
        !title.isNullOrBlank() -> title
        !artist.isNullOrBlank() -> artist
        else -> null
      }
    return when {
      track != null && !sourceLabel.isNullOrBlank() && origin == NowPlayingOrigin.LocalMedia ->
        track
      track != null -> track
      !sourceLabel.isNullOrBlank() -> "Desde: $sourceLabel"
      else -> null
    }
  }
}

enum class NowPlayingOrigin {
  /** Metadatos de pista vía AudioManagement (si el sondeo encuentra Function ID). */
  BmapTrack,
  /** MediaSession/NotificationListener de este teléfono. */
  LocalMedia,
  /** Solo fuente activa BMAP (`[5.1]`). */
  ActiveSource,
}

/**
 * Combina pista BMAP (`START [5.6]`), MediaSession local y nombre de fuente activa.
 * Prioridad: BMAP track > local > `Desde: fuente`.
 */
object NowPlayingProjector {
  fun project(
    activeSourceMac: String?,
    pairedDevices: List<PairedBtDevice>,
    localTitle: String?,
    localArtist: String?,
    bmapTitle: String? = null,
    bmapArtist: String? = null,
  ): NowPlayingChrome? {
    val sourceLabel =
      pairedDevices
        .firstOrNull { it.mac.equals(activeSourceMac, ignoreCase = true) }
        ?.name
        ?.takeIf { it.isNotBlank() }
    val bmapT = bmapTitle?.takeIf { it.isNotBlank() }
    val bmapA = bmapArtist?.takeIf { it.isNotBlank() }
    val localT = localTitle?.takeIf { it.isNotBlank() }
    val localA = localArtist?.takeIf { it.isNotBlank() }
    // Prioridad: BMAP (otro dispositivo) > MediaSession local > solo fuente.
    return when {
      bmapT != null || bmapA != null ->
        NowPlayingChrome(
          title = bmapT,
          artist = bmapA,
          sourceLabel = sourceLabel,
          origin = NowPlayingOrigin.BmapTrack,
        )
      localT != null || localA != null ->
        NowPlayingChrome(
          title = localT,
          artist = localA,
          sourceLabel = sourceLabel,
          origin = NowPlayingOrigin.LocalMedia,
        )
      sourceLabel != null ->
        NowPlayingChrome(
          sourceLabel = sourceLabel,
          origin = NowPlayingOrigin.ActiveSource,
        )
      else -> null
    }
  }
}
