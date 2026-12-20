package com.aura.launcher.ai.mcp

import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom

/** Where a server's login lives, as its discovery documents say. */
@Serializable
data class McpEndpoints(
    val issuer: String,
    val authorize: String,
    val token: String,
    val register: String? = null,
    val revoke: String? = null,
    /** The MCP's own address as the login knows it (the OAuth "resource"). */
    val resource: String,
)

data class McpTokens(val access: String, val refresh: String?, val expiresAt: Long)

/**
 * The standard MCP login (OAuth 2.1): find the login server from the MCP's
 * address, register this app once (dynamic registration), send the person to
 * the login page in the browser with PKCE, and trade the code for tokens that
 * renew themselves. Nothing here is specific to one server.
 */
class McpAuth(private val http: OkHttpClient = McpClient.DEFAULT_HTTP, private val clock: () -> Long = System::currentTimeMillis) {

    /** RFC 9728, then RFC 8414 — with the fallbacks older servers need. */
    suspend fun discover(mcpUrl: String): McpEndpoints {
        val u = URI(mcpUrl.trim())
        val origin = "${u.scheme}://${u.rawAuthority}"
        val path = u.rawPath.orEmpty().trimEnd('/')
        val prm = listOf("$origin/.well-known/oauth-protected-resource$path", "$origin/.well-known/oauth-protected-resource")
            .distinct().firstNotNullOfOrNull { getJson(it) }
        val issuer = (prm?.get("authorization_servers") as? JsonArray)?.firstOrNull()
            ?.let { (it as? JsonPrimitive)?.content }?.trimEnd('/') ?: origin
        val resource = prm?.s("resource") ?: mcpUrl.trim()
        val iu = URI(issuer)
        val iOrigin = "${iu.scheme}://${iu.rawAuthority}"
        val iPath = iu.rawPath.orEmpty().trimEnd('/')
        val meta = listOf(
            "$iOrigin/.well-known/oauth-authorization-server$iPath",
            "$iOrigin/.well-known/openid-configuration$iPath",
            "$issuer/.well-known/openid-configuration",
        ).distinct().firstNotNullOfOrNull { getJson(it) }
            ?: throw McpError("o servidor não tem login padrão (OAuth); use um token")
        return McpEndpoints(
            issuer = meta.s("issuer") ?: issuer,
            authorize = meta.s("authorization_endpoint") ?: throw McpError("login sem authorization_endpoint"),
            token = meta.s("token_endpoint") ?: throw McpError("login sem token_endpoint"),
            register = meta.s("registration_endpoint"),
            revoke = meta.s("revocation_endpoint"),
            resource = resource,
        )
    }

    /** Dynamic client registration: this app, as a public client (no secret). */
    suspend fun register(e: McpEndpoints, redirect: String, name: String): String {
        val url = e.register ?: throw McpError("o servidor não aceita registro de apps; use um token")
        val body = buildJsonObject {
            put("client_name", name)
            put("redirect_uris", JsonArray(listOf(JsonPrimitive(redirect))))
            put("grant_types", JsonArray(listOf(JsonPrimitive("authorization_code"), JsonPrimitive("refresh_token"))))
            put("response_types", JsonArray(listOf(JsonPrimitive("code"))))
            put("token_endpoint_auth_method", "none")
        }
        val r = http.newCall(Request.Builder().url(url).post(body.toString().toRequestBody(JSON)).build()).await()
        val json = r.use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw McpError("registro recusado: ${errorOf(text) ?: resp.code}", resp.code)
            McpClient.JSON.parseToJsonElement(text).jsonObject
        }
        return json.s("client_id") ?: throw McpError("registro sem client_id")
    }

    fun authorizeUrl(e: McpEndpoints, clientId: String, redirect: String, challenge: String, state: String): String =
        e.authorize.toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("redirect_uri", redirect)
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
            .addQueryParameter("resource", e.resource)
            .build().toString()

    suspend fun exchange(e: McpEndpoints, clientId: String, redirect: String, code: String, verifier: String): McpTokens =
        token(e, FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirect)
            .add("client_id", clientId)
            .add("code_verifier", verifier)
            .add("resource", e.resource)
            .build(), keepRefresh = null)

    suspend fun refresh(e: McpEndpoints, clientId: String, refresh: String): McpTokens =
        token(e, FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refresh)
            .add("client_id", clientId)
            .add("resource", e.resource)
            .build(), keepRefresh = refresh)

    /** Best effort: the server forgets this app's tokens. */
    suspend fun revoke(e: McpEndpoints, clientId: String, token: String) {
        val url = e.revoke ?: return
        runCatching {
            http.newCall(Request.Builder().url(url).post(FormBody.Builder().add("token", token).add("client_id", clientId).build()).build())
                .await().close()
        }
    }

    private suspend fun token(e: McpEndpoints, form: FormBody, keepRefresh: String?): McpTokens {
        val r = http.newCall(Request.Builder().url(e.token).post(form).header("Accept", "application/json").build()).await()
        val json = r.use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw McpError("login recusado: ${errorOf(text) ?: resp.code}", if (resp.code == 400) 401 else resp.code)
            McpClient.JSON.parseToJsonElement(text).jsonObject
        }
        val access = json.s("access_token") ?: throw McpError("login sem access_token")
        val expiresIn = json.s("expires_in")?.toLongOrNull() ?: 3600
        return McpTokens(access, json.s("refresh_token") ?: keepRefresh, clock() + expiresIn * 1000)
    }

    private suspend fun getJson(url: String): JsonObject? = runCatching {
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).await().use { r ->
            if (!r.isSuccessful) null else McpClient.JSON.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject
        }
    }.getOrNull()

    private fun errorOf(text: String): String? = runCatching {
        val o = McpClient.JSON.parseToJsonElement(text).jsonObject
        listOfNotNull(o.s("error"), o.s("error_description")).joinToString(": ").ifBlank { null }
    }.getOrNull()

    companion object {
        private val JSON = "application/json".toMediaType()
        private val random = SecureRandom()

        /** The address the login page sends the person back to: this app (RFC 8252). */
        const val REDIRECT = "com.villamediana.launcher:/mcp-oauth"

        fun randomToken(bytes: Int = 32): String {
            val b = ByteArray(bytes).also(random::nextBytes)
            return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }

        fun challengeOf(verifier: String): String = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
    }
}
