package com.aep.nadamusicplayer

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.regex.Pattern

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var splashOverlay: LinearLayout
    private lateinit var splashStatus: TextView
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorText: TextView

    private var wakeLock: PowerManager.WakeLock? = null
    private var currentBaseUrl: String? = null
    private var hasPageError = false
    private var lastBackPress = 0L

    private val gistRawUrl =
        "https://gist.githubusercontent.com/hidayatullohtv15-dotcom/07ab4b412be8e3f18363d567a227ae89/raw/server.json"
    private val fallbackUrl =
        "https://embassy-flooring-institutions-elvis.trycloudflare.com"
    private val tunnelPattern =
        Pattern.compile("https://[a-zA-Z0-9.-]+\\.trycloudflare\\.com")

    @SuppressLint("SetJavaScriptEnabled", "WakelockTimeout")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.parseColor("#121316")
        window.navigationBarColor = Color.parseColor("#121316")
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false

        buildUi()
        configureWebView()

        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "NadaMusicPlayer::PlaybackWakeLock"
            )?.apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        } catch (_: Exception) {
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.visibility == View.VISIBLE && webView.canGoBack()) {
                    webView.goBack()
                } else {
                    val now = System.currentTimeMillis()
                    if (now - lastBackPress < 2000L) {
                        finish()
                    } else {
                        lastBackPress = now
                        Toast.makeText(
                            this@MainActivity,
                            "Tekan sekali lagi untuk keluar",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        })

        connectToServer()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#121316"))
        }

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#121316"))
            visibility = View.INVISIBLE
        }
        root.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        splashOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#121316"))
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        splashOverlay.addView(logo, LinearLayout.LayoutParams(dp(112), dp(112)))

        val title = TextView(this).apply {
            text = "Nada Music Player"
            setTextColor(Color.parseColor("#E8C882"))
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(6))
        }
        splashOverlay.addView(title)

        splashStatus = TextView(this).apply {
            text = "Menghubungkan ke server VPS..."
            setTextColor(Color.parseColor("#A8ADB8"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(22))
        }
        splashOverlay.addView(splashStatus)

        val spinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor("#D8B46A"))
        }
        splashOverlay.addView(spinner, LinearLayout.LayoutParams(dp(34), dp(34)))

        val credit = TextView(this).apply {
            text = "CreatedBy : Aep hidayatulloh"
            setTextColor(Color.parseColor("#6E7380"))
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, dp(36), 0, 0)
        }
        splashOverlay.addView(credit)

        root.addView(
            splashOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        errorOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#121316"))
            setPadding(dp(28), dp(28), dp(28), dp(28))
            visibility = View.GONE
        }
        val errTitle = TextView(this).apply {
            text = "Tidak dapat terhubung"
            setTextColor(Color.parseColor("#E8C882"))
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        errorOverlay.addView(errTitle)

        errorText = TextView(this).apply {
            text = "Pastikan internet aktif dan layanan Nada Music di VPS sedang menyala."
            setTextColor(Color.parseColor("#A8ADB8"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(22))
        }
        errorOverlay.addView(errorText)

        val retryBtn = Button(this).apply {
            text = "Coba Lagi"
            setTextColor(Color.parseColor("#121316"))
            setBackgroundColor(Color.parseColor("#D8B46A"))
            isAllCaps = false
            setPadding(dp(26), dp(10), dp(26), dp(10))
            setOnClickListener { connectToServer() }
        }
        errorOverlay.addView(retryBtn)

        root.addView(
            errorOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(root)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportMultipleWindows(false)
            userAgentString = "${userAgentString ?: ""} NadaMusicPlayer/1.0"
        }

        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                return handleUri(uri)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (!hasPageError && !isFinishing && !isDestroyed) {
                    splashOverlay.visibility = View.GONE
                    errorOverlay.visibility = View.GONE
                    webView.visibility = View.VISIBLE
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true && !isFinishing && !isDestroyed) {
                    hasPageError = true
                    splashOverlay.visibility = View.GONE
                    webView.visibility = View.INVISIBLE
                    errorOverlay.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun handleUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme == "http" || scheme == "https") {
            val host = uri.host?.lowercase() ?: return false
            val activeHost = currentBaseUrl?.let { Uri.parse(it).host?.lowercase() }
            if (host == activeHost || host.endsWith(".trycloudflare.com")) {
                return false
            }
        }
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private fun connectToServer() {
        hasPageError = false
        errorOverlay.visibility = View.GONE
        splashOverlay.visibility = View.VISIBLE
        splashStatus.text = "Mencari URL server aktif..."

        Thread {
            val url = resolveServerUrl()
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    currentBaseUrl = url
                    splashStatus.text = "Memuat Nada Music..."
                    webView.loadUrl(url)
                }
            }
        }.start()
    }

    private fun resolveServerUrl(): String {
        val prefs = getSharedPreferences("nada_prefs", Context.MODE_PRIVATE)
        try {
            val conn = (URL("$gistRawUrl?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                instanceFollowRedirects = true
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                val parsed = extractUrl(body)
                if (parsed != null) {
                    prefs.edit().putString("last_url", parsed).apply()
                    return parsed
                }
            }
            conn.disconnect()
        } catch (_: Exception) {
        }
        return prefs.getString("last_url", null)?.takeIf { it.startsWith("https://") }
            ?: fallbackUrl
    }

    private fun extractUrl(body: String): String? {
        try {
            val json = JSONObject(body)
            for (key in listOf("url", "server", "tunnel_url", "tunnelUrl", "api_url", "base_url", "endpoint")) {
                val v = json.optString(key, "").trim().trimEnd('/')
                if (v.startsWith("https://")) return v
            }
        } catch (_: Exception) {
        }
        val m = tunnelPattern.matcher(body)
        if (m.find()) {
            return m.group()?.trimEnd('/')
        }
        return null
    }

    override fun onDestroy() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        try {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
