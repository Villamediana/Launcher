package com.aura.launcher.browser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class NoWindow(override val activity: android.app.Activity) : BrowserWindow {
    override fun chooseFiles(params: android.webkit.WebChromeClient.FileChooserParams, answer: (Array<android.net.Uri>?) -> Unit) = answer(null)
    override fun tellPerson(text: String, read: () -> Unit) = read()
    override fun askText(question: String, start: String, answer: (String?) -> Unit) = answer(null)
    override fun ask(question: String, answer: (Boolean) -> Unit) = answer(false)
    override fun askLogin(where: String, answer: (Pair<String, String>?) -> Unit) = answer(null)
    override fun permit(permissions: List<String>, answer: (Boolean) -> Unit) = answer(false)
    override fun fullscreen(view: android.view.View?, leave: () -> Unit) = Unit
    override fun say(text: String) = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BrowserToolTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val rows = (1..40).map { "[$it link \"Torre ${1000 + it}\"] ativa" }
    private val list = PageNow("https://x.com/torres?p=1", "Torres", lines = listOf("# Torres") + rows, height = 3000, view = 800)

    @Test fun theFirstLookIsWholeAndTheNextOnlyWhatChanged() {
        val first = BrowserTool.tell(list, null)
        assertTrue(first.startsWith("Torres — https://x.com/torres?p=1"))
        assertTrue(rows.all { it in first })
        val saved = list.copy(lines = listOf("Salvo com sucesso") + list.lines.drop(1).toMutableList().also { it[4] = "[5 link \"Torre 1005\"] parada" })
        val next = BrowserTool.tell(saved, list)
        assertTrue(next, "Salvo com sucesso" in next && "parada" in next)
        assertFalse("Torre 1020" in next)
        assertTrue(next, "(2 earlier lines are gone)" in next)
        assertTrue("(the page is the same as before)" in BrowserTool.tell(list, list))
    }

    @Test fun anotherPageOrABoxInFrontIsToldWhole() {
        val other = list.copy(url = "https://x.com/usuarios", title = "Usuários")
        assertTrue("Torre 1020" in BrowserTool.tell(other, list))
        val box = list.copy(dialog = true, lines = listOf("Excluir a torre 1005?", "[90 button \"Excluir\"]"))
        val told = BrowserTool.tell(box, list)
        assertTrue("(a box is open in front" in told && "[90 button" in told)
    }

    /** The script goes in whole, whatever it has in it, and cannot swallow what comes after. */
    @Test fun theScriptIsPutInsideTheLibrary() {
        val library = context.resources.openRawResource(R.raw.page).bufferedReader().use { it.readText() }
        val js = PageDriver.wrap(library, "return '\$1 __ID__' // fim", "r7", true)
        assertTrue("return '\$1 __ID__' // fim\n" in js)
        assertTrue(js.trim().endsWith("})(\"r7\", true)"))
        assertFalse("/*SCRIPT*/" in js)
    }

    @Test fun keysAreCalledWhatThePageCallsThem() {
        assertEquals(android.view.KeyEvent.KEYCODE_ENTER, PageDriver.keyCode("Enter"))
        assertEquals(android.view.KeyEvent.KEYCODE_DPAD_DOWN, PageDriver.keyCode("ArrowDown"))
        assertEquals(android.view.KeyEvent.KEYCODE_A, PageDriver.keyCode("a"))
        assertEquals(android.view.KeyEvent.KEYCODE_F5, PageDriver.keyCode("F5"))
        assertNull(PageDriver.keyCode("Nada"))
    }

    @Test fun presentsItselfAsTheWholeBrowserItIs() {
        val wv = "Mozilla/5.0 (Linux; Android 16; SM-S938B Build/X; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/149.0.0.0 Mobile Safari/537.36"
        assertEquals("Mozilla/5.0 (Linux; Android 16; SM-S938B Build/X) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/149.0.0.0 Mobile Safari/537.36", BrowserHub.userAgent(wv, desktop = false))
        assertEquals("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/149.0.0.0 Safari/537.36", BrowserHub.userAgent(wv, desktop = true))
    }

    @Test fun tabsOpenNextToTheirOwnAndCloseBackIntoIt() {
        val hub = BrowserHub(context, CoroutineScope(Dispatchers.Main))
        val a = hub.open("https://a.com"); val b = hub.open("https://b.com")
        val child = hub.open("https://a.com/filho", opener = a)
        assertEquals(listOf(a, child, b), hub.tabs.toList())
        assertSame(child, hub.current)
        hub.close(child)
        assertSame(a, hub.current)
        // One empty tab is enough.
        val blank = hub.open(); assertSame(blank, hub.open())
        hub.close(blank); hub.close(a); hub.close(b)
        assertNull(hub.current)
    }

    @Test fun aSiteAlreadyOpenIsUsedWhereItIs() {
        val hub = BrowserHub(context, CoroutineScope(Dispatchers.Main))
        val amazon = hub.open("https://www.amazon.com.br/"); val funds = hub.open("https://investidor10.com.br/carteiras/1")
        assertSame(amazon, hub.tabFor("https://amazon.com.br/gp/css/order-history"))
        hub.drive(amazon)
        // The next site of the same task: its own tab too, and Amazon stays on Amazon.
        assertSame(funds, hub.tabFor("https://investidor10.com.br/"))
        val other = hub.tabFor("https://mercadolivre.com.br")
        assertTrue(other !== amazon && other !== funds && other.lent)
        // One it opened for itself goes on to the next site.
        hub.go(other, "https://mercadolivre.com.br"); hub.drive(other)
        assertSame(other, hub.tabFor("https://kabum.com.br"))
        assertEquals(3, hub.tabs.size)
        hub.release()
    }

    @Test fun ofTwoTabsOnASiteTheOneInUseThenTheSamePage() {
        val hub = BrowserHub(context, CoroutineScope(Dispatchers.Main))
        val orders = hub.open("https://www.amazon.com.br/orders?p=1"); val cart = hub.open("https://www.amazon.com.br/cart")
        hub.open("https://g1.globo.com")
        assertSame(orders, hub.tabFor("https://www.amazon.com.br/orders"))
        hub.select(cart)
        assertSame(cart, hub.tabFor("https://www.amazon.com.br/help"))
        hub.drive(cart)
        assertSame(cart, hub.tabFor("https://www.amazon.com.br/orders"))
        hub.release()
    }

    @Test fun onlyAFewPagesStayAwake() {
        val hub = BrowserHub(context, CoroutineScope(Dispatchers.Main))
        val tabs = (1..7).map { hub.open("https://s$it.com").also { t -> hub.wake(t); Thread.sleep(2) } }
        assertTrue(tabs.count { it.view != null } <= 5)
        assertTrue(tabs.last().view != null)
        // The assistant's tab is never put to rest under it.
        hub.drive(tabs.last()); hub.trim(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertTrue(tabs.last().view != null)
        hub.release(); hub.trim(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertTrue(tabs.all { it.view == null })
    }

    @Test fun aFileKeepsItsNameAndGetsAnEnding() {
        assertEquals("Relatório 12_2026.xlsx", Downloads.fileName("Relatório 12/2026.xlsx", "application/x"))
        assertTrue(Downloads.fileName("", "application/x-desconhecido").startsWith("arquivo"))
    }

    /** The API refuses a function whose description is longer than this, and with it every question. */
    @Test fun everyFunctionFitsTheApi() {
        val app = context as com.aura.launcher.AuraApp
        val tools = com.aura.launcher.ai.AssistToolbox.all(app)
        assertTrue(tools.any { it.name == "browser" })
        tools.forEach { t ->
            val d = (t.definition["description"] as kotlinx.serialization.json.JsonPrimitive).content
            assertTrue("${t.name}: ${d.length}", d.length <= 1_000)
        }
        assertEquals(tools.size, tools.map { it.name }.toSet().size)
        assertTrue("drag(from, to" in com.aura.launcher.ai.Assistant.PROMPT)
    }

    /** A sign-in box: opened by the page, no address of its own, closed when it is done. */
    @Test fun aPopUpIsAPageAndGivesTheWorkBackWhenItCloses() {
        val hub = BrowserHub(context, CoroutineScope(Dispatchers.Main))
        val system = hub.open("https://sistema.com")
        hub.drive(system)
        val box = hub.open(opener = system)
        assertFalse(box.blank)
        hub.drive(box)
        hub.close(box)
        assertSame(system, hub.driven)
        assertSame(system, hub.current)
        hub.release()
        assertNull(hub.driven)
    }

    @Test fun aRestedPageIsPutBackWhenTheScreenReturns() {
        val hub = BrowserHub(context, CoroutineScope(Dispatchers.Main))
        val tab = hub.open("https://a.com"); hub.wake(tab)
        hub.trim(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertNull(tab.view)
        val lives = tab.lives
        hub.shownIn(NoWindow(org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).get()))
        assertTrue(tab.lives > lives)
    }

    @Test fun theNameWithAccentsIsTheOneUsed() {
        assertEquals("Relatório de torres.xlsx", Downloads.nameFrom("attachment; filename=\"Relatorio.xlsx\"; filename*=UTF-8''Relat%C3%B3rio%20de%20torres.xlsx"))
        assertEquals("a \"b\".csv", Downloads.nameFrom("attachment; filename=\"a \\\"b\\\".csv\""))
        assertEquals("simples.pdf", Downloads.nameFrom("inline; filename=simples.pdf"))
        assertNull(Downloads.nameFrom("attachment")); assertNull(Downloads.nameFrom(null))
        // A name is never a way out of the folder.
        assertEquals("_.._x.txt", Downloads.fileName("/../x.txt", "text/plain"))
    }
}
