package id.jammasjid.tv

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.WebViewAssetLoader
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity(), ApiServer.Events {

    private lateinit var store: Store
    private lateinit var templates: TemplateManager
    private lateinit var scheduler: Scheduler
    private var server: ApiServer? = null
    private var p2p: P2pHost? = null

    private lateinit var root: FrameLayout
    private lateinit var overlay: View
    private lateinit var qrView: ImageView
    private lateinit var infoView: TextView
    private var web: WebView? = null
    private var loader: WebViewAssetLoader? = null

    private val handler = Handler(Looper.getMainLooper())
    private var tone: ToneGenerator? = null
    private var lastMode = "normal"
    private var p2pStatus = "Menyiapkan..."

    @Volatile private var templateReady = false
    private var loadingTemplateId = ""

    companion object {
        private const val TAG = "JamMasjidTV"
        private const val HOST = "appassets.androidplatform.net"
        private const val REQ_PERM = 11
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)
        root = findViewById(R.id.root)
        overlay = findViewById(R.id.overlay)
        qrView = findViewById(R.id.qr)
        infoView = findViewById(R.id.info)

        store = Store(this)
        templates = TemplateManager(this, store)
        templates.ensureDefault()
        scheduler = Scheduler(store)

        createWebView()
        loadTemplate()

        server = ApiServer(ApiServer.PORT, store, templates, scheduler, this).also {
            try { it.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false) } catch (e: Exception) {
                Log.e(TAG, "server gagal", e)
                Toast.makeText(this, "Server gagal berjalan: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }

        p2p = P2pHost(this, store) { msg -> runOnUiThread { p2pStatus = msg; updateOverlay() } }
        if (hasP2pPermission()) p2p?.start() else requestP2pPermission()

        try { tone = ToneGenerator(AudioManager.STREAM_MUSIC, 100) } catch (_: Exception) {}

        overlay.visibility = if (store.settings.optBoolean("paired", false)) View.GONE else View.VISIBLE
        updateOverlay()
        handler.post(tick)
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        server?.stop()
        p2p?.stop()
        tone?.release()
        web?.destroy()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
    }

    // ------------------------------------------------------------------ izin Wi-Fi Direct

    private fun p2pPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.NEARBY_WIFI_DEVICES else Manifest.permission.ACCESS_FINE_LOCATION

    private fun hasP2pPermission() = checkSelfPermission(p2pPermission()) == PackageManager.PERMISSION_GRANTED

    private fun requestP2pPermission() = requestPermissions(arrayOf(p2pPermission()), REQ_PERM)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERM) {
            if (hasP2pPermission()) p2p?.start()
            else { p2pStatus = "Izin ditolak: Wi-Fi Direct tidak aktif. Mode Wi-Fi yang sama (LAN) tetap bisa dipakai."; updateOverlay() }
        }
    }

    // ------------------------------------------------------------------ WebView & template

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView() {
        web?.let { root.removeView(it); it.destroy() }
        val w = WebView(this)
        w.setBackgroundColor(Color.BLACK)
        w.isFocusable = false
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        w.addJavascriptInterface(Bridge(), "JamMasjidNative")
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val res = loader?.shouldInterceptRequest(request.url)
                if (res != null) return res
                // Template tidak boleh mengakses internet / alamat lain
                return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.host != HOST

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Log.w(TAG, "WebView crash, dibuat ulang")
                handler.post { createWebView(); loadTemplate() }
                return true
            }
        }
        root.addView(w, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        web = w
    }

    private fun loadTemplate(forceDefault: Boolean = false) {
        val id = if (forceDefault) TemplateManager.DEFAULT_ID else templates.activeId()
        loadingTemplateId = id
        templateReady = false
        loader = WebViewAssetLoader.Builder()
            .setDomain(HOST)
            .addPathHandler("/template/", WebViewAssetLoader.InternalStoragePathHandler(this, templates.dirOf(id)))
            .addPathHandler("/media/", WebViewAssetLoader.InternalStoragePathHandler(this, store.mediaDir))
            .addPathHandler("/logo/", WebViewAssetLoader.InternalStoragePathHandler(this, store.logoDir))
            .build()
        web?.loadUrl("https://$HOST/template/index.html?t=${System.currentTimeMillis()}")
        // Pengaman: jika template tidak memanggil JamMasjidNative.ready() dalam 20 detik, kembali ke bawaan.
        handler.postDelayed({
            if (!templateReady && loadingTemplateId == id && id != TemplateManager.DEFAULT_ID) {
                Toast.makeText(this, "Template '$id' gagal dimuat, kembali ke template bawaan", Toast.LENGTH_LONG).show()
                loadTemplate(forceDefault = true)
            }
        }, 20_000)
    }

    inner class Bridge {
        @JavascriptInterface fun getState(): String = scheduler.buildState().toString()
        @JavascriptInterface fun ready() { templateReady = true }
        @JavascriptInterface fun log(msg: String) { Log.d(TAG, "template: $msg") }
    }

    // ------------------------------------------------------------------ detak 1 detik

    private val tick = object : Runnable {
        override fun run() {
            pushState()
            val delay = 1000L - (System.currentTimeMillis() % 1000L) + 5
            handler.postDelayed(this, delay)
        }
    }

    private fun pushState() {
        val state = try { scheduler.buildState() } catch (e: Exception) { Log.e(TAG, "state", e); return }
        web?.evaluateJavascript("window.jmUpdate && window.jmUpdate($state);", null)
        val mode = state.optJSONObject("phase")?.optString("mode") ?: "normal"
        if (mode != lastMode) {
            if (store.settings.optBoolean("beep", true) && (mode == "adzan" || (mode == "sholat" && lastMode == "iqamah"))) beep()
            lastMode = mode
        }
    }

    private fun beep() {
        val t = tone ?: return
        for (i in 0 until 3) handler.postDelayed({ try { t.startTone(ToneGenerator.TONE_PROP_BEEP2, 500) } catch (_: Exception) {} }, i * 900L)
    }

    // ------------------------------------------------------------------ overlay QR pairing

    private fun updateOverlay() {
        val lan = lanAddress()
        val payload = JSONObject().apply {
            put("t", "jm1")
            put("name", store.settings.optString("masjidName"))
            put("ssid", store.settings.optString("p2pSsid"))
            put("pass", store.settings.optString("p2pPass"))
            put("host", "192.168.49.1")
            put("lan", lan ?: "")
            put("port", ApiServer.PORT)
            put("token", store.settings.optString("token"))
        }.toString()
        qrView.setImageBitmap(qrBitmap(payload, 720))
        infoView.text = buildString {
            append("Status Wi-Fi Direct: ").append(p2pStatus).append('\n')
            append("Nama jaringan: ").append(store.settings.optString("p2pSsid")).append('\n')
            if (lan != null) append("Alamat di Wi-Fi lokal: ").append(lan).append(':').append(ApiServer.PORT).append('\n')
            append("Template aktif: ").append(templates.activeId())
        }
    }

    private fun qrBitmap(text: String, size: Int): Bitmap {
        val hints = mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8")
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val px = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) px[y * size + x] = if (m[x, y]) Color.BLACK else Color.WHITE
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun lanAddress(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .map { it.hostAddress ?: "" }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("192.168.49.") }
    } catch (e: Exception) { null }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (overlay.visibility == View.VISIBLE) overlay.visibility = View.GONE
                else { updateOverlay(); overlay.visibility = View.VISIBLE }
                return true
            }
            KeyEvent.KEYCODE_BACK -> {
                if (overlay.visibility == View.VISIBLE) { overlay.visibility = View.GONE; return true }
                return true // mode kiosk: tombol Back diabaikan. Keluar lewat tombol Home.
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ------------------------------------------------------------------ event dari server (thread lain)

    override fun onDataChanged() { runOnUiThread { pushState() } }

    override fun onTemplateChanged() { runOnUiThread { loadTemplate(); updateOverlay() } }

    override fun onPaired() {
        if (!store.settings.optBoolean("paired", false)) {
            store.setInternal("paired", true)
            runOnUiThread { overlay.visibility = View.GONE }
        }
    }
}
