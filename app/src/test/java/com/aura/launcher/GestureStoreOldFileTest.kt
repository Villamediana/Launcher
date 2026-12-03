package com.aura.launcher

import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.gestures.GestureAction
import com.aura.launcher.gestures.GestureStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A gestures.json from when gestures could do more still loads its app gestures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GestureStoreOldFileTest {

    @Test
    fun oldStepsAreDroppedAndAppGesturesKept() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dot = """{"x":0.1,"y":0.2}"""
        File(context.filesDir, "gestures.json").writeText(
            """[
              {"id":"a","name":"Música","templates":[[$dot]],"actions":[
                {"kind":"com.aura.launcher.gestures.GestureAction.Torch","on":true},
                {"kind":"com.aura.launcher.gestures.GestureAction.OpenApp","packageName":"com.music","label":"Música"}
              ]},
              {"id":"b","name":"Voltar","templates":[[$dot]],"actions":[
                {"kind":"com.aura.launcher.gestures.GestureAction.System","action":"BACK"}
              ]}
            ]""",
        )
        val store = GestureStore(context)
        store.load()
        val loaded = store.gestures.value
        assertEquals(listOf("Música"), loaded.map { it.name })
        assertEquals(listOf(GestureAction.OpenApp("com.music", "Música")), loaded.single().actions)
    }
}
