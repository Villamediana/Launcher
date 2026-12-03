package com.aura.launcher.control

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

data class FakeNode(
    override val className: String? = "android.view.View",
    override val text: String? = null,
    override val description: String? = null,
    override val hint: String? = null,
    override val viewId: String? = null,
    override val clickable: Boolean = false,
    override val longClickable: Boolean = false,
    override val editable: Boolean = false,
    override val scrollable: Boolean = false,
    override val checkable: Boolean = false,
    override val checked: Boolean = false,
    override val focused: Boolean = false,
    override val enabled: Boolean = true,
    override val selected: Boolean = false,
    override val visible: Boolean = true,
    override val bounds: Box = Box(0, 0, 100, 100),
    override val children: List<UiNode> = emptyList(),
) : UiNode

/** A WhatsApp-like chat list, for the reader's tests and the live probe. */
object FakeScreens {
    private val screen = Box(0, 0, 1080, 2400)
    fun chats(): List<Element> = UiTree.elements(
        listOf(
            FakeNode(
                bounds = screen,
                children = listOf(
                    FakeNode(text = "WhatsApp", bounds = Box(40, 100, 400, 180)),
                    FakeNode(className = "android.widget.ImageButton", description = "Pesquisar", clickable = true, bounds = Box(900, 100, 1000, 180)),
                    FakeNode(
                        className = "androidx.recyclerview.widget.RecyclerView", scrollable = true, bounds = Box(0, 200, 1080, 2200),
                        children = listOf(
                            FakeNode(clickable = true, bounds = Box(0, 220, 1080, 400), children = listOf(
                                FakeNode(text = "Mãe", bounds = Box(200, 240, 600, 300)),
                                FakeNode(text = "Beijo, até amanhã", bounds = Box(200, 310, 900, 370)),
                            )),
                            FakeNode(clickable = true, bounds = Box(0, 420, 1080, 600), children = listOf(
                                FakeNode(text = "João Silva", bounds = Box(200, 440, 600, 500)),
                                FakeNode(text = "Ok, combinado", bounds = Box(200, 510, 900, 570)),
                            )),
                        ),
                    ),
                    FakeNode(className = "android.widget.ImageButton", description = "Nova conversa", clickable = true, bounds = Box(900, 2050, 1040, 2190)),
                    FakeNode(text = "Fora da tela", bounds = Box(0, 2500, 100, 2600)),
                    FakeNode(text = "Invisível", visible = false),
                ),
            ),
        ),
        screen,
    )
}

class UiTreeTest {

    @Test fun controlsCarryTheirWordsAndTextIsNotRepeated() {
        val list = UiTree.format(FakeScreens.chats())
        assertEquals(
            """
            1 text "WhatsApp"
            2 image-button "Pesquisar"
            3 list [scrolls]
            4 button "Mãe · Beijo, até amanhã"
            5 button "João Silva · Ok, combinado"
            6 image-button "Nova conversa"
            """.trimIndent(),
            list,
        )
    }

    @Test fun fieldsShowTheirHintAndState() {
        val e = UiTree.elements(
            listOf(FakeNode(className = "android.widget.EditText", editable = true, focused = true, hint = "Mensagem", bounds = Box(0, 0, 500, 100))),
            Box(0, 0, 1080, 2400),
        ).single()
        assertEquals("field", e.role)
        assertEquals("Mensagem", e.label)
        assertTrue("focused" in e.state)
    }
    /** Reading, not acting: whole texts in order, each once, nothing off screen or hidden. */
    @Test fun textReadsTheWholeScreenOnce() {
        val long = "Amanhã o almoço é às 13h na casa da vó. ".repeat(4).trim()
        val root = FakeNode(
            bounds = Box(0, 0, 1080, 2400),
            children = listOf(
                FakeNode(text = "Mãe", bounds = Box(0, 100, 500, 160)),
                FakeNode(text = long, bounds = Box(0, 200, 1080, 600)),
                FakeNode(text = "Mãe", bounds = Box(0, 700, 500, 760)),
                FakeNode(text = "Fora da tela", bounds = Box(0, 2500, 100, 2600)),
                FakeNode(text = "Invisível", visible = false),
            ),
        )
        val text = UiTree.text(listOf(root), Box(0, 0, 1080, 2400))
        assertEquals("Mãe\n$long", text)
        assertEquals(10, UiTree.text(listOf(root), Box(0, 0, 1080, 2400), max = 10).length)
    }
}
