package id.depotbulaura.customer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var progressBar: ProgressBar
    private var pendingGeoOrigin: String? = null
    private var pendingGeoCallback: GeolocationPermissions.Callback? = null
    private val appUrl = "https://depotbulaura.pages.dev/"
    private var hasLoadError = false

    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            pendingGeoCallback?.invoke(pendingGeoOrigin, granted, false)
            pendingGeoOrigin = null
            pendingGeoCallback = null
        }

    inner class DepotCustomerBridge {
        @JavascriptInterface
        fun isNativeCustomerApp(): Boolean = true
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)

        swipeRefresh = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(ContextCompat.getColor(this@MainActivity, R.color.dbl_green))
            setOnRefreshListener {
                hasLoadError = false
                if (webView.url.isNullOrBlank() || webView.url?.startsWith("data:") == true) {
                    webView.loadUrl(appUrl)
                } else {
                    webView.reload()
                }
            }
        }

        webView = WebView(this)
        swipeRefresh.addView(
            webView,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            visibility = View.GONE
            progressTintList = ContextCompat.getColorStateList(this@MainActivity, R.color.dbl_gold)
        }
        val pbParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 8, Gravity.TOP)

        root.addView(swipeRefresh)
        root.addView(progressBar, pbParams)
        setContentView(root)

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setGeolocationEnabled(true)
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            textZoom = 100
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            userAgentString = userAgentString.replace("; wv", "")
        }

        webView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            swipeRefresh.isEnabled = scrollY == 0
        }

        webView.addJavascriptInterface(DepotCustomerBridge(), "DepotCustomerBridge")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress in 1..99) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                } else {
                    progressBar.visibility = View.GONE
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                val hasFine = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                val hasCoarse = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
                if (hasFine || hasCoarse) {
                    callback?.invoke(origin, true, false)
                } else {
                    pendingGeoOrigin = origin
                    pendingGeoCallback = callback
                    locationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                if (isExternalAppUrl(url)) {
                    openExternalIntent(url)
                    return true
                }
                if (url.startsWith("https://depotbulaura.pages.dev")) {
                    hasLoadError = false
                }
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (url != null && url.startsWith("https://depotbulaura.pages.dev")) {
                    hasLoadError = false
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                swipeRefresh.isRefreshing = false
                progressBar.visibility = View.GONE
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true && !hasLoadError) {
                    val code = error?.errorCode ?: WebViewClient.ERROR_UNKNOWN
                    val isFatal = !isNetworkAvailable() ||
                        code == WebViewClient.ERROR_HOST_LOOKUP ||
                        code == WebViewClient.ERROR_CONNECT ||
                        code == WebViewClient.ERROR_TIMEOUT
                    if (isFatal) {
                        hasLoadError = true
                        swipeRefresh.isRefreshing = false
                        showOfflineFallback()
                    }
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack() && webView.url?.startsWith("data:") != true) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        webView.loadUrl(appUrl)
    }

    private fun isExternalAppUrl(url: String): Boolean {
        return url.startsWith("https://wa.me/") ||
            url.startsWith("https://api.whatsapp.com/") ||
            url.startsWith("whatsapp://") ||
            url.startsWith("tel:") ||
            url.startsWith("mailto:") ||
            url.startsWith("intent://") ||
            url.startsWith("https://maps.") ||
            url.startsWith("https://www.google.com/maps") ||
            url.startsWith("https://goo.gl/maps") ||
            url.startsWith("https://instagram.com/") ||
            url.startsWith("https://www.instagram.com/")
    }

    private fun openExternalIntent(url: String) {
        try {
            if (url.startsWith("intent://")) {
                startActivity(Intent.parseUri(url, Intent.URI_INTENT_SCHEME))
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Aplikasi tujuan tidak ditemukan di HP ini.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showOfflineFallback() {
        val html = """
            <!doctype html><html lang="id"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>
              body{font-family:sans-serif;background:#FAF8F5;color:#1F2937;display:flex;align-items:center;justify-content:center;min-height:100vh;margin:0;padding:24px;text-align:center;}
              .card{background:#fff;border:1px solid #E5E7EB;border-radius:20px;padding:28px 22px;max-width:340px;box-shadow:0 8px 24px rgba(0,0,0,0.06);}
              h2{margin:0 0 8px;color:#315134;font-size:20px;}
              p{margin:0 0 20px;color:#6B7280;font-size:14px;line-height:1.5;}
              a{display:inline-block;background:#315134;color:#fff;text-decoration:none;font-weight:700;padding:12px 22px;border-radius:999px;font-size:14px;}
            </style></head><body><div class="card">
              <h2>Koneksi Terputus</h2>
              <p>Menu Depot Bu Laura belum bisa dimuat. Periksa internet HP kamu lalu coba lagi ya.</p>
              <a href="$appUrl">Coba Lagi</a>
            </div></body></html>
        """.trimIndent()
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    private fun isNetworkAvailable(): Boolean {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        if (hasLoadError && isNetworkAvailable()) {
            hasLoadError = false
            webView.loadUrl(appUrl)
        }
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }
}
