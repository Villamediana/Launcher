package com.aura.launcher.assist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.aura.launcher.ai.AssistState
import com.aura.launcher.ai.Turn
import com.aura.launcher.ui.theme.AuraTheme
import com.aura.launcher.ui.theme.ThemeMode
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** With the keyboard up (little height left) a long card shrinks, and the box to write in stays in sight. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class KeyboardRoomTest {

    @get:Rule
    val rule = createComposeRule()

    @After fun reset() { AssistDraft.typing.value = false; AssistDraft.text.value = "" }

    @Test fun theWritingBoxStaysAboveTheKeyboard() {
        AssistDraft.typing.value = true
        AssistDraft.text.value = "meu número é"
        val long = (1..40).joinToString("\n\n") { "Parágrafo $it de uma resposta bem longa." }
        rule.setContent {
            AuraTheme(mode = ThemeMode.PAPER) {
                // What is left of a phone screen above an open keyboard.
                Box(Modifier.height(380.dp)) {
                    AssistScreen(AssistState(listOf(Turn("Pareia o WhatsApp", answer = long, done = true))), Ear(), false, {}, {}, {}, {}, {}, {})
                }
            }
        }
        rule.onNodeWithText("meu número é").assertIsDisplayed()
    }
}
