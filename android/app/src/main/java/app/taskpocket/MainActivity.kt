package app.taskpocket

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

/** TaskPocket: the web app's screen, served from the APK's assets, in a native window. */
class MainActivity : Activity() {
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this).apply {
            setBackgroundColor(0xFF101217.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true          // tasks + settings live in localStorage, as in the browser
            addJavascriptInterface(Bridge(this@MainActivity) { err -> runOnUiThread {
                web.evaluateJavascript("window.tpAlarms && tpAlarms(" + org.json.JSONObject.quote(err ?: "") + ")", null)
            } }, "Native")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                    if (r.url.host != HOST) return null    // GitHub sync goes to the network as usual
                    val path = r.url.path?.trimStart('/').orEmpty().ifEmpty { "index.html" }
                    return try { WebResourceResponse(mime(path), "utf-8", assets.open(path)) }
                    catch (_: Exception) { WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, null) }
                }
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    if (r.url.host == HOST) return false
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, r.url)) }   // links open in the browser
                    return true
                }
            }
        }
        // Keep the page clear of the status and navigation bars (Android 15+ draws apps edge to edge).
        // The padding goes on a frame around the WebView: a WebView ignores its own padding.
        val frame = android.widget.FrameLayout(this).apply { setBackgroundColor(0xFF101217.toInt()); addView(web) }
        frame.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                v.setPadding(i.left, i.top, i.right, i.bottom)
            } else @Suppress("DEPRECATION") v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        setContentView(frame)
        if (savedInstanceState == null) web.loadUrl("https://$HOST/index.html" + viewFrom(intent)) else web.restoreState(savedInstanceState)
        Ring.channels(this)
        Alarms.schedule(this)
        SyncJob.ensure(this)
    }

    /** Tapping an alarm notification opens the Alarms tab. */
    private fun viewFrom(i: Intent?) = if (i?.getStringExtra("view") == "alarms") "#alarms" else ""

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (viewFrom(intent).isNotEmpty()) web.evaluateJavascript("window.tpShow && tpShow('alarms')", null)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Let the page close an open sheet first; if nothing was open, leave the app.
        web.evaluateJavascript("window.tpBack ? window.tpBack() : false") { handled ->
            if (handled != "true") @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun mime(p: String) = when (p.substringAfterLast('.')) {
        "html" -> "text/html"; "js" -> "application/javascript"; "png" -> "image/png"; "svg" -> "image/svg+xml"
        "webmanifest" -> "application/manifest+json"; "json" -> "application/json"; else -> "application/octet-stream"
    }

    companion object { const val HOST = "taskpocket.local" }
}
