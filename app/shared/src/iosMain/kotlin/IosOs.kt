package tech.opena.sanscroll

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import androidx.compose.ui.window.ComposeUIViewController
import kotlin.experimental.ExperimentalNativeApi
import kotlin.coroutines.resume
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSValue
import platform.Foundation.create
import platform.Foundation.dataTaskWithRequest
import platform.Foundation.dataTaskWithURL
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToURL
import platform.UIKit.CGRectValue
import platform.UIKit.UIKeyboardFrameEndUserInfoKey
import platform.UIKit.UIKeyboardWillChangeFrameNotification
import platform.UIKit.UINotificationFeedbackGenerator
import platform.UIKit.UINotificationFeedbackType
import platform.UIKit.UIScreen
import platform.UIKit.UIView
import platform.UIKit.UIViewController
import platform.posix.memcpy

/** The parts of [Os] that are written in Swift (ios/Sanscroll), next to WebKit itself. */
interface IosWeb {
    fun newPage(spec: PageSpec, events: PageEvents): IosPage
    fun clearSiteData(done: () -> Unit)
    fun openWebsite(url: String)
    fun openLink(url: String)
    fun isSigned(data: NSData, signature: NSData, publicKey: NSData): Boolean

    /** Dark clock and battery, for light pages. */
    fun setBarIcons(dark: Boolean)

    fun newCamera(): IosCamera?
    fun pickMedia(picked: IosPicked)
    fun newVoiceRecorder(): IosVoiceRecorder
    fun askForCamera(microphone: Boolean, done: IosAllowed)
    fun askForMicrophone(done: IosAllowed)
    fun hapticTap()

    /** Ids and names, in step. */
    fun setIconMenu(ids: List<String>, names: List<String>)
}

/** The phone's camera, in Swift with AVFoundation. Zoom as the camera app shows it: 0.5 is the ultra wide. */
interface IosCamera {
    val view: UIView
    fun start(front: Boolean, events: IosCameraEvents)
    fun flip()
    fun zoomTo(zoom: Double)

    /** [done] gets a JPEG, already as seen on screen (a front camera photo mirrored). */
    fun takePhoto(flash: Boolean, done: IosMediaDone)
    fun startVideo(withSound: Boolean, torch: Boolean): Boolean
    fun stopVideo(done: IosMediaDone)
    fun stop()
}

interface IosCameraEvents {
    fun changed(front: Boolean, ready: Boolean, failed: Boolean, zoom: Double, minZoom: Double, maxZoom: Double, stops: List<Double>, hasFlash: Boolean)
}

interface IosMediaDone {
    fun done(data: NSData?, ms: Long)
}

/** What came from the photo library. [cancelled], or [chosen] and then [done], with null if it couldn't be read. */
interface IosPicked {
    fun cancelled()
    fun chosen()
    fun done(data: NSData?, video: Boolean, sound: Boolean)
}

interface IosAllowed {
    fun done(camera: Boolean, microphone: Boolean)
}

interface IosVoiceRecorder {
    fun start(): Boolean
    fun stop(done: IosMediaDone)
    fun cancel()
}

interface IosPage : Page {
    val view: UIView
}

/** The app's only screen; everything in it is [tech.opena.sanscroll.ui.App]. */
class IosApp(web: IosWeb) {
    private val model = AppModel(IosOs(web))
    val controller: UIViewController = ComposeUIViewController { tech.opena.sanscroll.ui.App(model) }

    /** Picked from the icon's menu. */
    fun open(id: String) {
        model.asked = id
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class, ExperimentalNativeApi::class, ExperimentalComposeUiApi::class)
private class IosOs(private val web: IosWeb) : Os {
    private val defaults = NSUserDefaults.standardUserDefaults
    override val debug = kotlin.native.Platform.isDebugBinary
    override val updateWebEngine = null
    override val name = "ios"

    /** How much of the screen the keyboard covers from below, once it has finished moving. */
    private var keyboard by mutableStateOf(0.0)

    init {
        NSNotificationCenter.defaultCenter.addObserverForName(UIKeyboardWillChangeFrameNotification, null, NSOperationQueue.mainQueue) { note ->
            val frame = (note?.userInfo?.get(UIKeyboardFrameEndUserInfoKey) as? NSValue)?.CGRectValue ?: return@addObserverForName
            val screen = UIScreen.mainScreen.bounds.useContents { size.height }
            // An iPad's floating keyboard covers the page without pushing it up.
            keyboard = frame.useContents { if (origin.y + size.height >= screen) (screen - origin.y).coerceAtLeast(0.0) else 0.0 }
        }
    }
    override val version get() = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: ""

