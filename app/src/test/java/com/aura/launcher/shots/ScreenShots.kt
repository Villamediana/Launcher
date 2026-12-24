package com.aura.launcher.shots

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.AuraApp
import com.aura.launcher.data.AppLanguage
import com.aura.launcher.data.Settings
import com.aura.launcher.ui.AuraRoot
import com.aura.launcher.ui.settings.SettingsScreen
import com.aura.launcher.ui.theme.Aura
import com.aura.launcher.ui.theme.AuraTheme
import com.aura.launcher.ui.theme.ThemeMode
import com.aura.launcher.ui.theme.paperBackground
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp

/**
 * Pictures of the main screens, light and Papel, for looking at a change
 * without a phone. Not assertions: each test draws one screen and writes it to
 * `app/build/shots/<name>.png`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "pt-rBR-w393dp-h852dp-xhdpi")
class ScreenShots {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: AuraApp get() = ApplicationProvider.getApplicationContext()

    private fun settings(mode: ThemeMode) = Settings(
        onboarded = true,
        themeMode = mode,
        language = AppLanguage.PORTUGUESE,
    )

    private fun save(name: String) {
        rule.mainClock.advanceTimeBy(1_500)
        rule.waitForIdle()
        // Drawn straight from the window into a bitmap: captureToImage waits
        // for a fresh frame, which never comes while the test clock is paused.
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(android.graphics.Canvas(bitmap)) }
        val out = File("build/shots").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun home(mode: ThemeMode, name: String, drawer: Boolean = false) {
        rule.mainClock.autoAdvance = false
        rule.setContent { AuraRoot(app = app, settings = settings(mode)) }
        rule.mainClock.advanceTimeBy(1_000)
        if (drawer) {
            rule.onRoot().performTouchInput { swipeUp(startY = bottom * 0.85f, endY = top + bottom * 0.15f) }
        }
        save(name)
    }

    private fun page(mode: ThemeMode, name: String, open: String? = null) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AuraTheme(mode = mode) {
                Box(Modifier.fillMaxSize().paperBackground(Aura.colors)) {
                    SettingsScreen(app = app, settings = settings(mode), onClose = {})
                    com.aura.launcher.ui.theme.PaperTexture()
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        if (open != null) {
            // Settings has no endless animation, so the clock may run on its
            // own here: the tap, the route change and the slide all settle.
            rule.mainClock.autoAdvance = true
            rule.onNodeWithText(open, substring = false, useUnmergedTree = true).performClick()
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
        }
        save(name)
    }

    private fun onboarding(step: Int, name: String) {
        rule.mainClock.autoAdvance = false
        // A fresh install: every setting at its default, so the theme is
        // whatever the launcher ships with.
        rule.setContent {
            AuraRoot(app = app, settings = Settings(onboardingStep = step, language = AppLanguage.PORTUGUESE))
        }
        rule.mainClock.advanceTimeBy(1_000)
        save(name)
    }

    private fun assist(name: String, state: com.aura.launcher.ai.AssistState, ear: com.aura.launcher.assist.Ear, notReady: Boolean = false, pending: List<com.aura.launcher.ai.Attachment> = emptyList()) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                AuraRoot(app = app, settings = settings(ThemeMode.PAPER))
                AuraTheme(mode = ThemeMode.PAPER) {
                    com.aura.launcher.assist.AssistScreen(state, ear, notReady, {}, {}, {}, {}, {}, {}, pending = pending)
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        save(name)
    }

    private val answered = com.aura.launcher.ai.AssistState(
        turns = listOf(
            com.aura.launcher.ai.Turn(
                question = "Quem ganhou o último jogo do Flamengo?",
                answer = "O último jogo foi ontem, **2 de dezembro**, contra a Chapecoense: **empate em 0 a 0**, então ninguém ganhou. ([ge.globo.com](https://ge.globo.com/x))\n\n- O Flamengo segue em **2º** na tabela\n- Próximo jogo: **domingo, 16h**, contra o Palmeiras",
                sources = listOf(
                    com.aura.launcher.ai.Source("ge", "https://ge.globo.com/x"),
                    com.aura.launcher.ai.Source("ESPN", "https://www.espn.com/y"),
                ),
                images = listOf(
                    com.aura.launcher.ai.WebImage("http://127.0.0.1:1/a", "a", "a", ""),
                    com.aura.launcher.ai.WebImage("http://127.0.0.1:1/b", "b", "b", ""),
                    com.aura.launcher.ai.WebImage("http://127.0.0.1:1/c", "c", "c", ""),
                ),
                done = true,
            ),
        ),
    )

    @Test fun assist_listening() = assist("31_assistente_ouvindo", com.aura.launcher.ai.AssistState(), com.aura.launcher.assist.Ear(true, 0.6f, "quem ganhou o último jogo do"))
    @Test fun assist_searching() = assist(
        "32_assistente_buscando",
        com.aura.launcher.ai.AssistState(listOf(com.aura.launcher.ai.Turn("Quem ganhou o último jogo do Flamengo?")), com.aura.launcher.ai.Working.SEARCHING),
        com.aura.launcher.assist.Ear(),
    )
    @Test fun assist_answer() = assist("33_assistente_resposta", answered, com.aura.launcher.assist.Ear())
    private fun sampleFollows() {
        val now = System.currentTimeMillis()
        fun add(title: String, task: String, every: Int, seen: String, inHours: Int, change: (com.aura.launcher.ai.follow.Follow) -> com.aura.launcher.ai.follow.Follow = { it }) =
            app.follows.add { change(com.aura.launcher.ai.follow.Follow(it, title, task, every, next = now + inHours * 3_600_000L, seen = seen, seenAt = now)) }
        add("Pedido da Amazon", "Abrir amazon.com.br › Seus pedidos e ver o pedido do carregador. Avisar quando sair para entrega, atrasar ou chegar. Acaba quando for entregue.", 360, "a caminho", 4)
        add("Proventos no Investidor10", "Ver proventos novos da carteira.", 0, "nada novo", 26) { it.copy(times = listOf("08:00"), days = listOf(1, 3, 5)) }
        add("Passagem para Recife", "Ver o preço.", 1440, "R$ 812", 3) { it.copy(paused = true) }
    }

    @Test fun assist_follows() {
        sampleFollows()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                AuraTheme(mode = ThemeMode.PAPER) {
                    com.aura.launcher.assist.AssistScreen(
                        answered, com.aura.launcher.assist.Ear(), false, {}, {}, {}, {}, {}, {},
                        followed = 3, follows = { com.aura.launcher.ui.settings.FollowList(app.follows) },
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        save("40_acompanhamentos_atalho")
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Acompanhamentos · 3").performClick()
        save("41_acompanhamentos_lista")
        rule.onNodeWithText("Pedido da Amazon", useUnmergedTree = true).performClick()
        save("42_acompanhamentos_aberto")
    }

    @Test fun assist_setup() = assist("34_assistente_sem_chave", com.aura.launcher.ai.AssistState(), com.aura.launcher.assist.Ear(), notReady = true)
    @Test fun paper_ai() = page(ThemeMode.PAPER, "18_papel_assistente", "Assistente")

    @Test fun onboarding_1() = onboarding(0, "21_onboarding_1_idioma")
    @Test fun onboarding_2() = onboarding(1, "22_onboarding_2_boas_vindas")
    @Test fun onboarding_3() = onboarding(2, "23_onboarding_3_tela_inicial")
    @Test fun onboarding_4() = onboarding(3, "24_onboarding_4_permissoes")

    @Test fun light_home() = home(ThemeMode.LIGHT, "01_claro_home")
    @Test fun light_drawer() = home(ThemeMode.LIGHT, "02_claro_gaveta", drawer = true)
    @Test fun light_settings() = page(ThemeMode.LIGHT, "03_claro_ajustes")
    @Test fun light_look() = page(ThemeMode.LIGHT, "04_claro_aparencia", "Aparência")

    @Test fun paper_home() = home(ThemeMode.PAPER, "11_papel_home")
    @Test fun paper_drawer() = home(ThemeMode.PAPER, "12_papel_gaveta", drawer = true)
    @Test fun paper_settings() = page(ThemeMode.PAPER, "13_papel_ajustes")
    @Test fun paper_look() = page(ThemeMode.PAPER, "14_papel_aparencia", "Aparência")
    @Test fun paper_widgets() = page(ThemeMode.PAPER, "15_papel_widgets", "Widgets")
    @Test fun paper_gestures() = page(ThemeMode.PAPER, "16_papel_gestos", "Gestos")
    @Test fun paper_system() = page(ThemeMode.PAPER, "17_papel_sistema", "Sistema")

    // ------------------------------------------------------------ MCP + memória --

    private fun mcpAndMemory(name: String, openGroup: Boolean) {
        val tools = listOf(
            "whatsapp_status" to "Diz se o WhatsApp está conectado",
            "whatsapp_list_chats" to "Lista as conversas mais recentes",
            "whatsapp_get_messages" to "Mensagens de uma conversa",
            "whatsapp_send_message" to "Envia uma mensagem de texto",
            "whatsapp_send_media" to "Envia foto, vídeo, áudio ou documento",
            "whatsapp_transcribe_audio" to "Transcreve um áudio",
        ).joinToString(",", "[", "]") { (n, d) -> """{"name":"$n","description":"$d","schema":"{}"}""" }
        app.getSharedPreferences("mcp", 0).edit()
            .putString("url", "https://mcp.exemplo.com/mcp").putString("mode", "OAUTH")
            .putString("server", "mcp-pessoal").putString("tools", tools)
            .putStringSet("disabled", setOf("whatsapp_transcribe_audio")).commit()
        app.memory.clear()
        app.memory.remember("me", "meu WhatsApp é +55 11 9…", null)
        app.memory.remember("Ana", "irmã; mora em Campinas", "person", listOf("irmã de" to "me"))
        app.memory.remember("Padaria Sol", "abre às 6h", "place")
        rule.mainClock.autoAdvance = true
        rule.setContent {
            AuraTheme(mode = ThemeMode.PAPER) {
                Box(Modifier.fillMaxSize().paperBackground(Aura.colors)) {
                    androidx.compose.foundation.layout.Column(
                        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    ) {
                        com.aura.launcher.ui.settings.McpSettings(app)
                        com.aura.launcher.ui.settings.MemorySettings(app)
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("mcp-pessoal").performClick()
        if (openGroup) rule.onNodeWithText("Whatsapp").performClick()
        rule.onNodeWithText("Memória", substring = false, useUnmergedTree = true).let { }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        save(name)
    }

    @Test fun mcp_folded() {
        rule.mainClock.autoAdvance = true
        app.getSharedPreferences("mcp", 0).edit().clear().commit()
        rule.setContent {
            AuraTheme(mode = ThemeMode.PAPER) {
                Box(Modifier.fillMaxSize().paperBackground(Aura.colors)) {
                    androidx.compose.foundation.layout.Column(Modifier.padding(horizontal = 16.dp, vertical = 24.dp)) {
                        com.aura.launcher.ui.settings.McpSettings(app)
                        com.aura.launcher.ui.settings.MemorySettings(app)
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        save("35_mcp_recolhido")
    }
    @Test fun mcp_open() = mcpAndMemory("36_mcp_aberto", openGroup = false)
    @Test fun mcp_tools() = mcpAndMemory("37_mcp_ferramentas", openGroup = true)

    @Test fun assist_chain() = assist(
        "38_assistente_encadeado",
        com.aura.launcher.ai.AssistState(turns = listOf(com.aura.launcher.ai.Turn(
            question = "Acha o último áudio da Ana e me manda o resumo no meu WhatsApp",
            steps = listOf("Lembrando", "Mensagens de uma conversa", "Transcreve um áudio", "Envia uma mensagem de texto"),
            answer = "Pronto: transcrevi o áudio da **Ana** (de hoje, 9h12) e mandei o resumo pro seu WhatsApp.",
            done = true,
            memories = listOf(com.aura.launcher.ai.MemoryNote(com.aura.launcher.ai.MemoryNote.Kind.SAVED, "Ana", "manda áudios longos de manhã")),
        ))),
        com.aura.launcher.assist.Ear(),
    )
    @Test fun assist_secret() = assist(
        "39_assistente_segredo",
        com.aura.launcher.ai.AssistState(
            turns = listOf(com.aura.launcher.ai.Turn(question = "Manda a senha do wifi pra Ana", steps = listOf("Lendo um segredo salvo"))),
            working = com.aura.launcher.ai.Working.ACTING,
            confirm = "Enviar um segredo salvo? (Envia uma mensagem de texto)",
        ),
        com.aura.launcher.assist.Ear(),
    )

    @Test fun assist_attach() = assist(
        "40_assistente_anexos",
        com.aura.launcher.ai.AssistState(turns = listOf(com.aura.launcher.ai.Turn(
            question = "Coloca na agenda a reunião desse print e me lembra 1h antes",
            attached = listOf(
                com.aura.launcher.ai.AttachedNote("print.jpg", SHOT),
                com.aura.launcher.ai.AttachedNote("convite.pdf", null, mime = "application/pdf", size = 482_000),
            ),
            steps = listOf("Olhando a tela", "Evento: Reunião com a Vértis", "Lembrete 22/12/26 13:00"),
            answer = "Coloquei **Reunião com a Vértis** amanhã às 14h e te lembro às 13h.",
            done = true,
        ))),
        com.aura.launcher.assist.Ear(),
    )
    @Test fun assist_pending() = assist(
        "41_assistente_anexando",
        com.aura.launcher.ai.AssistState(),
        com.aura.launcher.assist.Ear(),
        pending = listOf(
            com.aura.launcher.ai.Attachment("print.jpg", "image/jpeg", byteArrayOf(1), thumb = SHOT),
            com.aura.launcher.ai.Attachment("Contrato de locação 2026.pdf", "application/pdf", ByteArray(1_240_000)),
        ),
    )

    private val SHOT: String by lazy {
        val b = android.graphics.Bitmap.createBitmap(120, 120, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(b).apply {
            drawColor(android.graphics.Color.rgb(96, 110, 128))
            drawCircle(60f, 50f, 26f, android.graphics.Paint().apply { color = android.graphics.Color.rgb(230, 200, 150) })
        }
        val out = java.io.ByteArrayOutputStream()
        b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(out.toByteArray())
    }

    // -- notes and lists -----------------------------------------------------

    private fun sampleNotes(): Pair<Int, Int> {
        val n = app.notes
        n.add("Encanador", "Seu João, indicado pela Ana. Cobra 150 a visita e só atende de manhã. (11) 9…")
        val note = n.add("Presentes de Natal", "Ana: livro de receitas\nPai: camisa azul, tamanho G\nBia: ainda não sei, perguntar pra mãe dela\n\nComprar até dia 23.")
        n.add(text = "Ideia: trocar a mesa do escritório de lugar\nmedir a parede da janela antes")
        n.add("Mala da praia", items = listOf("Sunga", "Protetor solar", "Chinelo", "Livro")).let { l -> n.change(l.id) { it.tick(setOf(1, 2, 3, 4), true) } }
        val list = n.add("Compras", items = listOf("Leite", "Pão de forma", "Café em grãos", "Tomate", "Queijo minas", "Papel toalha", "Banana", "Sabão em pó", "Azeite", "Ovos")).id
        n.change(list) { it.tick(setOf(2, 5), true) }
        return note.id to list
    }

    private fun notes(mode: ThemeMode, name: String, lists: Boolean, page: Boolean) {
        rule.mainClock.autoAdvance = false
        val (note, list) = sampleNotes()
        rule.setContent {
            AuraTheme(mode = mode) { com.aura.launcher.notes.NotesScreen(app.notes, lists, if (!page) null else if (lists) list else note, {}, {}, {}); com.aura.launcher.ui.theme.PaperTexture() }
        }
        rule.mainClock.advanceTimeBy(1_000)
        save(name)
    }

    private fun assistNotes(name: String, mode: ThemeMode, question: String, answer: String, step: String, make: () -> Int) {
        val id = make()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AuraTheme(mode = mode) {
                Box(Modifier.fillMaxSize().paperBackground(Aura.colors)) {
                    com.aura.launcher.assist.AssistScreen(
                        com.aura.launcher.ai.AssistState(turns = listOf(com.aura.launcher.ai.Turn(question, answer, steps = listOf(step), notes = listOf(id), done = true))),
                        com.aura.launcher.assist.Ear(), false, {}, {}, {}, {}, {}, {},
                        note = { com.aura.launcher.notes.NoteCard(app.notes, it) {} },
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        save(name)
    }

    @Test fun assistMakesAList() = assistNotes("56_assistente_lista", ThemeMode.PAPER, "Monta um checklist pra praia amanhã", "", "Salvando: Praia") {
        app.notes.add("Praia", items = listOf("Protetor solar", "Sunga", "Toalha", "Chinelo", "Água", "Óculos de sol", "Carregador", "Boné", "Lanche", "Dinheiro")).id.also { id -> app.notes.change(id) { it.tick(setOf(2), true) } }
    }
    @Test fun assistFindsANote() = assistNotes("57_assistente_nota", ThemeMode.LIGHT, "Quanto o encanador cobra mesmo?", "**150 a visita**, e só atende de manhã.", "Procurando nas notas") {
        app.notes.add("Encanador", "Seu João, indicado pela Ana. Cobra 150 a visita e só atende de manhã.").id
    }

    @Test fun notesShelf() = notes(ThemeMode.PAPER, "50_notas", lists = false, page = false)
    @Test fun notesPage() = notes(ThemeMode.LIGHT, "51_nota_aberta", lists = false, page = true)
    @Test fun listsShelf() = notes(ThemeMode.PAPER, "52_listas", lists = true, page = false)
    @Test fun listsPage() = notes(ThemeMode.PAPER, "53_lista_aberta", lists = true, page = true)
    @Test fun listsPageDark() = notes(ThemeMode.DARK, "54_lista_aberta_escuro", lists = true, page = true)
    @Test fun appsPage() = page(ThemeMode.PAPER, "55_ajustes_apps", "Apps")

    // -- the browser ---------------------------------------------------------

    private fun browser(mode: ThemeMode, name: String, url: String? = null, act: () -> Unit = {}) {
        rule.mainClock.autoAdvance = false
        val hub = com.aura.launcher.browser.BrowserHub(app, app.scope)
        listOf(
            "https://make.powerautomate.com/environments" to "Início | Power Automate", "https://mail.google.com/mail" to "Gmail",
            "https://apps.exemplo.com.br/backlog" to "Backlog", "https://github.com" to "GitHub", "https://app.exemplo.com/relatorios" to "Relatórios - Exemplo",
        ).forEachIndexed { n, (u, t) -> repeat(9 - n) { hub.store.visited(u, t) } }
        hub.store.pin("https://make.powerautomate.com/environments", "Power Automate", true)
        hub.open("https://github.com/Villamediana", show = false)
        hub.open("https://mail.google.com/mail", show = false).title = "Caixa de entrada"
        hub.open(url.orEmpty())
        rule.setContent {
            AuraTheme(mode = mode) {
                com.aura.launcher.browser.BrowserScreen(hub, inFront = false, question = null, video = null, {}, {}, {}, {}, {}, {})
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        // Nothing here moves for ever: the clock may run while things are tapped.
        rule.mainClock.autoAdvance = true
        act()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        save(name)
    }

    @Test fun browserStartPaper() = browser(ThemeMode.PAPER, "browser-start-paper")
    @Test fun browserStartDark() = browser(ThemeMode.DARK, "browser-start-dark")
    @Test fun browserPage() = browser(ThemeMode.LIGHT, "browser-page", "https://github.com/Villamediana")
    @Test fun browserTyping() = browser(ThemeMode.PAPER, "browser-typing") {
        rule.onNodeWithText("Pesquise ou digite um endereço").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("e")
    }
    @Test fun browserTabs() = browser(ThemeMode.LIGHT, "browser-tabs") { rule.onNodeWithText("3").performClick() }
}
