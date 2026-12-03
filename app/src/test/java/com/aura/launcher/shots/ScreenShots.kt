package com.aura.launcher.shots

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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

    private fun assist(name: String, state: com.aura.launcher.ai.AssistState, ear: com.aura.launcher.assist.Ear, notReady: Boolean = false) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.fillMaxSize()) {
                AuraRoot(app = app, settings = settings(ThemeMode.PAPER))
                AuraTheme(mode = ThemeMode.PAPER) {
                    com.aura.launcher.assist.AssistScreen(state, ear, notReady, {}, {}, {}, {}, {}, {})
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
}
