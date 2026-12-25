package tech.opena.sanscroll

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.Uri
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CaptureVideo
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.WebViewCompat
import com.google.crypto.tink.subtle.Ed25519Verify
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.opena.sanscroll.ui.App
import tech.opena.sanscroll.ui.Theme

/** The page asked for a file; [finish] must be called exactly once, with null to cancel. */
internal class FileRequest(val types: List<String>, val multiple: Boolean, val camera: Boolean, private val callback: ValueCallback<Array<Uri>>) {
    private var done = false

    fun finish(uris: List<Uri>?) {
        if (done) return
        done = true
        callback.onReceiveValue(uris?.takeIf { it.isNotEmpty() }?.toTypedArray())
    }
}

/**
 * Connects an activity to the shared app, which outlives it: call [create], [start], [stop] and
 * [destroy] from the matching activity callbacks.
 */
class AndroidApp private constructor(app: Context) {
    private val os = AndroidOs(app)
    private var model: AppModel? = null

    fun create(activity: ComponentActivity, firstStart: Boolean) {
        os.enter(activity, firstStart)
        val model = model ?: AppModel(os).also { model = it }
        if (firstStart) asked(activity.intent)
        activity.setContent { App(model) }
    }

    /** Picked from the icon's menu, at the start or while the app was still running. */
    fun asked(intent: Intent) {
        intent.getStringExtra(ASKED)?.let { model?.asked = it }
    }

    /** Sign-ins survive the process being killed in the background. */
    fun pause() = CookieManager.getInstance().flush()

    fun destroy(activity: ComponentActivity) = os.leave(activity)

    companion object {
        @SuppressLint("StaticFieldLeak") // holds the application, and the activity only between create and destroy
        private var shared: AndroidApp? = null
        fun get(context: Context) = shared ?: AndroidApp(context.applicationContext).also { shared = it }
    }
}

/** Names the app picked from the icon's menu. */
private const val ASKED = "app"

private class AndroidOs(private val app: Context) : Os {
    private var activity: ComponentActivity? = null
    private val pages = mutableSetOf<AndroidPage>()
    private var options: Intent? = null

    override val name = "android"
    override val debug = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    override val version: String get() = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: ""

    /** `adb shell am start ... --es name value` */
    override fun debugOption(name: String): String? = if (debug) options?.getStringExtra(name) else null

    // Activity

    private var waiting: FileRequest? = null
    private lateinit var one: ActivityResultLauncher<PickVisualMediaRequest>
    private lateinit var many: ActivityResultLauncher<PickVisualMediaRequest>
    private lateinit var library: ActivityResultLauncher<PickVisualMediaRequest>
    private var picked: ((Uri) -> Unit)? = null
    private lateinit var document: ActivityResultLauncher<Array<String>>
    private lateinit var documents: ActivityResultLauncher<Array<String>>
    private lateinit var photo: ActivityResultLauncher<Uri>
    private lateinit var video: ActivityResultLauncher<Uri>
    private var captured: Uri? = null

    private lateinit var permissions: ActivityResultLauncher<Array<String>>
    private var permissionsAsked: (() -> Unit)? = null

    fun enter(activity: ComponentActivity, firstStart: Boolean) {
        this.activity = activity
        options = activity.intent.takeIf { firstStart }
        if (debugOption("resetDefaults") != null) prefs.file.edit(commit = true) { clear() }
        one = activity.registerForActivityResult(PickVisualMedia()) { finishPicking(listOfNotNull(it)) }
        many = activity.registerForActivityResult(PickMultipleVisualMedia()) { finishPicking(it) }
        library = activity.registerForActivityResult(PickVisualMedia()) { uri ->
            val then = picked
            picked = null
            uri?.let { then?.invoke(it) }
        }
        document = activity.registerForActivityResult(OpenDocument()) { finishPicking(listOfNotNull(it)) }
        documents = activity.registerForActivityResult(OpenMultipleDocuments()) { finishPicking(it) }
        photo = activity.registerForActivityResult(TakePicture()) { finishPicking(listOfNotNull(captured.takeIf { _ -> it })) }
        video = activity.registerForActivityResult(CaptureVideo()) { finishPicking(listOfNotNull(captured.takeIf { _ -> it })) }
        permissions = activity.registerForActivityResult(RequestMultiplePermissions()) {
            permissionsAsked?.invoke()
            permissionsAsked = null
        }
        // Dark mode recreates the activity; the open sites stay and have to be told.
        pages.forEach { it.themeChanged() }
    }

