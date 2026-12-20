package com.aura.launcher.ai.memory

import com.aura.launcher.ai.Sealer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MemoryGraphTest {
    @get:Rule val dir = TemporaryFolder()

    private val sealer = object : Sealer {
        override fun seal(plain: String) = "sealed:" + plain.reversed()
        override fun open(stored: String) = stored.removePrefix("sealed:").reversed()
    }
    private fun graph() = MemoryGraph(java.io.File(dir.root, "memory/graph.json"), sealer, clock = { 1L })

    @Test fun remembersLinksAndSurvivesARestart() {
        val m = graph()
        m.remember("me", "meu WhatsApp é +55 11 99999-0000", null)
        m.remember("Ana", "irmã, mora em Campinas", "person", listOf("sister of" to "me"))
        m.remember("Ana", "irmã, mora em Campinas") // said again: not doubled
        val again = graph()
        assertEquals(2, again.graph.value.nodes.size)
        assertEquals(1, again.graph.value.nodes.first { it.name == "Ana" }.facts.size)
        val ctx = again.context("manda o endereço pra Ana")
        assertTrue(ctx, ctx.contains("+55 11 99999-0000"))
        assertTrue(ctx, ctx.contains("Campinas"))
        assertTrue(ctx, ctx.contains("sister of → eu"))
    }

    @Test fun onlyWhatMatchesGoesInFront() {
        val m = graph()
        m.remember("Netflix", "plano família", "account")
        m.remember("Padaria Sol", "abre às 6h", "place")
        val ctx = m.context("que horas abre a padaria?")
        assertTrue(ctx.contains("Padaria Sol"))
        assertFalse(ctx.contains("Netflix"))
        assertEquals("", graph().also { it.clear() }.context("qualquer coisa"))
    }

    @Test fun secretsAreSealedAndOnlyTheirLabelsAreShown() {
        val m = graph()
        m.saveSecret("wifi de casa", "senha", "abc12345")
        val file = java.io.File(dir.root, "memory/graph.json").readText()
        assertFalse(file.contains("abc12345"))
        val ctx = m.context("qual a senha do wifi?")
        assertTrue(ctx.contains("senha"))
        assertFalse(ctx.contains("abc12345"))
        assertEquals("abc12345", m.secret("Wifi de Casa", "senha"))
        m.forget("wifi de casa", secret = "senha")
        assertEquals(null, m.secret("wifi de casa", "senha"))
    }

    @Test fun aSecretIsNeverCopiedIntoPlainMemory() {
        val m = graph()
        m.saveSecret("Nubank", "senha", "hunter2")
        assertTrue(m.remember("me", "a senha do Nubank é hunter2").startsWith("error"))
        assertTrue(m.remember("me", "a senha do Nubank é h u n t e r 2").startsWith("error"))
        assertFalse(java.io.File(dir.root, "memory/graph.json").readText().contains("hunter2"))
    }

    @Test fun aNameAtTheEndOfASentenceStillMatches() {
        val m = graph()
        m.remember("Ana", "mora em Campinas", "person")
        assertTrue(m.context("manda o endereço para a Ana.").contains("Campinas"))
    }

    @Test fun aLongSelfLineNeverEmptiesTheNote() {
        val m = graph()
        repeat(8) { m.remember("me", "fato comprido número $it " + "x".repeat(380)) }
        m.remember("Ana", "mora em Campinas", "person")
        val ctx = m.context("e a Ana?")
        assertTrue(ctx.isNotEmpty())
        assertTrue(ctx.contains("Campinas"))
        assertTrue(ctx.length <= 1_500)
    }

    @Test fun forgetsFactsOrWholeThings() {
        val m = graph()
        m.remember("Ana", "mora em Campinas", "person", listOf("sister of" to "me"))
        m.remember("Ana", "gosta de café")
        m.forget("ana", fact = "campinas")
        assertEquals(listOf("gosta de café"), m.graph.value.nodes.first { it.name == "Ana" }.facts.map { it.text })
        m.forget("Ana")
        assertTrue(m.graph.value.edges.isEmpty())
    }
}