    /** `-name value` on the command line, or SANSCROLL_name in the environment for long values. */
    override fun debugOption(name: String): String? =
        if (!debug) null else defaults.stringForKey(name) ?: NSProcessInfo.processInfo.environment["SANSCROLL_$name"] as? String

    override val prefs = object : Prefs {
        init {
            // `-resetDefaults` starts from a clean slate.
            if (debug && "-resetDefaults" in NSProcessInfo.processInfo.arguments) {
                NSBundle.mainBundle.bundleIdentifier?.let(defaults::removePersistentDomainForName)
            }
        }

        override fun getBoolean(key: String, default: Boolean) = if (defaults.objectForKey(key) == null) default else defaults.boolForKey(key)
        override fun putBoolean(key: String, value: Boolean) = defaults.setBool(value, key)
        override fun getInt(key: String, default: Int) = if (defaults.objectForKey(key) == null) default else defaults.integerForKey(key).toInt()
        override fun putInt(key: String, value: Int) = defaults.setInteger(value.toLong(), key)
        override fun getString(key: String) = defaults.stringForKey(key)
        override fun putString(key: String, value: String) = defaults.setObject(value, key)
    }

    override fun asset(name: String): String {
        val path = NSBundle.mainBundle.resourcePath + "/" + name
        return NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null) ?: error("$name is missing from the app")
    }

