// Ported from BitChord (app/.../data/canvas/SpotifyToken.kt, github.com/kushagrasinghx/BitChord,
// GPL-3.0). Adapted for AURA with sealed Keystore session storage and clean dependency injection.
package app.aether.sources.spotify

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import app.aether.core.data.SpotifyAccount
import app.aether.sources.canvas.SpotifySessionTokens
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Restricts the token harvest bridge and navigation strictly to HTTPS Spotify origins. */
internal fun isAllowedSpotifyWebUrl(url: String?): Boolean {
    val uri = runCatching { URI(url ?: return false) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase() ?: return false
    return host == "open.spotify.com" || host == "accounts.spotify.com" || host.endsWith(".spotify.com")
}

/**
 * Mints short-lived Spotify web-player bearer and `Client-Token` credentials from the listener's
 * sealed `sp_dc` cookie by loading `open.spotify.com` in an isolated offscreen WebView.
 */
class SpotifyToken(
    context: Context,
    private val account: SpotifyAccount,
    private val http: OkHttpClient,
) {
    private val appContext = context.applicationContext
    private val harvestMutex = Mutex()
    private val clientTokenMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile private var cachedAccessToken: String? = null
    @Volatile private var accessTokenExpiresAtMs = 0L
    @Volatile private var cachedClientId: String? = null

    @Volatile private var cachedSession: SessionInfo? = null
    @Volatile private var cachedClientToken: String? = null
    @Volatile private var clientTokenExpiresAtMs = 0L

    private data class SessionInfo(val clientVersion: String, val deviceId: String)
    private data class HarvestedToken(val token: String, val expiresAt: Long, val clientId: String?)

    fun invalidate() {
        cachedAccessToken = null
        accessTokenExpiresAtMs = 0L
        cachedClientId = null
        cachedClientToken = null
        clientTokenExpiresAtMs = 0L
    }

    /** Returns live bearer + optional client token, or null if signed out or minting failed. */
    suspend fun tokens(): SpotifySessionTokens? {
        val bearer = accessToken() ?: return null
        val client = withContext(Dispatchers.IO) { clientToken() }
        return SpotifySessionTokens(accessToken = bearer, clientToken = client)
    }

    suspend fun accessToken(): String? {
        val cookie = account.cookies.value ?: return null
        if (cookie.isBlank()) return null

        val now = System.currentTimeMillis()
        cachedAccessToken?.let { if (now < accessTokenExpiresAtMs - 30_000) return it }

        return harvestMutex.withLock {
            val freshNow = System.currentTimeMillis()
            cachedAccessToken?.let { if (freshNow < accessTokenExpiresAtMs - 30_000) return@withLock it }

            val harvested = withContext(Dispatchers.Main) { harvestViaWebView(appContext, cookie) }
                ?: return@withLock null

            cachedAccessToken = harvested.token
            accessTokenExpiresAtMs = harvested.expiresAt
            harvested.clientId?.let { cachedClientId = it }
            harvested.token
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun harvestViaWebView(context: Context, cookie: String): HarvestedToken? {
        val deferred = CompletableDeferred<HarvestedToken?>()
        val cookieManager = CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setCookie("https://open.spotify.com/", "sp_dc=$cookie; Domain=.spotify.com; Path=/; Secure")
            setCookie("https://accounts.spotify.com/", "sp_dc=$cookie; Domain=.spotify.com; Path=/; Secure")
            flush()
        }
        // Clear Spotify web storage so the player mints a fresh /api/token response instead of reusing storage.
        runCatching {
            val storage = WebStorage.getInstance()
            SPOTIFY_ORIGINS.forEach { storage.deleteOrigin(it) }
        }

        val pageUrl = AtomicReference<String?>(null)
        var webView: WebView? = null
        return try {
            webView = WebView(context).apply {
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    userAgentString = SPOTIFY_UA
                }
                cookieManager.setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(TokenBridge(deferred) { pageUrl.get() }, BRIDGE_NAME)
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        !isAllowedSpotifyWebUrl(request.url?.toString())

                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        pageUrl.set(url)
                        view.evaluateJavascript(HOOK_SCRIPT, null)
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        pageUrl.set(url)
                        view.evaluateJavascript(HOOK_SCRIPT, null)
                    }
                }
                loadUrl("https://open.spotify.com/")
            }
            withTimeoutOrNull(HARVEST_TIMEOUT_MS) { deferred.await() }
        } catch (_: Exception) {
            null
        } finally {
            runCatching {
                webView?.removeJavascriptInterface(BRIDGE_NAME)
                webView?.stopLoading()
                webView?.destroy()
            }
        }
    }

    private inner class TokenBridge(
        private val deferred: CompletableDeferred<HarvestedToken?>,
        private val pageUrl: () -> String?,
    ) {
        @JavascriptInterface
        fun onTokenPayload(payload: String?) {
            if (payload.isNullOrBlank() || deferred.isCompleted) return
            if (!isAllowedSpotifyWebUrl(pageUrl())) return
            runCatching {
                val root = json.parseToJsonElement(payload).jsonObject
                val token = root["accessToken"]?.jsonPrimitive?.contentOrNull
                val anonymous = root["isAnonymous"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false
                if (token.isNullOrBlank() || anonymous) return
                val expiresAt = root["accessTokenExpirationTimestampMs"]?.jsonPrimitive?.contentOrNull
                    ?.toLongOrNull()?.takeIf { it > System.currentTimeMillis() }
                    ?: (System.currentTimeMillis() + DEFAULT_TOKEN_LIFETIME_MS)
                val clientId = root["clientId"]?.jsonPrimitive?.contentOrNull
                deferred.complete(HarvestedToken(token, expiresAt, clientId))
            }
        }
    }

    private suspend fun clientToken(): String? = clientTokenMutex.withLock {
        val now = System.currentTimeMillis()
        cachedClientToken?.let { if (now < clientTokenExpiresAtMs - 30_000) return@withLock it }

        val clientId = cachedClientId ?: return@withLock null
        val info = session() ?: return@withLock null
        val payload = buildJsonObject {
            putJsonObject("client_data") {
                put("client_version", info.clientVersion)
                put("client_id", clientId)
                putJsonObject("js_sdk_data") {
                    put("device_brand", "unknown")
                    put("device_model", "unknown")
                    put("os", "android")
                    put("os_version", Build.VERSION.RELEASE.orEmpty())
                    put("device_id", info.deviceId)
                    put("device_type", "smartphone")
                }
            }
        }

        // Send ByteArray body so OkHttp keeps bare "application/json" rather than appending charset=utf-8.
        val request = Request.Builder()
            .url("https://clienttoken.spotify.com/v1/clienttoken")
            .post(payload.toString().toByteArray(Charsets.UTF_8).toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json")
            .header("User-Agent", SPOTIFY_UA)
            .build()

        val body = runCatching {
            http.newCall(request).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull() ?: return@withLock null

        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return@withLock null
        if (root["response_type"]?.jsonPrimitive?.contentOrNull != "RESPONSE_GRANTED_TOKEN_RESPONSE") return@withLock null
        val granted = root["granted_token"]?.jsonObject ?: return@withLock null
        val token = granted["token"]?.jsonPrimitive?.contentOrNull ?: return@withLock null
        val ttlSeconds = granted["expires_after_seconds"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600L

        cachedClientToken = token
        clientTokenExpiresAtMs = now + ttlSeconds * 1000
        token
    }

    private fun session(): SessionInfo? {
        cachedSession?.let { return it }
        val request = Request.Builder().url("https://open.spotify.com").header("User-Agent", SPOTIFY_UA).build()
        val (html, deviceId) = runCatching {
            http.newCall(request).execute().use { response ->
                val body = response.body?.string()
                val spT = response.headers("Set-Cookie").firstNotNullOfOrNull { header ->
                    SP_T_REGEX.find(header)?.groupValues?.get(1)
                }
                body to spT
            }
        }.getOrNull() ?: return null
        if (html == null) return null

        val configB64 = APP_SERVER_CONFIG_REGEX.find(html)?.groupValues?.get(1) ?: return null
        val clientVersion = runCatching {
            val configJson = String(Base64.getDecoder().decode(configB64), Charsets.UTF_8)
            json.parseToJsonElement(configJson).jsonObject["clientVersion"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: return null

        return SessionInfo(clientVersion, deviceId ?: UUID.randomUUID().toString()).also { cachedSession = it }
    }

    private companion object {
        const val BRIDGE_NAME = "MelodriftSpotifyTokenBridge"
        const val HARVEST_TIMEOUT_MS = 20_000L
        const val DEFAULT_TOKEN_LIFETIME_MS = 3_600_000L
        const val SPOTIFY_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
        val SPOTIFY_ORIGINS = listOf("https://open.spotify.com", "https://accounts.spotify.com")
        val SP_T_REGEX = Regex("""sp_t=([^;]+)""")
        val APP_SERVER_CONFIG_REGEX = Regex("""<script id="appServerConfig" type="text/plain">([^<]+)</script>""")

        val HOOK_SCRIPT = """
            (function () {
              if (window.__auraSpotifyTokenHook) return;
              window.__auraSpotifyTokenHook = true;
              var report = function (body) {
                try { $BRIDGE_NAME.onTokenPayload(body); } catch (e) {}
              };
              var isToken = function (u) {
                try { return String(u).indexOf('/api/token') !== -1; } catch (e) { return false; }
              };
              var origFetch = window.fetch;
              if (origFetch) {
                window.fetch = function (input, init) {
                  var url = (input && input.url) ? input.url : input;
                  var result = origFetch.apply(this, arguments);
                  if (isToken(url)) {
                    try {
                      result.then(function (res) {
                        res.clone().text().then(report).catch(function () {});
                      }).catch(function () {});
                    } catch (e) {}
                  }
                  return result;
                };
              }
              var origOpen = XMLHttpRequest.prototype.open;
              XMLHttpRequest.prototype.open = function (method, url) {
                this.__auraUrl = url;
                return origOpen.apply(this, arguments);
              };
              var origSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.send = function () {
                var xhr = this;
                try {
                  xhr.addEventListener('load', function () {
                    if (isToken(xhr.__auraUrl)) {
                      try { report(xhr.responseText); } catch (e) {}
                    }
                  });
                } catch (e) {}
                return origSend.apply(this, arguments);
              };
            })();
        """.trimIndent()
    }
}
