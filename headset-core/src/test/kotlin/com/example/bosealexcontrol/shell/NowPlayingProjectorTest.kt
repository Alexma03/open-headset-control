package com.example.bosealexcontrol.shell

import com.example.bosealexcontrol.bmap.PairedBtDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NowPlayingProjectorTest {
  private val devices =
    listOf(
      PairedBtDevice(mac = "AA:BB:CC:DD:EE:01", name = "OnePlus", connected = true),
      PairedBtDevice(mac = "AA:BB:CC:DD:EE:02", name = "MacBook", connected = true),
    )

  @Test
  fun prefers_bmap_track_over_local() {
    val chrome =
      NowPlayingProjector.project(
        activeSourceMac = "AA:BB:CC:DD:EE:02",
        pairedDevices = devices,
        localTitle = "Local",
        localArtist = "Phone",
        bmapTitle = "Mac Song",
        bmapArtist = "Mac Artist",
      )
    assertEquals(NowPlayingOrigin.BmapTrack, chrome?.origin)
    assertEquals("Mac Song — Mac Artist", chrome?.displayLine())
  }

  @Test
  fun prefers_local_track_when_present() {
    val chrome =
      NowPlayingProjector.project(
        activeSourceMac = "AA:BB:CC:DD:EE:01",
        pairedDevices = devices,
        localTitle = "Song",
        localArtist = "Artist",
      )
    assertEquals(NowPlayingOrigin.LocalMedia, chrome?.origin)
    assertEquals("Song", chrome?.title)
    assertEquals("Artist", chrome?.artist)
    assertEquals("OnePlus", chrome?.sourceLabel)
    assertEquals("Song — Artist", chrome?.displayLine())
  }

  @Test
  fun falls_back_to_active_source_label() {
    val chrome =
      NowPlayingProjector.project(
        activeSourceMac = "AA:BB:CC:DD:EE:02",
        pairedDevices = devices,
        localTitle = null,
        localArtist = null,
      )
    assertEquals(NowPlayingOrigin.ActiveSource, chrome?.origin)
    assertEquals("Desde: MacBook", chrome?.displayLine())
  }

  @Test
  fun returns_null_when_nothing_known() {
    assertNull(
      NowPlayingProjector.project(
        activeSourceMac = null,
        pairedDevices = emptyList(),
        localTitle = null,
        localArtist = null,
      ),
    )
  }
}
