package io.github.massage_to_you.answersite

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.autofill.AutofillManager
import android.net.Uri
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.JavascriptInterface
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.google.firebase.messaging.FirebaseMessaging

/** Native Android shell for the existing Answer Site website. */
class MainActivity : Activity() {
    companion object {
        private const val SITE_URL = "https://massage-to-you.github.io/Answer-site-/index.html"
        private const val PREFS = "answer_site_native_state"
        private const val KEY_MAIN_URL = "main_url"
        private const val KEY_SCROLL_Y = "scroll_y"
        private const val BG = 0xFF060913.toInt()
        private const val BLUE = 0xFF2563EB.toInt()
        private const val NEON = 0xFF38BDF8.toInt()
    }

    private lateinit var root: FrameLayout
    private lateinit var mainWeb: WebView
    private lateinit var loadingPanel: FrameLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var retryButton: TextView
    private var lastMainUrl = SITE_URL
    private var restoreScrollY = 0
    private var pageLoaded = false
    private var pendingNotificationNavigation = false
    private var homeReadySignalReceived = false
    private var nativeMenuOpen = false
    private val workUpViews = mutableMapOf<String, WebView>()
    private val workUpContainers = mutableMapOf<String, FrameLayout>()
    private val workUpOverlays = mutableMapOf<String, FrameLayout>()
    private val workUpGlowAnimators = mutableMapOf<String, ValueAnimator>()
    private data class WorkUpFrameGeometry(val documentX: Float, val documentY: Float, val viewportY: Float, val headerBottom: Float, val width: Float, val height: Float, val visible: Boolean)
    private val workUpFrameGeometry = mutableMapOf<String, WorkUpFrameGeometry>()
    private val workUpFrames = mapOf("ui-win1-frame" to "workup_account_1", "ui-win2-frame" to "workup_account_2")
    private var uploadFileCallback: ValueCallback<Array<Uri>>? = null
    private val FILE_CHOOSER_REQUEST_CODE = 1201

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(6, 9, 19)
        window.navigationBarColor = Color.rgb(6, 9, 19)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            window.decorView.systemUiVisibility = 0 // Keep light icons on the dark Answer Site bars.
        }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        // Always start from the real login entry point on a fresh app launch.
        // Do not restore a stale intermediate/default URL from an older WebView session.
        lastMainUrl = SITE_URL
        // Handle Firebase verification/reset links when Android launches the app
        // from a fully closed state (onNewIntent covers an already-open app).
        pendingNotificationNavigation = isNotificationLaunchIntent(intent)
        val openedFromEmailAction = handleFirebaseActionLink(intent?.data)
        prefs.edit().putString(KEY_MAIN_URL, lastMainUrl).putInt(KEY_SCROLL_Y, 0).apply()
        restoreScrollY = 0

        // Disable Android's edge glow/stretch at the window and root container too.
        // WebView-level settings alone may leave the Activity decor/root able to stretch.
        window.decorView.overScrollMode = View.OVER_SCROLL_NEVER
        root = FrameLayout(this).apply {
            setBackgroundColor(BG)
            overScrollMode = View.OVER_SCROLL_NEVER
            isNestedScrollingEnabled = false
        }
        mainWeb = WebView(this).apply {
            setBackgroundColor(BG)
            overScrollMode = View.OVER_SCROLL_NEVER
            isNestedScrollingEnabled = false
            // Allow Android Autofill services (including Google Password Manager)
            // to recognize and fill the website's username/password fields.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            }
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // Slightly enlarge website text for comfortable mobile reading.
            settings.textZoom = 100
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = false
            settings.databaseEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.setSupportMultipleWindows(false)
            settings.loadsImagesAutomatically = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.userAgentString = settings.userAgentString + " AnswerSiteAndroid/1.0"
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(WorkUpBridge(), "AnswerNativeBridge")
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    uploadFileCallback?.onReceiveValue(null)
                    uploadFileCallback = filePathCallback
                    // Use Android's system photo picker/document picker restricted to images.
                    // This grants access only to user-selected photos; broad storage permission is unnecessary.
                    val chooserIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                    }
                    return try {
                        startActivityForResult(
                            Intent.createChooser(chooserIntent, "ছবি নির্বাচন করুন"),
                            FILE_CHOOSER_REQUEST_CODE
                        )
                        true
                    } catch (_: Exception) {
                        uploadFileCallback?.onReceiveValue(null)
                        uploadFileCallback = null
                        false
                    }
                }

                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progressBar.progress = newProgress
                    // Wait for the website's Firebase/auth readiness callback before hiding.
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return openExternalLink(request.url)
                }

                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                    return openExternalLink(Uri.parse(url))
                }

                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    if (isTrustedSite(url)) lastMainUrl = url
                    homeReadySignalReceived = false
                    nativeMenuOpen = false
                    hideNativeWorkUpFrames()
                    pageLoaded = false
                    showLoading("Preparing your experience...", true)
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (isTrustedSite(url)) {
                        // Keep the original flat UI; do not inject the APK-only 3D border theme.
                        lastMainUrl = url
                        pageLoaded = true
                        if (restoreScrollY > 0) {
                            view.post { view.scrollTo(0, restoreScrollY); restoreScrollY = 0 }
                        }
                        saveState()
                        if (url.contains("login.html", ignoreCase = true)) {
                            // Login has no authenticated Home-ready callback, so the
                            // login page itself is the finished destination.
                            hideNativeWorkUpFrames()
                            hideLoading()
                        } else if (homeReadySignalReceived) {
                            // The website has confirmed that its authenticated Home UI
                            // and required data are ready. Only now dismiss the APK loader.
                            installNativeWorkUpFrames()
                            hideLoading()
                        }
                        // IMPORTANT: onPageFinished alone is NOT enough for Home.
                        // Firebase/auth may still be preparing the page. Keep the native
                        // loading panel visible until AnswerNativeBridge.pageReady().
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    super.onReceivedError(view, request, error)
                    if (request.isForMainFrame) {
                        showLoading("Unable to load the page. Check your internet connection and try again.", false)
                    }
                }
            }
        }
        root.addView(mainWeb, FrameLayout.LayoutParams(-1, -1))
        // Reposition the native WorkUp surfaces synchronously with Android WebView scrolling.
        mainWeb.setOnScrollChangeListener { _, _, _, _, _ -> updateWorkUpFramePositions() }
        createLoadingPanel()
        setContentView(root)
        // Register the Android notification channel before requesting runtime permission.
        createNotificationChannel()
        requestNotificationPermissionIfNeeded()
        refreshPushToken()

        // Android 13+ uses the OnBackInvoked dispatcher for gesture/navigation back.
        // Register explicitly so the WebView history handler also works on target SDK 35.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                handleBackNavigation()
            }
        }

        val openedFromFirebaseAction = handleFirebaseActionLink(intent?.data)
        if (openedFromFirebaseAction) {
            loadSite()
        } else if (savedInstanceState != null) {
            val restored = mainWeb.restoreState(savedInstanceState)
            if (restored == null) loadSite()
        } else {
            loadSite()
        }
    }



    /** Two Android WebViews, each attached to its own persistent Chromium profile. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun installNativeWorkUpFrames() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            android.widget.Toast.makeText(this, "আলাদা WorkUp session-এর জন্য Android System WebView আপডেট করুন।", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        workUpFrames.forEach { (frameId, profile) ->
            if (workUpViews.containsKey(frameId)) return@forEach
            val browser = WebView(this)
            browser.overScrollMode = View.OVER_SCROLL_NEVER
            WebViewCompat.setProfile(browser, profile)
            browser.setBackgroundColor(Color.WHITE)
            browser.settings.javaScriptEnabled = true
            browser.settings.domStorageEnabled = true
            browser.settings.databaseEnabled = true
            browser.settings.loadsImagesAutomatically = true
            browser.settings.javaScriptCanOpenWindowsAutomatically = true
            browser.settings.setSupportMultipleWindows(false)
            browser.settings.mediaPlaybackRequiresUserGesture = false
            browser.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false
            }
            browser.webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    uploadFileCallback?.onReceiveValue(null)
                    uploadFileCallback = filePathCallback
                    // WorkUp uploads are also restricted to photos only.
                    // Android grants temporary access to the selected image URI.
                    val chooserIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                    }
                    return try {
                        startActivityForResult(
                            Intent.createChooser(chooserIntent, "ছবি নির্বাচন করুন"),
                            FILE_CHOOSER_REQUEST_CODE
                        )
                        true
                    } catch (_: Exception) {
                        uploadFileCallback?.onReceiveValue(null)
                        uploadFileCallback = null
                        false
                    }
                }
            }
            val container = FrameLayout(this).apply {
                clipChildren = true
                clipToPadding = true
                setBackgroundColor(Color.TRANSPARENT)
                visibility = View.INVISIBLE
            }
            browser.visibility = View.INVISIBLE
            container.addView(browser, FrameLayout.LayoutParams(1, 1))
            root.addView(container, FrameLayout.LayoutParams(1, 1))
            workUpContainers[frameId] = container
            workUpViews[frameId] = browser
            createNativeWorkUpOverlay(frameId)
            browser.loadUrl("https://workupjob.com/")
        }
        mainWeb.evaluateJavascript("""
                (function() {
                  if (window.__answerNativeWorkUpInstalled) return;
                  window.__answerNativeWorkUpInstalled = true;
                  const ids = ['ui-win1-frame', 'ui-win2-frame'];
                  function syncMenu() {
                    const open = document.body.classList.contains('menu-open');
                    try { window.AnswerNativeBridge.setMenuOpen(open); } catch (_) {}
                  }
                  function update() {
                    syncMenu();
                    if (document.body.classList.contains('menu-open')) return;
                    ids.forEach(function(id) {
                      const frame = document.getElementById(id);
                      if (!frame || !window.AnswerNativeBridge) return;
                      const rect = frame.getBoundingClientRect();
                      const appHeader = document.querySelector('body > header') || document.querySelector('header');
                      const headerBottom = appHeader ? Math.max(0, appHeader.getBoundingClientRect().bottom) : 0;
                      const card = frame.closest('.window-card') || frame.parentElement;
                      const cardStyle = card ? getComputedStyle(card) : null;
                      const visible = (!cardStyle || cardStyle.display !== 'none') &&
                        rect.width > 2 && rect.height > 2 && rect.bottom > 0 && rect.right > 0 &&
                        rect.top < window.innerHeight && rect.left < window.innerWidth;
                      if (frame.getAttribute('data-native-frame') !== '1') {
                        frame.setAttribute('data-native-frame', '1');
                        frame.style.visibility = 'hidden';
                        frame.setAttribute('src', 'about:blank');
                      }
                      // Store document coordinates; Android applies the current native scroll offset.
                      window.AnswerNativeBridge.setFrameRect(
                        id, rect.left + window.scrollX, rect.top + window.scrollY,
                        rect.top, headerBottom, rect.width, rect.height, visible
                      );
                    });
                  }
                  window.__answerNativeWorkUpUpdate = update;
                  window.addEventListener('scroll', update, true);
                  window.addEventListener('resize', update);
                  new MutationObserver(update).observe(document.documentElement, {
                    attributes: true, childList: true, subtree: true,
                    attributeFilter: ['class', 'style', 'src']
                  });
                  if (window.ResizeObserver) new ResizeObserver(update).observe(document.body);
                  // Avoid a permanent polling loop; scroll, resize, mutation and
                  // ResizeObserver events already keep the native frames aligned.
                  update();
                })();
            """.trimIndent(), null)
    }

    private var expandedWorkUpFrameId: String? = null

    /** Hide native WorkUp WebViews after a forced logout returns to the login page. */
    private fun hideNativeWorkUpFrames() {
        expandedWorkUpFrameId = null
        workUpFrameGeometry.clear()
        workUpViews.values.forEach { it.visibility = View.INVISIBLE }
        workUpOverlays.values.forEach { it.visibility = View.GONE }
        workUpGlowAnimators.values.forEach { it.cancel() }
    }

    /** Keep native browser surfaces anchored to their iframe document positions during fast scrolls. */
    private fun updateWorkUpFramePositions() {
        if (!::mainWeb.isInitialized || !::root.isInitialized) return
        if (nativeMenuOpen) {
            workUpViews.values.forEach { it.visibility = View.INVISIBLE }
            workUpOverlays.values.forEach { it.visibility = View.GONE }
            return
        }
        val density = resources.displayMetrics.density
        workUpFrameGeometry.forEach { (id, geometry) ->
            val browser = workUpViews[id] ?: return@forEach
            val container = workUpContainers[id] ?: return@forEach
            if (expandedWorkUpFrameId != null && id != expandedWorkUpFrameId) {
                browser.visibility = View.INVISIBLE
                return@forEach
            }
            if (!geometry.visible || geometry.width <= 2f || geometry.height <= 2f) {
                browser.visibility = View.INVISIBLE
                return@forEach
            }

            val params = browser.layoutParams as? FrameLayout.LayoutParams
                ?: FrameLayout.LayoutParams(1, 1)
            params.width = (geometry.width * density).toInt().coerceAtLeast(1)
            params.height = (geometry.height * density).toInt().coerceAtLeast(1)
            params.leftMargin = mainWeb.left + (geometry.documentX * density).toInt() - mainWeb.scrollX
            // Expanded native browser uses the iframe viewport position directly.
            // This avoids scroll-coordinate drift that can move it over the fixed app header.
            params.topMargin = if (expandedWorkUpFrameId == id) {
                mainWeb.top + (geometry.viewportY * density).toInt()
            } else {
                mainWeb.top + (geometry.documentY * density).toInt() - mainWeb.scrollY
            }
            val headerBottomPx = mainWeb.top + (geometry.headerBottom * density).toInt()
            val clipTopPx = (headerBottomPx - params.topMargin).coerceIn(0, params.height)
            if (clipTopPx >= params.height) {
                browser.visibility = View.INVISIBLE
                container.visibility = View.INVISIBLE
                workUpOverlays[id]?.visibility = View.GONE
                return@forEach
            }
            val visibleHeight = (params.height - clipTopPx).coerceAtLeast(1)
            container.layoutParams = FrameLayout.LayoutParams(params.width, visibleHeight).apply {
                leftMargin = params.leftMargin
                topMargin = params.topMargin + clipTopPx
            }
            browser.layoutParams = FrameLayout.LayoutParams(params.width, params.height).apply {
                leftMargin = 0
                topMargin = -clipTopPx
            }
            container.visibility = View.VISIBLE
            browser.visibility = View.VISIBLE
            workUpOverlays[id]?.let { overlay ->
                val overlayParams = FrameLayout.LayoutParams(params.width, visibleHeight).apply {
                    leftMargin = params.leftMargin
                    topMargin = params.topMargin + clipTopPx
                }
                overlay.layoutParams = overlayParams
                val isExpanded = expandedWorkUpFrameId == id
                overlay.visibility = if (isExpanded) View.VISIBLE else View.GONE
                if (isExpanded) overlay.bringToFront()
            }
        }
    }

    /** Native controls are placed above the separate WorkUp WebView, not inside its iframe. */
    private fun createNativeWorkUpOverlay(id: String) {
        // The HTML header owns the Expand/Shrink and Reload buttons.
        // This native overlay only draws a square blue outline around the expanded frame.
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        val glow = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = 0f
                setStroke(dp(2), NEON)
            }
            isClickable = false
            isFocusable = false
        }
        overlay.addView(glow, FrameLayout.LayoutParams(-1, -1))
        root.addView(overlay, FrameLayout.LayoutParams(1, 1))
        workUpOverlays[id] = overlay

        val animator = ValueAnimator.ofFloat(0.30f, 1f).apply {
            duration = 1800L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                val alpha = it.animatedValue as Float
                glow.alpha = 0.45f + alpha * 0.55f
                glow.elevation = dp(2).toFloat() + dp(8) * alpha
            }
        }
        workUpGlowAnimators[id] = animator
    }

    private inner class WorkUpBridge {
        @JavascriptInterface
        fun setMenuOpen(open: Boolean) {
            runOnUiThread {
                nativeMenuOpen = open
                if (open) {
                    workUpViews.values.forEach { it.visibility = View.INVISIBLE }
                    workUpOverlays.values.forEach { it.visibility = View.GONE }
                    workUpGlowAnimators.values.forEach { it.cancel() }
                } else updateWorkUpFramePositions()
            }
        }

        @JavascriptInterface
        fun setExpandedFrame(id: String) {
            runOnUiThread {
                expandedWorkUpFrameId = id.takeIf { it.isNotBlank() }
                workUpOverlays.forEach { (frameId, overlay) ->
                    val active = expandedWorkUpFrameId == frameId
                    overlay.visibility = if (active) View.VISIBLE else View.GONE
                    val animator = workUpGlowAnimators[frameId]
                    if (active && animator?.isStarted != true) animator?.start()
                    if (!active && animator?.isStarted == true) animator.cancel()
                }
                workUpViews.forEach { (frameId, browser) ->
                    if (expandedWorkUpFrameId != null && frameId != expandedWorkUpFrameId) {
                        browser.visibility = View.INVISIBLE
                    }
                }
                // Do not bring the native browser above the HTML action row.
                // Keep the transparent native border overlay above the browser instead.
                updateWorkUpFramePositions()
                expandedWorkUpFrameId?.let { id ->
                    workUpOverlays[id]?.bringToFront()
                }
            }
        }

        @JavascriptInterface
        fun setFrameRect(id: String, documentX: Float, documentY: Float, viewportY: Float, headerBottom: Float, width: Float, height: Float, visible: Boolean) {
            runOnUiThread {
                if (!workUpViews.containsKey(id)) return@runOnUiThread
                workUpFrameGeometry[id] = WorkUpFrameGeometry(documentX, documentY, viewportY, headerBottom, width, height, visible)
                updateWorkUpFramePositions()
            }
        }



        @JavascriptInterface
        fun loginSucceeded() {
            // The website waits for this callback before navigating away, so the
            // WebView's username/password virtual structure remains available
            // while Android's Autofill service processes the successful login.
            runOnUiThread {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        getSystemService(AutofillManager::class.java)?.commit()
                    }
                } catch (_: Exception) { }
                mainWeb.postDelayed({
                    if (::mainWeb.isInitialized && !isFinishing && !isDestroyed) {
                        mainWeb.evaluateJavascript(
                            "window.answerNativeAutofillCommitted && window.answerNativeAutofillCommitted();",
                            null
                        )
                    }
                }, 250L)
            }
        }

        @JavascriptInterface
        fun pageReady() {
            runOnUiThread {
                // The website calls this only after the authenticated Home UI is ready.
                // Do not additionally depend on WebView's onPageFinished callback:
                // restored WebView sessions can deliver the bridge signal first (or
                // without a fresh page-finished event), leaving the native loader above Home.
                homeReadySignalReceived = true
                installNativeWorkUpFrames()
                hideLoading()
                if (pendingNotificationNavigation) openNotificationHistory()
            }
        }

        @JavascriptInterface
        fun getPushToken(): String {
            return getSharedPreferences("answer_site_push", MODE_PRIVATE)
                .getString("fcm_token", "") ?: ""
        }

        @JavascriptInterface
        fun goBackFrame(id: String) {
            runOnUiThread {
                val browser = workUpViews[id]
                if (browser == null) {
                    android.widget.Toast.makeText(
                        this@MainActivity,
                        "WorkUp browser is not ready. Please reopen the Home page and try again.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }
                if (browser.canGoBack()) {
                    browser.goBack()
                    android.widget.Toast.makeText(
                        this@MainActivity,
                        "Going back…",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                } else {
                    android.widget.Toast.makeText(
                        this@MainActivity,
                        "No previous page in this WorkUp window.",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        @JavascriptInterface
        fun reloadFrame(id: String) {
            runOnUiThread {
                val browser = workUpViews[id] ?: return@runOnUiThread
                // Keep the native WebView attached to its last measured parent-frame
                // rectangle while Chromium reloads the WorkUp page.
                val oldVisibility = browser.visibility
                browser.reload()
                browser.visibility = oldVisibility
                updateWorkUpFramePositions()
                mainWeb.postDelayed({ updateWorkUpFramePositions() }, 180)
                mainWeb.postDelayed({ updateWorkUpFramePositions() }, 500)
                mainWeb.postDelayed({ updateWorkUpFramePositions() }, 1000)
            }
        }
    }

    /**
     * APK-only premium 3D surface treatment. The hosted website and its business
     * logic remain untouched; this stylesheet is injected only into trusted pages
     * displayed by the Android WebView.
     */
    private fun applyNative3DTheme(webView: WebView) {
        val css = """
            :root {
              --native-3d-border: #294365;
              --native-3d-edge-top: #6686ad;
              --native-3d-edge-bottom: #101b2d;
              --native-3d-surface: #0d1729;
            }
            /* Remove every existing shadow/glow in the APK's own site UI. */
            html body header,
            html body main [class*="card"],
            html body main [class*="panel"],
            html body main [class*="section"],
            html body main [class*="box"],
            html body main [class*="modal"],
            html body main [class*="accordion"],
            html body main [class*="item"],
            html body .sidebar,
            html body .app-fixed-footer,
            html body .toast-msg,
            html body .drawer-overlay,
            html body main > section,
            html body main > article {
              box-shadow: none !important;
            }
            /* Raised, multi-tone borders create depth without drop shadows. */
            html body header,
            html body main [class*="card"],
            html body main [class*="panel"],
            html body main [class*="section"],
            html body main [class*="box"],
            html body main [class*="modal"],
            html body main [class*="accordion"],
            html body .sidebar,
            html body .app-fixed-footer,
            html body main > section,
            html body main > article {
              border-style: solid !important;
              border-width: 2px !important;
              border-color: var(--native-3d-border) !important;
              border-top-color: var(--native-3d-edge-top) !important;
              border-left-color: #405f88 !important;
              border-right-color: #1b2d49 !important;
              border-bottom-color: var(--native-3d-edge-bottom) !important;
              border-radius: 15px !important;
              background-clip: padding-box !important;
            }
            html body main [class*="card"],
            html body main [class*="panel"],
            html body main [class*="section"],
            html body main [class*="box"],
            html body main [class*="modal"],
            html body main [class*="accordion"] {
              background-color: var(--native-3d-surface);
            }
            html body button,
            html body input:not([type="checkbox"]):not([type="radio"]),
            html body select,
            html body textarea,
            html body .nav-item,
            html body a[class*="btn"],
            html body [role="button"] {
              border-style: solid !important;
              border-width: 2px !important;
              border-top-color: #6686ad !important;
              border-left-color: #405f88 !important;
              border-right-color: #1b2d49 !important;
              border-bottom-color: #101b2d !important;
              border-radius: 12px !important;
              box-shadow: none !important;
            }
            html body input,
            html body select,
            html body textarea {
              background-color: #0b1425 !important;
            }
            html body button,
            html body a[class*="btn"],
            html body [role="button"] {
              border-radius: 12px !important;
            }
            html body img,
            html body video,
            html body canvas,
            html body iframe,
            html body .success-pie,
            html body .profile-stat-pie,
            html body .result-success-pie,
            html body .notif-badge {
              box-shadow: none !important;
            }
            html body .drawer-overlay {
              border: 0 !important;
              border-radius: 0 !important;
            }
        """.trimIndent()
        val js = """
            (function() {
              var id = 'answer-site-apk-native-3d-theme';
              var css = ${org.json.JSONObject.quote(css)};
              var style = document.getElementById(id);
              if (!style) {
                style = document.createElement('style');
                style.id = id;
                (document.head || document.documentElement).appendChild(style);
              }
              style.textContent = css;
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun createLoadingPanel() {
        loadingPanel = FrameLayout(this).apply {
            setBackgroundColor(BG)
            visibility = View.VISIBLE
        }
        val content = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(30), dp(24), dp(30), dp(24))
        }

        // Minimal premium loader: no app icon, initials or brand logo.
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyle).apply {
            isIndeterminate = true
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                indeterminateTintList = android.content.res.ColorStateList.valueOf(NEON)
            }
        }
        content.addView(progressBar, android.widget.LinearLayout.LayoutParams(dp(58), dp(58)).apply {
            bottomMargin = dp(24)
        })

        val heading = TextView(this).apply {
            text = "LOADING"
            textSize = 13f
            letterSpacing = 0.22f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        content.addView(heading)

        statusText = TextView(this).apply {
            text = "Preparing your experience..."
            textSize = 13f
            setTextColor(0xFF94A3B8.toInt())
            gravity = Gravity.CENTER
            letterSpacing = 0.01f
        }
        content.addView(statusText, android.widget.LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(9)
        })

        retryButton = TextView(this).apply {
            text = "TRY AGAIN"
            textSize = 12f
            letterSpacing = 0.08f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(13), dp(24), dp(13))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(BLUE, NEON)).apply {
                cornerRadius = dp(24).toFloat()
            }
            visibility = View.GONE
            setOnClickListener { loadSite() }
        }
        content.addView(retryButton, android.widget.LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(24)
        })
        loadingPanel.addView(content, FrameLayout.LayoutParams(-1, -1))
        root.addView(loadingPanel, FrameLayout.LayoutParams(-1, -1))
    }


    /**
     * Accept only Firebase Authentication Hosting action links and forward their
     * short-lived action data to the existing login UI. Never persist/log oobCode.
     */
    private fun handleFirebaseActionLink(incoming: Uri?): Boolean {
        if (incoming == null || incoming.scheme != "https" ||
            !incoming.host.equals("answer-site.firebaseapp.com", ignoreCase = true) ||
            incoming.path != "/__/auth/links") return false

        var actionUri = incoming
        if (actionUri.getQueryParameter("mode").isNullOrBlank()) {
            val nested = actionUri.getQueryParameter("link")
                ?: actionUri.getQueryParameter("deep_link_id")
            if (!nested.isNullOrBlank()) {
                val parsed = Uri.parse(nested)
                if (parsed.scheme == "https" &&
                    (parsed.host.equals("answer-site.firebaseapp.com", true) ||
                     parsed.host.equals("massage-to-you.github.io", true))) {
                    actionUri = parsed
                }
            }
        }

        val mode = actionUri.getQueryParameter("mode") ?: incoming.getQueryParameter("mode")
        val code = actionUri.getQueryParameter("oobCode") ?: incoming.getQueryParameter("oobCode")
        val apiKey = actionUri.getQueryParameter("apiKey") ?: incoming.getQueryParameter("apiKey")
        if (mode !in setOf("verifyEmail", "resetPassword") || code.isNullOrBlank()) return false

        val builder = Uri.parse("https://massage-to-you.github.io/Answer-site-/login.html").buildUpon()
            .appendQueryParameter("firebaseMode", mode)
            .appendQueryParameter("oobCode", code)
        if (!apiKey.isNullOrBlank()) builder.appendQueryParameter("apiKey", apiKey)
        lastMainUrl = builder.build().toString()
        restoreScrollY = 0
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isNotificationLaunchIntent(intent)) {
            pendingNotificationNavigation = true
            if (::mainWeb.isInitialized && homeReadySignalReceived) openNotificationHistory()
        }
        if (handleFirebaseActionLink(intent.data)) {
            if (::mainWeb.isInitialized) loadSite()
        }
    }

    private fun isNotificationLaunchIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        return intent.getBooleanExtra("open_notifications", false) ||
            intent.getStringExtra("open_notifications") == "true" ||
            intent.hasExtra("notificationId") ||
            intent.hasExtra("notification_id") ||
            intent.hasExtra("gcm.n.title") ||
            intent.hasExtra("google.message_id")
    }

    private fun openNotificationHistory() {
        if (!::mainWeb.isInitialized || !homeReadySignalReceived) {
            pendingNotificationNavigation = true
            return
        }
        pendingNotificationNavigation = false
        mainWeb.evaluateJavascript("(function(){var b=document.getElementById('nav-notifications');if(typeof handleMenuNav==='function'&&b){handleMenuNav('notifications',b);}else{location.hash='view-notifications';}})();", null)
    }

    private fun createNotificationChannel() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(
                "answer_site_notifications",
                "Answer Site notifications",
                android.app.NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifications from Answer Site"
                enableVibration(true)
            }
            val manager = getSystemService(android.app.NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4102)
        }
    }

    private fun refreshPushToken() {
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (task.isSuccessful) {
                val token = task.result ?: return@addOnCompleteListener
                getSharedPreferences("answer_site_push", MODE_PRIVATE).edit().putString("fcm_token", token).apply()
            }
        }
    }

    private fun loadSite() {
        if (!hasInternet()) {
            showLoading("No internet connection. Check your network and try again.", false)
            return
        }
        pageLoaded = false
        homeReadySignalReceived = false
        showLoading("Answer Site লোড হচ্ছে…", true)
        mainWeb.loadUrl(lastMainUrl.ifBlank { SITE_URL })
        // Safety timeout: even if WebView never sends onPageFinished (for example,
        // a stalled network request), stop showing an endless spinner and expose retry.
        mainWeb.postDelayed({
            if (!isFinishing && !isDestroyed && loadingPanel.visibility == View.VISIBLE) {
                if (pageLoaded && (lastMainUrl.contains("login.html", ignoreCase = true) || homeReadySignalReceived)) {
                    hideLoading()
                } else {
                    showLoading("Home is still preparing. Check your connection and try again.", false)
                }
            }
        }, 25000L)
    }

    private fun showLoading(message: String, loading: Boolean) {
        if (!::loadingPanel.isInitialized) return
        statusText.text = message
        progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        retryButton.visibility = if (loading) View.GONE else View.VISIBLE
        loadingPanel.visibility = View.VISIBLE
    }

    private fun hideLoading() {
        if (::loadingPanel.isInitialized) loadingPanel.visibility = View.GONE
    }

    private fun hasInternet(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Keep Answer Site pages inside the app. Send YouTube, Telegram and other
     * external web links to Android so the installed app/browser can handle them.
     */
    private fun openExternalLink(uri: Uri): Boolean {
        val scheme = (uri.scheme ?: "").lowercase()
        if (scheme == "about" || scheme == "javascript" || scheme == "data") return false
        if (scheme == "http" || scheme == "https") {
            if (uri.host.equals("massage-to-you.github.io", ignoreCase = true)) return false
        } else if (scheme != "tg") {
            return false
        }

        return try {
            val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (_: Exception) {
            // Telegram's HTTPS page can still open in a browser if its app is absent.
            if (scheme == "tg") {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                } catch (_: Exception) { false }
            } else false
        }
    }

    private fun isTrustedSite(url: String): Boolean = try {
        val uri = android.net.Uri.parse(url)
        uri.scheme == "https" && uri.host == "massage-to-you.github.io"
    } catch (_: Exception) { false }

    private fun saveState() {
        if (!::mainWeb.isInitialized) return
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_MAIN_URL, lastMainUrl)
            .putInt(KEY_SCROLL_Y, mainWeb.scrollY)
            .apply()
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onSaveInstanceState(outState: Bundle) {
        mainWeb.saveState(outState)
        saveState()
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        saveState()
        // Pause WebView timers while backgrounded without clearing login/session storage.
        if (::mainWeb.isInitialized) mainWeb.pauseTimers()
        if (::mainWeb.isInitialized) {
            mainWeb.onPause()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                mainWeb.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true)
            }
        }
        workUpViews.values.forEach {
            it.onPause()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                it.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true)
            }
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::mainWeb.isInitialized) mainWeb.resumeTimers()
        if (::mainWeb.isInitialized) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                mainWeb.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true)
            }
            mainWeb.onResume()
        }
        workUpViews.values.forEach {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                it.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true)
            }
            it.onResume()
        }
    }

    @Deprecated("Deprecated in Android API 33")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != FILE_CHOOSER_REQUEST_CODE) return
        val callback = uploadFileCallback ?: return
        uploadFileCallback = null
        val results = if (resultCode == RESULT_OK && data != null) {
            try {
                FileChooserParams.parseResult(resultCode, data)
            } catch (_: Exception) {
                val clip = data.clipData
                when {
                    clip != null -> Array(clip.itemCount) { index -> clip.getItemAt(index).uri }
                    data.data != null -> arrayOf(data.data!!)
                    else -> null
                }
            }
        } else null
        callback.onReceiveValue(results)
    }

    private fun handleBackNavigation() {
        if (!::mainWeb.isInitialized) {
            finish()
            return
        }

        // If a WorkUp window is expanded, let its own browser history go back first.
        val expandedBrowser = expandedWorkUpFrameId?.let { workUpViews[it] }
        if (expandedBrowser != null && expandedBrowser.canGoBack()) {
            expandedBrowser.goBack()
            return
        }

        if (mainWeb.canGoBack()) {
            mainWeb.goBack()
        } else {
            finish()
        }
    }

    @Deprecated("Deprecated in Android API 33")
    override fun onBackPressed() {
        handleBackNavigation()
    }

    override fun onDestroy() {
        workUpViews.values.forEach { it.stopLoading(); it.destroy() }
        workUpViews.clear()
        if (::mainWeb.isInitialized) {
            mainWeb.stopLoading()
            mainWeb.destroy()
        }
        super.onDestroy()
    }
}
