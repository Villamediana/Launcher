package com.aura.launcher.notes

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.AuraApp
import com.aura.launcher.ui.theme.AuraTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR-w393dp-h852dp-xhdpi")
class NotesScreenTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var open by mutableStateOf<Int?>(null)

    // The screen alone: launched as the test's own activity, one with a task of its own is never seen closing.
    @Before fun show() = rule.setContent { AuraTheme { NotesScreen(notes, lists = true, open, onOpen = { open = it }, onShare = {}, onLeave = {}) } }

    private val app: AuraApp get() = ApplicationProvider.getApplicationContext()
    private val notes get() = app.notes
    private fun lines(id: Int) = notes.get(id)!!.items!!.map { (if (it.done) "x " else "- ") + it.text }

    @After fun clean() { notes.all.value.toList().forEach { notes.remove(it.id) } }

    @Test fun aListMadeByHand() {
        rule.onNodeWithText("Nenhuma lista").assertExists()
        rule.onNodeWithContentDescription("Nova lista").performClick()
        rule.onNodeWithTag("title").performClick()
        rule.onNode(hasSetTextAction() and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("title"))).performTextInput("Compras")
        rule.onNodeWithTag("new").performTextInput("Leite")
        rule.onNodeWithTag("new").performImeAction()
        // Colado de outro lugar: uma linha, uma coisa.
        rule.onNodeWithTag("new").performTextInput("Pão\nOvos\n")
        rule.onNodeWithTag("new").performTextInput("Café")
        val id = notes.list().single().id
        assertEquals(id, open)
        rule.onNodeWithTag("tick:Pão").performClick()
        rule.onNodeWithText("FEITOS · 1").assertExists()
        // O que ficou escrito sem Enter também vai.
        rule.onNodeWithContentDescription("Voltar").performClick()
        assertEquals(listOf("- Leite", "x Pão", "- Ovos", "- Café"), lines(id))
        rule.onNodeWithText("1/4").assertExists()
        assertNull(open)
    }

    @Test fun whatTheAssistantChangesShowsUpOnTheOpenPage() {
        val l = notes.add("Mala", items = listOf("Sunga", "Livro"))
        rule.waitForIdle()
        rule.onNodeWithText("Mala").performClick()
        rule.runOnUiThread { notes.change(l.id) { it.plus(listOf("Chinelo")).say(1, "Sunga azul").copy(title = "Mala da praia") } }
        rule.waitForIdle()
        rule.onNode(hasText("Chinelo")).assertExists(); rule.onNode(hasText("Sunga azul")).assertExists(); rule.onNode(hasText("Mala da praia")).assertExists()
        rule.onNode(hasText("Livro") and hasSetTextAction()).performTextReplacement("Livros")
        assertEquals(listOf("- Sunga azul", "- Livros", "- Chinelo"), lines(l.id))
        rule.runOnUiThread { notes.remove(l.id) }
        rule.waitForIdle()
        rule.onNodeWithText("Nenhuma lista").assertExists()
    }

    @Test fun sweptAwayAndBack() {
        val l = notes.add("Feira", items = listOf("Banana")); notes.add("Uma nota", "não é lista")
        rule.waitForIdle()
        rule.onAllNodesWithText("Uma nota").assertCountEquals(0)
        rule.onNodeWithText("Feira").performTouchInput { swipeRight(startX = 0f, endX = 900f) }
        rule.waitForIdle()
        assertNull(notes.get(l.id))
        rule.onNodeWithText("Desfazer").performClick()
        assertEquals("Feira", notes.get(l.id)!!.title)
        rule.onNodeWithText("Feira").assertExists()
    }

    @Test fun oneThingTakenOutByEmptyingIt() {
        val l = notes.add("Feira", items = listOf("Banana", "Uva"))
        rule.waitForIdle()
        rule.onNodeWithText("Feira").performClick()
        rule.onNode(hasText("Banana") and hasSetTextAction()).performTextReplacement("")
        rule.onNodeWithTag("new").performClick()
        rule.waitForIdle()
        assertEquals(listOf("- Uva"), lines(l.id))
    }

    /** Android closes a window to bring it back later with what was being written: it cannot also be on the list. */
    @Test fun closedByAndroidItAddsNothing() {
        val a = notes.add("Feira", items = listOf("Banana"))
        NotesActivity.open(app, a)
        val c = Robolectric.buildActivity(ListsActivity::class.java, shadowOf(app).nextStartedActivity).setup()
        rule.waitForIdle()
        rule.onNodeWithTag("new").performTextInput("Uva")
        rule.waitForIdle()
        c.saveInstanceState(android.os.Bundle()).pause().stop().destroy()
        assertEquals(listOf("- Banana"), lines(a.id))
    }

    @Test fun openedOnOneAndThenOnAnother() {
        val a = notes.add("Feira", items = listOf("Banana")); val b = notes.add("Mala", items = listOf("Sunga"))
        NotesActivity.open(app, a)
        val asked = shadowOf(app).nextStartedActivity
        assertEquals(ListsActivity::class.java.name, asked.component!!.className)
        val c = Robolectric.buildActivity(ListsActivity::class.java, asked).setup()
        rule.waitForIdle()
        assertEquals(a.id, app.openNote!!.invoke())
        NotesActivity.open(app, b)
        c.newIntent(shadowOf(app).nextStartedActivity)
        rule.waitForIdle()
        assertEquals(b.id, app.openNote!!.invoke())
        // Out of sight, it is not what the person means by "this" any more.
        c.pause().stop(); assertNull(app.openNote)
        c.destroy()
        NotesActivity.open(app, notes.add("Wi-Fi", "rede"))
        assertEquals(NotesActivity::class.java.name, shadowOf(app).nextStartedActivity.component!!.className)
    }
}
