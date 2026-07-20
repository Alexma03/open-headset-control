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
    assertEquals(true, snapshot.ancOn)
    assertEquals(true, snapshot.windBlock)
    assertEquals(EqBands(3, -2, 1), snapshot.eq)
    assertEquals(VolumeInfo(7, 31, false), snapshot.volume)
    assertEquals(true, snapshot.multipoint)
    assertEquals(17, snapshot.shortcut?.action)
    assertEquals("10:20:30:40:50:60", snapshot.activeSourceMac)
    assertEquals(1, snapshot.pairedDevices.size)
    assertTrue(snapshot.pairedDevices.single().connected)
  }
}
