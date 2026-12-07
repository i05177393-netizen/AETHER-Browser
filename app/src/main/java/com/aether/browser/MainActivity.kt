package com.aether.browser

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var urlInput: EditText
    private lateinit var shieldText: TextView
    private lateinit var progressBar: ProgressBar
    private val blockedCount = AtomicInteger(0)

    private val adHosts = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "google-analytics.com", "googletagmanager.com", "adservice.google.com",
        "pagead2.googlesyndication.com", "adnxs.com", "taboola.com",
        "outbrain.com", "amazon-adsystem.com", "connect.facebook.net",
        "criteo.com", "pubmatic.com", "rubiconproject.com", "openx.net",
        "moatads.com", "scorecardresearch.com", "quantserve.com",
        "popads.net", "propellerads.com", "adcolony.com", "unityads.unity3d.com",
        "ads.youtube.com", "imasdk.googleapis.com", "media.net"
    )

    private val adKeywords = listOf(
        "/pagead/", "/ads/", "/adserver", "doubleclick", "googlesyndication", "banner_ad"
    )

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }

        // Top Navigation Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(6))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val backBtn = makeIconBtn("◀") {
            if (webView.canGoBack()) webView.goBack()
        }

        urlInput = EditText(this).apply {
            hint = "URL ya Search likhein..."
            setHintTextColor(Color.parseColor("#6B7280"))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1F2937"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    loadInput(text.toString())
                    true
                } else false
            }
        }

        val goBtn = makeIconBtn("→") {
            loadInput(urlInput.text.toString())
        }

        val wipeBtn = makeIconBtn("🧹") {
            panicWipe()
        }

        topBar.addView(backBtn)
        topBar.addView(urlInput)
        topBar.addView(goBtn)
        topBar.addView(wipeBtn)

        // Shield Status + Quick Site Dock
        val dockBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(6))
            setBackgroundColor(Color.parseColor("#0F172A"))
        }

        shieldText = TextView(this).apply {
            text = "🛡️ Blocked: 0"
            setTextColor(Color.parseColor("#34D399"))
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        dockBar.addView(shieldText)

        val quickSites = listOf(
            "DDG" to "https://duckduckgo.com",
            "YT" to "https://m.youtube.com",
            "Wiki" to "https://en.m.wikipedia.org",
            "News" to "https://news.ycombinator.com"
        )
        for ((label, siteUrl) in quickSites) {
            dockBar.addView(makeChipBtn(label) { loadInput(siteUrl) })
        }

        // Loading Progress Bar
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
        }

        // Main Ad-Free WebView
        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.parseColor("#0B0F17"))
        }

        setupWebView()

        root.addView(topBar)
        root.addView(dockBar)
        root.addView(progressBar)
        root.addView(webView)
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })

        loadInput("https://duckduckgo.com")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, false)
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                progressBar.progress = newProgress
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString()?.lowercase() ?: return null
                val host = request.url?.host?.lowercase() ?: ""

                if (isBlocked(host, url)) {
                    val count = blockedCount.incrementAndGet()
                    runOnUiThread { shieldText.text = "🛡️ Blocked: $count" }
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (!url.isNullOrEmpty()) urlInput.setText(url)
                val hideAdsJs = """
                    (function(){
                        var s = document.createElement('style');
                        s.innerHTML = 'ins.adsbygoogle,[id*="google_ads"],[class*="ad-banner"],[class*="sponsored"],ytm-promoted-sparkles-web-renderer,ytm-ad-slot-renderer,.ad-container,.ytp-ad-overlay-container{display:none!important;}';
                        document.head && document.head.appendChild(s);
                        if (location.hostname.includes('youtube.com')) {
                            setInterval(function(){
                                var ad = document.querySelector('.ad-showing');
                                var video = document.querySelector('video');
                                if (ad && video && !isNaN(video.duration)) {
                                    video.muted = true;
                                    video.currentTime = video.duration;
                                }
                                var skip = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
                                if (skip) skip.click();
                            }, 500);
                        }
                    })();
                """.trimIndent()
                view?.evaluateJavascript(hideAdsJs, null)
            }
        }
    }

    private fun isBlocked(host: String, fullUrl: String): Boolean {
        if (adHosts.any { host == it || host.endsWith(".$it") }) return true
        return adKeywords.any { fullUrl.contains(it) }
    }

    private fun loadInput(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val targetUrl = when {
            text.startsWith("http://") || text.startsWith("https://") -> text
            text.contains(".") && !text.contains(" ") -> "https://$text"
            else -> "https://duckduckgo.com/?q=${URLEncoder.encode(text, "UTF-8")}"
        }
        webView.loadUrl(targetUrl)
    }

    private fun panicWipe() {
        webView.clearCache(true)
        webView.clearHistory()
        webView.clearFormData()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        blockedCount.set(0)
        shieldText.text = "🛡️ Wiped & Clean"
        Toast.makeText(this, "AETHER Panic Wipe Complete", Toast.LENGTH_SHORT).show()
        loadInput("https://duckduckgo.com")
    }

    private fun makeIconBtn(symbol: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = symbol
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1F2937"))
            textSize = 14f
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(4) }
            setOnClickListener { onClick() }
        }
    }

    private fun makeChipBtn(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#93C5FD"))
            setBackgroundColor(Color.parseColor("#1E293B"))
            textSize = 12f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
