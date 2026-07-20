package com.example.bosealexcontrol.bmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BmapProtocolTest {
  @Test
  fun packet_and_parse_roundTrip() {
    val payload = byteArrayOf(7, 0)
    val bytes = BmapProtocol.packet(31, 3, BmapProtocol.OP_START, payload)
    assertEquals(6, bytes.size)
    assertEquals(31.toByte(), bytes[0])
    assertEquals(3.toByte(), bytes[1])
    assertEquals(5.toByte(), bytes[2])
    assertEquals(2.toByte(), bytes[3])

    val parsed = BmapProtocol.parseAll(bytes)
    assertEquals(1, parsed.size)
    assertEquals(31, parsed[0].fblock)
    assertEquals(3, parsed[0].func)
    assertEquals(BmapProtocol.OP_START, parsed[0].operator)
    assertTrue(parsed[0].payload.contentEquals(payload))
  }

  @Test
  fun audioSettings_payload() {
    val settings = AudioSettings(5, false, 0, false, true)
    val round = AudioSettings.fromPayload(settings.toPayload())
    assertEquals(settings, round)
  }
}
