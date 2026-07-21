package com.example.bosealexcontrol.bmap

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BmapExchangeTest {
  @Test
  fun reconstructs_a_frame_split_across_reads() {
    val response = BmapProtocol.packet(5, 4, BmapProtocol.OP_STATUS, byteArrayOf(1, 0, 7))
    val transport =
      FakeByteTransport(
        splitResponse = { listOf(response.copyOfRange(0, 2), response.copyOfRange(2, 5), response.copyOfRange(5, response.size)) },
        handler = { response },
      )
    transport.connect()

    val packets =
      BmapExchange(transport).transact(
        request = BmapProtocol.packet(5, 4, BmapProtocol.OP_GET),
        fblock = 5,
        function = 4,
      )

    assertEquals(1, packets.size)
    assertTrue(packets.single().payload.contentEquals(byteArrayOf(1, 0, 7)))
  }

  @Test
  fun waits_for_result_and_keeps_all_status_frames() {
    val response =
      BmapProtocol.packet(5, 6, BmapProtocol.OP_PROCESSING) +
        BmapProtocol.packet(5, 6, BmapProtocol.OP_STATUS, byteArrayOf(0) + "Title".toByteArray()) +
        BmapProtocol.packet(5, 6, BmapProtocol.OP_STATUS, byteArrayOf(1) + "Artist".toByteArray()) +
        BmapProtocol.packet(5, 6, BmapProtocol.OP_RESULT)
    val transport =
      FakeByteTransport(
        splitResponse = { bytes -> bytes.toList().chunked(3).map { it.toByteArray() } },
        handler = { response },
      )
    transport.connect()

    val packets =
      BmapExchange(transport).transact(
        request = BmapProtocol.packet(5, 6, BmapProtocol.OP_START),
        fblock = 5,
        function = 6,
        completion = BmapExchange.Completion.UntilResult,
      )

    assertEquals(
      listOf(
        BmapProtocol.OP_PROCESSING,
        BmapProtocol.OP_STATUS,
        BmapProtocol.OP_STATUS,
        BmapProtocol.OP_RESULT,
      ),
      packets.map { it.operator },
    )
  }

  @Test
  fun preserves_an_unrelated_frame_instead_of_correlating_it() {
    val unrelated = BmapProtocol.packet(2, 2, BmapProtocol.OP_STATUS, byteArrayOf(90))
    val matching = BmapProtocol.packet(5, 4, BmapProtocol.OP_STATUS, byteArrayOf(1, 0, 0))
    val transport = FakeByteTransport { unrelated + matching }
    transport.connect()
    val exchange = BmapExchange(transport)

    exchange.transact(
      request = BmapProtocol.packet(5, 4, BmapProtocol.OP_GET),
      fblock = 5,
      function = 4,
    )

    assertEquals(listOf(2 to 2), exchange.takeUnsolicited().map { it.fblock to it.func })
  }

  @Test
  fun reports_a_truncated_response() {
    val transport = FakeByteTransport { byteArrayOf(5, 4, BmapProtocol.OP_STATUS.toByte(), 3, 1) }
    transport.connect()

    val error =
      runCatching {
          BmapExchange(transport, responseTimeoutMs = 1).transact(
            request = BmapProtocol.packet(5, 4, BmapProtocol.OP_GET),
            fblock = 5,
            function = 4,
          )
        }
        .exceptionOrNull()

    assertTrue(error is IOException)
    assertTrue(error?.message.orEmpty().contains("truncada"))
  }
}
