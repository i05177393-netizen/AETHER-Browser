
package com.aether.browser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var rootFrame: FrameLayout
    private lateinit var mainLayout: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var bottomDock: LinearLayout
    private lateinit var webContainer: FrameLayout
    private lateinit var urlInput: EditText
    private lateinit var shieldText: TextView
    private lateinit var backBtn: TextView
    private lateinit var forwardBtn: TextView
    private lateinit var homeBtn: TextView
    private lateinit var tabCountBtn: TextView
    private lateinit var settingsBtn: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var overlayPanel: FrameLayout

    private val tabs = mutableListOf<AetherWebView>()
    private var currentTabIndex = 0
    private val blockedCount = AtomicInteger(0)

    private var defaultUserAgent: String = ""
    private val safariUserAgent =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

    private var isLiquidGlass = true
    private var isAdBlockOn = true
    private var isBgPlayOn = true
    private var useGoogleSearch = true
    private var isSafariMode = false

    class AetherWebView(context: Context, var bgPlayEnabled: Boolean = true) : WebView(context) {
        override fun onWindowVisibilityChanged(visibility: Int) {
            if (bgPlayEnabled) {
                super.onWindowVisibilityChanged(View.VISIBLE)
            } else {
                super.onWindowVisibilityChanged(visibility)
            }
        }
    }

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

        window.apply {
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            statusBarColor = Color.parseColor("#080C16")
            navigationBarColor = Color.parseColor("#080C16")
        }

        defaultUserAgent = WebSettings.getDefaultUserAgent(this)
        prefs = getSharedPreferences("aether_prefs", Context.MODE_PRIVATE)
        isLiquidGlass = prefs.getBoolean("liquid_glass", true)
        isAdBlockOn = prefs.getBoolean("ad_block", true)
        isBgPlayOn = prefs.getBoolean("bg_play", true)
        useGoogleSearch = prefs.getBoolean("use_google", true)
        isSafariMode = prefs.getBoolean("safari_mode", false)

        rootFrame = FrameLayout(this)

        mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        buildTopGlassBar()
        buildProgressBar()

        webContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        buildBottomGlassDock()

        mainLayout.addView(topBar)
        mainLayout.addView(progressBar)
        mainLayout.addView(webContainer)
        mainLayout.addView(bottomDock)

        overlayPanel = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#80050811"))
            setOnClickListener { hideOverlay() }
        }

        rootFrame.addView(mainLayout)
        rootFrame.addView(overlayPanel)
        setContentView(rootFrame)

        applyTheme()
        createNewTab(getHomeUrl())

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (overlayPanel.visibility == View.VISIBLE) {
                    hideOverlay()
                } else {
                    val wv = currentWebView()
                    if (wv != null && wv.canGoBack()) wv.goBack() else finish()
                }
            }
        })
    }

    private fun buildTopGlassBar() {
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            elevation = dp(8).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(12), dp(10), dp(12), dp(6))
            }
        }

        shieldText = TextView(this).apply {
            text = "🛡️0"
            setTextColor(Color.parseColor("#34D399"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(5), dp(4), dp(5), dp(4))
        }

        urlInput = EditText(this).apply {
            hint = "Search ya URL likhein..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            textSize = 14f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(5)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    loadInput(text.toString())
                    true
                } else false
            }
        }

        val ytBtn = makeChipBtn("YT") { loadInput("https://m.youtube.com") }
        val dlBtn = makeChipBtn("⬇") { openDownloads() }
        val wipeBtn = makeChipBtn("🧹") { panicWipe() }

        topBar.addView(shieldText)
        topBar.addView(urlInput)
        topBar.addView(ytBtn)
        topBar.addView(dlBtn)
        topBar.addView(wipeBtn)
    }

    private fun buildProgressBar() {
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(2)
            )
        }
    }

    private fun buildBottomGlassDock() {
        bottomDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            elevation = dp(10).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(14), dp(6), dp(14), dp(10))
            }
        }

        backBtn = makeDockButton("‹", 24f) {
            currentWebView()?.let { if (it.canGoBack()) it.goBack() }
        }
        forwardBtn = makeDockButton("›", 24f) {
            currentWebView()?.let { if (it.canGoForward()) it.goForward() }
        }
        homeBtn = makeDockButton("⌂", 21f) {
            currentWebView()?.let { loadHomePage(it) }
        }

        val tabWrapper = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener { showTabsPanel() }
        }
        tabCountBtn = TextView(this).apply {
            text = "1"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = makePillDrawable("#26FFFFFF", "#CCFFFFFF", 8)
            layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
        }
        tabWrapper.addView(tabCountBtn)
        applySpringTouch(tabWrapper)

        settingsBtn = makeDockButton("⚙", 20f) {
            showSettingsPanel()
        }

        bottomDock.addView(backBtn)
        bottomDock.addView(forwardBtn)
        bottomDock.addView(homeBtn)
        bottomDock.addView(tabWrapper)
        bottomDock.addView(settingsBtn)
    }

    private fun makeDockButton(symbol: String, sizeSp: Float, onClick: () -> Unit): TextView {
        val btn = TextView(this).apply {
            text = symbol
            setTextColor(Color.WHITE)
            textSize = sizeSp
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener { onClick() }
        }
        applySpringTouch(btn)
        return btn
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun applySpringTouch(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
    }

    private fun currentWebView(): AetherWebView? {
        return if (tabs.isNotEmpty() && currentTabIndex in tabs.indices) tabs[currentTabIndex] else null
    }

    private fun getHomeUrl(): String {
        return if (useGoogleSearch) "https://www.google.com" else "https://duckduckgo.com"
    }

    private fun loadHomePage(wv: AetherWebView) {
        wv.loadUrl(getHomeUrl())
    }

    private fun applyUserAgent(wv: WebView) {
        wv.settings.userAgentString = if (isSafariMode) safariUserAgent else defaultUserAgent
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createNewTab(url: String) {
        val wv = AetherWebView(this, isBgPlayOn).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#080C16"))
        }

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        applyUserAgent(wv)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, false)
        }

        // Direct File & APK Download Listener
        wv.setDownloadListener { downloadUrl, userAgent, contentDisposition, mimeType, _ ->
            startDownload(downloadUrl, userAgent, contentDisposition, mimeType)
        }

        // Long-Press Image Download
        wv.setOnLongClickListener {
            val result = wv.hitTestResult
            if (result.type == WebView.HitTestResult.IMAGE_TYPE ||
                result.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
            ) {
                val imgUrl = result.extra
                if (!imgUrl.isNullOrEmpty() && (imgUrl.startsWith("http://") || imgUrl.startsWith("https://"))) {
                    AlertDialog.Builder(this)
                        .setTitle("Download Image")
                        .setMessage("Is photo ko phone me download karein?")
                        .setPositiveButton("Download") { _, _ ->
                            startDownload(imgUrl, wv.settings.userAgentString, null, "image/*")
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                    return@setOnLongClickListener true
                }
            }
            false
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (view == currentWebView()) {
                    progressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                    progressBar.progress = newProgress
                }
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val target = request?.url?.toString() ?: return false
                if (target.startsWith("http://") || target.startsWith("https://")) {
                    return false
                }
                return try {
                    val intent = Intent.parseUri(target, Intent.URI_INTENT_SCHEME)
                    startActivity(intent)
                    true
                } catch (_: Exception) {
                    true
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                if (!isAdBlockOn) return super.shouldInterceptRequest(view, request)
                val reqUrl = request?.url?.toString()?.lowercase() ?: return null
                val host = request.url?.host?.lowercase() ?: ""
                if (isBlocked(host, reqUrl)) {
                    val count = blockedCount.incrementAndGet()
                    runOnUiThread { shieldText.text = "🛡️$count" }
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                super.onPageFinished(view, finishedUrl)
                if (view == currentWebView() && !finishedUrl.isNullOrEmpty()) {
                    urlInput.setText(finishedUrl)
                }
                injectPageEnhancements(view)
            }
        }

        tabs.add(wv)
        switchToTab(tabs.size - 1)
        wv.loadUrl(url)
    }

    private fun startDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        try {
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                Toast.makeText(this, "Direct download link nahi hai", Toast.LENGTH_SHORT).show()
                return
            }
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                if (!mimeType.isNullOrEmpty()) setMimeType(mimeType)
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrEmpty()) addRequestHeader("cookie", cookies)
                if (!userAgent.isNullOrEmpty()) addRequestHeader("User-Agent", userAgent)
                setTitle(fileName)
                setDescription("AETHER se download ho raha hai...")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            Toast.makeText(this, "Downloading: $fileName", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Download error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openDownloads() {
        try {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        } catch (_: Exception) {
            Toast.makeText(this, "Phone ke File Manager > Downloads me dekhein", Toast.LENGTH_SHORT).show()
        }
    }

    private fun injectPageEnhancements(view: WebView?) {
        val bgScript = if (isBgPlayOn) """
            try {
                Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });
                Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
                window.addEventListener('visibilitychange', function(e){ e.stopImmediatePropagation(); }, true);
            } catch(e) {}
        """ else ""

        val adScript = if (isAdBlockOn) """
            var adStyle = document.getElementById('aether-ad-style') || document.createElement('style');
            adStyle.id = 'aether-ad-style';
            adStyle.innerHTML = 'ins.adsbygoogle,[id*="google_ads"],[class*="ad-banner"],[class*="sponsored"],ytm-promoted-sparkles-web-renderer,ytm-ad-slot-renderer,.ad-container,.ytp-ad-overlay-container{display:none!important;}';
            document.head && document.head.appendChild(adStyle);
            if (location.hostname.includes('youtube.com') && !window.__aetherYtTimer) {
                window.__aetherYtTimer = setInterval(function(){
                    var ad = document.querySelector('.ad-showing');
                    var video = document.querySelector('video');
                    if (ad && video && !isNaN(video.duration)) {
                        if (!video.muted) { video.muted = true; window.__aetherMutedAd = true; }
                        if (video.duration > 0) video.currentTime = video.duration;
                    } else if (!ad && video && window.__aetherMutedAd) {
                        video.muted = false;
                        window.__aetherMutedAd = false;
                    }
                    var skip = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
                    if (skip) skip.click();
                }, 400);
            }
        """ else ""

        // Clean Liquid Glass CSS (Google 3-line menu & 9-dots Apps menu overlap bug completely fixed)
        val glassCss = "ytm-pivot-bar-renderer{backdrop-filter:blur(18px) saturate(170%)!important;-webkit-backdrop-filter:blur(18px) saturate(170%)!important;background:rgba(15,23,42,0.75)!important;border-top:1px solid rgba(255,255,255,0.14)!important;}ytm-mobile-topbar-renderer{background:rgba(15,23,42,0.82)!important;border-bottom:1px solid rgba(255,255,255,0.12)!important;}ytm-rich-item-renderer,ytm-video-with-context-renderer{margin:8px!important;padding:6px!important;border-radius:18px!important;background:rgba(30,41,59,0.45)!important;border:1px solid rgba(255,255,255,0.12)!important;}img,video,.video-thumbnail-container-large{border-radius:14px!important;}.RNNXgb{border-radius:26px!important;background:rgba(30,41,59,0.78)!important;border:1px solid rgba(56,189,248,0.35)!important;box-shadow:0 6px 18px rgba(0,0,0,0.25)!important;}"

        val glassScript = if (isLiquidGlass) """
            var gStyle = document.getElementById('aether-glass-style') || document.createElement('style');
            gStyle.id = 'aether-glass-style';
            gStyle.innerHTML = '$glassCss';
            document.head && document.head.appendChild(gStyle);
        """ else """
            var oldG = document.getElementById('aether-glass-style');
            if (oldG) oldG.remove();
        """

        view?.evaluateJavascript("(function(){ $bgScript $adScript $glassScript })();", null)
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        currentTabIndex = index
        webContainer.removeAllViews()
        val active = tabs[currentTabIndex]
        webContainer.addView(active)
        urlInput.setText(active.url ?: "")
        tabCountBtn.text = "${tabs.size}"
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        tabs[index].destroy()
        tabs.removeAt(index)
        if (tabs.isEmpty()) {
            createNewTab(getHomeUrl())
        } else {
            val nextIdx = (index - 1).coerceAtLeast(0)
            switchToTab(nextIdx)
        }
        tabCountBtn.text = "${tabs.size}"
    }

    private fun showSettingsPanel() {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(22))
            background = makeGlassCardDrawable()
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
            }
        }

        val title = TextView(this).apply {
            text = "✨ AETHER Settings"
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(14))
        }
        card.addView(title)

        card.addView(makeSwitchRow("💧 Liquid Glass UI", isLiquidGlass) { checked ->
            isLiquidGlass = checked
            prefs.edit().putBoolean("liquid_glass", checked).apply()
            applyTheme()
            tabs.forEach { injectPageEnhancements(it) }
        })

        card.addView(makeSwitchRow("🧭 iPhone Safari Mode", isSafariMode) { checked ->
            isSafariMode = checked
            prefs.edit().putBoolean("safari_mode", checked).apply()
            tabs.forEach { applyUserAgent(it) }
            currentWebView()?.reload()
        })

        card.addView(makeSwitchRow("🛡️ Ad-Blocker & YT Skip", isAdBlockOn) { checked ->
            isAdBlockOn = checked
            prefs.edit().putBoolean("ad_block", checked).apply()
        })

        card.addView(makeSwitchRow("🎵 Background Play", isBgPlayOn) { checked ->
            isBgPlayOn = checked
            prefs.edit().putBoolean("bg_play", checked).apply()
            tabs.forEach { it.bgPlayEnabled = checked }
        })

        card.addView(makeSwitchRow("🔍 Google Default Search", useGoogleSearch) { checked ->
            useGoogleSearch = checked
            prefs.edit().putBoolean("use_google", checked).apply()
        })

        val downloadsBtn = makeGlassBtn("📂 Open Downloads (Install APKs)") {
            hideOverlay()
            openDownloads()
        }.apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        card.addView(downloadsBtn)

        val closeBtn = makeGlassBtn("Done") { hideOverlay() }.apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        card.addView(closeBtn)

        showOverlay(card)
    }

    private fun showTabsPanel() {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = makeGlassCardDrawable()
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }

        val title = TextView(this).apply {
            text = "📑 Open Tabs (${tabs.size})"
            setTextColor(Color.WHITE)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val newTabBtn = makeGlassBtn("+ New Tab") {
            hideOverlay()
            createNewTab(getHomeUrl())
        }

        header.addView(title)
        header.addView(newTabBtn)
        card.addView(header)

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        for (i in tabs.indices) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = makePillDrawable(
                    if (i == currentTabIndex) "#4D38BDF8" else "#26FFFFFF",
                    if (i == currentTabIndex) "#9938BDF8" else "#40FFFFFF",
                    22
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val tabLabel = TextView(this).apply {
                val tabTitle = tabs[i].title?.take(28) ?: "Tab ${i + 1}"
                text = if (i == currentTabIndex) "● $tabTitle" else tabTitle
                setTextColor(Color.WHITE)
                textSize = 14f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    switchToTab(i)
                    hideOverlay()
                }
            }

            val closeTabBtn = TextView(this).apply {
                text = "✕"
                setTextColor(Color.parseColor("#F87171"))
                textSize = 15f
                setPadding(dp(10), dp(2), dp(6), dp(2))
                setOnClickListener {
                    closeTab(i)
                    hideOverlay()
                    if (tabs.isNotEmpty()) showTabsPanel()
                }
            }

            row.addView(tabLabel)
            row.addView(closeTabBtn)
            listLayout.addView(row)
        }

        scrollView.addView(listLayout)
        card.addView(scrollView)
        showOverlay(card)
    }

    private fun showOverlay(content: View) {
        if (isLiquidGlass && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            mainLayout.setRenderEffect(
                RenderEffect.createBlurEffect(28f, 28f, Shader.TileMode.CLAMP)
            )
        }
        overlayPanel.removeAllViews()
        overlayPanel.addView(content)
        overlayPanel.alpha = 0f
        overlayPanel.visibility = View.VISIBLE
        overlayPanel.animate().alpha(1f).setDuration(200).start()
    }

    private fun hideOverlay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            mainLayout.setRenderEffect(null)
        }
        overlayPanel.animate().alpha(0f).setDuration(160).withEndAction {
            overlayPanel.visibility = View.GONE
            overlayPanel.removeAllViews()
        }.start()
    }

    private fun applyTheme() {
        if (isLiquidGlass) {
            val bgGrad = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#0B132B"), Color.parseColor("#080C16"))
            )
            mainLayout.background = bgGrad
            topBar.background = makePillDrawable("#2EFFFFFF", "#5538BDF8", 28)
            bottomDock.background = makePillDrawable("#2EFFFFFF", "#5538BDF8", 28)
            urlInput.background = makePillDrawable("#33000000", "#40FFFFFF", 20)
        } else {
            mainLayout.setBackgroundColor(Color.parseColor("#0B0F17"))
            topBar.background = makePillDrawable("#111827", "#1F2937", 14)
            bottomDock.background = makePillDrawable("#111827", "#1F2937", 14)
            urlInput.background = makePillDrawable("#1F2937", "#374151", 12)
        }
    }

    private fun makeGlassCardDrawable(): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(28).toFloat()
            setColor(Color.parseColor(if (isLiquidGlass) "#CC11192C" else "#111827"))
            setStroke(dp(1), Color.parseColor(if (isLiquidGlass) "#6638BDF8" else "#374151"))
        }
    }

    private fun makePillDrawable(fillHex: String, strokeHex: String, radiusDp: Int = 22): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun makeSwitchRow(label: String, initial: Boolean, onToggle: (Boolean) -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
            val tv = TextView(this@MainActivity).apply {
                text = label
                setTextColor(Color.parseColor("#F1F5F9"))
                textSize = 15f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val sw = Switch(this@MainActivity).apply {
                isChecked = initial
                setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
            }
            addView(tv)
            addView(sw)
        }
    }

    private fun makeGlassBtn(symbol: String, onClick: () -> Unit): TextView {
        val btn = TextView(this).apply {
            text = symbol
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            background = makePillDrawable("#2BFFFFFF", "#4DFFFFFF", 20)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(5) }
            setOnClickListener { onClick() }
        }
        applySpringTouch(btn)
        return btn
    }

    private fun makeChipBtn(label: String, onClick: () -> Unit): TextView {
        val btn = TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#E0F2FE"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            background = makePillDrawable("#2638BDF8", "#5538BDF8", 16)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(4) }
            setOnClickListener { onClick() }
        }
        applySpringTouch(btn)
        return btn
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
            useGoogleSearch -> "https://www.google.com/search?q=${URLEncoder.encode(text, "UTF-8")}"
            else -> "https://duckduckgo.com/?q=${URLEncoder.encode(text, "UTF-8")}"
        }
        currentWebView()?.loadUrl(targetUrl)
    }

    private fun panicWipe() {
        currentWebView()?.apply {
            clearCache(true)
            clearHistory()
            clearFormData()
        }
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        blockedCount.set(0)
        shieldText.text = "🛡️0"
        Toast.makeText(this, "AETHER Wiped & Clean", Toast.LENGTH_SHORT).show()
        loadInput(getHomeUrl())
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
