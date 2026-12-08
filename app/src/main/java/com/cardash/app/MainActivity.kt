package com.cardash.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.max

class MainActivity : Activity() {

    private lateinit var root: LinearLayout
    private lateinit var dash: WebView
    private lateinit var map: WebView
    private val ui = Handler(Looper.getMainLooper())
    private var lm: LocationManager? = null
    private var last: Location? = null
    private var ctrl: MediaController? = null
    private var lastKey = ""
    private var mapShown = true
    private var ready = false
    private var gap = 0
    private var mapOffline = false
    private val MAPS = "https://www.google.com/maps/"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideBars()
        val dp = resources.displayMetrics.density
        gap = (10 * dp).toInt()

        root = LinearLayout(this)
        root.layoutDirection = View.LAYOUT_DIRECTION_LTR
        root.setBackgroundColor(Color.parseColor("#0b0d10"))
        root.setPadding(gap, gap, gap, gap)

        map = WebView(this)
        dash = WebView(this)
        setupMap()
        setupDash()
        map.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, 22 * dp)
            }
        }
        map.clipToOutline = true

        root.addView(map)
        root.addView(dash)
        arrange()
        setContentView(root)

        askLocation()
        ui.post(poll)
        ui.postDelayed(mapRetry, 10000)
        try {
            (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).registerNetworkCallback(
                NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), netCb)
        } catch (e: Exception) { }
    }

    /** أفقي: الخريطة يسار والداشبورد يمين. عمودي: الخريطة فوق */
    private fun arrange() {
        val dm = resources.displayMetrics
        val landscape = dm.widthPixels >= dm.heightPixels
        root.orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val mp = if (landscape) LinearLayout.LayoutParams(0, -1, 1.05f) else LinearLayout.LayoutParams(-1, 0, 0.8f)
        if (landscape) mp.marginEnd = gap else mp.bottomMargin = gap
        map.layoutParams = mp
        dash.layoutParams = if (landscape) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(-1, 0, 1f)
        map.visibility = if (mapShown) View.VISIBLE else View.GONE
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        arrange()
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    // ---------- قوقل ماب ----------
    @SuppressLint("SetJavaScriptEnabled")
    private fun setupMap() {
        val s = map.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setGeolocationEnabled(true)
        map.setBackgroundColor(Color.parseColor("#1a2129"))
        map.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                callback?.invoke(origin, true, false)
            }
        }
        map.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url ?: return false
                if (u.scheme == "http" || u.scheme == "https") return false
                try {
                    val i = if (u.scheme == "intent") Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME)
                    else Intent(Intent.ACTION_VIEW, u)
                    startActivity(i)
                } catch (e: Exception) {
                }
                return true
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    mapOffline = true
                    view?.loadUrl("file:///android_asset/offline.html")
                }
            }
        }
        map.loadUrl(MAPS)
    }

    /** لما يرجع الإنترنت ترجع الخريطة لحالها */
    private val netCb = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            ui.postDelayed({ if (mapOffline) { mapOffline = false; map.loadUrl(MAPS) } }, 1500)
        }
    }

    private val mapRetry = object : Runnable {
        override fun run() {
            if (mapOffline) { mapOffline = false; map.loadUrl(MAPS) }
            ui.postDelayed(this, 15000)
        }
    }

    private fun openNavigation() {
        val pkg = "com.google.android.apps.maps"
        val i = packageManager.getLaunchIntentForPackage(pkg)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/"))
        try { startActivity(i) } catch (e: Exception) { }
    }

    // ---------- الداشبورد ----------
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun setupDash() {
        val s = dash.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        dash.setBackgroundColor(Color.parseColor("#0b0d10"))
        dash.addJavascriptInterface(Bridge(), "Android")
        dash.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                ready = true
                js("onMap($mapShown)")
                refreshMedia()
            }
        }
        dash.loadUrl("file:///android_asset/index.html")
    }

    private fun js(code: String) {
        if (!ready) return
        ui.post { dash.evaluateJavascript(code, null) }
    }

    inner class Bridge {
        @JavascriptInterface
        fun media(cmd: String) {
            ui.post {
                val t = ctrl?.transportControls ?: return@post
                when (cmd) {
                    "play" -> t.play()
                    "pause" -> t.pause()
                    "next" -> t.skipToNext()
                    "prev" -> t.skipToPrevious()
                }
                ui.postDelayed({ refreshMedia() }, 250)
            }
        }

        @JavascriptInterface
        fun seek(ms: Double) {
            ui.post { ctrl?.transportControls?.seekTo(ms.toLong()) }
        }

        @JavascriptInterface
        fun notifAccess() {
            ui.post {
                try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun toggleMap() {
            ui.post {
                mapShown = !mapShown
                arrange()
                js("onMap($mapShown)")
            }
        }

        @JavascriptInterface
        fun navigate() {
            ui.post { openNavigation() }
        }

        @JavascriptInterface
        fun openApp() {
            ui.post {
                val pkg = ctrl?.packageName ?: return@post
                val i = packageManager.getLaunchIntentForPackage(pkg) ?: return@post
                try { startActivity(i) } catch (e: Exception) { }
            }
        }
    }

    // ---------- السرعة من GPS (نفس مصدر قوقل ماب) ----------
    private fun askLocation() {
        if (Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
        } else startGps()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startGps()
            map.reload()
        } else js("onGpsState('denied')")
    }

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) { onLoc(location) }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) { js("onGpsState('off')") }
    }

    @SuppressLint("MissingPermission")
    private fun startGps() {
        val m = getSystemService(LOCATION_SERVICE) as LocationManager
        lm = m
        try {
            m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, gpsListener, Looper.getMainLooper())
        } catch (e: Exception) {
            js("onGpsState('none')")
        }
    }

    private fun onLoc(l: Location) {
        var kmh: Double = if (l.hasSpeed()) l.speed * 3.6 else -1.0
        val prev = last
        var meters = 0.0
        if (prev != null) {
            meters = prev.distanceTo(l).toDouble()
            val dt = (l.time - prev.time) / 1000.0
            if (kmh < 0 && dt > 0) kmh = meters / dt * 3.6
        }
        last = l
        if (kmh.isNaN() || kmh < 0) kmh = 0.0
        val brg = if (l.hasBearing()) l.bearing.toDouble() else -1.0
        val acc = if (l.hasAccuracy()) l.accuracy.toDouble() else 99.0
        js("onGps($kmh,$brg,$meters,$acc)")
    }

    // ---------- الموسيقى (بلوتوث / أنغامي / سبوتيفاي ...) ----------
    private val poll = object : Runnable {
        override fun run() {
            refreshMedia()
            ui.postDelayed(this, 1000)
        }
    }

    private fun hasNotifAccess(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(packageName)
    }

    private fun refreshMedia() {
        if (!ready) return
        if (!hasNotifAccess()) {
            ctrl = null
            js("onNotif(false)")
            return
        }
        val msm = getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
        val list: List<MediaController> = try {
            msm.getActiveSessions(ComponentName(this, MediaListener::class.java))
        } catch (e: Exception) {
            emptyList()
        }
        val prevPkg = ctrl?.packageName
        val c = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: list.firstOrNull { it.packageName == prevPkg }
            ?: list.firstOrNull()
        ctrl = c
        if (c == null) {
            lastKey = ""
            js("onMedia(null)")
            return
        }
        val m = c.metadata
        val st = c.playbackState
        val title = m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        val dur = m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val playing = st?.state == PlaybackState.STATE_PLAYING
        var pos = st?.position ?: 0L
        if (playing && st != null && st.lastPositionUpdateTime > 0) {
            pos += ((SystemClock.elapsedRealtime() - st.lastPositionUpdateTime) * st.playbackSpeed).toLong()
        }
        val appName = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(c.packageName, 0)).toString()
        } catch (e: Exception) {
            c.packageName
        }
        val bmp: Bitmap? = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        val o = JSONObject()
            .put("title", title).put("artist", artist).put("app", appName)
            .put("dur", dur).put("pos", max(0L, pos)).put("playing", playing)
        val key = c.packageName + "|" + title + "|" + artist + "|" + (bmp != null)
        if (key != lastKey) {
            lastKey = key
            o.put("art", if (bmp != null) toDataUrl(bmp) else "")
        }
        js("onMedia($o)")
    }

    private fun toDataUrl(b: Bitmap): String {
        return try {
            val w = 300
            val h = max(1, w * b.height / max(1, b.width))
            val sc = Bitmap.createScaledBitmap(b, w, h, true)
            val out = ByteArrayOutputStream()
            sc.compress(Bitmap.CompressFormat.JPEG, 85, out)
            "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (e: Exception) {
            ""
        }
    }

    override fun onResume() {
        super.onResume()
        hideBars()
        refreshMedia()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // نخلي زر الرجوع يرجع داخل الخريطة بدل ما يقفل التطبيق
        if (mapShown && map.canGoBack()) map.goBack() else moveTaskToBack(true)
    }

    override fun onDestroy() {
        ui.removeCallbacks(poll)
        ui.removeCallbacks(mapRetry)
        try { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(netCb) } catch (e: Exception) { }
        try { lm?.removeUpdates(gpsListener) } catch (e: Exception) { }
        map.destroy()
        dash.destroy()
        super.onDestroy()
    }
}
