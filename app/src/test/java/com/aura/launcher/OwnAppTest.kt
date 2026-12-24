package com.aura.launcher

import android.os.Process
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
