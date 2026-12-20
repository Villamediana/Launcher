package com.aura.launcher.assist

import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Opening the assistant starts on the voice pill; what was being written waits behind the pencil. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class OpensOnVoiceTest {

    @After fun reset() { AssistDraft.typing.value = false; AssistDraft.text.value = "" }

    @Test fun openingAgainShowsTheWavesAndKeepsTheText() {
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
}
