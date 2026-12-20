package com.aura.launcher.ai.memory

import com.aura.launcher.ai.Sealer
import com.aura.launcher.data.writeTextAtomically
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.Normalizer
import java.util.UUID

@Serializable
data class MemFact(val text: String, val at: Long)

/** Something the assistant knows about: a person, a place, an account, a preference, the person themselves. */
@Serializable
data class MemNode(
    val id: String,
    val name: String,
    val kind: String = "thing",
    val facts: List<MemFact> = emptyList(),
    /** label → sealed value. Only the labels are ever shown to the model unasked. */
    val secrets: Map<String, String> = emptyMap(),
    val aliases: List<String> = emptyList(),
    val updated: Long = 0,
)

@Serializable
data class MemEdge(val from: String, val rel: String, val to: String)

@Serializable
data class Graph(val nodes: List<MemNode> = emptyList(), val edges: List<MemEdge> = emptyList())

/**
 * What the assistant remembers between conversations, as a small graph: things
 * (people, places, accounts, preferences, the person themselves) with facts on
 * them, and named links between them ("Ana —irmã de→ eu").
 *
 * The model builds it itself through its memory functions; on each question
 * only the pieces that match the question (and the few facts about the person)
 * are put in front of it — never the whole graph, to keep requests small.
 *
 * Secrets (passwords, codes) are sealed with the phone's keystore and only
 * their labels are ever shown; the value comes out only when the model asks
 * for it by name, and the assistant asks before sending one anywhere.
 * Stored only on the phone.
 */