    private val folder: NSURL? = (NSFileManager.defaultManager.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).first() as NSURL)
        .URLByAppendingPathComponent("rules", isDirectory = true)

    override fun readFile(name: String): ByteArray? =
        folder?.URLByAppendingPathComponent(name)?.let { NSData.dataWithContentsOfURL(it) }?.toByteArray()

    override fun writeFile(name: String, bytes: ByteArray) {
        val folder = folder ?: return
        NSFileManager.defaultManager.createDirectoryAtURL(folder, withIntermediateDirectories = true, attributes = null, error = null)
        folder.URLByAppendingPathComponent(name)?.let { bytes.toNSData().writeToURL(it, atomically = true) }
    }

    override suspend fun fetch(url: String, maxBytes: Int): ByteArray? = suspendCancellableCoroutine { next ->
        val session = NSURLSession.sessionWithConfiguration(NSURLSessionConfiguration.ephemeralSessionConfiguration)
        val task = session.dataTaskWithURL(NSURL(string = url)) { data, response, _ ->
            val ok = (response as? NSHTTPURLResponse)?.statusCode == 200L && data != null && data.length <= maxBytes.toULong()
            next.resume(if (ok) data.toByteArray() else null)
        }
        next.invokeOnCancellation { task.cancel() }
        task.resume()
        session.finishTasksAndInvalidate()
    }

    override suspend fun post(url: String, json: String): Boolean = suspendCancellableCoroutine { next ->
        val request = NSMutableURLRequest(uRL = NSURL(string = url)).apply {
            setHTTPMethod("POST")
            setValue("application/json", forHTTPHeaderField = "Content-Type")
            setHTTPBody(json.encodeToByteArray().toNSData())
            setTimeoutInterval(15.0)
        }
        val session = NSURLSession.sessionWithConfiguration(NSURLSessionConfiguration.ephemeralSessionConfiguration)
        val task = session.dataTaskWithRequest(request) { _, response, _ -> next.resume((response as? NSHTTPURLResponse)?.statusCode in 200L..299L) }
        next.invokeOnCancellation { task.cancel() }
        task.resume()
        session.finishTasksAndInvalidate()
    }

    override fun isSigned(data: ByteArray, signature: ByteArray, publicKey: ByteArray) =
        web.isSigned(data.toNSData(), signature.toNSData(), publicKey.toNSData())

    override fun newPage(spec: PageSpec, events: PageEvents): Page = web.newPage(spec, events)
    override fun clearSiteData(done: () -> Unit) = web.clearSiteData(done)
    override fun openWebsite(url: String) = web.openWebsite(url)
    override fun openLink(url: String) = web.openLink(url)
    override fun hapticWarning() =
        UINotificationFeedbackGenerator().notificationOccurred(UINotificationFeedbackType.UINotificationFeedbackTypeWarning)

    @Composable
    override fun PageView(page: Page, modifier: Modifier) = Web((page as IosPage).view, modifier)

    override fun newCamera(): Camera? = web.newCamera()?.let(::CameraOnIos)

    @Composable
    override fun CameraView(camera: Camera, modifier: Modifier) = UIKitView(
        factory = { (camera as CameraOnIos).ios.view },
        modifier = modifier,
        properties = UIKitInteropProperties(interactionMode = null, isNativeAccessibilityEnabled = false),
    )

    override fun pickMedia(chosen: () -> Unit, done: (Shot?) -> Unit) = web.pickMedia(object : IosPicked {
        override fun cancelled() = Unit
        override fun chosen() = chosen()
        override fun done(data: NSData?, video: Boolean, sound: Boolean) =
            done(data?.let { Shot(it.toByteArray(), video, mirror = false, sound = sound, whole = true) })
    })

    override fun newVoiceRecorder(): VoiceRecorder = object : VoiceRecorder {
        val ios = web.newVoiceRecorder()
        override fun start() = ios.start()
        override fun stop(done: (ByteArray?, Long) -> Unit) = ios.stop(media { data, ms -> done(data, ms) })
        override fun cancel() = ios.cancel()
    }

    override fun askForCamera(microphone: Boolean, done: (camera: Boolean, microphone: Boolean) -> Unit) =
        web.askForCamera(microphone, object : IosAllowed {
            override fun done(camera: Boolean, microphone: Boolean) = done(camera, microphone)
        })

    override fun askForMicrophone(done: (Boolean) -> Unit) =
        web.askForMicrophone(object : IosAllowed {
            override fun done(camera: Boolean, microphone: Boolean) = done(microphone)
        })

    override fun hapticTap() = web.hapticTap()
    override fun setIconMenu(apps: List<Platform>) = web.setIconMenu(apps.map { it.id }, apps.map { it.name })

    /** WebKit shows full-screen video itself. */
    @Composable
    override fun FullscreenVideo(page: Page) = Unit

    @Composable
    override fun PopupView(popup: Popup, modifier: Modifier) = Web(popup.view as UIView, modifier)

    /** Touches go straight to the page, without Compose holding them back to see who wants them. */
    @Composable
    private fun Web(view: UIView, modifier: Modifier) = UIKitView(
        factory = { view },
        modifier = modifier,
        properties = UIKitInteropProperties(
            interactionMode = UIKitInteropInteractionMode.NonCooperative,
            isNativeAccessibilityEnabled = true,
        ),
    )

    /** The final height, not the animated one, as on Android: the page shrinks once and its header stays on screen. */
    @Composable
    override fun pageInsets(): WindowInsets = WindowInsets.systemBars.union(WindowInsets(bottom = keyboard.dp))

    @Composable
    override fun BarIcons(darkOnTop: Boolean, darkOnBottom: Boolean) = SideEffect { web.setBarIcons(darkOnTop) }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray = ByteArray(length.toInt()).also { out ->
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

private fun media(then: (ByteArray?, Long) -> Unit) = object : IosMediaDone {
    override fun done(data: NSData?, ms: Long) = then(data?.toByteArray(), ms)
}

/** The Swift camera, with its state where Compose can watch it. */
private class CameraOnIos(val ios: IosCamera) : Camera {
    override val state = CameraState()
    private val events = object : IosCameraEvents {
        override fun changed(front: Boolean, ready: Boolean, failed: Boolean, zoom: Double, minZoom: Double, maxZoom: Double, stops: List<Double>, hasFlash: Boolean) {
            state.front = front
            state.ready = ready
            state.failed = failed
            state.zoom = zoom.toFloat()
            state.minZoom = minZoom.toFloat()
            state.maxZoom = maxZoom.toFloat()
            state.stops = stops.map { it.toFloat() }
            state.hasFlash = hasFlash
        }
    }

    override fun start(front: Boolean) = ios.start(front, events)
    override fun flip() = ios.flip()
    override fun zoomTo(zoom: Float) = ios.zoomTo(zoom.toDouble())
    override fun takePhoto(done: (Shot?) -> Unit) =
        ios.takePhoto(state.flash && !state.front, media { data, _ -> done(data?.let { Shot(it, video = false, mirror = false) }) })

    private var sound = false

    override fun startVideo(withSound: Boolean): Boolean =
        ios.startVideo(withSound, state.flash && !state.front).also { if (it) { state.recording = true; sound = withSound } }

    override fun stopVideo(done: (Shot?) -> Unit) = ios.stopVideo(media { data, ms ->
        state.recording = false
        done(data?.takeIf { ms > 300 }?.let { Shot(it, video = true, mirror = false, durationMs = ms, sound = sound) })
    })

    override fun stop() {
        state.recording = false
        ios.stop()
    }
}
