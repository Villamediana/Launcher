package com.aura.launcher.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BrowserStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = 1_800_000_000_000L
    private val store get() = BrowserStore(folder.root) { now }

    @Test fun theStartPageIsThePinnedAndTheMostOpened() {
        val s = store
        repeat(3) { s.visited("https://mail.google.com/mail/u/0", "Gmail") }
        repeat(5) { s.visited("https://x.com/relatorios", "Relatórios") }
        s.visited("https://x.com/outra", "Outra")
        s.visited("https://once.com", "Uma vez")
        repeat(9) { s.visited("https://www.google.com/search?q=a$it", "a$it - Google") }
        now += 1; s.pin("https://power.com/fluxos", "Fluxos", true)
        now += 1; s.pin("https://b.com", "B", true)
        assertEquals(listOf("Fluxos", "B", "Relatórios", "Gmail"), s.start().map { it.title })
        s.pin("https://b.com", "B", false)
        assertEquals(listOf("Fluxos", "Relatórios", "Gmail"), s.start().map { it.title })
    }

    @Test fun suggestsByAnyWordWithoutAccents() {
        val s = store
        s.visited("https://make.powerautomate.com/environments", "Início | Power Automate")
        s.visited("https://pt.wikipedia.org/wiki/Torre", "Torre")
        assertEquals("https://make.powerautomate.com/environments", s.suggest("inicio power").single().url)
        assertEquals("https://pt.wikipedia.org/wiki/Torre", s.suggest("wiki").first().url)
        assertTrue(s.suggest("nada disso").isEmpty())
    }

    @Test fun everythingIsThereAfterARestart() {
        store.apply {
            keepTabs(listOf(SavedTab(3, "https://a.com", "A"), SavedTab(4, "https://b.com", "B")), 4)
            pin("https://a.com", "A", true)
            write()
        }
        val again = store
        assertEquals(listOf("https://a.com", "https://b.com"), again.saved.tabs.map { it.url })
        assertEquals(4L, again.saved.current)
        assertTrue(again.isPinned("https://a.com/"))
    }

    @Test fun pinnedPagesNeverFallOffTheEnd() {
        val s = store
        s.pin("https://meu.sistema", "Meu", true)
        repeat(700) { now += 1000; s.visited("https://site$it.com", "s") }
        assertTrue(s.isPinned("https://meu.sistema"))
        assertTrue(s.sites.size <= 500)
    }
}
