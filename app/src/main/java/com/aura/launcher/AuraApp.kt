package com.aura.launcher

import android.app.Application
import android.util.Log
import com.aura.launcher.apps.AppRepository
import com.aura.launcher.apps.SemanticIndex
import com.aura.launcher.data.CalendarRepository
import com.aura.launcher.data.CrashLog
import com.aura.launcher.data.Settings
import com.aura.launcher.data.SettingsRepository
import com.aura.launcher.data.WeatherRepository
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Single owner of everything with a lifetime longer than a screen: the app
 * list, settings, the stores behind the home screen's cards. A launcher is
 * relaunched constantly as the user leaves and returns, so anything expensive
 * that lives in an Activity gets rebuilt over and over — this is where it does
 * not.
 */
class AuraApp : Application() {

    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            // Most UI-triggered persistence work lands here. A full disk or a
            // transient DataStore failure must fail that operation, not kill
            // the launcher process and take the home screen down with it.
            CoroutineExceptionHandler { _, e ->
                Log.e(TAG, "Uncaught failure on the application scope", e)
            }
    )

    lateinit var settingsRepository: SettingsRepository private set
    lateinit var appRepository: AppRepository private set
    lateinit var calendar: CalendarRepository private set
    lateinit var weather: WeatherRepository private set
    lateinit var gestures: com.aura.launcher.gestures.GestureStore private set
    lateinit var geo: com.aura.launcher.web.Geo private set
    /** What a gesture feels like under the finger. */
    lateinit var haptics: com.aura.launcher.ui.Haptics private set

    /** The assistant's connection (endpoint, sealed key, model) and what it spent. */
    val ai: com.aura.launcher.ai.AiStore by lazy { com.aura.launcher.ai.AiStore(this) }
    val foundry: com.aura.launcher.ai.FoundryClient by lazy {
        com.aura.launcher.ai.FoundryClient(ai, onUsage = ai::addUsage)
    }

    /** The MCP server the assistant can use: address, login, tools and their switches. */
    val mcp: com.aura.launcher.ai.mcp.McpHub by lazy {
        com.aura.launcher.ai.mcp.McpHub(this, scope, clientVersion = BuildConfig.VERSION_NAME)
    }

    /** One assistant for the whole app: a question keeps going when its card closes. */
    val assistant: com.aura.launcher.ai.Assistant by lazy {
        com.aura.launcher.ai.Assistant(this, scope).also { a ->
            // The person comes first: what it was looking at by itself waits.
            scope.launch { a.state.map { it.working != null }.distinctUntilChanged().collect { if (it && followsMade.isInitialized()) follows.giveWay() } }
        }
    }

    private val followsMade = lazy { com.aura.launcher.ai.follow.Follows(this, scope) }

    /** What the assistant looks at again by itself, and when. */
    val follows: com.aura.launcher.ai.follow.Follows by followsMade

    /** What the assistant remembers between conversations (on the phone only). */
    val memory: com.aura.launcher.ai.memory.MemoryGraph by lazy {
        com.aura.launcher.ai.memory.MemoryGraph(java.io.File(filesDir, "memory/graph.json"), com.aura.launcher.ai.VaultSealer)
    }

    /** The person's notes and lists. */
    val notes: com.aura.launcher.notes.Notes by lazy { com.aura.launcher.notes.Notes(java.io.File(filesDir, "notes.json"), scope) }

    /** The one on the screen, while its page is there. */
    var openNote: (() -> Int?)? = null

    /** The same, said in a few words for the assistant. */
    fun noteInFront(): String? = openNote?.invoke()?.let(notes::get)?.let { "${if (it.isList) "list" else "note"} #${it.id} \"${it.name}\"" }

    private val browserMade = lazy {
        com.aura.launcher.browser.BrowserHub(this, scope).also { hub ->
            // The assistant is done: the tab it was working in may rest.
            scope.launch { assistant.state.map { it.working == null }.distinctUntilChanged().collect { if (it) hub.release() } }
        }
    }

    /** The browser inside the launcher: its tabs and logins, for the person and the assistant alike. Costs nothing until opened. */
    val browser: com.aura.launcher.browser.BrowserHub by browserMade

    /** Closes what the assistant had open while it looked at something by itself. */
    fun endErrands() { if (browserMade.isInitialized()) browser.endErrands() }

    /** The page in the browser, if the browser is on the screen. */
    suspend fun browserPage(): String? {
        if (!browserMade.isInitialized()) return null
        return withContext(Dispatchers.Main.immediate) {
            browser.current?.takeUnless { browser.window == null || it.blank }?.let { "${it.name} (${com.aura.launcher.browser.Address.host(it.url)})" }
        }
    }

    /**
     * The sites open in the browser, each with its tab's number, the ones used last first.
     * Known without waking the browser: it keeps its tabs written down.
     */
    suspend fun openSites(): List<String> {
        class Open(val number: Int, val title: String, val url: String, val usedAt: Long)
        val open = if (browserMade.isInitialized()) withContext(Dispatchers.Main.immediate) { browser.tabs.mapIndexed { i, t -> Open(i + 1, t.title, t.url, t.usedAt) } }
        else withContext(Dispatchers.IO) { com.aura.launcher.browser.BrowserStore.of(this@AuraApp).saved.tabs.mapIndexed { i, t -> Open(i + 1, t.title, t.url, 0) } }
        return open.filter { com.aura.launcher.browser.Address.isWeb(it.url) }.sortedByDescending { it.usedAt }
            .distinctBy { com.aura.launcher.browser.Address.site(it.url) }
            .map { t -> "${t.number} " + com.aura.launcher.browser.Address.host(t.url).let { if (t.title.isBlank()) it else "${t.title.take(30)} ($it)" } }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (browserMade.isInitialized()) browser.trim(level)
    }

    /** Which app this place and hour usually call for. Learned on the phone only. */
    val routines: com.aura.launcher.routine.Routines by lazy { com.aura.launcher.routine.Routines(this, scope) }

    /** Set when something outside the home screen (the assistant) asks for Settings to open. */
    val openSettings = MutableStateFlow(false)

    /** Latest settings, readable synchronously from non-suspending call sites. */
    val currentSettings = MutableStateFlow(Settings())

    /**
     * The favourite apps' keys, held here rather than collected per screen.
     *
     * Because *when* they arrive is visible. Read once here, before the first
     * frame is allowed out, and the row of favourites is simply there instead
     * of animating in under the user's thumb on every unlock.
     */
    val favoriteKeys = MutableStateFlow<List<String>>(emptyList())

    /**
     * False until settings have been read from disk once, so the first frame
     * is never the defaults' wrong onboarding step or wrong theme.
     */
    val settingsLoaded = MutableStateFlow(false)

    private val settingsSeen = MutableStateFlow(false)
    private val favoritesSeen = MutableStateFlow(false)

    /** Rebuilt whenever the app list or usage counters change. */
    val semanticIndex = MutableStateFlow(SemanticIndex(emptyList()))

    /**
     * Runtime permission bridge. MainActivity installs a real implementation
     * while it is in the foreground; without an Activity a request cannot be
     * shown, so the default simply reports "not granted".
     */
    @Volatile
    var permissionRequester: (suspend (String) -> Boolean) = { false }

    override fun onCreate() {
        super.onCreate()

        CrashLog.install(this)
        settingsRepository = SettingsRepository(this)
        // Aliases are read fresh on every repo reload; caching them here keeps
        // the read synchronous, and the flow below triggers a reload whenever
        // the user renames or clears an app.
        val currentAliases = MutableStateFlow<Map<String, String>>(emptyMap())
        appRepository = AppRepository(this, scope, aliasesProvider = { currentAliases.value })
        calendar = CalendarRepository(this)
        weather = WeatherRepository(this)
        gestures = com.aura.launcher.gestures.GestureStore(this)
        geo = com.aura.launcher.web.Geo()
        haptics = com.aura.launcher.ui.Haptics(this) { currentSettings.value.hapticsEnabled }

        scope.launch {
            settingsRepository.settings.collect {
                currentSettings.value = it
                settingsSeen.value = true
                settingsLoaded.value = favoritesSeen.value
            }
        }
        scope.launch {
            settingsRepository.favorites.collect {
                favoriteKeys.value = it
                favoritesSeen.value = true
                settingsLoaded.value = settingsSeen.value
            }
        }
        scope.launch { gestures.load() }
        scope.launch {
            combine(appRepository.apps, settingsRepository.usage) { apps, usage ->
                val now = semanticIndex.value
                if (now.isOf(apps)) now.withUsage(usage)
                // Normalising names and building trigram sets is CPU work; off
                // the main dispatcher so it never competes with opening the drawer.
                else withContext(Dispatchers.Default) { SemanticIndex(apps, usage) }
            }.collect { semanticIndex.value = it }
        }

        appRepository.onLaunched = { routines.noteOpened(it.packageName) }
        appRepository.start()
        // An app that was force-stopped lost its alarms; they are back as soon as it is opened.
        scope.launch { follows.arm() }

        // Alias changes drive an app-list reload — the sort key and the
        // display strings both depend on the alias map.
        scope.launch {
            settingsRepository.aliases.collect { map ->
                if (map != currentAliases.value) {
                    currentAliases.value = map
                    appRepository.reload()
                }
            }
        }
    }

    internal companion object {
        const val TAG = "AuraApp"
    }
}
