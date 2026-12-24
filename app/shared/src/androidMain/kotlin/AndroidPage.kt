package tech.opena.sanscroll

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ContextThemeWrapper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/** Whether a pull that starts now may refresh the page. */
internal enum class Pull { ASKING, ALLOWED, REFUSED }

/**
 * One long-lived WebView. Only Android's side is here: where the page may go and what the app
 * shows about it is decided in WebSession.kt.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class AndroidPage(
    private val app: Context,
    spec: PageSpec,
    private val events: PageEvents,
    /** The app's window while it is there. */
    private val activity: () -> Activity?,
    private val pickFiles: (FileRequest) -> Boolean,
    /** Asks for the camera and microphone; answers which of them the site may use. */
    private val askToRecord: (host: String, resources: List<String>, answer: (List<String>) -> Unit) -> Unit,
) : Page {
    // Sites ask the theme whether to be dark, and an application context has no theme of ours.
    private fun themed(context: Context) = ContextThemeWrapper(context, app.applicationInfo.theme)
    private val contextWrapper = MutableContextWrapper(themed(app))
    val webView = WebView(contextWrapper)
    private val main = Handler(Looper.getMainLooper())
    var closed = false
        private set

    /** A video playing full screen, drawn by the site's own player. */
    var fullscreen by mutableStateOf<View?>(null)
        private set
    private var exitFullscreen: WebChromeClient.CustomViewCallback? = null

    var pull = Pull.REFUSED
        private set

    private val script = PageScript.wrap(spec.script)
    private val isOurs: (String) -> Boolean = { url -> SiteUrl(url).host.let { host -> host == spec.host || host.endsWith(".${spec.host}") } }
    private val injectsAtStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    private val hasChannel = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

    override val url: String? get() = webView.url

    init {
        webView.overScrollMode = View.OVER_SCROLL_NEVER
        webView.isVerticalScrollBarEnabled = false
        configure(webView.settings, spec.desktopSite)
        webView.settings.setSupportMultipleWindows(true)
        if (spec.soundWithoutTap) webView.settings.mediaPlaybackRequiresUserGesture = false

        val origins = setOf("https://${spec.host}", "https://*.${spec.host}")
        if (hasChannel) {
            WebViewCompat.addWebMessageListener(webView, PageScript.CHANNEL, origins) { _, message, _, isMainFrame, _ ->
                if (isMainFrame && message.type == WebMessageCompat.TYPE_STRING) message.data?.let(::onPageMessage)
            }
        }
        if (injectsAtStart) WebViewCompat.addDocumentStartJavaScript(webView, script, origins)
        webView.webViewClient = Client()
        webView.webChromeClient = Chrome()

        // Screen-sized from the start: a page can load off screen before it's shown.
        val screen = app.resources.displayMetrics
        webView.measure(
            View.MeasureSpec.makeMeasureSpec(screen.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(screen.heightPixels, View.MeasureSpec.EXACTLY),
        )
        webView.layout(0, 0, screen.widthPixels, screen.heightPixels)
        if (spec.testPage != null) webView.loadDataWithBaseURL(spec.url, spec.testPage, "text/html", "utf-8", spec.url) else load(spec.url)
    }

    override fun load(url: String) = webView.loadUrl(url)
    override fun reload() = webView.reload()

    override fun allowSwipeBack(allowed: Boolean) = Unit // Android's back gesture asks the app

    private var refreshes = true
    override fun allowRefresh(allowed: Boolean) { refreshes = allowed }

    override fun goBack() {
        if (webView.canGoBack()) webView.goBack()
    }

    override fun resume() {
        activity()?.let { now -> contexts().forEach { it.baseContext = now } }
        themeChanged()
        webView.onResume()
    }

    override fun pause() {
        if (closed) return
        leaveFullscreen()
        webView.evaluateJavascript("document.querySelectorAll('video,audio').forEach((m) => m.pause()); window.__sanscrollStopRecording?.()", null)
        webView.onPause()
    }

    /** Off screen no reference to the activity may stay. */
    fun detached() {
        if (!closed) contexts().forEach { it.baseContext = themed(app) }
    }

    /** A web view that isn't on screen never hears that the system went dark or light. */
    fun themeChanged() {
        if (closed) return
        if (webView.parent == null && activity() == null) contextWrapper.baseContext = themed(app)
        webView.dispatchConfigurationChanged(contextWrapper.resources.configuration)
    }

    override fun setReadable(readable: Boolean) {
        webView.importantForAccessibility =
            if (readable) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    override fun whenDrawn(done: () -> Unit) = webView.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
        override fun onComplete(requestId: Long) = done()
    })

    override fun run(script: String, done: (String?) -> Unit) = webView.evaluateJavascript(script, done)

    override fun close() {
        if (closed) return
        closed = true
        main.removeCallbacksAndMessages(null)
        windows.toList().forEach { it.destroy() }
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    fun leaveFullscreen() {
        exitFullscreen?.onCustomViewHidden()
        exitFullscreen = null
        fullscreen = null
    }

    /** A finger went down: ask the page whether this pull may refresh. */
    fun askForPull() {
        pull = when {
            webView.scrollY > 0 || fullscreen != null || !refreshes -> Pull.REFUSED
            hasChannel -> Pull.ASKING
            else -> Pull.ALLOWED
        }
    }

    // Edge colours. Pixels, not CSS: pages often paint headers with images or gradients that
    // getComputedStyle can't see.

    override fun readEdges(done: (top: Int, bottom: Int) -> Unit) {
        val height = webView.height
        if (closed || webView.width <= 0 || height < 100 || fullscreen != null) return
        val window = activity()?.window
        if (window == null || !webView.isAttachedToWindow || !webView.hasWindowFocus()) {
            // Not on screen yet: let the page draw its first and last row.
            return done(draw(EDGE_INSET), draw(height - EDGE_INSET))
        }
        val at = IntArray(2).also(webView::getLocationInWindow)
        fun copy(y: Int, next: (Int) -> Unit) {
            val strip = Bitmap.createBitmap(48, 1, Bitmap.Config.ARGB_8888)
            runCatching {
                val row = Rect(at[0], at[1] + y, at[0] + webView.width, at[1] + y + 1)
                PixelCopy.request(window, row, strip, { next(if (it == PixelCopy.SUCCESS) commonColor(strip) else -1) }, main)
            }
        }
        copy(EDGE_INSET) { top -> copy(height - EDGE_INSET) { bottom -> done(top, bottom) } }
    }

    private fun draw(y: Int): Int = runCatching {
        val bitmap = Bitmap.createBitmap(webView.width, 1, Bitmap.Config.ARGB_8888)
        webView.draw(Canvas(bitmap).apply { translate(0f, -y.toFloat()) })
        commonColor(bitmap)
    }.getOrDefault(-1)

    private fun commonColor(strip: Bitmap): Int {
        val pixels = IntArray(strip.width * strip.height)
        strip.getPixels(pixels, 0, strip.width, 0, 0, strip.width, strip.height)
        val color = pixels.filter { Color.alpha(it) == 255 }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        return color?.and(0xFFFFFF) ?: -1
    }

    private fun onPageMessage(text: String) {
        val body = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (body.optString("type") != "pull") return events.onMessage(text)
        if (pull == Pull.ASKING) pull = if (body.optBoolean("ok")) Pull.ALLOWED else Pull.REFUSED
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (!events.allows(url, request.isForMainFrame)) return true
            if (!request.isForMainFrame || online()) return false
            // A failed load would replace the page you're on with an error.
            events.onFailed(url, offline = true, lost = false)
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            events.onLoading(true)
            inject(url)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = events.onDepth(view.copyBackForwardList().currentIndex.coerceAtLeast(0))

        override fun onPageCommitVisible(view: WebView, url: String) = inject(url)

        override fun onPageFinished(view: WebView, url: String) {
            events.onLoading(false)
            events.onDepth(view.copyBackForwardList().currentIndex.coerceAtLeast(0))
            inject(url)
            events.onFinished()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            events.onFailed(request.url.toString(), offline = error.errorCode in OFFLINE_ERRORS && !online(), lost = true)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            events.onGone()
            return true
        }

        /** Web views too old for document-start scripts get the rules as early as possible. */
        private fun inject(url: String) {
            if (!injectsAtStart && isOurs(url)) webView.evaluateJavascript(script, null)
        }
    }

    private fun online(): Boolean =
        app.getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork != null

    private inner class Chrome : WebChromeClient() {
        /** What you said yes to, per site. Kept like a browser keeps it, so a site doesn't ask on every visit. */
        private val allowedToRecord = app.getSharedPreferences("recording", Context.MODE_PRIVATE)
        private var asking: PermissionRequest? = null

        private fun isAllowed(origin: String, resource: String): Boolean {
            val permission = if (resource == PermissionRequest.RESOURCE_VIDEO_CAPTURE) Manifest.permission.CAMERA else Manifest.permission.RECORD_AUDIO
            return allowedToRecord.getBoolean("$origin $resource", false) &&
                app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        }

        override fun onProgressChanged(view: WebView, newProgress: Int) = events.onProgress(newProgress / 100f)

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (!webView.isAttachedToWindow) return callback.onCustomViewHidden()
            exitFullscreen = callback
            fullscreen = view
        }

        override fun onHideCustomView() {
            exitFullscreen = null
            fullscreen = null
        }

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean =
            pickFiles(
                FileRequest(
                    types = params.acceptTypes.flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() },
                    multiple = params.mode == FileChooserParams.MODE_OPEN_MULTIPLE,
                    camera = params.isCaptureEnabled,
                    callback = callback,
                ),
            )

        override fun onPermissionRequest(request: PermissionRequest) {
            val wanted = request.resources.filter { it in RECORDING }
            val origin = request.origin.toString()
            if (wanted.isEmpty() || !isOurs(origin)) return request.deny()
            // A page still opening asks before it's on screen: answer once it shows.
            if (!webView.isAttachedToWindow) return whenShown(request) { onPermissionRequest(request) }
            if (wanted.all { isAllowed(origin, it) }) return request.grant(wanted.toTypedArray())
            asking = request
            askToRecord(request.origin.host ?: "", wanted) { allowed ->
                allowedToRecord.edit().apply { allowed.forEach { putBoolean("$origin $it", true) } }.apply()
                if (asking !== request) return@askToRecord
                asking = null
                if (allowed.isEmpty()) request.deny() else request.grant(allowed.toTypedArray())
            }
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest) {
            if (asking === request) asking = null
            if (waiting?.first === request) waiting = null
        }

        private var waiting: Pair<PermissionRequest, View.OnAttachStateChangeListener>? = null

        private fun whenShown(request: PermissionRequest, then: () -> Unit) {
            waiting?.let { (old, listener) -> webView.removeOnAttachStateChangeListener(listener); old.deny() }
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    webView.removeOnAttachStateChangeListener(this)
                    if (waiting?.first !== request) return
                    waiting = null
                    then()
                }
                override fun onViewDetachedFromWindow(v: View) {}
            }
            waiting = request to listener
            webView.addOnAttachStateChangeListener(listener)
        }

        /** Without this, videos that haven't started show a grey play sign. */
        override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

        /**
         * Android tells what a new window is for only once it navigates. Sign-in windows and
         * windows opened at a set size are shown; a link that asks for a new tab opens in place.
         */
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false
            val window = Window()
            if (isDialog) window.show()
            (resultMsg.obj as WebView.WebViewTransport).webView = window.view
            resultMsg.sendToTarget()
            return true
        }
    }

    /** Second windows the page has open, shown or still deciding. */
    private val windows = mutableSetOf<Window>()
    private fun contexts() = windows.map { it.context } + contextWrapper

    private inner class Window {
        val context = MutableContextWrapper(contextWrapper.baseContext)
        val view = WebView(context)
        private val popup = Popup(view, ::end)
        private var shown = false

        init {
            windows += this
            configure(view.settings, desktop = false)
            view.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (SiteUrl(url).scheme !in POPUP_SCHEMES) return true
                    if (shown || !request.isForMainFrame || Popup.isSignIn(url)) {
                        show()
                        return false
                    }
                    events.openHere(url)
                    end()
                    return true
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    popup.host = ""
                }

                override fun onPageCommitVisible(view: WebView, url: String) {
                    popup.host = SiteUrl(url).host
                }

                override fun onPageFinished(view: WebView, url: String) {
                    popup.host = SiteUrl(url).host
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    end()
                    return true
                }
            }
            view.webChromeClient = object : WebChromeClient() {
                override fun onCloseWindow(view: WebView) = end()
            }
            // One that never goes anywhere would stay behind unseen.
            main.postDelayed({ if (!shown) end() }, 20_000)
        }

        fun show() {
            if (shown) return
            shown = true
            events.onPopup(popup)
        }

        private fun end() {
            if (this !in windows) return
            if (shown) events.onPopup(null)
            // Not from inside one of its own callbacks.
            main.post(::destroy)
        }

        fun destroy() {
            if (!windows.remove(this)) return
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
    }

    private companion object {
        /** How far in from the page's edge its colour is read, in pixels. */
        const val EDGE_INSET = 4
        val RECORDING = setOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE, PermissionRequest.RESOURCE_AUDIO_CAPTURE)
        val POPUP_SCHEMES = setOf("https", "http", "about", "blob", "data")
        val OFFLINE_ERRORS = setOf(
            WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_IO,
        )

        fun configure(settings: WebSettings, desktop: Boolean) = with(settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            // Present as the Chrome this web view is built from, so sites serve their normal mobile
            // pages and Google sign-in doesn't refuse an embedded browser.
            userAgentString = browserUserAgent(userAgentString, desktop)
            if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
                val metadata = WebSettingsCompat.getUserAgentMetadata(this)
                val builder = UserAgentMetadata.Builder(metadata)
                    .setBrandVersionList(metadata.brandVersionList.filter { it.brand != "Android WebView" })
                if (desktop) builder.setMobile(false).setPlatform("Linux").setPlatformVersion("").setModel("")
                WebSettingsCompat.setUserAgentMetadata(this, builder.build())
            }
        }

        /** The web view's own user agent, as the Chrome of the same version sends it. */
        fun browserUserAgent(webViewAgent: String, desktop: Boolean): String {
            val version = Regex("""Chrome/(\d+)""").find(webViewAgent)?.groupValues?.get(1) ?: "124"
            val system = if (desktop) "X11; Linux x86_64" else "Linux; Android 10; K"
            val mobile = if (desktop) "" else " Mobile"
            return "Mozilla/5.0 ($system) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version.0.0.0$mobile Safari/537.36"
        }
    }
}
