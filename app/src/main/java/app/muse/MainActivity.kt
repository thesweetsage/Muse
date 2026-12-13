package app.muse

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Muse runs its interface (assets/index.html) in a WebView.
 * Calls to OpenRouter and SerpApi go through [Bridge.http], which makes the request natively,
 * so the browser's cross-site rules don't block them and no server is needed.
 */
class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private val pool = Executors.newFixedThreadPool(6)
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private val pickImages =
        registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
            fileCallback?.onReceiveValue(uris.toTypedArray())
            fileCallback = null
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.parseColor("#F6F2EC"))
        web = WebView(this)
        web.setBackgroundColor(Color.parseColor("#F6F2EC"))
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)

        // Keep the page clear of the status bar, navigation bar and keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = true
        web.settings.mediaPlaybackRequiresUserGesture = true

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host == "appassets.androidplatform.net") return false
                openExternal(request.url.toString())
                return true
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    pickImages.launch("image/*")
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    false
                }
            }
        }

        web.addJavascriptInterface(Bridge(), "MuseNative")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("(window.museBack && window.museBack()) ? 'yes' : 'no'") { result ->
                    if (result?.contains("yes") != true) finish()
                }
            }
        })

        if (savedInstanceState == null) {
            web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
        } else {
            web.restoreState(savedInstanceState)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onDestroy() {
        pool.shutdownNow()
        web.destroy()
        super.onDestroy()
    }

    private fun openExternal(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            // No app can open this link; ignore.
        }
    }

    inner class Bridge {
        private val allowedHosts = setOf("openrouter.ai", "serpapi.com")

        @JavascriptInterface
        fun http(id: String, method: String, url: String, headersJson: String, body: String) {
            pool.execute {
                var status = 0
                var text = ""
                try {
                    val target = URL(url)
                    if (target.protocol != "https" || target.host !in allowedHosts) {
                        throw IllegalArgumentException("Blocked host")
                    }
                    val conn = target.openConnection() as HttpURLConnection
                    conn.requestMethod = if (method == "POST") "POST" else "GET"
                    conn.connectTimeout = 20_000
                    conn.readTimeout = 120_000
                    val headers = JSONObject(headersJson)
                    for (key in headers.keys()) conn.setRequestProperty(key, headers.getString(key))
                    if (method == "POST") {
                        conn.doOutput = true
                        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    }
                    status = conn.responseCode
                    val stream = if (status >= 400) conn.errorStream else conn.inputStream
                    text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                    conn.disconnect()
                } catch (e: Exception) {
                    status = 0
                    text = e.message ?: "network error"
                }
                val encoded = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                runOnUiThread {
                    if (!isDestroyed) {
                        web.evaluateJavascript(
                            "window.__museResp && window.__museResp(${JSONObject.quote(id)}, $status, '$encoded')",
                            null
                        )
                    }
                }
            }
        }

        /** Reads the start of a shop's product page (GET only), so the app can find the price on it. */
        @JavascriptInterface
        fun fetchPage(id: String, url: String) {
            pool.execute {
                var status = 0
                var text = ""
                try {
                    val target = URL(url)
                    if (target.protocol != "https") throw IllegalArgumentException("https only")
                    val conn = target.openConnection() as HttpURLConnection
                    conn.instanceFollowRedirects = true
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 15_000
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36")
                    conn.setRequestProperty("Accept", "text/html,application/xhtml+xml")
                    conn.setRequestProperty("Accept-Language", "pt-PT,pt;q=0.9,en;q=0.8")
                    status = conn.responseCode
                    if (status < 400) {
                        val buf = CharArray(8192)
                        val sb = StringBuilder()
                        conn.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                            while (sb.length < 1_500_000) {
                                val n = r.read(buf)
                                if (n < 0) break
                                sb.append(buf, 0, n)
                            }
                        }
                        text = sb.toString()
                    }
                    conn.disconnect()
                } catch (e: Exception) {
                    status = 0
                    text = ""
                }
                val encoded = Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                runOnUiThread {
                    if (!isDestroyed) {
                        web.evaluateJavascript(
                            "window.__museResp && window.__museResp(${JSONObject.quote(id)}, $status, '$encoded')",
                            null
                        )
                    }
                }
            }
        }

        @JavascriptInterface
        fun openUrl(url: String) {
            if (url.startsWith("https://")) runOnUiThread { openExternal(url) }
        }
    }
}
