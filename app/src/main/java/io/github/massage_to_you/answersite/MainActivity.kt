package io.github.massage_to_you.answersite

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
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
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView

/** Native Android shell for the existing Answer Site website. */
class MainActivity : Activity() {
    companion object {
        private const val SITE_URL = "https://massage-to-you.github.io/Answer-site-/login.html"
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
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        lastMainUrl = prefs.getString(KEY_MAIN_URL, SITE_URL) ?: SITE_URL
        restoreScrollY = prefs.getInt(KEY_SCROLL_Y, 0)

        root = FrameLayout(this).apply { setBackgroundColor(BG) }
        mainWeb = WebView(this).apply {
            setBackgroundColor(BG)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // Slightly enlarge website text for comfortable mobile reading.
            settings.textZoom = 115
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
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    uploadFileCallback?.onReceiveValue(null)
                    uploadFileCallback = filePathCallback
                    val chooserIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = fileChooserParams?.acceptTypes
                            ?.firstOrNull { it.isNotBlank() && it != "*/*" }
                            ?: "image/*"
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
                    if (newProgress >= 100 && pageLoaded) hideLoading()
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return false
                }

                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    if (isTrustedSite(url)) lastMainUrl = url
                    pageLoaded = false
                    showLoading("Answer Site লোড হচ্ছে…", true)
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (isTrustedSite(url)) {
                        lastMainUrl = url
                        pageLoaded = true
                        if (restoreScrollY > 0) {
                            view.post { view.scrollTo(0, restoreScrollY); restoreScrollY = 0 }
                        }
                        saveState()
                        hideLoading()
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    super.onReceivedError(view, request, error)
                    if (request.isForMainFrame) {
                        showLoading("পেজ লোড করা যাচ্ছে না। ইন্টারনেট সংযোগ পরীক্ষা করে আবার চেষ্টা করুন।", false)
                    }
                }
            }
        }
        root.addView(mainWeb, FrameLayout.LayoutParams(-1, -1))
        createLoadingPanel()
        setContentView(root)

        if (savedInstanceState != null) {
            val restored = mainWeb.restoreState(savedInstanceState)
            if (restored == null) loadSite()
        } else {
            loadSite()
        }
    }


    private fun createLoadingPanel() {
        loadingPanel = FrameLayout(this).apply {
            setBackgroundColor(BG)
            visibility = View.VISIBLE
        }
        val content = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(24), dp(32), dp(24))
        }
        val logo = TextView(this).apply {
            text = "A"
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(BLUE, NEON)).apply { cornerRadius = dp(22).toFloat() }
        }
        content.addView(logo, android.widget.LinearLayout.LayoutParams(dp(76), dp(76)).apply { bottomMargin = dp(18) })
        val heading = TextView(this).apply {
            text = "Answer Site"
            textSize = 23f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        content.addView(heading)
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 5
        }
        content.addView(progressBar, android.widget.LinearLayout.LayoutParams(dp(190), dp(4)).apply {
            topMargin = dp(24); bottomMargin = dp(16)
        })
        statusText = TextView(this).apply {
            text = "Answer Site লোড হচ্ছে…"
            textSize = 14f
            setTextColor(0xFFCBD5E1.toInt())
            gravity = Gravity.CENTER
        }
        content.addView(statusText)
        retryButton = TextView(this).apply {
            text = "আবার চেষ্টা করুন"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(12), dp(22), dp(12))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(BLUE, NEON)).apply { cornerRadius = dp(24).toFloat() }
            visibility = View.GONE
            setOnClickListener { loadSite() }
        }
        content.addView(retryButton, android.widget.LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20) })
        loadingPanel.addView(content, FrameLayout.LayoutParams(-1, -1))
        root.addView(loadingPanel, FrameLayout.LayoutParams(-1, -1))
    }

    private fun loadSite() {
        if (!hasInternet()) {
            showLoading("ইন্টারনেট সংযোগ পাওয়া যাচ্ছে না। সংযোগ চালু করে আবার চেষ্টা করুন।", false)
            return
        }
        pageLoaded = false
        showLoading("Answer Site লোড হচ্ছে…", true)
        mainWeb.loadUrl(lastMainUrl.ifBlank { SITE_URL })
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
        if (::mainWeb.isInitialized) mainWeb.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::mainWeb.isInitialized) mainWeb.onResume()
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

    @Deprecated("Deprecated in Android API 33")
    override fun onBackPressed() {
        if (::mainWeb.isInitialized && mainWeb.canGoBack()) mainWeb.goBack()
        else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::mainWeb.isInitialized) {
            mainWeb.stopLoading()
            mainWeb.destroy()
        }
        super.onDestroy()
    }
}
