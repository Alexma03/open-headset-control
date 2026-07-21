package com.example.bosealexcontrol.ui.main

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.example.bosealexcontrol.shell.ConnectionChrome
import com.example.bosealexcontrol.shell.ConnectionPhase
import com.example.bosealexcontrol.shell.EqChrome
import com.example.bosealexcontrol.shell.FullControlsChrome
import com.example.bosealexcontrol.shell.SheetAnchor
import com.example.bosealexcontrol.shell.SheetChrome
import com.example.bosealexcontrol.shell.SheetDestination
import com.example.bosealexcontrol.shell.ShellModel
import com.example.bosealexcontrol.theme.BoseAlexControlTheme
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertTrue

class MainScreenTest {
  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun showsTitle() {
    composeTestRule.setContent {
      BoseAlexControlTheme {
        HeadsetShellScaffold(
          model = ShellModel(statusMessage = "Listo"),
          onIntent = {},
        )
      }
    }
    composeTestRule.onNodeWithText("Bose Headphones").assertIsDisplayed()
  }

  @Test
  fun homeIsNotObscuredByAnIdleSheet() {
    composeTestRule.setContent {
      BoseAlexControlTheme(darkTheme = false) {
        HeadsetShellScaffold(
          model = ShellModel(statusMessage = "Listo"),
          onIntent = {},
        )
      }
    }

    assertTrue(
      composeTestRule.onAllNodesWithText("Elige un ajuste en la rejilla").fetchSemanticsNodes().isEmpty(),
    )
  }

  @Test
  fun opensAppearanceSettingsFromTheHomeScreen() {
    composeTestRule.setContent {
      BoseAlexControlTheme(darkTheme = false) {
        HeadsetShellScaffold(
          model = ShellModel(statusMessage = "Listo"),
          onIntent = {},
        )
      }
    }

    composeTestRule.onNodeWithContentDescription("Ajustes").performClick()
    composeTestRule.onNodeWithText("Apariencia").assertIsDisplayed()
    composeTestRule.onNodeWithText("Claro").assertIsDisplayed()
    composeTestRule.onNodeWithText("Oscuro").assertIsDisplayed()
  }

  @Test
  fun equalizerStartsFromTheHeadsetValues() {
    composeTestRule.setContent {
      BoseAlexControlTheme(darkTheme = false) {
        HeadsetShellScaffold(
          model =
            ShellModel(
              connection = ConnectionChrome(phase = ConnectionPhase.Connected),
              full = FullControlsChrome(eq = EqChrome(3, -2, 1)),
              sheet =
                SheetChrome(
                  destination = SheetDestination.Equalizer,
                  anchor = SheetAnchor.Expanded,
                ),
            ),
          onIntent = {},
        )
      }
    }

    composeTestRule.onNodeWithText("+3").assertIsDisplayed()
    composeTestRule.onNodeWithText("-2").assertIsDisplayed()
    composeTestRule.onNodeWithText("+1").assertIsDisplayed()
  }
}
