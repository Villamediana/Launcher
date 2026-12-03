package com.aura.launcher.assist

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
    @Test fun picturesAndInternalReferencesAreTakenOut() {
        val text = "## Fotos\n\n![Ponte](turn0image0)\n\nA ponte. ([espn.com](https://espn.com))"
        assertEquals(listOf(Block.Heading("Fotos"), Block.Paragraph("A ponte. ([espn.com](https://espn.com))")), Markdown.blocks(text))
    }

    @Test fun listsAndParagraphs() {
        val blocks = Markdown.blocks("Primeiro\nsegue\n\n- um\n- dois\n1. três")
        assertEquals(Block.Paragraph("Primeiro segue"), blocks[0])
        assertEquals(Block.Bullet("•", "um"), blocks[1])
        assertEquals(Block.Bullet("1.", "três"), blocks[3])
    }

    @Test fun inlineStyles() {
        val s = Markdown.inline("**forte** e [site](https://a.b) e *leve*", androidx.compose.ui.text.SpanStyle())
        assertEquals("forte e site e leve", s.text)
    }
}
