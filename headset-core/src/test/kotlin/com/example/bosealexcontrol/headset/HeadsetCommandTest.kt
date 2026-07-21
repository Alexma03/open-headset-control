package com.example.bosealexcontrol.headset

import org.junit.Assert.assertTrue
import org.junit.Test

class HeadsetCommandTest {
  @Test
  fun rejects_values_that_cannot_be_serialized_safely() {
    val invalidCommands =
      listOf<() -> HeadsetCommand>(
        { HeadsetCommand.SetMode(32) },
        { HeadsetCommand.SetCnc(-1) },
        { HeadsetCommand.SetVolume(-1) },
        { HeadsetCommand.SetSpatial(3) },
        { HeadsetCommand.SetEq(-11, 0, 0) },
        { HeadsetCommand.SetShortcut(256) },
        { HeadsetCommand.ConnectPaired("not-an-address") },
      )

    invalidCommands.forEach { command ->
      assertTrue(runCatching(command).exceptionOrNull() is IllegalArgumentException)
    }
  }
}
