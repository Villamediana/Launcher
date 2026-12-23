package com.aura.launcher

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.aura.launcher.data.HomeLayout
import com.aura.launcher.data.HomeWidget
import com.aura.launcher.ui.home.WidgetBoard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class WidgetBoardMoveTest {
    @get:Rule val rule = createComposeRule()

    private fun drag(widget: HomeWidget, by: Float) {
        rule.onNodeWithTag(widget.id).performTouchInput { down(center); advanceEventTime(700) }
        rule.mainClock.advanceTimeBy(700)
        rule.onNodeWithTag(widget.id).performTouchInput { repeat(10) { moveBy(Offset(0f, by / 10)) }; up() }
        rule.mainClock.advanceTimeBy(1_000)
    }

    /** Move one, then another: the second move starts from where the first one left things. */
    @Test fun aSecondMoveKeepsTheFirst() {
        rule.mainClock.autoAdvance = false
        val a = HomeWidget.CLOCK; val b = HomeWidget.CALENDAR; val c = HomeWidget.NOTIFICATIONS
        var order by mutableStateOf(listOf(a, b, c))
        rule.setContent {
            // As the home screen does it: the move is worked out from the order this frame was drawn with.
            val drawn = order
            WidgetBoard(drawn, editing = false, onEditingChange = {}, onMove = { w, to -> order = HomeLayout.move(drawn, w, to) }) {
                Box(Modifier.testTag(it.id).fillMaxWidth().height(100.dp))
            }
        }
        rule.mainClock.advanceTimeBy(500)
        drag(b, 160f)
        assertEquals(listOf(a, c, b), order)
        drag(a, 160f)
        assertEquals(listOf(c, a, b), order)
    }
}
