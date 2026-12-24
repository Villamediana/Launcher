package com.aura.launcher.assist

import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import com.aura.launcher.ai.AssistState
import com.aura.launcher.ui.theme.AuraTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What was sent is gone from the box: the pencil opens it empty. What was not sent is still there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class DraftAfterSendingTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun reset() { AssistDraft.typing.value = false; AssistDraft.text.value = "" }

    private val sent = mutableListOf<String>()

    /** As a keyboard does it: the words stay underlined, still being composed, until something ends them. */
    private fun compose(text: String) {
        rule.waitForIdle()
        rule.runOnUiThread {
            val box = rule.activity.window.decorView.findFocus()
            box.onCreateInputConnection(EditorInfo())!!.setComposingText(text, 1)
        }
        rule.waitForIdle()
    }

    private fun write(text: String) {
        rule.setContent { AuraTheme { AssistScreen(AssistState(), Ear(), false, {}, {}, { sent += it }, {}, {}, {}) } }
        rule.onNodeWithContentDescription("Digitar").performClick()
        compose(text)
        assertEquals(text, AssistDraft.text.value)
    }

    private fun gone() {
        rule.waitForIdle()
        assertFalse(AssistDraft.typing.value)
        assertEquals("", AssistDraft.text.value)
    }

    @Test fun byTheArrow() {
        write("que horas são")
        rule.onNodeWithContentDescription("Enviar").performClick()
        gone()
        assertEquals(listOf("que horas são"), sent)
    }

    @Test fun byTheKeyboard() {
        write("que horas são")
        rule.onNode(hasSetTextAction()).performImeAction()
        gone()
        assertEquals(listOf("que horas são"), sent)
    }

    @Test fun closedHalfway() {
        write("lembrar de")
        // The button pressed again: back to the pill, with the text behind the pencil.
        AssistDraft.typing.value = false
        rule.waitForIdle()
        assertEquals("lembrar de", AssistDraft.text.value)
        rule.onNodeWithContentDescription("Digitar").performClick()
        compose(" pagar")
        assertEquals("lembrar de pagar", AssistDraft.text.value)
    }
}
