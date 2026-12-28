package ai.picodev.data.remote.core

import ai.picodev.data.preferences.AuthPreferences
import ai.picodev.data.preferences.appSettingsContext
import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.UUID

/**
 * Shared singleton OkHttpClient provider for gRPC-Web and Wire transport.
 * Configured with high multiplexing dispatcher, connection pooling, timeouts, and dynamic CSRF token evaluation.
 */
object AgyOkHttpClient {
    // how long a request waits for the hub's CSRF token when the hub is starting / just came up
    private const val CSRF_WAIT_MS = 10_000L

    @Volatile
    private var cachedClient: OkHttpClient? = null

    val client: OkHttpClient
        get() = cachedClient ?: synchronized(this) {
            cachedClient ?: buildClient().also { cachedClient = it }
        }

    private fun buildClient(): OkHttpClient {
        // A hub on this phone (or an http:// address) speaks HTTP/2 without TLS ("prior knowledge"). A hub behind
        // nginx/Apache on https:// negotiates HTTP/2 through TLS (ALPN) like any web server, so it needs the
        // normal protocol list. OkHttp does not allow mixing the two.
        val hubUrl0 = AuthPreferences.currentHubUrl
        val hubIsTls = hubUrl0.startsWith("https://", ignoreCase = true)
        val hubIsRemote = !AuthPreferences.isLoopbackHost(AuthPreferences.hostOf(hubUrl0))

        val builder = TransportPolicy.hub(hubIsTls, hubIsRemote)

        if (ai.picodev.data.remote.inspector.NetworkInspectorManager.isEnabled) {
            builder.addInterceptor(ai.picodev.data.remote.inspector.NetworkInspectorInterceptor("AGY Daemon (gRPC)"))
        }

        return builder.addInterceptor { chain ->
                val hubUrl = AuthPreferences.currentHubUrl
                val token = resolveCsrfToken()

                val requestBuilder = chain.request().newBuilder()
                    .header("X-Grpc-Web", "1")
                AgyClientSignature.applyTo(requestBuilder)
                    .header(AuthPreferences.currentFramedHeader, token.ifBlank { "true" })
                // Connect to PC: VS Code runs the standard agy (not patched like this app's), which reads the usual header
                if (AuthPreferences.pcOverride != null && token.isNotBlank()) requestBuilder.header("x-codeium-csrf-token", token)
                AuthPreferences.edgeHeader()?.let { (n, v) -> requestBuilder.header(n, v) }
                val request = requestBuilder.build()

                val response = chain.proceed(request)

                // Check for CSRF expiry (HTTP 401/403 or gRPC status 16 UNAUTHENTICATED)
                val isCsrfError = response.code == 401 || response.code == 403 || response.header("grpc-status") == "16"
                if (isCsrfError) {
                    AgyCsrfManager.instance.notifyCsrfExpired(hubUrl, chain.request().url.encodedPath, usedToken = token)
                }

                response
            }
            .build()
    }

    /** Deep Reset: drop pooled hub connections and rebuild for the new hub URL on next use. */
    fun reset() {
        val old = synchronized(this) { cachedClient.also { cachedClient = null } }
        runCatching { old?.connectionPool?.evictAll() }
        runCatching { old?.dispatcher?.cancelAll() }
    }

}

    /**
     * The hub's CSRF token for a request (blocking: call it off the main thread). Shared by the gRPC requests above and
     * the calls over the hub's WebSocket (hubws), which carry it inside each call instead of as an HTTP header.
     */
    fun resolveCsrfToken(): String {
        var token = AgyCsrfManager.instance.token
        if (token.isBlank()) {
            try {
                val status = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                    ai.picodev.data.remote.AgyBridgeService.instance.fetchServerStatus(AuthPreferences.currentBridgeHttpUrl)
                }
                if (!status?.csrfToken.isNullOrBlank()) {
                    token = status.csrfToken
                }
            } catch (_: Exception) {}
        }
        if (token.isBlank()) {
            // App launch: the hub is (nearly) up but its token has not arrived yet. Sending without it is
            // always rejected (the CSRF errors shown at launch), so wait a moment for it instead. Not when
            // the hub is down or failed: then the request fails right away as before.
            val hubState = ai.picodev.data.remote.AgyBridgeService.instance.hubStatus.value.status
            if (hubState == "starting" || hubState == "online" || hubState == "idle") {
                token = try {
                    kotlinx.coroutines.runBlocking { AgyCsrfManager.instance.awaitToken(CSRF_WAIT_MS) }
                } catch (_: Exception) { "" }
            }
        }
        return token
    }

/**
 * Rotated client signature persisted by Deep Reset (Yellow button). Injected into all agent/bridge HTTP requests and
 * exported to agent subprocesses so they use the same fresh User-Agent and client/device fingerprints.
 */
object AgyClientSignature {
    private const val PREFS = "guest_identity"
    private const val UA = "user_agent"
    private const val CLIENT_ID = "client_id"
    private const val FINGERPRINT = "device_fingerprint"
    private const val DEFAULT_UA = "picoDev-Android-Native"

    fun rotate(userAgent: String, clientId: String, deviceFingerprint: String) {
        val ctx = appSettingsContext() ?: return
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(UA, userAgent)
            .putString(CLIENT_ID, clientId)
            .putString(FINGERPRINT, deviceFingerprint)
            .commit()
    }

    fun userAgent(): String = read(UA) ?: DEFAULT_UA
    fun clientId(): String = read(CLIENT_ID) ?: ""
    fun deviceFingerprint(): String = read(FINGERPRINT) ?: ""

    fun applyTo(builder: Request.Builder): Request.Builder {
        builder.header("User-Agent", userAgent())
        val cid = clientId()
        val fp = deviceFingerprint()
        if (cid.isNotBlank()) builder.header("X-Client-ID", cid)
        if (fp.isNotBlank()) builder.header("X-Device-Fingerprint", fp)
        return builder
    }

    fun envMap(): Map<String, String> {
        val session = read("anonymous_session_token").takeIf { !it.isNullOrBlank() } ?: UUID.randomUUID().toString()
        return mapOf(
            "HTTP_USER_AGENT" to userAgent(),
            "X_CLIENT_ID" to (clientId().ifBlank { UUID.randomUUID().toString() }),
            "X_DEVICE_FINGERPRINT" to (deviceFingerprint().ifBlank { UUID.randomUUID().toString() }),
            "PICO_SESSION_UUID" to session,
        )
    }

    private fun read(key: String): String? =
        appSettingsContext()?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.getString(key, null)
}
