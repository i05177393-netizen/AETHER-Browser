package com.aether.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.text.TextUtils
import android.util.Patterns
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : AppCompatActivity() {

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val BG = "#080C16"
    }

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
    private lateinit var fullscreenContainer: FrameLayout

    private val tabs = mutableListOf<AetherWebView>()
    private var currentTabIndex = 0
    private val blockedCount = AtomicInteger(0)

    private var defaultUserAgent: String = ""
    private val safariUserAgent =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

    private var isLiquidGlass = true
    @Volatile private var isAdBlockOn = true
    private var isBgPlayOn = true
    private var useGoogleSearch = true
    private var isSafariMode = false

    // Fullscreen video state
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    // File upload state
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            fileCallback?.onReceiveValue(uris)
            fileCallback = null
        }

    // Download permission state (Android 9 and below only)
    private class PendingDownload(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?
    )

    private var pendingDownload: PendingDownload? = null
    private val storagePermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val p = pendingDownload
            pendingDownload = null
            if (granted && p != null) {
                enqueueDownload(p.url, p.userAgent, p.contentDisposition, p.mimeType)
            } else {
                toast("Download ke liye storage permission chahiye")
            }
        }
    // Website permissions (camera / mic)
    private var pendingWebRequest: PermissionRequest? = null
    private var pendingWebResources: Array<String> = emptyArray()
    private val webPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val req = pendingWebRequest
            pendingWebRequest = null
            if (req != null) {
                val ok = pendingWebResources.filter { res ->
                    when (res) {
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE ->
                            results[Manifest.permission.CAMERA] == true
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                            results[Manifest.permission.RECORD_AUDIO] == true
                        else -> false
                    }
                }.toTypedArray()
                if (ok.isNotEmpty()) req.grant(ok) else req.deny()
            }
        }

    // Website permissions (location)
    private var pendingGeoOrigin: String? = null
    private var pendingGeoCallback: GeolocationPermissions.Callback? = null
    private val geoPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val cb = pendingGeoCallback
            val origin = pendingGeoOrigin
            pendingGeoCallback = null
            pendingGeoOrigin = null
            cb?.invoke(origin, results.values.any { it }, false)
        }
    class AetherWebView(context: Context, var bgPlayEnabled: Boolean = true) : WebView(context) {
        override fun onWindowVisibilityChanged(visibility: Int) {
            if (bgPlayEnabled) {
                super.onWindowVisibilityChanged(View.VISIBLE)
            } else {
                super.onWindowVisibilityChanged(visibility)
            }
        }
    }

    // Removed: googletagmanager.com, connect.facebook.net, imasdk.googleapis.com
    // (they break logins, video players and many normal pages)
    private val adHosts = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "google-analytics.com", "adservice.google.com",
        "pagead2.googlesyndication.com", "adnxs.com", "taboola.com",
        "outbrain.com", "amazon-adsystem.com",
        "criteo.com", "pubmatic.com", "rubiconproject.com", "openx.net",
        "moatads.com", "scorecardresearch.com", "quantserve.com",
        "popads.net", "propellerads.com", "adcolony.com", "unityads.unity3d.com",
        "ads.youtube.com", "media.net"
    )

    // Removed the generic "/ads/" keyword (it blocked normal site content)
    private val adKeywords = listOf(
        "/pagead/", "/adserver", "doubleclick", "googlesyndication", "banner_ad"
    )

    // ───────────────────────── Lifecycle ─────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setupSystemBars()

        // "; wv" hata do, warna Google login "browser not secure" bolta hai
        defaultUserAgent = WebSettings.getDefaultUserAgent(this)
            .replace("; wv", "")
            .replace(Regex("Version/\\d+\\.\\d+\\s"), "")

        prefs = getSharedPreferences("aether_prefs", Context.MODE_PRIVATE)
        isLiquidGlass = prefs.getBoolean("liquid_glass", true)
        isAdBlockOn = prefs.getBoolean("ad_block", true)
        isBgPlayOn = prefs.getBoolean("bg_play", true)
        useGoogleSearch = prefs.getBoolean("use_google", true)
        isSafariMode = prefs.getBoolean("safari_mode", false)

        rootFrame = FrameLayout(this).apply { setBackgroundColor(Color.parseColor(BG)) }

        // Android 15 edge-to-edge fix: status bar, nav bar aur keyboard ke hisaab se padding
        ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
        }

        buildTopGlassBar()
        buildProgressBar()

        webContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, 0, 1f)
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

        fullscreenContainer = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.BLACK)
        }

        rootFrame.addView(mainLayout)
        rootFrame.addView(overlayPanel)
        rootFrame.addView(fullscreenContainer, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(rootFrame)
        ViewCompat.requestApplyInsets(rootFrame)

        applyTheme()
        createNewTab(getHomeUrl())

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> exitFullscreen()
                    overlayPanel.visibility == View.VISIBLE -> hideOverlay()
                    else -> {
                        val wv = currentWebView()
                        when {
                            wv != null && wv.canGoBack() -> wv.goBack()
                            wv != null && tabs.size > 1 -> closeTab(wv)
                            else -> finish()
                        }
                    }
                }
            }
        })
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        if (!isBgPlayOn) tabs.forEach { it.onPause() }
    }

    override fun onResume() {
        super.onResume()
        tabs.forEach { it.onResume() }
    }

    override fun onDestroy() {
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        customViewCallback?.onCustomViewHidden()
        customView = null
        tabs.toList().forEach { destroyWebView(it) }
        tabs.clear()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun setupSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    // ───────────────────────── UI building ─────────────────────────

    private fun buildTopGlassBar() {
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            elevation = dp(8).toFloat()
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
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
            setSelectAllOnFocus(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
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
            layoutParams = LinearLayout.LayoutParams(MATCH, dp(2))
        }
    }

    private fun buildBottomGlassDock() {
        bottomDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            elevation = dp(10).toFloat()
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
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

        settingsBtn = makeDockButton("⚙", 20f) { showSettingsPanel() }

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

    private fun makeChipBtn(label: String, onClick: () -> Unit): TextView {
        val btn = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = makePillDrawable("#1AFFFFFF", "#33FFFFFF", 14)
            layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(3) }
            setOnClickListener { onClick() }
        }
        applySpringTouch(btn)
        return btn
    }

    private fun makePillDrawable(fillHex: String, strokeHex: String, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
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

    private fun applyTheme() {
        val fill = if (isLiquidGlass) "#26FFFFFF" else "#FF111827"
        val stroke = if (isLiquidGlass) "#40FFFFFF" else "#FF1F2937"
        topBar.background = makePillDrawable(fill, stroke, 22)
        bottomDock.background = makePillDrawable(fill, stroke, 26)
        urlInput.background = makePillDrawable("#1AFFFFFF", "#26FFFFFF", 16)
        progressBar.progressTintList = ColorStateList.valueOf(Color.parseColor("#34D399"))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String, long: Boolean = false) {
        Toast.makeText(this, msg, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    // ───────────────────────── Tabs ─────────────────────────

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

    private fun createNewTab(url: String?): AetherWebView {
        val wv = AetherWebView(this, isBgPlayOn).apply {
            layoutParams = FrameLayout.LayoutParams(MATCH, MATCH)
            setBackgroundColor(Color.parseColor(BG))
            visibility = View.GONE
        }
        configureWebView(wv)
        tabs.add(wv)
        webContainer.addView(wv)
        switchToTab(tabs.size - 1)
        if (url != null) wv.loadUrl(url)
        return wv
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        currentTabIndex = index
        // Detach nahi karte, sirf hide: background tab me music/video chalta rahe
        tabs.forEachIndexed { i, w -> w.visibility = if (i == index) View.VISIBLE else View.GONE }
        val wv = tabs[index]
        wv.requestFocus()
        urlInput.setText(wv.url ?: "")
        urlInput.clearFocus()
        progressBar.visibility = View.GONE
        tabCountBtn.text = tabs.size.toString()
    }

    private fun closeTab(wv: AetherWebView) {
        val idx = tabs.indexOf(wv)
        if (idx < 0) return
        val wasCurrent = idx == currentTabIndex
        tabs.removeAt(idx)
        webContainer.removeView(wv)
        destroyWebView(wv)
        if (tabs.isEmpty()) {
            createNewTab(getHomeUrl())
            return
        }
        val newIndex = when {
            wasCurrent -> maxOf(0, idx - 1)
            idx < currentTabIndex -> currentTabIndex - 1
            else -> currentTabIndex
        }
        switchToTab(newIndex)
    }

    private fun destroyWebView(wv: WebView) {
        try {
            wv.stopLoading()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        } catch (_: Exception) {
        }
    }

    // ───────────────────────── WebView setup ─────────────────────────

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: AetherWebView) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            // Popups: sirf user-gesture wale new tab me khulenge (onCreateWindow)
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // Security hardening
            allowFileAccess = false
            allowContentAccess = false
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
                         startDownload(imgUrl, wv.settings.userAgentString, null, null)   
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

            // Fullscreen video
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) {
                    callback?.onCustomViewHidden()
                    return
                }
                enterFullscreen(view, callback)
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }

            // File upload
            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                if (callback == null || params == null) {
                    callback?.onReceiveValue(null)
                    fileCallback = null
                    return false
                }
                fileCallback = callback
                return try {
                    fileChooserLauncher.launch(params.createIntent())
                    true
                } catch (_: Exception) {
                    fileCallback?.onReceiveValue(null)
                    fileCallback = null
                    toast("File picker nahi khul paya")
                    false
                }
            }

            // window.open() popups: sirf jab user ne click kiya ho
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                if (!isUserGesture || resultMsg == null) return false
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                transport.webView = createNewTab(null)
                resultMsg.sendToTarget()
                return true
            }
            override fun onPermissionRequest(request: PermissionRequest?) {
                val req = request ?: return
                runOnUiThread {
                    val needed = mutableListOf<String>()
                    val supported = mutableListOf<String>()
                    req.resources.forEach { res ->
                        when (res) {
                            PermissionRequest.RESOURCE_VIDEO_CAPTURE -> {
                                supported.add(res)
                                needed.add(Manifest.permission.CAMERA)
                            }
                            PermissionRequest.RESOURCE_AUDIO_CAPTURE -> {
                                supported.add(res)
                                needed.add(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    }
                    if (supported.isEmpty()) {
                        req.deny()
                        return@runOnUiThread
                    }
                    val host = req.origin.host ?: "Website"
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Permission chahiye")
                        .setMessage("$host camera/mic use karna chahta hai. Allow karein?")
                        .setPositiveButton("Allow") { _, _ ->
                            val missing = needed.filter {
                                ContextCompat.checkSelfPermission(this@MainActivity, it) !=
                                    PackageManager.PERMISSION_GRANTED
                            }
                            if (missing.isEmpty()) {
                                req.grant(supported.toTypedArray())
                            } else {
                                pendingWebRequest?.deny()
                                pendingWebRequest = req
                                pendingWebResources = supported.toTypedArray()
                                webPermLauncher.launch(missing.toTypedArray())
                            }
                        }
                        .setNegativeButton("Deny") { _, _ -> req.deny() }
                        .setOnCancelListener { req.deny() }
                        .show()
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                if (origin == null || callback == null) {
                    callback?.invoke(origin, false, false)
                    return
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Location permission")
                    .setMessage("$origin aapki location janna chahta hai. Allow karein?")
                    .setPositiveButton("Allow") { _, _ ->
                        val fine = ContextCompat.checkSelfPermission(
                            this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                        val coarse = ContextCompat.checkSelfPermission(
                            this@MainActivity, Manifest.permission.ACCESS_COARSE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                        if (fine || coarse) {
                            callback.invoke(origin, true, false)
                        } else {
                            pendingGeoCallback?.invoke(pendingGeoOrigin, false, false)
                            pendingGeoOrigin = origin
                            pendingGeoCallback = callback
                            geoPermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        }
                    }
                    .setNegativeButton("Deny") { _, _ -> callback.invoke(origin, false, false) }
                    .setOnCancelListener { callback.invoke(origin, false, false) }
                    .show()
            }
            override fun onCloseWindow(window: WebView?) {
                (window as? AetherWebView)?.let { w -> webContainer.post { closeTab(w) } }
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val req = request ?: return false
                return handleSpecialUrl(view, req.url, req.hasGesture())
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val req = request ?: return null
                if (!isAdBlockOn || req.isForMainFrame) {
                    return super.shouldInterceptRequest(view, request)
                }
                val reqUrl = req.url.toString().lowercase()
                val host = req.url.host?.lowercase().orEmpty()
                if (isBlocked(host, reqUrl)) {
                    val count = blockedCount.incrementAndGet()
                    runOnUiThread { shieldText.text = "🛡️$count" }
                    return WebResourceResponse(
                        "text/plain", "utf-8", 204, "No Content",
                        emptyMap(), ByteArrayInputStream(ByteArray(0))
                    )
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (view == currentWebView() && !url.isNullOrEmpty() && !urlInput.hasFocus()) {
                    urlInput.setText(url)
                }
                injectPageEnhancements(view)
            }

            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                super.onPageFinished(view, finishedUrl)
                if (view == currentWebView() && !finishedUrl.isNullOrEmpty() && !urlInput.hasFocus()) {
                    urlInput.setText(finishedUrl)
                }
                injectPageEnhancements(view)
            }

            // WebView process crash hone par app band na ho
            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                val dead = view as? AetherWebView
                if (dead != null) {
                    webContainer.post {
                        toast("Tab crash ho gaya, band kar diya")
                        closeTab(dead)
                    }
                }
                return true
            }
        }
    }

    /**
     * true = handle ho gaya (WebView ko load nahi karna), false = WebView normal load kare.
     */
    private fun handleSpecialUrl(view: WebView?, uri: Uri, hasGesture: Boolean): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        when (scheme) {
            "http", "https", "about", "data", "blob", "javascript" -> return false
            "file", "content" -> return true
        }
        // Bina user click ke koi app mat kholo (redirect/popup ads)
        if (!hasGesture) return true

        return try {
            val intent = if (scheme == "intent") {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, uri)
            }
            // Security: sirf VIEW, sirf BROWSABLE, koi explicit component/selector nahi
            if (intent.action != null && intent.action != Intent.ACTION_VIEW) return true
            intent.addCategory(Intent.CATEGORY_BROWSABLE)
            intent.component = null
            intent.selector = null
            intent.flags = 0

            val fallback = intent.getStringExtra("browser_fallback_url")
            try {
                startActivity(intent)
            } catch (_: Exception) {
                if (fallback != null && (fallback.startsWith("https://") || fallback.startsWith("http://"))) {
                    view?.loadUrl(fallback)
                } else {
                    toast("Is link ke liye app nahi mili")
                }
            }
            true
        } catch (_: Exception) {
            true
        }
    }

    private fun isBlocked(host: String, url: String): Boolean {
        if (host.isEmpty()) return false
        if (adHosts.any { host == it || host.endsWith(".$it") }) return true
        return adKeywords.any { url.contains(it) }
    }

    private fun injectPageEnhancements(view: WebView?) {
        if (view == null) return

        val bgScript = if (isBgPlayOn && !isSafariMode) """
            (function(){
              if (window.__aetherBg) return;
              window.__aetherBg = true;
              try {
                Object.defineProperty(document, 'hidden', { get: function(){ return false; }, configurable: true });
                Object.defineProperty(document, 'visibilityState', { get: function(){ return 'visible'; }, configurable: true });
                ['visibilitychange','webkitvisibilitychange'].forEach(function(n){
                  window.addEventListener(n, function(e){ e.stopImmediatePropagation(); }, true);
                });
              } catch(e) {}
            })();
        """ else ""

        val adScript = if (isAdBlockOn && !isSafariMode) """
            (function(){
              var st = document.getElementById('aether-ad-style') || document.createElement('style');
              st.id = 'aether-ad-style';
              st.innerHTML = 'ins.adsbygoogle,[id*="google_ads"],[class*="ad-banner"],ytm-promoted-sparkles-web-renderer,ytm-ad-slot-renderer,.ad-container,.ytp-ad-overlay-container{display:none!important;}';
              (document.head || document.documentElement).appendChild(st);
              if (location.hostname.indexOf('youtube.com') !== -1 && !window.__aetherYtTimer) {
                window.__aetherYtTimer = setInterval(function(){
                  var ad = document.querySelector('.ad-showing');
                  var video = document.querySelector('video');
                  if (ad && video && isFinite(video.duration) && video.duration > 0) {
                    if (!video.muted) { video.muted = true; window.__aetherMutedAd = true; }
                    video.currentTime = video.duration;
                  } else if (!ad && video && window.__aetherMutedAd) {
                    video.muted = false;
                    window.__aetherMutedAd = false;
                  }
                  var skip = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
                  if (skip) skip.click();
                }, 400);
              }
            })();
        """ else ""

        // Liquid Glass CSS: sirf YouTube bottom bar par.
        // Google ke header/menu (3-line, 9-dots) ko touch nahi karte, isliye overlap bug nahi aayega.
        val glassScript = """
            (function(){
              if (location.hostname.indexOf('youtube.com') === -1) return;
              var id = 'aether-glass-style';
              var old = document.getElementById(id);
              if (!${isLiquidGlass}) { if (old) old.remove(); return; }
              var st = old || document.createElement('style');
              st.id = id;
              st.innerHTML = 'ytm-pivot-bar-renderer{background:rgba(8,12,22,0.55)!important;-webkit-backdrop-filter:blur(18px) saturate(160%);backdrop-filter:blur(18px) saturate(160%);border-top:1px solid rgba(255,255,255,0.12)!important;}';
              (document.head || document.documentElement).appendChild(st);
            })();
        """

        view.evaluateJavascript("$bgScript\n$adScript\n$glassScript", null)
    }

    // ───────────────────────── Fullscreen video ─────────────────────────

    private fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback?) {
        if (customView != null) {
            callback?.onCustomViewHidden()
            return
        }
        customView = view
        customViewCallback = callback
        fullscreenContainer.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
        fullscreenContainer.visibility = View.VISIBLE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        setFullscreenMode(true) 
    }

    private fun exitFullscreen() {
        if (customView == null) return
        val cb = customViewCallback
        customView = null
        customViewCallback = null
        fullscreenContainer.removeAllViews()
        fullscreenContainer.visibility = View.GONE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        setFullscreenMode(false)
        cb?.onCustomViewHidden()
    }

    private fun setFullscreenMode(on: Boolean) {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // ───────────────────────── URL input / search ─────────────────────────

    private fun searchUrl(query: String): String {
        val q = URLEncoder.encode(query, "UTF-8")
        return if (useGoogleSearch) "https://www.google.com/search?q=$q" else "https://duckduckgo.com/?q=$q"
    }

    private fun loadInput(raw: String) {
        val t = raw.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            !t.contains(' ') && Patterns.WEB_URL.matcher(t).matches() -> "https://$t"
            else -> searchUrl(t)
        }
        currentWebView()?.loadUrl(url)
        urlInput.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlInput.windowToken, 0)
    }

    // ───────────────────────── Downloads ─────────────────────────

    private fun startDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            toast("Direct download link nahi hai")
            return
        }
        // Android 9 aur purane: runtime storage permission zaroori
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = PendingDownload(url, userAgent, contentDisposition, mimeType)
            storagePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        enqueueDownload(url, userAgent, contentDisposition, mimeType)
    }

    private fun enqueueDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        try {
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
            toast("Downloading: $fileName", long = true)
        } catch (e: Exception) {
            toast("Download error: ${e.message}")
        }
    }

    private fun openDownloads() {
        try {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        } catch (_: Exception) {
            toast("Phone ke File Manager > Downloads me dekhein")
        }
    }

    // ───────────────────────── Panic wipe ─────────────────────────

    private fun panicWipe() {
        AlertDialog.Builder(this)
            .setTitle("Panic Wipe")
            .setMessage("Sab tabs, cookies, history aur cache delete ho jayenge. Continue?")
            .setPositiveButton("Wipe") { _, _ -> doWipe() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun doWipe() {
        hideOverlay()
        val old = tabs.toList()
        tabs.clear()
        old.forEach {
            it.clearCache(true)
            it.clearHistory()
            destroyWebView(it)
        }
        CookieManager.getInstance().apply {
            removeAllCookies(null)
            flush()
        }
        WebStorage.getInstance().deleteAllData()
        blockedCount.set(0)
        shieldText.text = "🛡️0"
        createNewTab(getHomeUrl())
        toast("Sab clear ho gaya ✅")
    }

    // ───────────────────────── Overlay panels ─────────────────────────

    private fun showOverlay(card: View) {
        overlayPanel.removeAllViews()
        overlayPanel.addView(card)
        overlayPanel.visibility = View.VISIBLE
        setBackgroundBlur(true)
    }

    private fun hideOverlay() {
        overlayPanel.visibility = View.GONE
        overlayPanel.removeAllViews()
        setBackgroundBlur(false)
    }

    // RenderEffect sirf Android 12+ (API 31) par chalta hai
    private fun setBackgroundBlur(on: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        mainLayout.setRenderEffect(
            if (on && isLiquidGlass) RenderEffect.createBlurEffect(16f, 16f, Shader.TileMode.CLAMP)
            else null
        )
    }

    private fun makePanelCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = makePillDrawable(
                if (isLiquidGlass) "#E6101828" else "#FF111827", "#33FFFFFF", 24
            )
            layoutParams = FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply {
                setMargins(dp(12), 0, dp(12), dp(12))
            }
            isClickable = true // card par tap overlay ko band na kare
        }
    }

    private fun panelTitle(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
    }

    private fun makeSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            addView(TextView(this@MainActivity).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 15f
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            })
            addView(Switch(this@MainActivity).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, on -> onChange(on) }
            })
        }
    }

    private fun showSettingsPanel() {
        val card = makePanelCard()
        card.addView(panelTitle("⚙ Settings"))

        card.addView(makeSwitchRow("Liquid Glass UI", isLiquidGlass) { on ->
            isLiquidGlass = on
            prefs.edit().putBoolean("liquid_glass", on).apply()
            applyTheme()
            card.background = makePillDrawable(if (on) "#E6101828" else "#FF111827", "#33FFFFFF", 24)
            setBackgroundBlur(true)
            currentWebView()?.let { injectPageEnhancements(it) }
        })

        card.addView(makeSwitchRow("Ad Block", isAdBlockOn) { on ->
            isAdBlockOn = on
            prefs.edit().putBoolean("ad_block", on).apply()
            currentWebView()?.reload()
        })

        card.addView(makeSwitchRow("Background Play", isBgPlayOn) { on ->
            isBgPlayOn = on
            prefs.edit().putBoolean("bg_play", on).apply()
            tabs.forEach { it.bgPlayEnabled = on }
            currentWebView()?.reload()
        })

        card.addView(makeSwitchRow("Google Search (off = DuckDuckGo)", useGoogleSearch) { on ->
            useGoogleSearch = on
            prefs.edit().putBoolean("use_google", on).apply()
        })

        card.addView(makeSwitchRow("Safari Mode (iPhone user agent)", isSafariMode) { on ->
            isSafariMode = on
            prefs.edit().putBoolean("safari_mode", on).apply()
            tabs.forEach { applyUserAgent(it) }
            currentWebView()?.reload()
        })

        showOverlay(card)
    }

    private fun showTabsPanel() {
        val card = makePanelCard()
        card.addView(panelTitle("Tabs (${tabs.size})"))

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tabs.forEachIndexed { i, wv ->
            val title = wv.title?.takeIf { it.isNotBlank() } ?: wv.url ?: "New Tab"
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(8), dp(10))
                background = if (i == currentTabIndex)
                    makePillDrawable("#33FFFFFF", "#66FFFFFF", 14)
                else
                    makePillDrawable("#14FFFFFF", "#1AFFFFFF", 14)
                layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) }
                setOnClickListener {
                    switchToTab(i)
                    hideOverlay()
                }
            }
            row.addView(TextView(this).apply {
                text = title
                setTextColor(Color.WHITE)
                textSize = 14f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
            })
            row.addView(TextView(this).apply {
                text = "✕"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 16f
                setPadding(dp(12), dp(4), dp(12), dp(4))
                setOnClickListener {
                    closeTab(wv)
                    showTabsPanel() // list refresh
                }
            })
            list.addView(row)
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                MATCH,
                if (tabs.size > 6) (resources.displayMetrics.heightPixels * 0.5).toInt() else WRAP
            )
            addView(list)
        }
        card.addView(scroll)

        card.addView(TextView(this).apply {
            text = "+ New Tab"
            setTextColor(Color.parseColor("#34D399"))
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(4))
            setOnClickListener {
                createNewTab(getHomeUrl())
                hideOverlay()
            }
        })

        showOverlay(card)
    }
}
