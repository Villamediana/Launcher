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

        AssistDraft.typing.value = true
        c.newIntent(Intent(c.get(), AssistActivity::class.java))
        assertFalse(AssistDraft.typing.value)
        assertEquals("lembrar de", AssistDraft.text.value)
        c.pause().stop().destroy()
    }

    /** One may have come only to read the answer: the microphone waits to be asked. */
    @Test fun itListensOnlyWhenAsked() {
        val app = RuntimeEnvironment.getApplication() as AuraApp
        ReflectionHelpers.getField<MutableStateFlow<AiConfig>>(app.ai, "_config").value = AiConfig("x", true, "dep", "gpt-6-luna", hearModel = "ouve")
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
