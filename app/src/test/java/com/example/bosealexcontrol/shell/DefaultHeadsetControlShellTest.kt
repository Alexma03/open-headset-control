package com.example.bosealexcontrol.shell

import com.example.bosealexcontrol.bmap.BmapProtocol
import com.example.bosealexcontrol.bmap.ByteTransport
import com.example.bosealexcontrol.bmap.FakeByteTransport
import com.example.bosealexcontrol.bmap.WolverineAddrs
import com.example.bosealexcontrol.headset.BondedDevice
import com.example.bosealexcontrol.headset.DeviceDirectory
import com.example.bosealexcontrol.headset.HeadsetSession
import com.example.bosealexcontrol.headset.SessionSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultHeadsetControlShellTest {
  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun projects_environment_and_translates_full_control_intents() = runTest {
    var audioSettings = byteArrayOf(5, 0, 0, 0, 1)
    val transport =
      FakeByteTransport { request ->
        val fb = request[0].toInt() and 0xFF
        val fn = request[1].toInt() and 0xFF
        val op = request[2].toInt() and 0x0F
        if ((fb to fn) == WolverineAddrs.AUDIO_SETTINGS && op == BmapProtocol.OP_SETGET) {
          audioSettings = request.copyOfRange(4, request.size)
        }
        val payload =
          when (fb to fn) {
            WolverineAddrs.AUDIO_SETTINGS -> audioSettings
            WolverineAddrs.VOLUME -> byteArrayOf(7, 7, 0, 0, 31)
            else -> ByteArray(0)
          }
        BmapProtocol.packet(fb, fn, BmapProtocol.OP_STATUS, payload)
      }
    val session =
      HeadsetSession(
        directory =
          object : DeviceDirectory {
            override fun isBluetoothEnabled() = true
            override fun bondedDevices() =
              listOf(BondedDevice("Bose", "10:20:30:40:50:60"))
            override fun openTransport(address: String): ByteTransport = transport
          },
        settings =
          object : SessionSettings {
            override var lastAddress: String? = null
            override var autoConnect: Boolean = false
          },
        scope = this,
        io = StandardTestDispatcher(testScheduler),
      )
    val environment =
      MutableStateFlow(
        ShellEnvironment(
          localTitle = "Local song",
          localArtist = "Local artist",
          localMediaAccess = true,
        ),
      )
    val shell = DefaultHeadsetControlShell(session, this, environment)

    session.connect("10:20:30:40:50:60")
    advanceUntilIdle()
    shell.dispatch(ShellIntent.SetWind(true))
    advanceUntilIdle()

    assertEquals(true, shell.model.value.full.windBlock)
    assertTrue(shell.model.value.quick.modeOptions.isNotEmpty())
    assertEquals(true, shell.model.value.connection.localMediaAccess)
    shell.close()
    session.close()
  }
}
