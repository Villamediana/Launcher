package com.aura.launcher.ai.follow

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.AuraApp
import com.aura.launcher.ai.AiConfig
import com.aura.launcher.ai.AssistHost
import com.aura.launcher.ai.Assistant
import com.aura.launcher.ai.Conversation
import com.aura.launcher.ai.FoundryClient
import com.aura.launcher.browser.BrowserHub
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "pt-rBR")
class FollowsTest {

    private val app: AuraApp get() = ApplicationProvider.getApplicationContext()
    private val minute = 60_000L
    private var now = System.currentTimeMillis()
    private var busy = false
    private val looks = ArrayList<Follow>()
    private var answer: suspend (Follow) -> Report = { Report(seen = "igual") }

    private fun follows() = Follows(app, CoroutineScope(Dispatchers.Unconfined), clock = { now }, busy = { busy }, look = { looks += it; answer(it) })
    private fun Follows.start(every: Int = 60, times: List<String> = emptyList(), title: String = "Pedido") =
        add { Follow(it, title, "Ver o pedido", every, times, next = now + every * minute) }!!

    private val shade get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
    private fun said() = shade.map { it.extras.getCharSequence("android.text").toString() }

    @Before fun allowed() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    // ------------------------------------------------------------- when --

    @Test fun knowsWhenToLookAgain() {
        val zone = ZoneId.of("America/Sao_Paulo")
        fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
        val f = Follow(1, "x", "x", next = 0)
        assertEquals(at("2026-12-24T12:30"), f.copy(every = 360).after(at("2026-12-24T06:30"), zone))
        val twice = f.copy(times = listOf("18:30", "08:00"))
        assertEquals(at("2026-12-24T08:00"), twice.after(at("2026-12-24T06:30"), zone))
        assertEquals(at("2026-12-24T18:30"), twice.after(at("2026-12-24T08:00"), zone))
        assertEquals(at("2026-12-25T08:00"), twice.after(at("2026-12-24T18:30"), zone))
        // 24 de dezembro de 2026 é quinta; segunda é a próxima.
        assertEquals(at("2026-12-28T08:00"), twice.copy(days = listOf(1)).after(at("2026-12-24T06:30"), zone))
        assertEquals(at("2026-12-31T08:00"), f.copy(times = listOf("08:00"), days = listOf(4)).after(at("2026-12-24T08:00"), zone))
        assertNull(f.after(at("2026-12-24T06:30"), zone))
        assertEquals(listOf("08:00", "18:30"), Follow.timesOf("18:30, 8h, 25:00"))
        assertEquals(listOf(1, 3), Follow.daysOf("wed, Monday"))
        assertEquals(emptyList<Int>(), Follow.daysOf("mon tue wed thu fri sat sun"))
    }

    @Test fun saysItInTheLauncherLanguage() {
        val f = Follow(1, "x", "x", next = 0)
        assertEquals("a cada 6 h", f.copy(every = 360).rhythm(app.resources))
        assertEquals("1× por dia", f.copy(every = 1440).rhythm(app.resources))
        assertEquals("seg, qua · 08:00", f.copy(times = listOf("08:00"), days = listOf(3, 1)).rhythm(app.resources))
        assertEquals("uma vez", f.rhythm(app.resources))
    }

    // ------------------------------------------------------------ looks --

