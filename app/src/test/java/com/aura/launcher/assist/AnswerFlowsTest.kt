package com.aura.launcher.assist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.aura.launcher.ai.AssistState
import com.aura.launcher.ai.Turn
import com.aura.launcher.ai.Working
import com.aura.launcher.ui.theme.AuraTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Words that arrive on every frame are written as they come, not all at once when they stop. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class AnswerFlowsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aFastAnswerIsWrittenWhileItArrives() {
        rule.mainClock.autoAdvance = false
        val question = Turn("conta", answer = "Começo")
        var state by mutableStateOf(AssistState(listOf(question), Working.THINKING))
        rule.setContent {
            AuraTheme { AssistScreen(state, Ear(), notReady = false, onTalk = {}, onStopTalking = {}, onSend = {}, onOpen = {}, onSetup = {}, onClose = {}) }
        }
        repeat(60) { n ->
            state = state.copy(turns = listOf(state.turns.last().let { it.copy(answer = it.answer + " palavra$n") }))
            rule.mainClock.advanceTimeByFrame()
        }
        // Still arriving, a second in: the first words have long been on the card.
        assertTrue(rule.onAllNodesWithText("palavra10", substring = true).fetchSemanticsNodes().isNotEmpty())
    }
}
