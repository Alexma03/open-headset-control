package com.example.bosealexcontrol.bmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BmapClientTest {
  @Test
  fun snapshot_projects_all_supported_controls() {
    val sourceMac = byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x50, 0x60)
    val transport =
      FakeByteTransport { request ->
        val address = (request[0].toInt() and 0xFF) to (request[1].toInt() and 0xFF)
        val payload =
          when (address) {
            WolverineAddrs.BATTERY -> byteArrayOf(90)
            WolverineAddrs.PRODUCT_NAME -> byteArrayOf(0) + "Bose Headphones".toByteArray()
            WolverineAddrs.FIRMWARE -> "8.2.20".toByteArray()
            WolverineAddrs.CURRENT_MODE -> byteArrayOf(4)
            WolverineAddrs.AUDIO_SETTINGS -> byteArrayOf(5, 0, 0, 1, 1)
            WolverineAddrs.EQ ->
              byteArrayOf(
                0, 0, 3, 0,
                0, 0, (-2).toByte(), 1,
                0, 0, 1, 2,
              )
            WolverineAddrs.VOLUME -> byteArrayOf(7, 7, 0, 0, 31)
            WolverineAddrs.MULTIPOINT -> byteArrayOf(2)
            WolverineAddrs.BUTTONS -> byteArrayOf(0x80.toByte(), 9, 17)
            WolverineAddrs.LIST_DEVICES -> sourceMac
            WolverineAddrs.DEVICE_INFO ->
              sourceMac + byteArrayOf(0x05, 0, 0, 0) + "Galaxy Book".toByteArray()
            WolverineAddrs.SOURCE -> byteArrayOf(0, 0, 1) + sourceMac
            WolverineAddrs.AUDIO_STATUS ->
              byteArrayOf(AudioStatusValue.PLAY.toByte(), 0x00, 0x71)
            else -> ByteArray(0)
          }
        BmapProtocol.packet(address.first, address.second, BmapProtocol.OP_STATUS, payload)
      }
    val client = BmapClient(transport)

    client.connect()
    val snapshot = client.snapshot()

    assertEquals("Bose Headphones", snapshot.name)
    assertEquals("8.2.20", snapshot.firmware)
    assertEquals(90, snapshot.batteryPercent)
    assertEquals("Home", snapshot.modeName)
    assertEquals(5, snapshot.cncLevel)
    assertEquals(false, snapshot.autoCnc)
    assertEquals(true, snapshot.ancOn)
    assertEquals(true, snapshot.windBlock)
    assertEquals(EqBands(3, -2, 1), snapshot.eq)
    assertEquals(VolumeInfo(7, 31, false), snapshot.volume)
    assertEquals(true, snapshot.multipoint)
    assertEquals(17, snapshot.shortcut?.action)
    assertEquals("10:20:30:40:50:60", snapshot.activeSourceMac)
    assertEquals(1, snapshot.pairedDevices?.size)
    assertTrue(snapshot.pairedDevices?.single()?.connected == true)
    assertEquals(true, snapshot.transportPlaying)
  }

  @Test
  fun fetch_audio_status_parses_play_and_pause() {
    val transport =
      FakeByteTransport { request ->
        val fn = request[1].toInt() and 0xFF
        require(request[0].toInt() and 0xFF == 5 && fn == 4)
        BmapProtocol.packet(
          5,
          4,
          BmapProtocol.OP_STATUS,
          byteArrayOf(AudioStatusValue.PAUSE.toByte(), 0x01, 0x02),
        )
      }
    val client = BmapClient(transport)
    client.connect()
    val status = client.fetchAudioStatus()
    assertEquals(AudioStatusValue.PAUSE, status?.status)
    assertEquals(0x0102, status?.trackPosition)
    assertEquals(false, status?.isPlaying)
  }

  @Test
  fun fetch_audio_status_preserves_empty_as_unknown() {
    val transport = FakeByteTransport()
    val client = BmapClient(transport)
    client.connect()

    assertEquals(null, client.fetchAudioStatus())
  }

  @Test
  fun fetch_audio_status_rejects_a_truncated_payload() {
    val transport =
      FakeByteTransport { request ->
        BmapProtocol.packet(
          request[0].toInt() and 0xFF,
          request[1].toInt() and 0xFF,
          BmapProtocol.OP_STATUS,
          byteArrayOf(AudioStatusValue.PLAY.toByte()),
        )
      }
    val client = BmapClient(transport)
    client.connect()

    val error = runCatching { client.fetchAudioStatus() }.exceptionOrNull()

    assertTrue(error?.message.orEmpty().contains("truncado"))
  }

  @Test
  fun fetch_audio_status_preserves_an_unknown_status() {
    val transport =
      FakeByteTransport { request ->
        BmapProtocol.packet(
          request[0].toInt() and 0xFF,
          request[1].toInt() and 0xFF,
          BmapProtocol.OP_STATUS,
          byteArrayOf(0x7F, 0, 0),
        )
      }
    val client = BmapClient(transport)
    client.connect()

    assertEquals(null, client.fetchAudioStatus()?.isPlaying)
  }

  @Test
  fun paired_device_connect_and_disconnect_use_distinct_payloads() {
    val mac = "AA:BB:CC:DD:EE:FF"
    val macBytes = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte())
    val transport = FakeByteTransport()
    val client = BmapClient(transport)
    client.connect()

    client.connectPairedDevice(mac)
    client.disconnectPairedDevice(mac)

    assertEquals(2, transport.sent.size)

    val connect = transport.sent[0]
    assertEquals(WolverineAddrs.CONNECT_DEVICE.first.toByte(), connect[0])
    assertEquals(WolverineAddrs.CONNECT_DEVICE.second.toByte(), connect[1])
    assertEquals(BmapProtocol.OP_START.toByte(), connect[2])
    assertEquals(7.toByte(), connect[3])
    assertTrue(connect.copyOfRange(4, 11).contentEquals(byteArrayOf(0x00) + macBytes))

    val disconnect = transport.sent[1]
    assertEquals(WolverineAddrs.DISCONNECT_DEVICE.first.toByte(), disconnect[0])
    assertEquals(WolverineAddrs.DISCONNECT_DEVICE.second.toByte(), disconnect[1])
    assertEquals(BmapProtocol.OP_START.toByte(), disconnect[2])
    assertEquals(6.toByte(), disconnect[3])
    assertTrue(disconnect.copyOfRange(4, 10).contentEquals(macBytes))
  }

  @Test
  fun pairing_waits_for_terminal_result_and_surfaces_its_error() {
    val transport =
      FakeByteTransport { request ->
        val fb = request[0].toInt() and 0xFF
        val fn = request[1].toInt() and 0xFF
        BmapProtocol.packet(fb, fn, BmapProtocol.OP_PROCESSING) +
          BmapProtocol.packet(fb, fn, BmapProtocol.OP_ERROR, byteArrayOf(0x01))
      }
    val client = BmapClient(transport)
    client.connect()

    val error =
      runCatching { client.enterPairing() }.exceptionOrNull()
        ?: error("Expected pairing to fail")

    assertTrue(error.message!!.contains("Pairing"))
  }

  @Test
  fun mutation_rejects_an_unrelated_notification_as_its_response() {
    val transport =
      FakeByteTransport { _ ->
        BmapProtocol.packet(
          WolverineAddrs.BATTERY.first,
          WolverineAddrs.BATTERY.second,
          BmapProtocol.OP_STATUS,
          byteArrayOf(50),
        )
      }
    val client = BmapClient(transport)
    client.connect()

    val error =
      runCatching { client.setMultipoint(true) }.exceptionOrNull()
        ?: error("Expected unrelated notification to be rejected")

    assertTrue(error.message!!.contains("no correlacionada"))
  }

  @Test
  fun mutation_does_not_hide_an_error_followed_by_status() {
    val transport =
      FakeByteTransport { request ->
        val fb = request[0].toInt() and 0xFF
        val fn = request[1].toInt() and 0xFF
        BmapProtocol.packet(fb, fn, BmapProtocol.OP_ERROR, byteArrayOf(1)) +
          BmapProtocol.packet(fb, fn, BmapProtocol.OP_STATUS)
      }
    val client = BmapClient(transport)
    client.connect()

    val error = runCatching { client.setMultipoint(true) }.exceptionOrNull()

    assertTrue(error?.message.orEmpty().contains("Multipoint"))
  }

  @Test
  fun transport_control_sends_audio_management_start() {
    val transport =
      FakeByteTransport { request ->
        val fb = request[0].toInt() and 0xFF
        val fn = request[1].toInt() and 0xFF
        BmapProtocol.packet(fb, fn, BmapProtocol.OP_RESULT)
      }
    val client = BmapClient(transport)
    client.connect()

    client.sendTransportControl(AudioControlValue.PAUSE)
    client.sendTransportControl(AudioControlValue.TRACK_FORWARD)

    assertEquals(2, transport.sent.size)
    val pause = transport.sent[0]
    assertEquals(WolverineAddrs.AUDIO_CONTROL.first.toByte(), pause[0])
    assertEquals(WolverineAddrs.AUDIO_CONTROL.second.toByte(), pause[1])
    assertEquals(BmapProtocol.OP_START.toByte(), pause[2])
    assertEquals(1.toByte(), pause[3])
    assertEquals(AudioControlValue.PAUSE.toByte(), pause[4])
    assertEquals(AudioControlValue.TRACK_FORWARD.toByte(), transport.sent[1][4])
  }

  @Test
  fun fetch_now_playing_parses_start_status_result_like_bose() {
    val title = "RECORDS"
    val artist = "Artist Name"
    val transport =
      FakeByteTransport { request ->
        val fb = request[0].toInt() and 0xFF
        val fn = request[1].toInt() and 0xFF
        val op = request[2].toInt() and 0x0F
        require(fb == 5 && fn == 6 && op == BmapProtocol.OP_START)
        BmapProtocol.packet(5, 6, BmapProtocol.OP_PROCESSING) +
          BmapProtocol.packet(
            5,
            6,
            BmapProtocol.OP_STATUS,
            byteArrayOf(NowPlayingAttribute.SONG_TITLE.toByte()) + title.toByteArray(),
          ) +
          BmapProtocol.packet(
            5,
            6,
            BmapProtocol.OP_STATUS,
            byteArrayOf(NowPlayingAttribute.ARTIST.toByte()) + artist.toByteArray(),
          ) +
          BmapProtocol.packet(5, 6, BmapProtocol.OP_RESULT)
      }
    val client = BmapClient(transport)
    client.connect()

    val track = client.fetchNowPlaying()
    assertEquals("RECORDS", track?.title)
    assertEquals("Artist Name", track?.artist)
    assertEquals(6, track?.functionId)
  }

  @Test
  fun parse_now_playing_exchange_clears_on_processing() {
    val packets =
      listOf(
        BmapPacket(
          5,
          6,
          BmapProtocol.OP_STATUS,
          byteArrayOf(NowPlayingAttribute.SONG_TITLE.toByte()) + "Old".toByteArray(),
        ),
        BmapPacket(5, 6, BmapProtocol.OP_PROCESSING, ByteArray(0)),
        BmapPacket(
          5,
          6,
          BmapProtocol.OP_STATUS,
          byteArrayOf(NowPlayingAttribute.SONG_TITLE.toByte()) + "New".toByteArray(),
        ),
        BmapPacket(5, 6, BmapProtocol.OP_RESULT, ByteArray(0)),
      )
    val track = BmapClient(FakeByteTransport()).parseNowPlayingExchange(packets)
    assertEquals("New", track?.title)
  }

  @Test
  fun source_connection_commands_accept_processing_then_status() {
    val mac = "AA:BB:CC:DD:EE:FF"
    val transport =
      FakeByteTransport { request ->
        val fb = request[0].toInt() and 0xFF
        val fn = request[1].toInt() and 0xFF
        BmapProtocol.packet(fb, fn, BmapProtocol.OP_PROCESSING) +
          BmapProtocol.packet(fb, fn, BmapProtocol.OP_STATUS)
      }
    val client = BmapClient(transport)
    client.connect()

    client.connectPairedDevice(mac)
    client.disconnectPairedDevice(mac)
  }

  @Test
  fun audio_mutation_requires_current_complete_settings_instead_of_inventing_defaults() {
    val transport = FakeByteTransport()
    val client = BmapClient(transport)
    client.connect()

    val error = runCatching { client.setAnc(false) }.exceptionOrNull()

    assertTrue(error?.message.orEmpty().contains("actuales no disponibles"))
    assertEquals(1, transport.sent.size)
    assertEquals(BmapProtocol.OP_GET, transport.sent.single()[2].toInt() and 0x0F)
  }

  @Test
  fun audio_mutation_preserves_unrelated_known_fields() {
    var writtenPayload: ByteArray? = null
    val transport =
      FakeByteTransport { request ->
        val fb = request[0].toInt() and 0xFF
        val fn = request[1].toInt() and 0xFF
        val op = request[2].toInt() and 0x0F
        val payload =
          if (op == BmapProtocol.OP_GET) {
            byteArrayOf(5, 1, 2, 1, 1)
          } else {
            request.copyOfRange(4, request.size).also { writtenPayload = it }
          }
        BmapProtocol.packet(fb, fn, BmapProtocol.OP_STATUS, payload)
      }
    val client = BmapClient(transport)
    client.connect()

    client.setAnc(false)

    assertTrue(writtenPayload!!.contentEquals(byteArrayOf(5, 1, 2, 1, 0)))
  }

  @Test
  fun volume_mutation_requires_the_device_maximum_instead_of_assuming_one() {
    val transport = FakeByteTransport()
    val client = BmapClient(transport)
    client.connect()

    val error = runCatching { client.setVolume(10) }.exceptionOrNull()

    assertTrue(error?.message.orEmpty().contains("actual no disponible"))
    assertEquals(1, transport.sent.size)
    assertEquals(BmapProtocol.OP_GET, transport.sent.single()[2].toInt() and 0x0F)
  }
}
