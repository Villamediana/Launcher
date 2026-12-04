package com.aura.launcher.assist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudVoiceHintTest {

    @Test fun namesTheLanguagesAndTheApps() {
        val hint = CloudVoice.hint(listOf("WhatsApp", " Moovit ", "WhatsApp", ""))
        assertTrue(hint.startsWith("Pedidos ao assistente do celular, em português ou en español."))
        assertTrue(hint.endsWith(" Apps: WhatsApp, Moovit."))
    }

    @Test fun noAppsNoList() {
        assertEquals(false, CloudVoice.hint(emptyList()).contains("Apps:"))
    }

    @Test fun atMostEightyNames() {
        val hint = CloudVoice.hint((1..200).map { "App$it" })
        assertTrue(hint.contains("App80,") || hint.endsWith("App80."))
        assertEquals(false, hint.contains("App81"))
    }
}