    @Test fun looksWhenDueAndSpeaksOnlyWhenThereIsSomething() {
        val all = follows(); val f = all.start()
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)).nextScheduledAlarm
        assertEquals(f.next, alarm!!.triggerAtTime)
        all.due(); assertEquals(0, looks.size)
        now += 60 * minute
        all.due()
        assertEquals(1, looks.size); assertTrue(shade.isEmpty())
        assertEquals("igual", all.get(f.id)!!.seen); assertEquals(now + 60 * minute, all.get(f.id)!!.next)
        now += 60 * minute
        answer = { Report(tell = "Saiu para **entrega**", seen = "saiu para entrega", note = "ver /orders", next = now + 600 * minute) }
        all.due()
        assertEquals(listOf("Saiu para entrega"), said())
        assertEquals(now + 600 * minute, all.get(f.id)!!.next)
        assertNull(all.looking.value)
        // It survives the phone being restarted.
        val again = follows().get(f.id)!!
        assertEquals("ver /orders", again.note); assertEquals("Saiu para **entrega**", again.told)
        assertTrue(Look.request(again).contains("ver /orders") && Look.request(again).contains("Saiu para"))
    }

    @Test fun whatIsOverIsNotLookedAtAgainAndGoesAwayLater() {
        val all = follows(); val f = all.start(); all.start(title = "Outro")
        answer = { Report(tell = "Chegou", done = it.id == f.id) }
        now += 61 * minute; all.due()
        assertTrue(all.get(f.id)!!.over)
        now += 61 * minute; all.due()
        assertEquals(1, looks.count { it.id == f.id })
        // Its notification still opens on what was said, for some days.
        assertEquals("Chegou", all.get(f.id)!!.told)
        now += 4 * 24 * 60 * minute; all.due()
        assertNull(all.get(f.id))
    }

    @Test fun aFailedLookIsTriedSoonerAndToldOnce() {
        val all = follows(); val f = all.start(every = 24 * 60)
        answer = { throw LookFailed("Sem conexão agora.") }
        now = f.next
        repeat(5) { all.due(); now = all.get(f.id)!!.next }
        assertEquals(5, looks.size)
        assertEquals(listOf("Não consegui olhar: Sem conexão agora."), said())
        assertEquals("Sem conexão agora.", all.get(f.id)!!.trouble)
        answer = { Report(seen = "ok") }
        all.due()
        assertEquals("", all.get(f.id)!!.trouble); assertEquals(0, all.get(f.id)!!.fails)
    }

    @Test fun thePersonComesFirst() {
        val all = follows(); val f = all.start()
        now += 61 * minute; busy = true
        all.due()
        assertEquals(0, looks.size); assertTrue(all.get(f.id)!!.next > now)
        busy = false; now = all.get(f.id)!!.next
        // Asked something in the middle of a look: it stops, and is taken up again.
        val hang = CompletableDeferred<Report>(); answer = { hang.await() }
        val ring = { shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.minOfOrNull { it.triggerAtTime } ?: Long.MAX_VALUE }
        all.due(); assertEquals(f.id, all.looking.value?.id)
        val before = ring(); all.change(f.id) { it.copy(task = "Ver de novo") }; assertEquals(before, ring())
        all.giveWay()
        assertNull(all.looking.value); assertEquals(0, all.get(f.id)!!.fails)
        assertEquals(now + 3 * minute, all.get(f.id)!!.next)
        answer = { Report(seen = "visto") }; now += 3 * minute; all.due()
        assertEquals("visto", all.get(f.id)!!.seen)
    }

    @Test fun pausedIsLeftAloneAndRemovedIsGone() {
        val all = follows(); val f = all.start()
        all.pause(f.id, true); now += 200 * minute; all.due()
        assertEquals(0, looks.size)
        assertNull(shadowOf(app.getSystemService(AlarmManager::class.java)).nextScheduledAlarm)
        all.pause(f.id, false); assertTrue(all.get(f.id)!!.next > now)
        all.remove(f.id); assertNull(all.get(f.id))
        // A number is never used twice: an old notification cannot open on something else.
        assertEquals(f.id + 1, all.start().id)
    }

    // ------------------------------------------------------- by the model --

    private val host = object : AssistHost { override val context: Context get() = app; override fun close() = Unit }
    private fun FollowTool.call(vararg a: Pair<String, Any>) = runBlocking {
        run(JsonObject(a.associate { (k, v) -> k to when (v) { is Int -> JsonPrimitive(v); is Boolean -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) } }), host)
    }

    @Test fun startedChangedAndStoppedInConversation() {
        val all = follows(); val tool = FollowTool({ all })
        assertTrue(tool.call("action" to "start", "title" to "Pedido", "task" to "Ver").startsWith("error: say when"))
        assertTrue(tool.call("action" to "start", "title" to "Pedido", "task" to "Ver", "every_minutes" to 1).startsWith("ok"))
        val f = all.list.value.single()
        assertEquals(Follow.LEAST, f.every)
        assertTrue(tool.call("action" to "list").contains("#${f.id} \"Pedido\""))
        tool.call("action" to "change", "id" to f.id, "times" to "08:00", "days" to "mon")
        all.get(f.id)!!.let { assertEquals(0, it.every); assertEquals(listOf("08:00"), it.times); assertEquals(listOf(1), it.days); assertEquals("Ver", it.task) }
        tool.call("action" to "change", "id" to f.id, "paused" to true); assertTrue(all.get(f.id)!!.paused)
        tool.call("action" to "change", "id" to f.id, "every_minutes" to 120, "paused" to false)
        all.get(f.id)!!.let { assertEquals(120, it.every); assertTrue(it.times.isEmpty() && it.live) }
        assertTrue(tool.call("action" to "report", "tell" to "x").startsWith("error"))
        assertTrue(tool.call("action" to "stop", "id" to 99).startsWith("error: there is no #99"))
        assertTrue(tool.call("action" to "stop", "id" to f.id).startsWith("ok")); assertTrue(all.list.value.isEmpty())
    }

    private fun sse(vararg events: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(events.joinToString("") { "data: $it\n\n" })
    private val end = """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":5}}}"""

    /** A whole look: asked alone, answers in words by mistake, is asked for the report, and gives it. */
    @Test fun aLookEndsInAReport() {
        val server = MockWebServer().apply { start() }
        server.enqueue(sse("""{"type":"response.output_text.delta","delta":"Chegou."}""", """{"type":"response.output_item.done","item":{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Chegou."}]}}""", end))
        server.enqueue(sse("""{"type":"response.output_item.done","item":{"type":"function_call","name":"follow","call_id":"c1","arguments":"{\"action\":\"report\",\"tell\":\"Chegou\",\"seen\":\"entregue\",\"done\":true}"}}""", end))
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val look = Look(app, scope, assistant = { tools ->
            Assistant(app, scope, foundry = { FoundryClient({ server.url("/").toString() }, { "k" }) }, config = { AiConfig("x", true, "dep", "gpt-6-luna") }, tools = { tools }, lastSent = { 0 }, markSent = {}, conversation = Conversation(), serverNote = { "" }, memoryNote = { "" }, notifyDone = { _, _ -> error("nobody is told but by the follow") })
        }, tools = { listOf(it) })
        val going = CoroutineScope(Dispatchers.IO).async { look.at(Follow(7, "Pedido", "Ver o pedido na Amazon", 60, next = 0)) }
        val until = System.currentTimeMillis() + 10_000
        while (!going.isCompleted && System.currentTimeMillis() < until) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(10) }
        val r = runBlocking { withTimeout(1_000) { going.await() } }
        assertEquals(Report(tell = "Chegou", seen = "entregue", done = true), r)
        val first = server.takeRequest().body.readUtf8()
        assertTrue("Follow #7" in first && "Ver o pedido na Amazon" in first)
        assertEquals(2, server.requestCount)
        server.shutdown()
    }

    /** Alone or in conversation, the functions sent are the same to the letter: they share one cached beginning. */
    @Test fun theSameFunctionsEitherWay() {
        val a = com.aura.launcher.ai.AssistToolbox.all(app).map { it.definition.toString() }
        val b = com.aura.launcher.ai.AssistToolbox.all(app, alone = FollowTool({ app.follows }, Follow(1, "x", "x", next = 0))).map { it.definition.toString() }
        assertEquals(a, b)
    }

    @Test fun whatItFoundIsOnTheCardAndInTheConversation() {
        val talk = Conversation()
        val a = Assistant(app, CoroutineScope(Dispatchers.Unconfined), conversation = talk)
        a.found("Pedido da Amazon", "Saiu para entrega"); a.found("Pedido da Amazon", "Saiu para entrega")
        val turn = a.state.value.turns.single()
        assertEquals("Saiu para entrega", turn.answer); assertTrue(turn.done)
        assertTrue(talk.messages().toString().contains("Pedido da Amazon"))
    }

    // -------------------------------------------------------- its pages --

    @Test fun itsPagesAreNeverAmongThePersons() {
        val hub = BrowserHub(app, CoroutineScope(Dispatchers.Main))
        val mine = hub.open("https://www.amazon.com.br/")
        val its = hub.tabFor("https://www.amazon.com.br/orders", hub.errands)
        assertTrue(its !== mine); hub.go(its, "https://www.amazon.com.br/orders"); hub.drive(its)
        assertSame(its, hub.tabFor("https://outro.com", hub.errands))
        // A sign-in box of its own page comes and goes without the person's tabs noticing.
        val box = hub.open(opener = its); hub.drive(box)
        assertEquals(listOf(mine), hub.tabs.toList()); assertSame(mine, hub.current)
        hub.close(box); assertSame(its, hub.driven)
        hub.endErrands()
        assertNull(hub.driven); assertNull(its.view); assertTrue(hub.errands.isEmpty())
        assertEquals(listOf(mine), hub.tabs.toList()); assertNull(hub.worked)
        // The person's own work is not touched by an errand ending.
        hub.drive(mine); hub.errand(); hub.endErrands()
        assertSame(mine, hub.driven); hub.release()
    }

    @Test fun theServiceStaysOnlyWhileThereIsWork() {
        val c = org.robolectric.Robolectric.buildService(com.aura.launcher.ai.WorkService::class.java, android.content.Intent()).create().startCommand(0, 1)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertNotNull(shadowOf(c.get()).lastForegroundNotification)
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        c.destroy()
        assertFalse(app.assistant.working)
    }
}
