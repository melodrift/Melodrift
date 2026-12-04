// After BitChord's SpotifyLoginScreen (app/.../auth/SpotifyLoginScreen.kt, github.com/kushagrasinghx/BitChord,
// GPL-3.0) in AURA's own monochrome window and Keystore-sealed SpotifyAccount.
package app.aether.ui.account

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.aether.AetherApp
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.GridDots
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type

/**
 * In-app Spotify sign-in on Spotify's own accounts page (`accounts.spotify.com/login`). Captures only
 * the `sp_dc` cookie once redirected to `open.spotify.com`, seals it in [app.aether.core.data.SpotifyAccount],
 * and expires Spotify's WebView cookies without disturbing YouTube Music cookies in the shared jar.
 */
class SpotifySignInActivity : ComponentActivity() {
    private var webView: WebView? = null
    private var stopped by mutableStateOf<String?>(null)
    private var checking by mutableStateOf(false)
    private var canGoBack by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState == null) clearSpotifyWebSession()

        setContent {
            Column(Modifier.fillMaxSize().background(Ink.Black).safeDrawingPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Txt("Sign in to Spotify", Type.Title, modifier = Modifier.weight(1f))
                    GlassPill("Cancel", onClick = { finish() }, small = true)
                }
                Txt(
                    "You sign in on Spotify's own page. Melodrift never sees your password; it keeps only the session, sealed on this phone.",
                    Type.Meta,
                    color = Ink.Grey,
                    modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 10.dp),
                )
                stopped?.let {
                    Txt(it, Type.Meta, color = Ink.Grey, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                }
                Box(Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = ::createWebView,
                        onRelease = { it.destroy() },
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (checking) {
                        Column(
                            Modifier.fillMaxSize().background(Ink.Black),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            GridDots()
                        }
                    }
                }
            }
            BackHandler(enabled = canGoBack) {
                webView?.goBack()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(context: Context): WebView = WebView(context).apply {
        val view = this
        webView = view
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(0xFF000000.toInt())
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
            safeBrowsingEnabled = true
            userAgentString = browserUserAgent(userAgentString)
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        webChromeClient = WebChromeClient()
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (isLoginHost(request.url)) return false
                if (request.isForMainFrame) stopped = "That page isn't part of Spotify sign-in, so it was stopped."
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                canGoBack = view.canGoBack()
                look(view, url)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                canGoBack = view.canGoBack()
                look(view, url)
            }

            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                stopped = "The page's certificate didn't check out, so it was stopped."
            }
        }
        loadUrl(LOGIN_URL)
    }

    private fun look(view: WebView, url: String?) {
        if (checking || url == null) return
        val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull() ?: return
        if (host != "open.spotify.com") return
        val header = CookieManager.getInstance().getCookie(OPEN_ORIGIN) ?: return
        val spDc = app.aether.core.data.SpotifyAccount.cleanSpDc(header) ?: return
        checking = true
        view.visibility = View.GONE
        val container = (application as AetherApp).container
        if (container.spotifyAccount.signIn(spDc)) {
            container.spotifyToken.invalidate()
            container.spotifyLibrary.clear()
        }
        clearSpotifyWebSession()
        finish()
    }

    override fun onDestroy() {
        if (isFinishing && !checking) clearSpotifyWebSession()
        super.onDestroy()
    }

    companion object {
        private const val OPEN_ORIGIN = "https://open.spotify.com"
        private const val LOGIN_URL =
            "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

        private val SPOTIFY_COOKIE_URLS = listOf(
            "https://open.spotify.com",
            "https://accounts.spotify.com",
            "https://www.spotify.com",
            "https://spotify.com",
        )
        private val LOGIN_HOST_SUFFIXES = listOf(
            "spotify.com", "scdn.co", "google.com", "gstatic.com", "facebook.com", "apple.com",
        )
        private val WEBVIEW_VERSION_TOKEN = Regex("""Version/\d+(\.\d+)*\s*""")
        private const val FALLBACK_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; SM-S921U; Build/UP1A.231005.007) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Mobile Safari/537.36"

        fun intent(context: Context): Intent = Intent(context, SpotifySignInActivity::class.java)

        internal fun isLoginHost(uri: Uri?): Boolean {
            if (uri?.scheme?.equals("https", ignoreCase = true) != true) return false
            val host = uri.host?.lowercase() ?: return false
            return LOGIN_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }
        }

        internal fun browserUserAgent(platformUserAgent: String?): String {
            val stripped = platformUserAgent
                ?.replace("; wv", "")
                ?.replace(WEBVIEW_VERSION_TOKEN, "")
                ?.replace("  ", " ")
                ?.trim()
            return stripped?.takeIf { it.contains("Chrome/") } ?: FALLBACK_USER_AGENT
        }

        /** Expires only Spotify cookies & web storage so unrelated cookies (e.g. YouTube Music) remain intact. */
        fun clearSpotifyWebSession() {
            val cookies = CookieManager.getInstance()
            for (url in SPOTIFY_COOKIE_URLS) {
                val names = cookies.getCookie(url)?.split(";")
                    ?.map { it.substringBefore("=").trim() }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
                for (name in names) {
                    val expired = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"
                    cookies.setCookie(url, expired)
                    cookies.setCookie(url, "$expired; Domain=.spotify.com")
                }
            }
            cookies.flush()
            runCatching {
                val storage = WebStorage.getInstance()
                SPOTIFY_COOKIE_URLS.forEach { storage.deleteOrigin(it) }
            }
        }
    }
}
