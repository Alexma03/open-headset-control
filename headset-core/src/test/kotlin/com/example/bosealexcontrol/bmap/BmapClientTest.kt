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
            WolverineAddrs.CURRENT_MODE -> byteArrayOf(3)
            WolverineAddrs.AUDIO_SETTINGS -> byteArrayOf(5, 0, 0, 1, 1)
            WolverineAddrs.EQ ->
              byteArrayOf(
                0, 0, 3, 0,
                0, 0, (-2).toByte(), 1,
                0, 0, 1, 2,
              )
            WolverineAddrs.VOLUME -> byteArrayOf(7, 7, 0, 0, 31)
            WolverineAddrs.MULTIPOINT -> byteArrayOf(7)
            WolverineAddrs.BUTTONS -> byteArrayOf(0x80.toByte(), 9, 17)
            WolverineAddrs.LIST_DEVICES -> sourceMac
            WolverineAddrs.DEVICE_INFO ->
              sourceMac + byteArrayOf(0x05, 0, 0, 0) + "Galaxy Book".toByteArray()
            WolverineAddrs.SOURCE -> byteArrayOf(0, 0, 1) + sourceMac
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
    assertEquals("Cinema", snapshot.modeName)
    assertEquals(5, snapshot.cncLevel)
    assertEquals(true, snapshot.ancOn)
    assertEquals(true, snapshot.windBlock)
    assertEquals(EqBands(3, -2, 1), snapshot.eq)
    assertEquals(VolumeInfo(6, 30, false), snapshot.volume)
    assertEquals(true, snapshot.multipoint)
    assertEquals(17, snapshot.shortcut?.action)
    assertEquals("10:20:30:40:50:60", snapshot.activeSourceMac)
    assertEquals(1, snapshot.pairedDevices.size)
    assertTrue(snapshot.pairedDevices.single().connected)
  }

  @Test
  fun mode_options_only_include_indices_safe_for_writes() {
    assertEquals(
      listOf(0 to "Quiet", 1 to "Aware", 2 to "Immersion"),
      ModeNames.OPTIONS,
    )
    assertEquals("Cinema", ModeNames.name(3))
    assertEquals("Modo 4", ModeNames.name(4))
  }

  @Test
  fun multipoint_write_uses_bmap_boolean_values() {
    val transport = FakeByteTransport()
    val client = BmapClient(transport)
    client.connect()

    client.setMultipoint(true)
    client.setMultipoint(false)

    val enabled = BmapProtocol.parseAll(transport.sent[0]).single()
    val disabled = BmapProtocol.parseAll(transport.sent[1]).single()
    assertEquals(BmapProtocol.OP_SETGET, enabled.operator)
    assertEquals(0x01, enabled.payload.single().toInt() and 0xFF)
    assertEquals(0x00, disabled.payload.single().toInt() and 0xFF)
  }

  @Test
  fun multipoint_read_uses_the_value_bit_in_the_capability_flags() {
    var flags = 0x06
    val transport =
      FakeByteTransport {
        BmapProtocol.packet(
          WolverineAddrs.MULTIPOINT.first,
          WolverineAddrs.MULTIPOINT.second,
          BmapProtocol.OP_STATUS,
          byteArrayOf(flags.toByte()),
        )
      }
    val client = BmapClient(transport)
    client.connect()

    assertEquals(false, client.multipointEnabled())
    flags = 0x07
    assertEquals(true, client.multipointEnabled())
  }

  @Test
  fun pairing_waits_for_terminal_result_and_surfaces_its_error() {
    val transport =
      FakeByteTransport { request ->
        val processing =
          BmapProtocol.packet(
            WolverineAddrs.PAIRING.first,
            WolverineAddrs.PAIRING.second,
            BmapProtocol.OP_PROCESSING,
          )
        val error =
          BmapProtocol.packet(
            WolverineAddrs.PAIRING.first,
            WolverineAddrs.PAIRING.second,
            BmapProtocol.OP_ERROR,
            byteArrayOf(1),
          )
        processing + error
      }
    val client = BmapClient(transport)
    client.connect()

    var failed = false
    try {
      client.enterPairing()
    } catch (_: java.io.IOException) {
      failed = true
    }

    assertTrue(failed)
    assertTrue(transport.drainRequests.single())
  }

  @Test
  fun mutation_rejects_an_unrelated_notification_as_its_response() {
    val transport =
      FakeByteTransport {
        BmapProtocol.packet(
          WolverineAddrs.BATTERY.first,
          WolverineAddrs.BATTERY.second,
          BmapProtocol.OP_STATUS,
          byteArrayOf(90),
        )
      }
    val client = BmapClient(transport)
    client.connect()

    var failed = false
    try {
      client.setMultipoint(true)
    } catch (_: java.io.IOException) {
      failed = true
    }

    assertTrue(failed)
  }

  @Test
  fun routing_requires_a_terminal_confirmation() {
    val transport =
      FakeByteTransport {
        BmapProtocol.packet(
          WolverineAddrs.ROUTING.first,
          WolverineAddrs.ROUTING.second,
          BmapProtocol.OP_PROCESSING,
        )
      }
    val client = BmapClient(transport)
    client.connect()

    var failed = false
    try {
      client.routeTo("10:20:30:40:50:60")
    } catch (_: java.io.IOException) {
      failed = true
    }

    assertTrue(failed)
  }

  @Test
  fun routing_accepts_only_confirmation_for_the_requested_device() {
    val targetMac = byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x50, 0x60)
    val transport =
      FakeByteTransport {
        val processing =
          BmapProtocol.packet(
            WolverineAddrs.ROUTING.first,
            WolverineAddrs.ROUTING.second,
            BmapProtocol.OP_PROCESSING,
          )
        val result =
          BmapProtocol.packet(
            WolverineAddrs.ROUTING.first,
            WolverineAddrs.ROUTING.second,
            BmapProtocol.OP_RESULT,
            byteArrayOf(0) + targetMac,
          )
        processing + result
      }
    val client = BmapClient(transport)
    client.connect()

    client.routeTo("10:20:30:40:50:60")

    val request = BmapProtocol.parseAll(transport.sent.single()).single()
    assertEquals((byteArrayOf(0x82.toByte()) + targetMac).toList(), request.payload.toList())
  }

  @Test
  fun device_info_ignores_a_delayed_response_for_another_device() {
    val staleMac = byteArrayOf(0x20, 0x30, 0x40, 0x50, 0x60, 0x70)
    val requestedMac = byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x50, 0x60)
    val transport =
      FakeByteTransport { request ->
        val address = (request[0].toInt() and 0xFF) to (request[1].toInt() and 0xFF)
        val stale =
          BmapProtocol.packet(
            address.first,
            address.second,
            BmapProtocol.OP_STATUS,
            staleMac + byteArrayOf(0, 0, 0) + "Otro".toByteArray(),
          )
        val requested =
          BmapProtocol.packet(
            address.first,
            address.second,
            BmapProtocol.OP_STATUS,
            requestedMac + byteArrayOf(1, 0, 0) + "Objetivo".toByteArray(),
          )
        stale + requested
      }
    val client = BmapClient(transport)
    client.connect()

    val device = client.deviceInfo("10:20:30:40:50:60")

    assertEquals("Objetivo", device?.name)
    assertEquals(true, device?.connected)
  }

  @Test
  fun source_connection_commands_use_device_management_operations_and_accept_processing() {
    val transport =
      FakeByteTransport { request ->
        BmapProtocol.packet(
          request[0].toInt() and 0xFF,
          request[1].toInt() and 0xFF,
          BmapProtocol.OP_PROCESSING,
          request.copyOfRange(request.size - 6, request.size),
        )
      }
    val client = BmapClient(transport)
    client.connect()

    client.connectDevice("10:20:30:40:50:60")
    client.disconnectDevice("10:20:30:40:50:60")

    val connect = BmapProtocol.parseAll(transport.sent[0]).single()
    val disconnect = BmapProtocol.parseAll(transport.sent[1]).single()
    assertEquals(WolverineAddrs.CONNECT_DEVICE.first, connect.fblock)
    assertEquals(WolverineAddrs.CONNECT_DEVICE.second, connect.func)
    assertEquals(
      byteArrayOf(0, 0x10, 0x20, 0x30, 0x40, 0x50, 0x60).toList(),
      connect.payload.toList(),
    )
    assertEquals(WolverineAddrs.DISCONNECT_DEVICE.first, disconnect.fblock)
    assertEquals(WolverineAddrs.DISCONNECT_DEVICE.second, disconnect.func)
    assertEquals(byteArrayOf(0x10, 0x20, 0x30, 0x40, 0x50, 0x60).toList(), disconnect.payload.toList())
    assertEquals(listOf(true, true), transport.drainRequests)
  }

  @Test
  fun volume_translates_between_android_and_bmap_scales() {
    var nativeLevel = 19
    val transport =
      FakeByteTransport { request ->
        val operator = request[2].toInt() and 0x0F
        if (operator == BmapProtocol.OP_GET) {
          BmapProtocol.packet(
            WolverineAddrs.VOLUME.first,
            WolverineAddrs.VOLUME.second,
            BmapProtocol.OP_STATUS,
            byteArrayOf(nativeLevel.toByte(), nativeLevel.toByte(), 0, 0, 31),
          )
        } else {
          nativeLevel = request[4].toInt() and 0xFF
          BmapProtocol.packet(
            WolverineAddrs.VOLUME.first,
            WolverineAddrs.VOLUME.second,
            BmapProtocol.OP_STATUS,
            byteArrayOf(nativeLevel.toByte()),
          )
        }
      }
    val client = BmapClient(transport)
    client.connect()

    assertEquals(VolumeInfo(18, 30, false), client.volume())

    client.setVolume(17)
    assertEquals(18, transport.sent.last()[4].toInt() and 0xFF)

    client.setVolume(0)
    assertEquals(0, transport.sent.last()[4].toInt() and 0xFF)

    client.setVolume(30)
    assertEquals(31, transport.sent.last()[4].toInt() and 0xFF)
  }
}