    fun leave(activity: ComponentActivity) {
        if (this.activity !== activity) return
        this.activity = null
        pages.forEach { it.detached() }
    }

    private fun finishPicking(uris: List<Uri>?) {
        waiting?.finish(uris)
        waiting = null
    }

    /** The same choices as iPhones offer: the library, the camera, or any file. */
    private fun pickFiles(request: FileRequest): Boolean {
        val activity = activity ?: return false
        finishPicking(null)
        waiting = request
        val types = request.types.mapNotNull {
            if (it.startsWith(".")) MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.drop(1)) else it
        }
        val any = types.isEmpty() || "*/*" in types
        val images = any || types.any { it.startsWith("image/") }
        val videos = any || types.any { it.startsWith("video/") }
        val files = {
            (if (request.multiple) documents else document).launch(types.ifEmpty { listOf("*/*") }.toTypedArray())
        }
        if (!images && !videos) {
            runCatching(files).onFailure { finishPicking(null) }
            return true
        }
        val library = {
            val media = PickVisualMediaRequest(
                if (images && videos) PickVisualMedia.ImageAndVideo else if (videos) PickVisualMedia.VideoOnly else PickVisualMedia.ImageOnly,
            )
            (if (request.multiple) many else one).launch(media)
        }
        val camera = app.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        val choices = listOfNotNull(
            ("Photo Library" to library).takeUnless { request.camera && camera },
            ("Take Photo" to { capture(photo, "jpg") }).takeIf { images && camera },
            ("Record Video" to { capture(video, "mp4") }).takeIf { videos && camera },
            ("Choose File" to files).takeUnless { request.camera && camera },
        )
        var chosen: (() -> Unit)? = choices.singleOrNull()?.second
        val go = { chosen?.let { runCatching(it).onFailure { finishPicking(null) } } ?: finishPicking(null) }
        if (chosen != null) {
            go()
            return true
        }
        dialog(activity)
            .setItems(choices.map { it.first }.toTypedArray()) { _, index -> chosen = choices[index].second }
            .setOnDismissListener { if (waiting === request) go() }
            .show()
        return true
    }

    /** Android stops asking after two refusals; without this, "Take Photo" would do nothing. */
    private fun cameraIsOff() {
        val activity = activity ?: return
        if (activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) return
        dialog(activity)
            .setMessage("The camera is turned off for Shortless. You can turn it on in Settings.")
            .setPositiveButton("Open Settings") { _, _ ->
                runCatching { activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null))) }
            }
            .setNegativeButton("Not Now", null)
            .show()
    }

    private fun dialog(activity: Activity): AlertDialog.Builder {
        val dark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return AlertDialog.Builder(
            activity,
            if (dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert,
        )
    }

    /** Opens the phone's camera app, which needs our own camera permission because the manifest names it. */
    private fun capture(with: ActivityResultLauncher<Uri>, extension: String) {
        val open = {
            val folder = File(app.cacheDir, "camera").apply { mkdirs() }
            val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000 // sent long ago
            folder.listFiles { file -> file.lastModified() < old }?.forEach(File::delete)
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", File(folder, "${System.currentTimeMillis()}.$extension"))
            captured = uri
            with.launch(uri)
        }
        if (app.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) return open()
        permissionsAsked = {
            val allowed = app.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (!allowed || runCatching(open).isFailure) finishPicking(null)
            if (!allowed) cameraIsOff()
        }
        permissions.launch(arrayOf(Manifest.permission.CAMERA))
    }

    /** First whether the site may, as iPhones ask, then whether the app may, which Android asks once. */
    private fun askToRecord(host: String, resources: List<String>, answer: (List<String>) -> Unit) {
        val activity = activity ?: return answer(emptyList())
        val needed = resources.associateWith {
            if (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE) Manifest.permission.CAMERA else Manifest.permission.RECORD_AUDIO
        }
        fun has(permission: String) = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        val what = when {
            needed.size > 1 -> "camera and microphone"
            Manifest.permission.CAMERA in needed.values -> "camera"
            else -> "microphone"
        }
        var allowed = false
        dialog(activity)
            .setMessage("Allow “${host.removePrefix("www.")}” to use your $what?")
            .setPositiveButton("Allow") { _, _ -> allowed = true }
            .setNegativeButton("Don’t Allow", null)
            .setOnDismissListener {
                val finish = { answer(needed.filterValues(::has).keys.toList()) }
                val missing = needed.values.filterNot(::has)
                when {
                    !allowed || this.activity !== activity -> answer(emptyList())
                    missing.isEmpty() -> finish()
                    else -> {
                        permissionsAsked = finish
                        permissions.launch(missing.toTypedArray())
                    }
                }
            }
            .show()
    }

    // Storage and network

    class FilePrefs(app: Context) : Prefs {
        val file = app.getSharedPreferences("app", Context.MODE_PRIVATE)
        override fun getBoolean(key: String, default: Boolean) = file.getBoolean(key, default)
        override fun putBoolean(key: String, value: Boolean) = file.edit { putBoolean(key, value) }
        override fun getInt(key: String, default: Int) = file.getInt(key, default)
        override fun putInt(key: String, value: Int) = file.edit { putInt(key, value) }
        override fun getString(key: String): String? = file.getString(key, null)
        override fun putString(key: String, value: String) = file.edit { putString(key, value) }
    }

    override val prefs = FilePrefs(app)
    private val folder = File(app.filesDir, "rules")

    override fun asset(name: String): String = app.assets.open(name).bufferedReader().use { it.readText() }
    override fun readFile(name: String): ByteArray? = runCatching { File(folder, name).readBytes() }.getOrNull()

    override fun writeFile(name: String, bytes: ByteArray) {
        folder.mkdirs()
        val part = File(folder, "$name.part")
        part.writeBytes(bytes)
        part.renameTo(File(folder, name))
    }

    override suspend fun fetch(url: String, maxBytes: Int): ByteArray? = withContext(Dispatchers.IO) { download(url, maxBytes) }

    override suspend fun post(url: String, json: String): Boolean = withContext(Dispatchers.IO) { upload(url, json) }

    override fun isSigned(data: ByteArray, signature: ByteArray, publicKey: ByteArray): Boolean =
        runCatching { Ed25519Verify(publicKey).verify(signature, data) }.isSuccess

    // Web

    override fun newPage(spec: PageSpec, events: PageEvents): Page {
        pages.removeAll { it.closed }
        return AndroidPage(app, spec, events, { activity }, ::pickFiles, ::askToRecord).also(pages::add)
    }

    override val isRecreating get() = activity?.isChangingConfigurations == true
    override val hasBackButton get() = true

    override fun clearSiteData(done: () -> Unit) {
        pages.clear()
        WebView(app).run {
            clearCache(true)
            destroy()
        }
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            done()
        }
    }

    /** The shared rules use CSS `:has()`, which Android's web view supports from version 105. */
    override val updateWebEngine: (() -> Unit)? by lazy {
        val installed = WebViewCompat.getCurrentWebViewPackage(app)
        val version = installed?.versionName?.substringBefore('.')?.toIntOrNull() ?: if (installed == null) 0 else Int.MAX_VALUE
        if (version >= 105) return@lazy null
        val id = installed?.packageName ?: "com.google.android.webview"
        ({ if (!view("market://details?id=$id")) view("https://play.google.com/store/apps/details?id=$id") })
    }

    private fun view(url: String): Boolean =
        runCatching { activity!!.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.isSuccess

    /** The browser is named explicitly, otherwise Android may hand a tiktok.com link to the real app. */
    override fun openWebsite(url: String) {
        val activity = activity ?: return
        val tab = CustomTabsIntent.Builder().setShowTitle(true).setColorScheme(CustomTabsIntent.COLOR_SCHEME_SYSTEM).build()
        CustomTabsClient.getPackageName(activity, null)?.let(tab.intent::setPackage)
        runCatching { tab.launchUrl(activity, Uri.parse(url)) }
    }

    override fun openLink(url: String) {
        view(url)
    }

    override fun newCamera(): Camera? =
        if (!app.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) null else AndroidCamera(app) { activity }

    @Composable
    override fun CameraView(camera: Camera, modifier: Modifier) =
        androidx.compose.ui.viewinterop.AndroidView({ (camera as AndroidCamera).view }, modifier)

    private val media = AndroidMedia(app)

    override fun pickMedia(chosen: () -> Unit, done: (Shot?) -> Unit) {
        if (activity == null) return
        picked = { chosen(); media.read(it, done) }
        runCatching { library.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)) }.onFailure { picked = null; done(null) }
    }

    override fun newVoiceRecorder(): VoiceRecorder = AndroidVoiceRecorder(app)

    private fun has(permission: String) = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override fun askForCamera(microphone: Boolean, done: (camera: Boolean, microphone: Boolean) -> Unit) {
        val wanted = listOfNotNull(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO.takeIf { microphone })
        val answer = { done(has(Manifest.permission.CAMERA), microphone && has(Manifest.permission.RECORD_AUDIO)) }
        val missing = wanted.filterNot(::has)
        if (missing.isEmpty() || activity == null) return answer()
        permissionsAsked = {
            answer()
            if (!has(Manifest.permission.CAMERA)) cameraIsOff()
        }
        permissions.launch(missing.toTypedArray())
    }

    override fun askForMicrophone(done: (Boolean) -> Unit) {
        if (has(Manifest.permission.RECORD_AUDIO) || activity == null) return done(has(Manifest.permission.RECORD_AUDIO))
        // Asked while the button is held: the answer comes after it was let go, so this time it only asks.
        permissionsAsked = { done(false) }
        permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
    }

    override fun hapticTap() {
        activity?.window?.decorView?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    override fun setIconMenu(apps: List<Platform>) {
        val manager = app.getSystemService(ShortcutManager::class.java) ?: return
        val start = app.packageManager.getLaunchIntentForPackage(app.packageName) ?: return
        // Android refuses changes from the background and too many in a row; the old menu then stays.
        runCatching {
            manager.dynamicShortcuts = apps.take(manager.maxShortcutCountPerActivity).mapIndexed { rank, platform ->
                ShortcutInfo.Builder(app, platform.id)
                    .setShortLabel(platform.name)
                    .setIcon(Icon.createWithResource(app, app.applicationInfo.icon))
                    .setRank(rank)
                    .setIntent(Intent(start).setAction(Intent.ACTION_VIEW).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(ASKED, platform.id))
                    .build()
            }
        }
    }

    override fun hapticWarning() {
        activity?.window?.decorView?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    @Composable
    override fun PageView(page: Page, modifier: Modifier) {
        val ink = Theme.colors.ink.toArgb()
        val surface = Theme.colors.surface.toArgb()
        AndroidView(
            factory = { PageContainer(it, page as AndroidPage) },
            modifier = modifier,
            onRelease = { it.removeAllViews(); (page as AndroidPage).detached() },
            update = {
                it.setColorSchemeColors(ink)
                it.setProgressBackgroundColorSchemeColor(surface)
                it.attachPage()
            },
        )
    }

    @Composable
    override fun PopupView(popup: Popup, modifier: Modifier) {
        val window = popup.view as WebView
        AndroidView(
            factory = { FrameLayout(it).apply { (window.parent as? ViewGroup)?.removeView(window); addView(window, -1, -1) } },
            modifier = modifier,
            onRelease = { it.removeAllViews() },
        )
    }

    /** The target, not the animated value: resizing a page on every frame of the keyboard's animation makes sites stutter. */
    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    override fun pageInsets(): WindowInsets =
        WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.imeAnimationTarget)

    @Composable
    override fun BarIcons(darkOnTop: Boolean, darkOnBottom: Boolean) = SideEffect {
        val window = activity?.window ?: return@SideEffect
        WindowInsetsControllerCompat(window, window.decorView).run {
            isAppearanceLightStatusBars = darkOnTop
            isAppearanceLightNavigationBars = darkOnBottom
        }
    }

    @Composable
    override fun FullscreenVideo(page: Page) {
        page as AndroidPage
        val video = page.fullscreen ?: return
        val activity = activity ?: return
        BackHandler { page.leaveFullscreen() }
        DisposableEffect(video) {
            val bars = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
            // Turn the phone for a wide video; a tall one stays upright.
            page.run(
                "(() => { const v = document.fullscreenElement && (document.fullscreenElement.querySelector('video') || document.fullscreenElement);" +
                    " return !v || !v.videoWidth || v.videoWidth >= v.videoHeight; })()",
            ) { wide ->
                if (wide == "true" && page.fullscreen === video) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            onDispose {
                bars.show(WindowInsetsCompat.Type.systemBars())
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
        AndroidView(
            factory = { FrameLayout(it).apply { setBackgroundColor(android.graphics.Color.BLACK); keepScreenOn = true } },
            modifier = Modifier.fillMaxSize(),
            update = {
                if (video.parent !== it) {
                    (video.parent as? ViewGroup)?.removeView(video)
                    it.addView(video, FrameLayout.LayoutParams(-1, -1))
                }
            },
        )
    }
}

private fun download(url: String, maxBytes: Int): ByteArray? = runCatching {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.useCaches = false
        if (connection.responseCode != 200) return null
        connection.inputStream.use { input ->
            val bytes = ByteArray(maxBytes + 1)
            var size = 0
            while (size < bytes.size) {
                val read = input.read(bytes, size, bytes.size - size)
                if (read < 0) break
                size += read
            }
            bytes.copyOf(size).takeIf { size <= maxBytes }
        }
    } finally {
        connection.disconnect()
    }
}.getOrNull()

private fun upload(url: String, json: String): Boolean = runCatching {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(json.toByteArray()) }
        connection.responseCode in 200..299
    } finally {
        connection.disconnect()
    }
}.getOrDefault(false)

/** Holds the page's long-lived web view and refreshes it on a pull from the top. */
@SuppressLint("ViewConstructor")
private class PageContainer(context: Context, private val page: AndroidPage) : SwipeRefreshLayout(context) {
    init {
        setOnRefreshListener {
            page.reload()
            postDelayed({ isRefreshing = false }, 600)
        }
        // The screen already makes room for the bars and the keyboard; the page must not add its own.
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, _ -> WindowInsetsCompat.CONSUMED }
    }

    fun attachPage() {
        val view: View = page.webView
        if (view.parent === this) return
        (view.parent as? ViewGroup)?.removeView(view)
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun canChildScrollUp(): Boolean = page.webView.scrollY > 0 || page.pull == Pull.REFUSED

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            page.askForPull()
        } else if (page.pull != Pull.ALLOWED || ev.pointerCount > 1) {
            return false
        }
        return super.onInterceptTouchEvent(ev)
    }
}
