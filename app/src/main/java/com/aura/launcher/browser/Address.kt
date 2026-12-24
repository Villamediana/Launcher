package com.aura.launcher.browser

import java.net.URI
import java.net.URLEncoder

/** What the address bar takes: an address, or words to look for. */
object Address {

    private val SCHEME = Regex("^(https?)://.+", RegexOption.IGNORE_CASE)
    private val HOST = Regex("""^[\p{L}\d-]+(\.[\p{L}\d-]+)+\.?(:\d{1,5})?([/?#].*)?$""")
    private val LOCAL = Regex("""^(localhost|\d{1,3}(\.\d{1,3}){3})(:\d{1,5})?([/?#].*)?$""", RegexOption.IGNORE_CASE)
    private val PORT = Regex("""^[\p{L}\d-]+:\d{2,5}([/?#].*)?$""")

    /** The page [typed] means. A system on the local network rarely has https; anything else gets it. */
    fun of(typed: String): String {
        val t = typed.trim()
        return when {
            SCHEME.matches(t) -> t
            t.any { it.isWhitespace() } -> search(t)
            LOCAL.matches(t) || PORT.matches(t) -> "http://$t"
            HOST.matches(t) && t.substringBefore('/').substringAfterLast('.').any { it.isLetter() } -> "https://$t"
            else -> search(t)
        }
    }

    fun search(words: String) = "https://www.google.com/search?q=" + URLEncoder.encode(words, "UTF-8")

    fun isWeb(url: String?): Boolean = url != null && SCHEME.matches(url)

    /** "mail.google.com", without the www; the address itself when there is no host. */
    fun host(url: String): String =
        runCatching { URI(url.substringBefore('#').substringBefore('?')).host }.getOrNull()?.removePrefix("www.") ?: url.take(60)

    /**
     * What makes two addresses the same site: the machine and its port (two
     * systems on one server are two sites), whether it is the phone's version
     * or not.
     */
    fun site(url: String): String = runCatching {
        val u = URI(url.substringBefore('#').substringBefore('?'))
        u.host.lowercase().removePrefix("www.").removePrefix("m.") + if (u.port in setOf(-1, 80, 443)) "" else ":${u.port}"
    }.getOrDefault(host(url))

    /** The address without what changes from visit to visit. */
    fun plain(url: String): String = url.substringBefore('#').substringBefore('?').trimEnd('/')

    private val PASSING = Regex("(^|[&_-])(code|token|state|nonce|sig|signature|session|sid|ticket|samlrequest|samlresponse|password|key|auth)[a-z_]*=", RegexOption.IGNORE_CASE)

    /**
     * The address worth keeping or telling: without the place in the page, and
     * without a query that carries a sign-in through (it opens nothing later,
     * and is nobody else's business).
     */
    fun tidy(url: String): String {
        val u = url.substringBefore('#')
        val query = u.substringAfter('?', "")
        return if (query.length > 300 || PASSING.containsMatchIn(query)) u.substringBefore('?') else u
    }

    /** A machine at home or at the office: its certificate is often its own. */
    fun isPrivate(url: String): Boolean {
        val h = host(url)
        return h == "localhost" || !h.contains('.') || h.endsWith(".local") || h.endsWith(".lan") ||
            // Whole numbers only: "10.example.com" is anybody's.
            Regex("""(10|127)(\.\d{1,3}){3}|192\.168(\.\d{1,3}){2}|172\.(1[6-9]|2\d|3[01])(\.\d{1,3}){2}""").matches(h)
    }
}
