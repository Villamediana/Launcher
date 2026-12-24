package com.aura.launcher.assist

import android.Manifest
import android.content.Intent
import com.aura.launcher.AuraApp
import com.aura.launcher.ai.AiConfig
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Opening the assistant starts on the pill, quiet; what was being written waits behind the pencil. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class OpensQuietTest {

    @After fun reset() { AssistDraft.typing.value = false; AssistDraft.text.value = "" }

    @Test fun openingAgainShowsThePillAndKeepsTheText() {
        AssistDraft.typing.value = true
        AssistDraft.text.value = "lembrar de"
        val c = Robolectric.buildActivity(AssistActivity::class.java).setup()
        assertFalse(AssistDraft.typing.value)
        assertEquals("lembrar de", AssistDraft.text.value)

        c.pause().stop().destroy()
    }

    /** Once to speak, once more to send it; while the words come back, and while somebody writes, nothing. */
    @Test fun theButtonSpeaksThenSends() {
        ready()
        val c = Robolectric.buildActivity(AssistActivity::class.java).setup()
        val ear = object : Listener {
            override val level = MutableStateFlow(0f)
            override val partial = MutableStateFlow("")
            override val listening = MutableStateFlow(false)
            override val transcribing = MutableStateFlow(false)
            override val available = true
            val did = ArrayList<String>()
            override fun start(onHeard: (String) -> Unit, onNothing: () -> Unit, onSpeech: () -> Unit) { did += "listen"; listening.value = true }
            override fun finish() { did += "send"; listening.value = false; transcribing.value = true }
            override fun stop() = Unit
        }
        ReflectionHelpers.setField(c.get(), "voice", ear)
        shadowOf(c.get().application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        fun press() { c.newIntent(Intent(c.get(), AssistActivity::class.java)) }
        press(); assertEquals(listOf("listen"), ear.did)
        press(); assertEquals(listOf("listen", "send"), ear.did)
        press(); assertEquals(listOf("listen", "send"), ear.did)
        ear.transcribing.value = false
        AssistDraft.typing.value = true
        press(); assertEquals(listOf("listen", "send"), ear.did)
        assertTrue(AssistDraft.typing.value)
        AssistDraft.typing.value = false
        press(); assertEquals(listOf("listen", "send", "listen"), ear.did)
        c.pause().stop().destroy()
    }

    /** "What is on my screen?", asked with a second press: the app that was there, not the card over it. */
    @Test fun aSecondPressKeepsTheScreenOfTheFirst() = kotlinx.coroutines.runBlocking {
        fun shot() = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
        val app = shot()
        ScreenGrab.pressed(again = false); ScreenGrab.put(app); ScreenGrab.putText("Pedido 123")
        ScreenGrab.pressed(again = true); ScreenGrab.put(shot()); ScreenGrab.putText("Fale ou escreva")
        assertSame(app, ScreenGrab.latest().first)
        assertEquals("Pedido 123", ScreenGrab.latest().second)
        // Pressed twice so fast that the first picture is still on its way.
        ScreenGrab.pressed(again = false); ScreenGrab.pressed(again = true); ScreenGrab.put(app)
        assertSame(app, ScreenGrab.latest().first)
        ScreenGrab.clear()
    }

    private fun ready() {
        val app = RuntimeEnvironment.getApplication() as AuraApp
        ReflectionHelpers.getField<MutableStateFlow<AiConfig>>(app.ai, "_config").value = AiConfig("x", true, "dep", "gpt-6-luna", hearModel = "ouve")
    }

    /** One may have come only to read the answer: the microphone waits to be asked. */
    @Test fun itListensOnlyWhenAsked() {
        ready()
        val c = Robolectric.buildActivity(AssistActivity::class.java).setup()
        // Without the permission yet, listening begins by asking for it.
        fun asked() = shadowOf(c.get()).lastRequestedPermission?.requestedPermissions?.toList()
        assertNull(asked())
        // The button once more, with the card in front: to speak.
        c.newIntent(Intent(c.get(), AssistActivity::class.java))
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), asked())
        c.pause().stop().destroy()
    }
}