class MemoryGraph(
    private val file: File,
    private val sealer: Sealer,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val _graph = MutableStateFlow(load())
    val graph: StateFlow<Graph> = _graph.asStateFlow()

    private fun load(): Graph = runCatching { json.decodeFromString(Graph.serializer(), file.readText()) }.getOrDefault(Graph())

    @Synchronized
    private fun write(g: Graph) {
        _graph.value = g
        runCatching { file.writeTextAtomically(json.encodeToString(Graph.serializer(), g)) }
    }

    // -------------------------------------------------------------- writing --

    /** Adds [fact] to [about] (created if new), and links it to others. Returns what was saved, in a line. */
    @Synchronized
    fun remember(about: String, fact: String?, kind: String? = null, links: List<Pair<String, String>> = emptyList()): String {
        var g = _graph.value
        val (node, g1) = upsert(g, about, kind)
        g = g1
        var n = node
        val f = fact?.trim().orEmpty()
        // A saved password must never be copied into plain memory (it would go out with every question).
        if (f.isNotEmpty() && containsSecret(g, f)) return "error: that contains a saved secret; secrets only go in memory_save_secret"
        if (f.isNotEmpty()) {
            val key = norm(f)
            // The same thing said again replaces the older wording instead of piling up.
            val kept = n.facts.filter { norm(it.text) != key && !(key.contains(norm(it.text)) && norm(it.text).length > 12) }
            n = n.copy(facts = (kept + MemFact(f.take(MAX_FACT), clock())).takeLast(MAX_FACTS), updated = clock())
        }
        g = g.replace(n)
        for ((rel, other) in links) {
            if (other.isBlank() || rel.isBlank()) continue
            val (o, g2) = upsert(g, other, null)
            g = g2
            val edge = MemEdge(n.id, rel.trim().take(40), o.id)
            if (g.edges.none { it == edge }) g = g.copy(edges = g.edges + edge)
        }
        write(g)
        return "ok: saved about ${n.name}"
    }

    private fun containsSecret(g: Graph, text: String): Boolean {
        val t = norm(text).replace(" ", "")
        return g.nodes.asSequence().flatMap { it.secrets.values.asSequence() }.mapNotNull { sealer.open(it) }.any { v ->
            val s = norm(v).replace(" ", "")
            s.isNotEmpty() && if (s.length >= 4) t.contains(s) else Regex("(?<![a-z0-9])" + Regex.escape(norm(v)) + "(?![a-z0-9])").containsMatchIn(norm(text))
        }
    }

    @Synchronized
    fun saveSecret(about: String, label: String, value: String): String {
        val (node, g) = upsert(_graph.value, about, null)
        val l = label.trim().take(60).ifBlank { "secret" }
        write(g.replace(node.copy(secrets = node.secrets + (l to sealer.seal(value)), updated = clock())))
        return "ok: secret \"$l\" of ${node.name} saved (sealed on the phone)"
    }

    /** Forgets a whole thing, or only its facts that contain [fact], or one secret [secret]. */
    @Synchronized
    fun forget(about: String, fact: String? = null, secret: String? = null): String {
        val g = _graph.value
        val n = find(g, about) ?: return "error: nothing remembered about $about"
        return when {
            secret != null -> {
                val keep = n.secrets.filterKeys { norm(it) != norm(secret) }
                write(g.replace(n.copy(secrets = keep)))
                if (keep.size == n.secrets.size) "error: no secret \"$secret\" on ${n.name}" else "ok: forgot the secret"
            }
            fact != null -> {
                val keep = n.facts.filterNot { norm(it.text).contains(norm(fact)) }
                write(g.replace(n.copy(facts = keep)))
                "ok: forgot ${n.facts.size - keep.size} fact(s) about ${n.name}"
            }
            else -> { delete(n.id); "ok: forgot ${n.name}" }
        }
    }

    /** The thing as it is now, to put back exactly (undo); null when it does not exist yet. */
    @Synchronized
    fun snapshot(about: String): MemNode? = find(_graph.value, about)

    /**
     * Puts [about] back as it was in [before] (a snapshot taken before a save
     * or a forget): only that change goes, nothing else the person had.
     */
    @Synchronized
    fun restore(about: String, before: MemNode?): Boolean {
        val g = _graph.value
        val now = find(g, about) ?: before?.let { b -> g.nodes.firstOrNull { it.id == b.id } }
        return when {
            before == null && now == null -> false
            before == null -> { delete(now!!.id); true }
            g.nodes.any { it.id == before.id } -> { write(g.replace(before)); true }
            else -> { write(g.copy(nodes = g.nodes + before)); true }
        }
    }

    @Synchronized
    fun delete(id: String) {
        val g = _graph.value
        write(Graph(g.nodes.filter { it.id != id }, g.edges.filter { it.from != id && it.to != id }))
    }

    @Synchronized
    fun clear() = write(Graph())

    // -------------------------------------------------------------- reading --

    /** The value of one secret, or null. */
    fun secret(about: String, label: String): String? {
        val n = find(_graph.value, about) ?: return null
        val sealed = n.secrets.entries.firstOrNull { norm(it.key) == norm(label) }?.value
            ?: n.secrets.entries.firstOrNull { norm(it.key).contains(norm(label)) || norm(label).contains(norm(it.key)) }?.value
            ?: return null
        return sealer.open(sealed)
    }

    /** What matches [query], as compact text with each thing's links. */
    fun recall(query: String, limit: Int = 6): String {
        val g = _graph.value
        val hits = rank(g, query).take(limit)
        if (hits.isEmpty()) return "nothing remembered about that"
        return hits.joinToString("\n") { describe(g, it) }
    }

    /**
     * What goes in front of a question: the facts about the person, and the
     * few things the question mentions (with their links). Empty when nothing
     * matches — nothing is sent then.
     */
    fun context(question: String, maxChars: Int = MAX_CONTEXT): String {
        val g = _graph.value
        if (g.nodes.isEmpty()) return ""
        val me = g.nodes.firstOrNull { it.kind == SELF }
        val hits = rank(g, question).filter { it.id != me?.id }.take(5)
        val lines = buildList {
            me?.let { add(describe(g, it)) }
            hits.forEach { add(describe(g, it)) }
        }
        // Each line has a fair share, so one long line never pushes the others (or everything) out.
        val share = maxOf(200, maxChars / lines.size.coerceAtLeast(1))
        val out = StringBuilder()
        for (l in lines) {
            val cut = if (l.length > share) l.take(share - 1) + "…" else l
            if (out.length + cut.length > maxChars) continue
            out.append(cut).append('\n')
        }
        return out.toString().trim()
    }

    private fun describe(g: Graph, n: MemNode): String {
        val byId = g.nodes.associateBy { it.id }
        val links = g.edges.filter { it.from == n.id || it.to == n.id }.take(8).mapNotNull { e ->
            if (e.from == n.id) byId[e.to]?.let { "${e.rel} → ${it.name}" } else byId[e.from]?.let { "${it.name} → ${e.rel} → this" }
        }
        val parts = buildList {
            addAll(n.facts.takeLast(8).map { it.text })
            if (links.isNotEmpty()) add("links: " + links.joinToString(", "))
            if (n.secrets.isNotEmpty()) add("secrets saved (ask memory_secret): " + n.secrets.keys.joinToString(", "))
        }
        val name = if (n.kind == SELF) "the person (me)" else "${n.name} [${n.kind}]"
        return "- $name: " + parts.joinToString("; ").ifBlank { "(nothing yet)" }
    }

    private fun rank(g: Graph, query: String): List<MemNode> {
        // "Ana." at the end of a sentence is still "ana" (dots and dashes only count inside a word: a.b@c.com, +55-11).
        val words = norm(query).split(Regex("[^a-z0-9@+._-]+")).map { it.trim('.', '_', '-', '+', '@') }.filter { it.length >= 3 && it !in STOP }.toSet()
        if (words.isEmpty()) return emptyList()
        return g.nodes.map { n ->
            val names = (listOf(n.name) + n.aliases).map(::norm)
            var score = 0
            for (w in words) {
                if (names.any { name -> name.split(' ').any { it == w } }) score += 6
                else if (names.any { it.contains(w) }) score += 3
                if (n.facts.any { norm(it.text).contains(w) }) score += 1
                if (n.secrets.keys.any { norm(it).contains(w) }) score += 2
            }
            n to score
        }.filter { it.second > 0 }.sortedWith(compareByDescending<Pair<MemNode, Int>> { it.second }.thenByDescending { it.first.updated }).map { it.first }
    }

    // ------------------------------------------------------------- plumbing --

    private fun upsert(g: Graph, about: String, kind: String?): Pair<MemNode, Graph> {
        val self = isSelf(about)
        find(g, about)?.let { n ->
            val k = when { self -> SELF; kind != null && n.kind == "thing" -> kind.take(20); else -> n.kind }
            val updated = n.copy(kind = k)
            return updated to g.replace(updated)
        }
        val n = MemNode(
            id = UUID.randomUUID().toString().take(8),
            name = if (self) "eu" else about.trim().take(60),
            kind = if (self) SELF else (kind?.trim()?.take(20)?.ifBlank { null } ?: "thing"),
            updated = clock(),
        )
        val trimmed = if (g.nodes.size >= MAX_NODES) g.nodes.sortedBy { it.updated }.drop(1) else g.nodes
        return n to g.copy(nodes = trimmed + n)
    }

    private fun find(g: Graph, about: String): MemNode? {
        if (isSelf(about)) return g.nodes.firstOrNull { it.kind == SELF }
        val k = norm(about)
        return g.nodes.firstOrNull { norm(it.name) == k || it.aliases.any { a -> norm(a) == k } }
    }

    private fun Graph.replace(n: MemNode) = copy(nodes = nodes.map { if (it.id == n.id) n else it })

    companion object {
        const val SELF = "self"
        private const val MAX_FACT = 400
        private const val MAX_FACTS = 40
        private const val MAX_NODES = 600
        private const val MAX_CONTEXT = 1_500
        private val SELF_NAMES = setOf("me", "eu", "yo", "myself", "the person", "user", "usuario", "usuário", "mim")
        private val STOP = setOf(
            "the", "and", "for", "with", "que", "para", "com", "uma", "por", "como", "mais", "meu", "minha", "isso", "esse",
            "essa", "aqui", "ali", "manda", "mande", "envia", "faz", "faça", "pra", "pro", "del", "los", "las", "una", "con",
            "por", "favor", "what", "this", "that", "you", "can", "the", "não", "sim", "tem", "ter", "ele", "ela",
        ).map { norm(it) }.toSet()

        fun isSelf(about: String) = norm(about) in SELF_NAMES.map(::norm)

        fun norm(s: String): String =
            Normalizer.normalize(s.lowercase().trim(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("\\s+"), " ")
    }
}
