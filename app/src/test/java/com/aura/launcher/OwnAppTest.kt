package com.aura.launcher

import android.os.Process
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.apps.AppEntry
import com.aura.launcher.apps.OwnApp
import com.aura.launcher.browser.BrowserActivity
import com.aura.launcher.data.AppLanguage
import com.aura.launcher.data.Settings
import com.aura.launcher.gestures.GestureAction
import com.aura.launcher.gestures.GestureRunner
import com.aura.launcher.ui.settings.SettingsScreen
import com.aura.launcher.ui.theme.AuraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The launcher's own apps: opened from Settings, never mistaken for one another. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class OwnAppTest {

    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun app(pkg: String, cls: String, label: String) = AppEntry(label, pkg, cls, Process.myUserHandle())

    @Test fun homeScreenIsNotAnApp() {
        assertTrue(OwnApp.has(BrowserActivity::class.java.name))
        assertFalse(OwnApp.has(MainActivity::class.java.name))
    }

    @Test fun opensFromSettings() {
        assertTrue(OwnApp.has(com.aura.launcher.notes.ListsActivity::class.java.name))
        val app: AuraApp = ApplicationProvider.getApplicationContext()
        rule.setContent { AuraTheme { SettingsScreen(app, Settings(onboarded = true, language = AppLanguage.PORTUGUESE), onClose = {}) } }
        rule.onNodeWithText("Apps").performClick()
        rule.onNodeWithText("Navegador").performClick()
        assertEquals(BrowserActivity::class.java.name, shadowOf(app).nextStartedActivity?.component?.className ?: shadowOf(rule.activity).nextStartedActivity.component?.className)
    }

    /** Without leaving the launcher: another window would flash on the way in and on the way back. */
    @Test fun notesAndListsArePagesOfSettings() {
        val app: AuraApp = ApplicationProvider.getApplicationContext()
        var shown by mutableStateOf(true)
        rule.setContent { AuraTheme { if (shown) SettingsScreen(app, Settings(onboarded = true, language = AppLanguage.PORTUGUESE), onClose = {}) } }
        rule.onNodeWithText("Apps").performClick()
        rule.onNodeWithText("Notas").performClick()
        rule.onNodeWithText("Nenhuma nota").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("Navegador").assertExists()

        rule.onNodeWithText("Listas").performClick()
        rule.onNodeWithContentDescription("Nova lista").performClick()
        rule.onNodeWithTag("new").performTextInput("Leite")
        assertTrue(app.noteInFront()!!.startsWith("list #"))
        assertNull(shadowOf(app).nextStartedActivity)
        assertNull(shadowOf(rule.activity).nextStartedActivity)

        // Settings swept away with the line half written: it is on the list all the same.
        shown = false
        rule.waitForIdle()
        assertNull(app.noteInFront())
        val list = app.notes.list().single()
        assertEquals(listOf("Leite"), list.items!!.map { it.text })
        app.notes.remove(list.id)
    }

    @Test fun gestureOpensTheScreenItWasMadeFor() {
        val apps = listOf(app("me", "me.Lists", "Listas"), app("me", "me.Browser", "Navegador"), app("com.music", "com.music.New", "Música"))
        fun opened(pkg: String, label: String, cls: String = "") = GestureRunner.pick(apps, GestureAction.OpenApp(pkg, label, cls))?.className
        assertEquals("me.Browser", opened("me", "Navegador", "me.Browser"))
        // Saved before gestures said which screen: by its name.
        assertEquals("me.Browser", opened("me", "Navegador"))
        // The app changed its front door in an update.
        assertEquals("com.music.New", opened("com.music", "Música", "com.music.Old"))
        assertNull(opened("gone", "x"))
    }
}
