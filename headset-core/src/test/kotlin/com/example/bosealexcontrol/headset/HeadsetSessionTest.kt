package com.example.bosealexcontrol.headset

import com.example.bosealexcontrol.bmap.BmapProtocol
import com.example.bosealexcontrol.bmap.ByteTransport
import com.example.bosealexcontrol.bmap.FakeByteTransport
import com.example.bosealexcontrol.bmap.WolverineAddrs
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadsetSessionTest {
  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun mutation_is_reflected_optimistically_without_a_busy_state() = runTest {
    val transport = FakeByteTransport()
    val directory = testDirectory { transport }
    val session =
      HeadsetSession(
        directory = directory,
        settings = testSettings(),
        scope = this,
        io = StandardTestDispatcher(testScheduler),
      )

    session.connect("10:20:30:40:50:60")
    advanceUntilIdle()
    session.apply(HeadsetCommand.SetVolume(19))

    assertEquals(19, session.state.value.snapshot?.volume?.level)
    assertFalse(session.state.value.busy)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun successful_source_mutation_refreshes_without_reopening_the_transport() = runTest {
    val transport = FakeByteTransport()
    var transportOpenCount = 0
    val directory =
      object : DeviceDirectory {
        override fun isBluetoothEnabled() = true

        override fun bondedDevices() = listOf(BondedDevice("Bose", "10:20:30:40:50:60"))

        override fun openTransport(address: String): ByteTransport {
          transportOpenCount += 1
          return transport
        }
      }
    val settings =
      object : SessionSettings {
        override var lastAddress: String? = null
        override var autoConnect: Boolean = false
      }
    val session =
      HeadsetSession(
        directory = directory,
        settings = settings,
        scope = this,
        io = StandardTestDispatcher(testScheduler),
      )

    session.connect("10:20:30:40:50:60")
    advanceUntilIdle()
    session.apply(HeadsetCommand.SetMultipoint(true))
    advanceUntilIdle()

    assertEquals(1, transportOpenCount)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun source_mutation_reopens_transport_when_strict_refresh_detects_a_drop() = runTest {
    var transportOpenCount = 0
    var dropReads = false
    val directory =
      object : DeviceDirectory {
        override fun isBluetoothEnabled() = true

        override fun bondedDevices() = listOf(BondedDevice("Bose", "10:20:30:40:50:60"))

        override fun openTransport(address: String): ByteTransport {
          transportOpenCount += 1
          if (transportOpenCount > 1) return FakeByteTransport()
          return FakeByteTransport { request ->
            if (dropReads) throw IOException("transport dropped")
            val operator = request[2].toInt() and 0x0F
            if (
              (request[0].toInt() and 0xFF) == WolverineAddrs.MULTIPOINT.first &&
                (request[1].toInt() and 0xFF) == WolverineAddrs.MULTIPOINT.second &&
                operator == BmapProtocol.OP_SETGET
            ) {
              dropReads = true
            }
            BmapProtocol.packet(
              request[0].toInt() and 0xFF,
              request[1].toInt() and 0xFF,
              BmapProtocol.OP_STATUS,
            )
          }
        }
      }
    val settings =
      object : SessionSettings {
        override var lastAddress: String? = null
        override var autoConnect: Boolean = false
      }
    val session =
      HeadsetSession(
        directory = directory,
        settings = settings,
        scope = this,
        io = StandardTestDispatcher(testScheduler),
      )

    session.connect("10:20:30:40:50:60")
    advanceUntilIdle()
    session.apply(HeadsetCommand.SetMultipoint(true))
    advanceUntilIdle()

    assertEquals(2, transportOpenCount)
    assertEquals(true, session.state.value.connected)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun rapid_anc_toggles_do_not_run_full_snapshot_between_writes() = runTest {
    var audioSettingsWrites = 0
    var totalPackets = 0
    val transport =
      FakeByteTransport { request ->
        totalPackets += 1
        val fb = request[0].toInt() and 0xFF
        val fn = request[1].toInt() and 0xFF
        val op = request[2].toInt() and 0x0F
        if (
          fb == WolverineAddrs.AUDIO_SETTINGS.first &&
            fn == WolverineAddrs.AUDIO_SETTINGS.second &&
            op == BmapProtocol.OP_SETGET
        ) {
          audioSettingsWrites += 1
        }
        val payload =
          when ((fb to fn)) {
            WolverineAddrs.AUDIO_SETTINGS -> byteArrayOf(5, 0, 0, 0, 1)
            WolverineAddrs.VOLUME -> byteArrayOf(7, 7, 0, 0, 31)
            WolverineAddrs.MULTIPOINT -> byteArrayOf(2)
            else -> ByteArray(0)
          }
        BmapProtocol.packet(fb, fn, BmapProtocol.OP_STATUS, payload)
      }
    val session =
      HeadsetSession(
        directory = testDirectory { transport },
        settings = testSettings(),
        scope = this,
        io = StandardTestDispatcher(testScheduler),
      )

    session.connect("10:20:30:40:50:60")
    advanceUntilIdle()
    val packetsAfterConnect = totalPackets
    audioSettingsWrites = 0

    session.apply(HeadsetCommand.SetAnc(true))
    session.apply(HeadsetCommand.SetAnc(false))
    advanceUntilIdle()

    // Rapid toggles coalesce to the latest write; no full-device snapshot between them.
    assertEquals("expected a single coalesced ANC write", 1, audioSettingsWrites)
    assertEquals(false, session.state.value.snapshot?.ancOn)
    val packetsForMutations = totalPackets - packetsAfterConnect
    assertTrue(
      "too many packets for coalesced ANC toggles: $packetsForMutations",
      packetsForMutations <= 3,
    )
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun connect_to_same_address_reuses_live_transport() = runTest {
    var openCount = 0
    val transport = FakeByteTransport()
    val directory =
      object : DeviceDirectory {
        override fun isBluetoothEnabled() = true

        override fun bondedDevices() = listOf(BondedDevice("Bose", "10:20:30:40:50:60"))

        override fun openTransport(address: String): ByteTransport {
          openCount += 1
          return transport
        }
      }
    val session =
      HeadsetSession(
        directory = directory,
        settings = testSettings(),
        scope = this,
        io = StandardTestDispatcher(testScheduler),
      )

    session.connect("10:20:30:40:50:60")
    advanceUntilIdle()
    assertTrue(session.state.value.connected)
    assertEquals(1, openCount)

    session.connect("10:20:30:40:50:60")
    advanceUntilIdle()
    assertTrue(session.state.value.connected)
    assertEquals(1, openCount)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun refresh_bonded_with_auto_connect_skips_when_already_live() = runTest {
    var openCount = 0
    val transport = FakeByteTransport()
    val settings = testSettings().also { it.autoConnect = true; it.lastAddress = "10:20:30:40:50:60" }
    val directory =
      object : DeviceDirectory {
        override fun isBluetoothEnabled() = true

        override fun bondedDevices() = listOf(BondedDevice("Bose", "10:20:30:40:50:60"))

        override fun openTransport(address: String): ByteTransport {
          openCount += 1
          return transport
        }
      }
    val session =
      HeadsetSession(
        directory = directory,
        settings = settings,
        scope = this,
        io = StandardTestDispatcher(testScheduler),
      )

    session.connect("10:20:30:40:50:60")
    advanceUntilIdle()
    assertEquals(1, openCount)

    session.refreshBonded(triggerAutoConnect = true)
    advanceUntilIdle()
    assertEquals(1, openCount)
  }

  private fun testDirectory(open: () -> ByteTransport): DeviceDirectory =
    object : DeviceDirectory {
      override fun isBluetoothEnabled() = true

      override fun bondedDevices() = listOf(BondedDevice("Bose", "10:20:30:40:50:60"))

      override fun openTransport(address: String) = open()
    }

  private fun testSettings(): SessionSettings =
    object : SessionSettings {
      override var lastAddress: String? = null
      override var autoConnect: Boolean = false
    }
}
