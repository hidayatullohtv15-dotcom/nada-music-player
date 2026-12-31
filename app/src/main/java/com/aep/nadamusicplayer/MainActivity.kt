package com.aep.nadamusicplayer

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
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
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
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

    private var currentBaseUrl: String? = null
    private var hasPageError = false
    private var lastBackPress = 0L

    private val gistRawUrl =
        "https://gist.githubusercontent.com/hidayatullohtv15-dotcom/07ab4b412be8e3f18363d567a227ae89/raw/server.json"
    private val fallbackUrl =
        "https://embassy-flooring-institutions-elvis.trycloudflare.com"
    private val tunnelPattern =
        Pattern.compile("https://[a-zA-Z0-9.-]+\\.trycloudflare\\.com")

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.parseColor("#121316")
        window.navigationBarColor = Color.parseColor("#121316")
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false

        buildUi()
        configureWebView()
        requestNotificationPermissionIfNeeded()

        MediaControlService.onMediaAction = { action, seekMs ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    val js = when (action) {
                        "play" -> "window.__nadaAction && window.__nadaAction('play', 0);"
                        "pause" -> "window.__nadaAction && window.__nadaAction('pause', 0);"
                        "next" -> "window.__nadaAction && window.__nadaAction('next', 0);"
                        "prev" -> "window.__nadaAction && window.__nadaAction('prev', 0);"
                        "seek" -> "window.__nadaAction && window.__nadaAction('seek', $seekMs);"
                        else -> ""
                    }
                    if (js.isNotEmpty()) {
                        webView.evaluateJavascript(js, null)
                    }
                }
            }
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

    override fun onResume() {
        super.onResume()
        try {
            webView.onResume()
            webView.resumeTimers()
        } catch (_: Exception) {
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }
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

    inner class NadaMediaBridge {
        @JavascriptInterface
        fun update(
            title: String?,
            artist: String?,
            artworkUrl: String?,
            isPlaying: Boolean,
            keepAlive: Boolean,
            positionMs: Long,
            durationMs: Long,
            playbackRate: Double
        ) {
            val t = title?.trim().orEmpty().ifEmpty { "Nada Music Player" }
            val a = artist?.trim().orEmpty().ifEmpty { "NADA Ruang Dengar" }
            val rawArt = artworkUrl?.trim().orEmpty()
            val resolvedArt = when {
                rawArt.startsWith("http://") || rawArt.startsWith("https://") -> rawArt
                rawArt.startsWith("/") && !currentBaseUrl.isNullOrBlank() ->
                    "${currentBaseUrl!!.trimEnd('/')}$rawArt"
                else -> ""
            }
            val rate = if (playbackRate > 0.0 && playbackRate.isFinite()) playbackRate.toFloat() else 1f
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!isPlaying && !keepAlive && !MediaControlService.isRunning) return@runOnUiThread
                MediaControlService.sendUpdate(
                    context = this@MainActivity,
                    title = t,
                    artist = a,
                    artworkUrl = resolvedArt,
                    isPlaying = isPlaying,
                    keepAlive = keepAlive,
                    positionMs = positionMs.coerceAtLeast(0L),
                    durationMs = durationMs.coerceAtLeast(0L),
                    playbackRate = rate
                )
            }
        }
    }

    private fun injectMediaBridge(view: WebView?) {
        val js = """
            (function() {
              if (window.__nadaBridgeInstalled) return;
              if (!window.NadaNative) return;
              window.__nadaBridgeInstalled = true;

              var handlers = {};
              var lastTitle = "";
              var lastArtist = "";
              var lastArt = "";
              var lastPosPush = 0;
              var transitioningUntil = 0;
              var lastWasPlaying = false;

              if (!("mediaSession" in navigator)) {
                try {
                  window.MediaMetadata = window.MediaMetadata || function(o) {
                    this.title = (o && o.title) || "";
                    this.artist = (o && o.artist) || "";
                    this.album = (o && o.album) || "";
                    this.artwork = (o && o.artwork) || [];
                  };
                  Object.defineProperty(navigator, "mediaSession", {
                    configurable: true,
                    value: {
                      metadata: null,
                      playbackState: "none",
                      setActionHandler: function(action, fn) {
                        if (typeof fn === "function") handlers[action] = fn;
                        else delete handlers[action];
                      },
                      setPositionState: function() {}
                    }
                  });
                } catch (e) {}
              } else {
                try {
                  var ms = navigator.mediaSession;
                  if (ms && typeof ms.setActionHandler === "function" && !ms.__nadaHooked) {
                    ms.__nadaHooked = true;
                    var origSet = ms.setActionHandler.bind(ms);
                    ms.setActionHandler = function(action, fn) {
                      if (typeof fn === "function") handlers[action] = fn;
                      else delete handlers[action];
                      try { return origSet(action, fn); } catch (e) {}
                    };
                  }
                } catch (e) {}
              }

              function pickMeta() {
                var title = "", artist = "", art = "";
                try {
                  var md = ("mediaSession" in navigator && navigator.mediaSession) ? navigator.mediaSession.metadata : null;
                  if (md) {
                    title = md.title || "";
                    artist = md.artist || "";
                    if (md.artwork && md.artwork.length > 0 && md.artwork[0] && md.artwork[0].src) {
                      art = md.artwork[0].src;
                    }
                  }
                } catch (e) {}
                if (!title) {
                  try {
                    var tEl = document.querySelector("#miniTitle, #npTitle, #deskTitle, .mini-title");
                    if (tEl && tEl.textContent) title = tEl.textContent.trim();
                  } catch (e) {}
                }
                if (!artist) {
                  try {
                    var aEl = document.querySelector("#miniArtist, #npArtist, #deskArtist, .mini-artist");
                    if (aEl && aEl.textContent) artist = aEl.textContent.trim();
                  } catch (e) {}
                }
                if (title && title !== "Belum ada lagu diputar") {
                  lastTitle = title;
                  lastArtist = artist || "NADA Ruang Dengar";
                  if (art) lastArt = art;
                }
              }

              function pushState(force, keepAlive) {
                var a = document.getElementById("audio");
                if (!a) return;
                var now = Date.now();
                if (!force && (now - lastPosPush) < 900) return;
                pickMeta();
                if (!lastTitle) return;
                var playing = !a.paused && !a.ended;
                var keep = !!keepAlive || (!playing && (a.ended || now < transitioningUntil));
                var hasSrc = !!(a.currentSrc || a.getAttribute("src"));
                if (!hasSrc && !playing && !keep) return;
                var posMs = (isFinite(a.currentTime) && a.currentTime > 0) ? Math.floor(a.currentTime * 1000) : 0;
                var durMs = (isFinite(a.duration) && a.duration > 0) ? Math.floor(a.duration * 1000) : 0;
                var rate = (isFinite(a.playbackRate) && a.playbackRate > 0) ? a.playbackRate : 1;
                lastPosPush = now;
                try {
                  window.NadaNative.update(lastTitle, lastArtist, lastArt, playing, keep, posMs, durMs, rate);
                } catch (e) {}
              }

              window.__nadaAction = function(action, seekMs) {
                var a = document.getElementById("audio");
                try {
                  if (action === "play") {
                    lastWasPlaying = true;
                    transitioningUntil = Date.now() + 20000;
                    if (handlers.play) handlers.play();
                    else if (a) a.play();
                    setTimeout(function() { pushState(true, true); }, 150);
                  } else if (action === "pause") {
                    lastWasPlaying = false;
                    transitioningUntil = 0;
                    if (handlers.pause) handlers.pause();
                    else if (a) a.pause();
                    setTimeout(function() { pushState(true, false); }, 100);
                  } else if (action === "next") {
                    transitioningUntil = Date.now() + 20000;
                    pushState(true, true);
                    if (handlers.nexttrack) handlers.nexttrack();
                    else if (typeof playNext === "function") playNext(false);
                    setTimeout(function() { pushState(true, true); }, 400);
                  } else if (action === "prev") {
                    transitioningUntil = Date.now() + 20000;
                    pushState(true, true);
                    if (handlers.previoustrack) handlers.previoustrack();
                    else if (typeof playPrev === "function") playPrev();
                    setTimeout(function() { pushState(true, true); }, 400);
                  } else if (action === "seek") {
                    var sec = Math.max(0, (seekMs || 0) / 1000);
                    if (handlers.seekto) handlers.seekto({ seekTime: sec });
                    else if (a && isFinite(a.duration) && a.duration > 0) {
                      a.currentTime = Math.min(a.duration, sec);
                    }
                    setTimeout(function() { pushState(true, lastWasPlaying); }, 120);
                  }
                } catch (e) {}
              };

              function bindAudio() {
                var a = document.getElementById("audio");
                if (!a) return false;
                if (!a.__nadaEvtBound) {
                  a.__nadaEvtBound = true;
                  a.addEventListener("ended", function() {
                    transitioningUntil = Date.now() + 20000;
                    pushState(true, true);
                  });
                  a.addEventListener("loadstart", function() {
                    var keep = Date.now() < transitioningUntil || lastWasPlaying;
                    if (keep) transitioningUntil = Math.max(transitioningUntil, Date.now() + 20000);
                    pushState(true, keep);
                  });
                  ["waiting", "stalled"].forEach(function(ev) {
                    a.addEventListener(ev, function() {
                      if (Date.now() < transitioningUntil || lastWasPlaying) pushState(true, true);
                    });
                  });
                  ["loadedmetadata", "seeked", "ratechange"].forEach(function(ev) {
                    a.addEventListener(ev, function() {
                      pushState(true, Date.now() < transitioningUntil);
                    });
                  });
                  a.addEventListener("play", function() {
                    lastWasPlaying = true;
                    transitioningUntil = Math.max(transitioningUntil, Date.now() + 20000);
                    pushState(true, true);
                  });
                  a.addEventListener("playing", function() {
                    lastWasPlaying = true;
                    transitioningUntil = 0;
                    pushState(true, false);
                    setTimeout(function() { pushState(true, false); }, 250);
                  });
                  a.addEventListener("pause", function() {
                    var keep = a.ended || Date.now() < transitioningUntil;
                    if (!keep) lastWasPlaying = false;
                    pushState(true, keep);
                  });
                  a.addEventListener("error", function() {
                    var keep = Date.now() < transitioningUntil || lastWasPlaying;
                    pushState(true, keep);
                  });
                  a.addEventListener("timeupdate", function() { pushState(false, false); });
                }
                return true;
              }

              if (!bindAudio()) {
                var tries = 0;
                var iv = setInterval(function() {
                  tries++;
                  if (bindAudio() || tries > 30) clearInterval(iv);
                }, 500);
              }

              setInterval(function() {
                var a = document.getElementById("audio");
                if (a && !a.paused && !a.ended) {
                  var oldT = lastTitle, oldA = lastArt;
                  pickMeta();
                  if (lastTitle !== oldT || lastArt !== oldA) pushState(true, false);
                }
              }, 1500);
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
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
            userAgentString = "${userAgentString ?: ""} NadaMusicPlayer/1.1.1"
        }

        webView.addJavascriptInterface(NadaMediaBridge(), "NadaNative")
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                return handleUri(uri)
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                injectMediaBridge(view)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                injectMediaBridge(view)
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
        MediaControlService.onMediaAction = null
        if (isFinishing) {
            MediaControlService.stop(this)
        }
        try {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
