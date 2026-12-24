package com.aura.launcher.browser

import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.aura.launcher.ui.theme.AuraTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** The assistant and the person touch the same page: the keyboard is for the person. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class WhoseFingerTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val refused get() = rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM != 0

    private fun <T> ui(act: () -> T): T { var r: Result<T>? = null; rule.runOnUiThread { r = runCatching(act) }; rule.waitForIdle(); return r!!.getOrThrow() }

    /** Robolectric's windows count as hidden, and a page nobody can see is worked on elsewhere. */
    private fun inSight() = ui {
        val attached = ReflectionHelpers.getField<Any>(rule.activity.window.decorView, "mAttachInfo")
        ReflectionHelpers.setField(attached, "mWindowVisibility", View.VISIBLE)
    }

    private fun finger(on: View) = ui {
        val e = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        on.dispatchTouchEvent(e); e.recycle()
    }

    @Test fun theKeyboardStaysAwayWhileOnlyTheAssistantTouches() {
        val hub = ui { BrowserHub(rule.activity, CoroutineScope(Dispatchers.Main)) }
        val tab = ui { hub.open("https://x.com") }
        var writing by mutableStateOf(false)
        rule.setContent { AuraTheme { PageView(hub, tab, writing = writing) } }
        rule.waitForIdle()
        assertFalse(refused)
        val frame = tab.view!!.parent as View

        // The page had the focus from before: it gives it up, or it could still call the keyboard.
        inSight()
        ui { tab.view!!.addView(View(rule.activity).apply { isFocusableInTouchMode = true; layout(0, 0, 9, 9); post { requestFocus() } }) }
        assertTrue(ui { tab.view!!.hasFocus() })
        ui { hub.drive(tab) }
        assertTrue(refused)
        assertSame(frame, tab.view!!.parent)
        assertTrue(ui { frame.isFocused })

        // A box of ours in the same window.
        writing = true; rule.waitForIdle(); assertFalse(refused)
        writing = false; rule.waitForIdle(); assertTrue(refused)

        // The person wants to write in the page themself; at its next step the assistant is alone again.
        finger(frame)
        assertFalse(refused)
        ui { hub.drive(tab) }
        assertTrue(refused)

        ui { hub.release() }
        assertFalse(refused)
    }

    @Test fun anotherTabInFrontTakesTheRefusalOver() {
        val hub = ui { BrowserHub(rule.activity, CoroutineScope(Dispatchers.Main)) }
        ui { hub.open("https://x.com") }
        rule.setContent { AuraTheme { BrowserScreen(hub, inFront = true, question = null, video = null, {}, {}, {}, {}, {}, {}) } }
        inSight()
        ui { hub.drive(hub.current!!) }
        assertTrue(refused)
        ui { hub.drive(hub.open("https://y.com", opener = hub.current)) }
        assertTrue(refused)
        ui { hub.release() }
        assertFalse(refused)
    }
}
