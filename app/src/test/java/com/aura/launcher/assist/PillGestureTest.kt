package com.aura.launcher.assist

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.aura.launcher.ai.AssistState
import com.aura.launcher.ui.theme.AuraTheme
import com.aura.launcher.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The pill as a walkie-talkie: held, letting go sends; tapped, it listens hands-free. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class PillGestureTest {

    @get:Rule
    val rule = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun pill() = rule.setContent {
        AuraTheme(mode = ThemeMode.PAPER) {
            AssistScreen(
                state = AssistState(),
                ear = Ear(),
                notReady = false,
                onTalk = { calls += "talk" },
                onStopTalking = { calls += "send" },
                onSend = {},
                onOpen = {},
                onSetup = {},
                onClose = {},
                onHold = { calls += if (it) "hold" else "let go" },
            )
        }
    }

    @Test fun holdingTalksAndLettingGoSends() {
        pill()
        rule.onNodeWithText("Segure para falar").performTouchInput {
            down(center)
            advanceEventTime(900)
            up()
        }
        rule.waitForIdle()
        assertEquals(listOf("talk", "hold", "let go", "send"), calls)
    }

    @Test fun aShortTapListensUntilAPause() {
        pill()
        rule.onNodeWithText("Segure para falar").performTouchInput {
            down(center)
            advanceEventTime(80)
            up()
        }
        rule.waitForIdle()
        assertEquals(listOf("talk", "hold", "let go"), calls)
    }
}
