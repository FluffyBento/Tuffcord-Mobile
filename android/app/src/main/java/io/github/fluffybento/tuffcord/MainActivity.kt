package io.github.fluffybento.tuffcord

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.util.Base64
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : Activity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var webView: WebView
    private lateinit var dataDirPath: String
    private var gestureDetector: GestureDetector? = null

    private val ioExecutor = Executors.newCachedThreadPool()
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var vencordDownloadStarted = false
    private var customFullscreenView: View? = null
    private var customFullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var pendingUpdateApkFile: File? = null

    companion object {
        private const val REQ_FILE_CHOOSER = 1001
        private const val REQ_MEDIA_PERMS = 1002
        private const val REQ_INSTALL_UNKNOWN_APPS = 1003
        private const val MOBILE_RELEASES_API =
            "https://api.github.com/repos/FluffyBento/Tuffcord-Mobile/releases/latest"
        // Desktop Chromium UA unlocks full Discord Web WebRTC calls/screenshare instead of "Get the app" blocks.
        private const val DESKTOP_COMPAT_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            }

            val dir = File(filesDir, "tuffcord")
            dir.mkdirs()
            dataDirPath = dir.absolutePath

            rootContainer = FrameLayout(this).apply {
                setBackgroundColor(Color.parseColor("#070B14"))
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }

            rootContainer.setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val statusVisible = insets.isVisible(WindowInsets.Type.statusBars())
                    val topPad = if (statusVisible) {
                        insets.getInsets(WindowInsets.Type.statusBars()).top
                    } else {
                        0
                    }
                    val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
                    val navBottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                    view.setPadding(0, topPad, 0, maxOf(imeBottom, navBottom))
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(0, 0, 0, insets.systemWindowInsetBottom)
                }
                insets
            }

            webView = WebView(this).apply {
                setBackgroundColor(Color.parseColor("#070B14"))
                overScrollMode = View.OVER_SCROLL_NEVER
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }

            configureWebView(webView)
            rootContainer.addView(webView)
            setContentView(rootContainer)

            applySystemBarsVisibility()
            setupGestureDetector()

            val deepPath = intent?.data?.takeIf { it.scheme == "discord" }?.path
            ioExecutor.execute {
                ensureVencordDownloaded()
                val baseUrl = try {
                    NativeBridge.getStartUrl(dataDirPath)
                } catch (_: Throwable) {
                    "https://discord.com/channels/@me"
                }
                val targetUrl = if (!deepPath.isNullOrEmpty() && deepPath != "/") {
                    baseUrl.removeSuffix("/channels/@me").removeSuffix("/app") + deepPath
                } else {
                    baseUrl
                }
                runOnUiThread {
                    if (!isFinishing && ::webView.isInitialized) {
                        webView.loadUrl(targetUrl)
                    }
                }
            }
        } catch (err: Throwable) {
            showStartupError(err)
        }
    }

    private fun showStartupError(err: Throwable) {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#070B14"))
            setPadding(40, 80, 40, 80)
        }
        val tv = TextView(this).apply {
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 14f
            text = "Tuffcord Mobile startup failed:\n\n${err.stackTraceToString()}"
        }
        scroll.addView(tv)
        setContentView(scroll)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val uri = intent?.data ?: return
        if (uri.scheme == "discord" && ::webView.isInitialized) {
            val path = uri.path ?: "/channels/@me"
            webView.loadUrl("https://discord.com$path")
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applySystemBarsVisibility()
        }
    }

    private fun applySystemBarsVisibility() {
        try {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.parseColor("#070B14")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false)
                window.insetsController?.let { controller ->
                    controller.hide(WindowInsets.Type.statusBars())
                    controller.systemBarsBehavior =
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    )
            }
            if (::rootContainer.isInitialized) {
                rootContainer.requestApplyInsets()
            }
        } catch (_: Throwable) {
        }
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density

    private fun setupGestureDetector() {
        val topPullZonePx = dpToPx(72f)
        val minHorizDistPx = dpToPx(42f)
        val minVertDistPx = dpToPx(48f)

        gestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    if (e1 == null || !::webView.isInitialized) return false
                    val dx = e2.x - e1.x
                    val dy = e2.y - e1.y

                    // Horizontal Discord-mobile pane swipe: channels <-> chat <-> members
                    if (abs(dx) > minHorizDistPx && abs(dx) > abs(dy) * 1.35f && abs(velocityX) > 220f) {
                        val dir = if (dx > 0f) "right" else "left"
                        webView.evaluateJavascript(
                            "window.__tuffcordMobileGesture && window.__tuffcordMobileGesture('$dir')",
                            null
                        )
                        return false
                    }

                    // Pull down from top edge to open Tuffcord Quick Drawer
                    if (e1.y <= topPullZonePx && dy > minVertDistPx && abs(dy) > abs(dx) * 1.4f && velocityY > 200f) {
                        webView.evaluateJavascript(
                            "(function(){var t=document.getElementById('tuffcord-pull-tab');var d=document.getElementById('tuffcord-quick-drawer');if(t&&d&&!d.classList.contains('open'))t.click();})()",
                            null
                        )
                        return false
                    }

                    // Swipe up when Quick Drawer is open to dismiss it
                    if (dy < -minVertDistPx && abs(dy) > abs(dx) * 1.4f && velocityY < -200f) {
                        webView.evaluateJavascript(
                            "window.__tuffcordMobileGesture && window.__tuffcordMobileGesture('up')",
                            null
                        )
                    }
                    return false
                }
            }
        )
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        try {
            gestureDetector?.onTouchEvent(ev)
        } catch (_: Throwable) {
        }
        return super.dispatchTouchEvent(ev)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (customFullscreenView != null) {
            exitCustomFullscreen()
            return
        }
        if (!::webView.isInitialized) {
            super.onBackPressed()
            return
        }
        webView.evaluateJavascript(
            "(function(){return window.__tuffcordMobileBack ? !!window.__tuffcordMobileBack() : false;})()"
        ) { result ->
            if (result != "true") {
                runOnUiThread {
                    if (webView.canGoBack()) {
                        webView.goBack()
                    } else {
                        super@MainActivity.onBackPressed()
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(view: WebView) {
        val ws = view.settings
        ws.javaScriptEnabled = true
        ws.domStorageEnabled = true
        ws.databaseEnabled = true
        ws.userAgentString = DESKTOP_COMPAT_UA
        ws.mediaPlaybackRequiresUserGesture = false
        // Disable wide desktop viewport so CSS widths map 1:1 to phone logical pixels.
        ws.useWideViewPort = false
        ws.loadWithOverviewMode = false
        ws.setSupportZoom(false)
        ws.builtInZoomControls = false
        ws.displayZoomControls = false
        ws.setSupportMultipleWindows(true)
        ws.javaScriptCanOpenWindowsAutomatically = true
        ws.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

        try {
            val cookies = CookieManager.getInstance()
            cookies.setAcceptCookie(true)
            cookies.setAcceptThirdPartyCookies(view, true)
        } catch (_: Throwable) {
        }

        val bridge = AndroidHostBridge()
        view.addJavascriptInterface(bridge, "TuffcordAndroid")
        view.addJavascriptInterface(bridge, "ipc")

        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(wv: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(wv, url, favicon)
                if (url != null && isDiscordDomain(url)) {
                    injectBootstrap(wv)
                }
            }

            override fun onPageFinished(wv: WebView?, url: String?) {
                super.onPageFinished(wv, url)
                if (url != null && isDiscordDomain(url)) {
                    injectViewportMeta(wv)
                    injectBootstrap(wv)
                }
            }

            override fun onRenderProcessGone(
                wv: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                val curUrl = wv?.url ?: "https://discord.com/channels/@me"
                try {
                    wv?.destroy()
                } catch (_: Throwable) {
                }
                val next = WebView(this@MainActivity).apply {
                    setBackgroundColor(Color.parseColor("#070B14"))
                    overScrollMode = View.OVER_SCROLL_NEVER
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                rootContainer.removeAllViews()
                rootContainer.addView(next)
                webView = next
                configureWebView(next)
                next.loadUrl(curUrl)
                return true
            }

            override fun shouldOverrideUrlLoading(
                wv: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val host = uri.host ?: return false
                val scheme = uri.scheme ?: ""
                if (scheme != "http" && scheme != "https") {
                    return true
                }
                if (isInAppAllowedHost(host)) {
                    return false
                }
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (_: Exception) {
                }
                return true
            }
        }

        view.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                parentView: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val popupWebView = WebView(this@MainActivity).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = DESKTOP_COMPAT_UA
                }
                try {
                    CookieManager.getInstance().setAcceptThirdPartyCookies(popupWebView, true)
                } catch (_: Throwable) {
                }

                val dialog = Dialog(this@MainActivity, android.R.style.Theme_DeviceDefault_NoActionBar).apply {
                    setContentView(popupWebView)
                    setOnDismissListener {
                        popupWebView.destroy()
                    }
                }

                popupWebView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(wv: WebView?, url: String?) {
                        super.onPageFinished(wv, url)
                        if (url != null && url.contains("api.vencord.dev/v1/oauth/callback")) {
                            wv?.postDelayed({
                                if (dialog.isShowing) dialog.dismiss()
                            }, 1200)
                        }
                    }
                }
                popupWebView.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView?) {
                        if (dialog.isShowing) dialog.dismiss()
                    }
                }

                transport.webView = popupWebView
                resultMsg.sendToTarget()
                dialog.show()
                return true
            }

            override fun onShowCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
                if (view == null) return
                if (customFullscreenView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customFullscreenView = view
                customFullscreenCallback = callback
                rootContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                webView.visibility = View.GONE
                applySystemBarsVisibility()
            }

            override fun onHideCustomView() {
                exitCustomFullscreen()
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val resources = request.resources ?: emptyArray()
                val needsAudio = resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                val needsVideo = resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)

                val neededAndroidPerms = mutableListOf<String>()
                if (needsAudio && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    neededAndroidPerms.add(Manifest.permission.RECORD_AUDIO)
                }
                if (needsVideo && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    neededAndroidPerms.add(Manifest.permission.CAMERA)
                }

                if (neededAndroidPerms.isNotEmpty()) {
                    pendingWebPermissionRequest = request
                    requestPermissions(neededAndroidPerms.toTypedArray(), REQ_MEDIA_PERMS)
                    return
                }

                if (needsAudio) {
                    enableVoiceAudioMode()
                }
                runOnUiThread {
                    request.grant(resources)
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                return try {
                    val chooserIntent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(chooserIntent, REQ_FILE_CHOOSER)
                    true
                } catch (_: Exception) {
                    this@MainActivity.filePathCallback = null
                    false
                }
            }
        }
    }

    private fun exitCustomFullscreen() {
        val fsView = customFullscreenView ?: return
        rootContainer.removeView(fsView)
        customFullscreenView = null
        webView.visibility = View.VISIBLE
        customFullscreenCallback?.onCustomViewHidden()
        customFullscreenCallback = null
        applySystemBarsVisibility()
    }

    private fun enableVoiceAudioMode() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.isMicrophoneMute = false
            @Suppress("DEPRECATION")
            if (!am.isBluetoothScoOn && !am.isWiredHeadsetOn) {
                am.isSpeakerphoneOn = true
            }
        } catch (_: Exception) {
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MEDIA_PERMS) {
            val req = pendingWebPermissionRequest
            pendingWebPermissionRequest = null
            if (req != null) {
                val grantedAudio = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                val grantedVideo = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                val allow = req.resources.filter {
                    (it == PermissionRequest.RESOURCE_AUDIO_CAPTURE && grantedAudio) ||
                        (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE && grantedVideo)
                }.toTypedArray()
                if (allow.isNotEmpty()) {
                    if (grantedAudio) enableVoiceAudioMode()
                    req.grant(allow)
                } else {
                    req.deny()
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILE_CHOOSER) {
            val cb = filePathCallback
            filePathCallback = null
            val uris = if (resultCode == RESULT_OK && data != null) {
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            } else {
                null
            }
            cb?.onReceiveValue(uris)
        } else if (requestCode == REQ_INSTALL_UNKNOWN_APPS) {
            val apk = pendingUpdateApkFile
            if (apk != null && apk.exists() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (packageManager.canRequestPackageInstalls()) {
                    pendingUpdateApkFile = null
                    launchApkInstaller(apk)
                }
            }
        }
    }

    private fun isDiscordDomain(url: String): Boolean {
        val host = Uri.parse(url).host?.lowercase() ?: return false
        return host == "discord.com" || host.endsWith(".discord.com")
    }

    private fun isInAppAllowedHost(hostRaw: String): Boolean {
        val host = hostRaw.lowercase()
        return host == "discord.com" ||
            host.endsWith(".discord.com") ||
            host == "discordapp.com" ||
            host.endsWith(".discordapp.com") ||
            host == "api.vencord.dev" ||
            host == "vencord.dev" ||
            host == "hcaptcha.com" ||
            host.endsWith(".hcaptcha.com") ||
            host == "challenges.cloudflare.com"
    }

    private fun injectViewportMeta(wv: WebView?) {
        val js = """
            (function(){
              var head = document.head || document.documentElement;
              if (!head) return;
              var meta = document.querySelector('meta[name="viewport"]');
              if (!meta) {
                meta = document.createElement('meta');
                meta.name = 'viewport';
                head.appendChild(meta);
              }
              meta.content = 'width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no, viewport-fit=cover';
            })();
        """.trimIndent()
        wv?.evaluateJavascript(js, null)
    }

    private fun injectBootstrap(wv: WebView?) {
        val target = wv ?: return
        try {
            val jsonStr = NativeBridge.buildBootstrapScripts(dataDirPath)
            val scripts = JSONArray(jsonStr)
            for (i in 0 until scripts.length()) {
                val script = scripts.getString(i)
                if (script.isNotBlank()) {
                    target.evaluateJavascript(script, null)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun ensureVencordDownloaded() {
        if (vencordDownloadStarted) return
        val hasFiles = try {
            NativeBridge.hasVencordFiles(dataDirPath)
        } catch (_: Throwable) {
            return
        }
        if (hasFiles) return
        vencordDownloadStarted = true

        val bases = listOf(
            "https://github.com/Vendicated/Vencord/releases/download/devbuild",
            "https://vencord.dev/releases/devbuild"
        )
        var jsBody = ""
        var cssBody = ""
        for (base in bases) {
            if (jsBody.isEmpty()) jsBody = downloadText("$base/vencordDesktopRenderer.js")
            if (cssBody.isEmpty()) cssBody = downloadText("$base/vencordDesktopRenderer.css")
            if (jsBody.isNotEmpty() && cssBody.isNotEmpty()) break
        }
        if (jsBody.isNotEmpty() && cssBody.isNotEmpty()) {
            try {
                NativeBridge.saveVencordFiles(dataDirPath, jsBody, cssBody)
            } catch (_: Throwable) {
            }
        }
    }

    private fun downloadText(urlStr: String): String {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "TuffcordMobile/1.0")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun handleHttpFetch(id: Long, args: JSONObject) {
        ioExecutor.execute {
            try {
                val urlStr = args.optString("url", "")
                val method = args.optString("method", "GET").uppercase()
                val headersObj = args.optJSONObject("headers")
                val bodyStr = if (args.isNull("body")) null else args.optString("body", null)

                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 15000
                    readTimeout = 25000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", DESKTOP_COMPAT_UA)
                    if (headersObj != null) {
                        val keys = headersObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = headersObj.optString(k, "")
                            if (!k.equals("Origin", true) && !k.equals("Host", true)) {
                                setRequestProperty(k, v)
                            }
                        }
                    }
                    setRequestProperty("Origin", "https://discord.com")
                    val bodyBase64 = if (args.isNull("bodyBase64")) "" else args.optString("bodyBase64", "")
                    if (bodyBase64.isNotEmpty() && method != "GET" && method != "HEAD") {
                        doOutput = true
                        val rawBytes = Base64.decode(bodyBase64, Base64.DEFAULT)
                        outputStream.use { it.write(rawBytes) }
                    } else if (bodyStr != null && method != "GET" && method != "HEAD") {
                        doOutput = true
                        outputStream.use { it.write(bodyStr.toByteArray(Charsets.UTF_8)) }
                    }
                }

                val status = conn.responseCode
                val statusText = conn.responseMessage ?: ""
                val stream = if (status in 200..399) conn.inputStream else conn.errorStream
                val bytes = if (stream != null) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } else {
                    ByteArray(0)
                }

                val respHeaders = JSONArray()
                conn.headerFields?.forEach { (k, vals) ->
                    if (k != null && vals != null) {
                        for (v in vals) {
                            respHeaders.put(JSONArray().apply {
                                put(k)
                                put(v)
                            })
                        }
                    }
                }

                val result = JSONObject().apply {
                    put("status", status)
                    put("statusText", statusText)
                    put("headers", respHeaders)
                    put("bodyBase64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                }
                resolveIpcInWebView(id, true, result.toString())
            } catch (err: Exception) {
                resolveIpcInWebView(id, false, JSONObject.quote(err.message ?: "HTTP fetch failed"))
            }
        }
    }

    private fun getInstalledVersionName(): String {
        return try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    private fun parseSemver(raw: String): Triple<Long, Long, Long>? {
        val core = raw.trim().trimStart('v', 'V').split('-', '+').firstOrNull()?.trim() ?: return null
        val parts = core.split('.')
        val maj = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val min = parts.getOrNull(1)?.toLongOrNull() ?: 0L
        val pat = parts.getOrNull(2)?.toLongOrNull() ?: 0L
        return Triple(maj, min, pat)
    }

    private fun isNewerVersion(current: String, latest: String): Boolean {
        val c = parseSemver(current) ?: return false
        val l = parseSemver(latest) ?: return false
        if (l.first != c.first) return l.first > c.first
        if (l.second != c.second) return l.second > c.second
        return l.third > c.third
    }

    private fun handleCheckUpdate(id: Long, force: Boolean) {
        ioExecutor.execute {
            try {
                val curVer = getInstalledVersionName()
                val conn = (URL(MOBILE_RELEASES_API).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 15000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "TuffcordMobile/$curVer")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (conn.responseCode !in 200..299) {
                    resolveIpcInWebView(id, false, JSONObject.quote("GitHub API status ${conn.responseCode}"))
                    return@execute
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val rel = JSONObject(body)
                if (rel.optBoolean("draft", false) || rel.optBoolean("prerelease", false)) {
                    val empty = JSONObject()
                        .put("hasUpdate", false)
                        .put("currentVersion", curVer)
                        .put("latestVersion", curVer)
                    resolveIpcInWebView(id, true, empty.toString())
                    return@execute
                }
                val latestClean = rel.optString("tag_name", "").trim().trimStart('v', 'V')
                val hasUpdate = isNewerVersion(curVer, latestClean)
                val htmlUrl = rel.optString("html_url", "https://github.com/FluffyBento/Tuffcord-Mobile/releases")
                val notes = rel.optString("body", "").lines().take(12).joinToString("\n").take(900)

                var assetName: String? = null
                var downloadUrl: String? = null
                var assetSize = 0L
                val assets = rel.optJSONArray("assets") ?: JSONArray()
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val n = a.optString("name", "")
                    if (n.endsWith(".apk")) {
                        assetName = n
                        downloadUrl = a.optString("browser_download_url", "")
                        assetSize = a.optLong("size", 0L)
                        break
                    }
                }

                val prefs = getSharedPreferences("tuffcord_updater", MODE_PRIVATE)
                var suppressed = false
                if (!force && hasUpdate) {
                    val ignored = prefs.getString("ignored_version", "") ?: ""
                    val snoozeUntil = prefs.getLong("snooze_until", 0L)
                    val nowSec = System.currentTimeMillis() / 1000L
                    suppressed = (ignored == latestClean) || (snoozeUntil > nowSec)
                }

                val out = JSONObject()
                    .put("hasUpdate", hasUpdate)
                    .put("currentVersion", curVer)
                    .put("latestVersion", latestClean)
                    .put("htmlUrl", htmlUrl)
                    .put("notes", notes)
                    .put("assetName", assetName ?: JSONObject.NULL)
                    .put("downloadUrl", downloadUrl ?: JSONObject.NULL)
                    .put("assetSize", assetSize)
                    .put("installMode", "apk")
                    .put("suppressed", suppressed)
                resolveIpcInWebView(id, true, out.toString())
            } catch (err: Exception) {
                resolveIpcInWebView(id, false, JSONObject.quote(err.message ?: "Update check failed"))
            }
        }
    }

    private fun handleDismissUpdate(id: Long, args: JSONObject) {
        val mode = args.optString("mode", "snooze")
        val version = args.optString("version", "").trim().trimStart('v', 'V')
        val prefs = getSharedPreferences("tuffcord_updater", MODE_PRIVATE).edit()
        if (mode == "ignore" && version.isNotEmpty()) {
            prefs.putString("ignored_version", version)
        } else {
            prefs.putLong("snooze_until", (System.currentTimeMillis() / 1000L) + 24L * 3600L)
        }
        prefs.apply()
        resolveIpcInWebView(id, true, "{\"ok\":true}")
    }

    private fun isTrustedMobileReleaseUrl(url: String): Boolean {
        return url.startsWith("https://github.com/FluffyBento/Tuffcord-Mobile/") ||
            url.startsWith("https://objects.githubusercontent.com/") ||
            url.startsWith("https://release-assets.githubusercontent.com/")
    }

    private fun handleInstallUpdate(id: Long, args: JSONObject) {
        ioExecutor.execute {
            try {
                val downloadUrl = args.optString("downloadUrl", "")
                val rawName = args.optString("assetName", "Tuffcord-Mobile-update.apk")
                val safeName = File(rawName).name.let { if (it.endsWith(".apk")) it else "Tuffcord-Mobile-update.apk" }
                if (!isTrustedMobileReleaseUrl(downloadUrl)) {
                    resolveIpcInWebView(id, false, JSONObject.quote("Untrusted APK URL"))
                    return@execute
                }

                val updatesDir = File(cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, safeName)
                val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20000
                    readTimeout = 45000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "TuffcordMobile/${getInstalledVersionName()}")
                }
                if (conn.responseCode !in 200..299) {
                    resolveIpcInWebView(id, false, JSONObject.quote("Download HTTP ${conn.responseCode}"))
                    return@execute
                }
                conn.inputStream.use { inp ->
                    apkFile.outputStream().use { out ->
                        inp.copyTo(out)
                    }
                }

                runOnUiThread {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                        pendingUpdateApkFile = apkFile
                        val permIntent = Intent(
                            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")
                        )
                        @Suppress("DEPRECATION")
                        startActivityForResult(permIntent, REQ_INSTALL_UNKNOWN_APPS)
                        val msg = JSONObject()
                            .put("started", true)
                            .put("message", "Allow 'Install unknown apps' for Tuffcord Mobile, then installer opens automatically.")
                        resolveIpcInWebView(id, true, msg.toString())
                    } else {
                        launchApkInstaller(apkFile)
                        val msg = JSONObject()
                            .put("started", true)
                            .put("message", "APK downloaded. Opening Android package installer...")
                        resolveIpcInWebView(id, true, msg.toString())
                    }
                }
            } catch (err: Exception) {
                resolveIpcInWebView(id, false, JSONObject.quote(err.message ?: "APK download failed"))
            }
        }
    }

    private fun launchApkInstaller(apkFile: File) {
        try {
            val contentUri = Uri.parse("content://$packageName.apkprovider/updates/${apkFile.name}")
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(installIntent)
        } catch (_: Exception) {
        }
    }

    private fun resolveIpcInWebView(id: Long, ok: Boolean, payloadLiteral: String) {
        val js = "window.__tuffcordResolveIpc && window.__tuffcordResolveIpc($id, $ok, $payloadLiteral);"
        runOnUiThread {
            if (::webView.isInitialized) {
                webView.evaluateJavascript(js, null)
            }
        }
    }

    inner class AndroidHostBridge {
        @JavascriptInterface
        fun postMessage(raw: String) {
            try {
                val req = JSONObject(raw)
                val id = req.optLong("id", 0L)
                val method = req.optString("method", "")
                if (method == "TuffcordHttpFetch") {
                    val args = req.optJSONObject("args") ?: JSONObject()
                    handleHttpFetch(id, args)
                    return
                }
                if (method == "TuffcordCheckUpdate") {
                    val args = req.optJSONObject("args") ?: JSONObject()
                    handleCheckUpdate(id, args.optBoolean("force", false))
                    return
                }
                if (method == "TuffcordInstallUpdate") {
                    val args = req.optJSONObject("args") ?: JSONObject()
                    handleInstallUpdate(id, args)
                    return
                }
                if (method == "TuffcordDismissUpdate") {
                    val args = req.optJSONObject("args") ?: JSONObject()
                    handleDismissUpdate(id, args)
                    return
                }
            } catch (_: Exception) {
            }

            ioExecutor.execute {
                val replyRaw = try {
                    NativeBridge.dispatchIpc(dataDirPath, raw)
                } catch (err: Throwable) {
                    JSONObject()
                        .put("id", 0)
                        .put("ok", false)
                        .put("result", err.message ?: "JNI error")
                        .toString()
                }
                try {
                    val rep = JSONObject(replyRaw)
                    val id = rep.optLong("id", 0L)
                    val ok = rep.optBoolean("ok", false)
                    val resultVal = rep.opt("result") ?: JSONObject.NULL
                    val literal = when (resultVal) {
                        JSONObject.NULL -> "null"
                        is Boolean, is Number -> resultVal.toString()
                        is JSONObject, is JSONArray -> resultVal.toString()
                        else -> JSONObject.quote(resultVal.toString())
                    }
                    resolveIpcInWebView(id, ok, literal)

                    val action = rep.optString("action", "")
                    if (action.startsWith("open_external:")) {
                        val extUrl = action.removePrefix("open_external:")
                        runOnUiThread {
                            try {
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(extUrl)))
                            } catch (_: Exception) {
                            }
                        }
                    } else if (action == "relaunch") {
                        runOnUiThread {
                            webView.reload()
                        }
                    } else if (action == "repair") {
                        vencordDownloadStarted = false
                        ioExecutor.execute {
                            ensureVencordDownloaded()
                            runOnUiThread {
                                webView.reload()
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
    }
}
