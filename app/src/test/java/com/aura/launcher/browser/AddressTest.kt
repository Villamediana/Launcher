package com.aura.launcher.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressTest {
    @Test fun addressesAreOpenedAndWordsAreSearched() {
        assertEquals("https://github.com", Address.of(" github.com "))
        assertEquals("https://make.powerautomate.com/environments?x=1", Address.of("make.powerautomate.com/environments?x=1"))
        assertEquals("http://192.168.0.103:8131/tela", Address.of("192.168.0.103:8131/tela"))
        assertEquals("http://localhost:4600", Address.of("localhost:4600"))
        assertEquals("http://servidor:8090", Address.of("servidor:8090"))
        assertEquals("HTTPS://a.com/B", Address.of("HTTPS://a.com/B"))
        assertTrue(Address.of("previsão do tempo").startsWith("https://www.google.com/search?q=previs%C3%A3o"))
        assertTrue(Address.of("torre").startsWith("https://www.google.com/search"))
        assertTrue(Address.of("3.14").startsWith("https://www.google.com/search"))
        // Not a page: never run, never read from the phone.
        assertTrue(Address.of("javascript:alert(1)").startsWith("https://www.google.com/search"))
        assertTrue(Address.of("file:///data/data/x").startsWith("https://www.google.com/search"))
    }

    @Test fun whatOnlyPassesASignInThroughIsNotKept() {
        assertEquals("https://x.com/callback", Address.tidy("https://x.com/callback?code=abc&state=1#top"))
        assertEquals("https://x.com/a?id=7", Address.tidy("https://x.com/a?id=7#top"))
        assertEquals("https://x.com/a?zipcode=1", Address.tidy("https://x.com/a?zipcode=1"))
    }

    @Test fun aSiteIsItsMachineAndPort() {
        val amazon = Address.site("https://www.amazon.com.br/gp/css/order-history?ref=x#top")
        listOf("https://amazon.com.br", "http://m.amazon.com.br/", "https://WWW.Amazon.com.br:443/ap").forEach { assertEquals(amazon, Address.site(it)) }
        assertFalse(amazon == Address.site("https://amazon.com"))
        assertFalse(Address.site("https://mail.google.com") == Address.site("https://drive.google.com"))
        assertFalse(Address.site("http://192.168.0.9:4801") == Address.site("http://192.168.0.9:8100/docs"))
    }

    @Test fun onesOwnMachinesAreToldApart() {
        listOf("http://192.168.0.1", "https://10.0.0.4:8443/x", "http://172.20.1.1", "http://nas.local", "http://servidor:80", "http://127.0.0.1:9").forEach { assertTrue(it, Address.isPrivate(it)) }
        listOf("https://172.32.0.1", "https://banco.com.br", "https://10.evil.com", "http://192.168.0.1.evil.com").forEach { assertFalse(it, Address.isPrivate(it)) }
    }
}
