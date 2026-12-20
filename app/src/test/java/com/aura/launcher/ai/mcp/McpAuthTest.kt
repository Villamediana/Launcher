package com.aura.launcher.ai.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class McpAuthTest {
    private val server = MockWebServer().apply { start() }
    @After fun stop() = server.shutdown()
    private val base get() = server.url("/").toString().trimEnd('/')

    @Test fun discoversRegistersAndTradesTheCodeWithPkce() = runBlocking {
        val seen = ArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val j = { b: String -> MockResponse().setHeader("Content-Type", "application/json").setBody(b) }
                return when (request.path) {
                    "/.well-known/oauth-protected-resource/mcp" -> j("""{"resource":"$base/mcp","authorization_servers":["$base"]}""")
                    "/.well-known/oauth-authorization-server" -> j("""{"issuer":"$base","authorization_endpoint":"$base/oauth/authorize","token_endpoint":"$base/oauth/token","registration_endpoint":"$base/oauth/register","revocation_endpoint":"$base/oauth/revoke"}""")
                    "/oauth/register" -> j("""{"client_id":"c1"}""").setResponseCode(201)
                    "/oauth/token" -> j("""{"access_token":"A","refresh_token":"R","expires_in":3600,"token_type":"Bearer"}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val auth = McpAuth(clock = { 1_000L })
        val e = auth.discover("$base/mcp")
        assertEquals("$base/oauth/token", e.token)
        assertEquals("$base/mcp", e.resource)
        val id = auth.register(e, McpAuth.REDIRECT, "Launcher")
        assertEquals("c1", id)
        val reg = Json.parseToJsonElement(seen.first { it.path == "/oauth/register" }.body.readUtf8()).jsonObject
        assertEquals("\"none\"", reg["token_endpoint_auth_method"].toString())
        assertTrue(reg["redirect_uris"].toString().contains("com.villamediana.launcher:/mcp-oauth"))

        val verifier = McpAuth.randomToken(48)
        val page = auth.authorizeUrl(e, id, McpAuth.REDIRECT, McpAuth.challengeOf(verifier), "st")
        assertTrue(page.contains("code_challenge_method=S256"))
        assertTrue(page.contains("resource="))
        val t = auth.exchange(e, id, McpAuth.REDIRECT, "CODE", verifier)
        assertEquals("A", t.access)
        assertEquals("R", t.refresh)
        assertEquals(1_000L + 3_600_000L, t.expiresAt)
        val form = seen.last { it.path == "/oauth/token" }.body.readUtf8()
        assertTrue(form.contains("code_verifier=$verifier"))
    }

    @Test fun pkceChallengeIsSha256Base64Url() {
        // SHA-256, base64url without padding (checked against Python's hashlib).
        assertEquals("g0HQenC4EWAoAU-E-GOTJEhHbUFaInwNxYVk_Qpt8Zk", McpAuth.challengeOf("dBjftJeZ4CVP-mJ92K9qwOCH5sR8jjpiPh8ibPu2D10"))
    }
}
