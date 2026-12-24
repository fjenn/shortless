import Shared
import UIKit
import WebKit

/// Without Safari's bar of arrows above the keyboard, which no app has and which covers the message box in chats.
private final class PlainWebView: WKWebView {
    override var inputAccessoryView: UIView? { nil }
}

/// One long-lived WKWebView. Only the WebKit side is here: where the page
/// may go and what the app shows about it is decided in WebSession.kt.
final class WebPage: NSObject, IosPage {
    /// Nil once closed: Kotlin and Swift holding each other is a cycle nobody else would break.
    private var events: (any PageEvents)?
    private let host: String
    private var windows: [PopupWindow] = []
    private let webView: WKWebView
    private var observations: [NSKeyValueObservation] = []
    private let refresh = UIRefreshControl()

    var view: UIView { webView }
    var url: String? { webView.url?.absoluteString }

    init(spec: PageSpec, events: any PageEvents) {
        self.events = events
        host = spec.host

        let config = WKWebViewConfiguration()
        config.websiteDataStore = .default() // keeps you signed in
        config.allowsInlineMediaPlayback = true
        if spec.soundWithoutTap { config.mediaTypesRequiringUserActionForPlayback = [] }
        // Present as mobile Safari so sites serve their normal mobile pages
        // and Google sign-in doesn't refuse an embedded browser.
        config.applicationNameForUserAgent = "Version/26.0 Mobile/15E148 Safari/604.1"
        if spec.desktopSite { config.defaultWebpagePreferences.preferredContentMode = .desktop }
        config.userContentController.addUserScript(WKUserScript(
            source: spec.script, injectionTime: .atDocumentStart, forMainFrameOnly: true
        ))

        // Screen-sized from the start: a page can load off screen before it's
        // shown, and a zero-width page would lay out wrong.
        let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        webView = PlainWebView(frame: scene?.screen.bounds ?? CGRect(x: 0, y: 0, width: 390, height: 844), configuration: config)
        if spec.desktopSite {
            webView.customUserAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        }
        super.init()

        config.userContentController.add(WeakScriptHandler(self), name: "sanscroll")
        webView.navigationDelegate = self
        webView.uiDelegate = self
        webView.allowsBackForwardNavigationGestures = true
        webView.allowsLinkPreview = false // it would show pages the filters block
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        #if DEBUG
        webView.isInspectable = true // Safari > Develop > [device]
        #endif

        refresh.tintColor = UIColor(named: "Ink")
        refresh.addAction(UIAction { [weak self] _ in
            self?.webView.reload()
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { self?.refresh.endRefreshing() }
        }, for: .valueChanged)
        webView.scrollView.refreshControl = refresh

        observations = [
            webView.observe(\.estimatedProgress) { [weak self] web, _ in self?.events?.onProgress(progress: Float(web.estimatedProgress)) },
            webView.observe(\.isLoading) { [weak self] web, _ in self?.events?.onLoading(loading: web.isLoading) },
            webView.observe(\.canGoBack) { [weak self] _, _ in self?.reportDepth() },
            webView.observe(\.url) { [weak self] _, _ in self?.reportDepth() },
        ]

        if let html = spec.testPage {
            webView.loadHTMLString(html, baseURL: URL(string: spec.url))
        } else {
            load(url: spec.url)
        }
    }

    func load(url: String) {
        if let url = URL(string: url) { webView.load(URLRequest(url: url)) }
    }

    func reload() { webView.reload() }
    func goBack() { webView.goBack() }
    func allowSwipeBack(allowed: Bool) { webView.allowsBackForwardNavigationGestures = allowed }
    func allowRefresh(allowed: Bool) { webView.scrollView.refreshControl = allowed ? refresh : nil }
    private func reportDepth() { events?.onDepth(pagesBehind: Int32(webView.backForwardList.backList.count)) }
    func pause() {
        webView.pauseAllMediaPlayback()
        webView.setCameraCaptureState(.none)
        webView.setMicrophoneCaptureState(.none)
    }
    func resume() {}
    func setReadable(readable: Bool) { webView.accessibilityElementsHidden = !readable }
    func whenDrawn(done: @escaping () -> Void) { done() }

    func run(script: String, done: @escaping (String?) -> Void) {
        webView.evaluateJavaScript(script) { result, _ in done(result.map { "\($0)" }) }
    }

    func close() {
        guard events != nil else { return }
        events = nil
        observations = []
        windows.forEach { $0.close() }
        windows = []
        webView.navigationDelegate = nil
        webView.uiDelegate = nil
        webView.configuration.userContentController.removeAllScriptMessageHandlers()
        webView.configuration.userContentController.removeAllUserScripts()
        webView.stopLoading()
        webView.loadHTMLString("", baseURL: nil) // ends the site's own scripts now, not when the memory goes
        webView.removeFromSuperview()
    }

    // MARK: Edge colours

    /// Pixels, not CSS: pages often paint headers with images or gradients
    /// that getComputedStyle can't see.
    func readEdges(done: @escaping (KotlinInt, KotlinInt) -> Void) {
        let scroll = webView.scrollView
        let height = webView.bounds.height
        // A snapshot costs a frame; never take one mid-scroll.
        guard webView.window != nil, height > 8, !scroll.isTracking, !scroll.isDragging, !scroll.isDecelerating else { return }
        edge(at: 2) { top in
            self.edge(at: height - 3) { bottom in done(KotlinInt(int: top), KotlinInt(int: bottom)) }
        }
    }

    private func edge(at y: CGFloat, done: @escaping (Int32) -> Void) {
        let config = WKSnapshotConfiguration()
        config.rect = CGRect(x: 0, y: y, width: webView.bounds.width, height: 1)
        config.snapshotWidth = 48
        config.afterScreenUpdates = false
        webView.takeSnapshot(with: config) { image, _ in done(image?.cgImage.flatMap(Self.commonColour) ?? -1) }
    }

    private static func commonColour(in image: CGImage) -> Int32? {
        let width = image.width
        var pixels = [UInt8](repeating: 0, count: width * 4)
        guard let context = CGContext(
            data: &pixels, width: width, height: 1, bitsPerComponent: 8, bytesPerRow: width * 4,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else { return nil }
        context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: 1))
        var counts: [Int32: Int] = [:]
        for i in 0..<width {
            counts[Int32(pixels[i * 4]) << 16 | Int32(pixels[i * 4 + 1]) << 8 | Int32(pixels[i * 4 + 2]), default: 0] += 1
        }
        return counts.max { $0.value < $1.value }?.key
    }
}

// MARK: - Navigation

extension WebPage: WKNavigationDelegate, WKUIDelegate {
    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping @MainActor (WKNavigationActionPolicy) -> Void) {
        guard let events else { return decisionHandler(.cancel) }
        guard let url = action.request.url else { return decisionHandler(.allow) }
        // Reloading the page you are on, which may be one you were let into.
        if action.navigationType == .reload, url == webView.url { return decisionHandler(.allow) }
        let mainFrame = action.targetFrame?.isMainFrame ?? true
        guard events.allows(url: url.absoluteString, mainFrame: mainFrame) else { return decisionHandler(.cancel) }
        // A tapped link to another domain can be handed to a matching native
        // app (youtu.be opens YouTube). Loads the app starts itself never
        // are, so restart those here to stay in this window.
        if mainFrame, action.navigationType == .linkActivated, url.host != webView.url?.host, action.request.httpMethod == "GET" {
            decisionHandler(.cancel)
            webView.load(action.request)
            return
        }
        decisionHandler(.allow)
    }

    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for action: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        let url = action.request.url?.absoluteString ?? ""
        let sized = windowFeatures.width != nil || windowFeatures.height != nil
        // Sign-in windows and windows opened at a set size are shown. One
        // without an address yet waits for it. Ordinary links that ask for a
        // new tab open in place.
        guard sized || url.isEmpty || url == "about:blank" || Popup.companion.isSignIn(url: url) else {
            events?.openHere(url: url)
            return nil
        }
        let window = PopupWindow(configuration: configuration)
        windows.append(window)
        window.onShow = { [weak self] in self?.events?.onPopup(popup: $0) }
        window.onOpenHere = { [weak self] in self?.events?.openHere(url: $0) }
        window.onClose = { [weak self] window, shown in
            self?.windows.removeAll { $0 === window }
            if shown { self?.events?.onPopup(popup: nil) }
        }
        if sized || Popup.companion.isSignIn(url: url) { window.show() }
        return window.webView
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { events?.onFinished() }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        let code = (error as NSError).code
        // Cancelled loads (our own blocking, or a newer tap) aren't failures.
        guard code != NSURLErrorCancelled, code != 102 /* frame load interrupted */ else { return }
        let offline = [NSURLErrorNotConnectedToInternet, NSURLErrorNetworkConnectionLost,
                       NSURLErrorDataNotAllowed, NSURLErrorInternationalRoamingOff].contains(code)
        let url = (error as NSError).userInfo[NSURLErrorFailingURLStringErrorKey] as? String
        events?.onFailed(url: url, offline: offline, lost: false)
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { events?.onGone() }
}

extension WebPage: WKScriptMessageHandler {
    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        // Every frame has this handler, ads too.
        let from = message.frameInfo.securityOrigin.host
        guard message.frameInfo.isMainFrame, from == host || from.hasSuffix("." + host),
              JSONSerialization.isValidJSONObject(message.body),
              let data = try? JSONSerialization.data(withJSONObject: message.body),
              let json = String(data: data, encoding: .utf8) else { return }
        events?.onMessage(json: json)
    }
}

/// WKUserContentController retains its handlers; this breaks the cycle.
private final class WeakScriptHandler: NSObject, WKScriptMessageHandler {
    weak var target: WKScriptMessageHandler?
    init(_ target: WKScriptMessageHandler) { self.target = target }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        target?.userContentController(controller, didReceive: message)
    }
}

// MARK: - Dialogs

/// alert(), confirm() and prompt(), which WebKit leaves to the app. Without
/// these every confirm() answers "no".
@MainActor private func ask(_ webView: WKWebView, _ frame: WKFrameInfo, _ message: String, text: String? = nil, cancel: Bool,
                 answer: @escaping @MainActor (Bool, String?) -> Void) {
    var top = webView.window?.rootViewController
    while let next = top?.presentedViewController { top = next }
    guard let top, !top.isBeingDismissed else { return answer(false, nil) }
    let alert = UIAlertController(title: frame.securityOrigin.host, message: message, preferredStyle: .alert)
    if let text { alert.addTextField { $0.text = text } }
    if cancel { alert.addAction(UIAlertAction(title: "Cancel", style: .cancel) { _ in answer(false, nil) }) }
    alert.addAction(UIAlertAction(title: "OK", style: .default) { [weak alert] _ in answer(true, alert?.textFields?.first?.text) })
    top.present(alert, animated: true)
}

@MainActor extension WebPage {
    /// Asks once per site, then remembers a yes like a browser does, so Snapchat
    /// doesn't ask for the camera on every visit. Same as on Android.
    func webView(_ webView: WKWebView, requestMediaCapturePermissionFor origin: WKSecurityOrigin, initiatedByFrame frame: WKFrameInfo,
                 type: WKMediaCaptureType, decisionHandler: @escaping @MainActor (WKPermissionDecision) -> Void) {
        let kinds: [String] = switch type {
        case .camera: ["camera"]
        case .microphone: ["microphone"]
        default: ["camera", "microphone"]
        }
        let keys = kinds.map { "recording.\(origin.protocol)://\(origin.host) \($0)" }
        if keys.allSatisfy({ UserDefaults.standard.bool(forKey: $0) }) { return decisionHandler(.grant) }
        var top = webView.window?.rootViewController
        while let next = top?.presentedViewController { top = next }
        guard let top, !top.isBeingDismissed else { return decisionHandler(.deny) }
        let site = origin.host.hasPrefix("www.") ? String(origin.host.dropFirst(4)) : origin.host
        let alert = UIAlertController(title: nil, message: "Allow “\(site)” to use your \(kinds.joined(separator: " and "))?", preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "Don’t Allow", style: .cancel) { _ in decisionHandler(.deny) })
        alert.addAction(UIAlertAction(title: "Allow", style: .default) { _ in
            keys.forEach { UserDefaults.standard.set(true, forKey: $0) }
            decisionHandler(.grant)
        })
        top.present(alert, animated: true)
    }

    func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping @MainActor () -> Void) {
        ask(webView, frame, message, cancel: false) { _, _ in completionHandler() }
    }

    func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping @MainActor (Bool) -> Void) {
        ask(webView, frame, message, cancel: true) { yes, _ in completionHandler(yes) }
    }

    func webView(_ webView: WKWebView, runJavaScriptTextInputPanelWithPrompt prompt: String, defaultText: String?,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping @MainActor (String?) -> Void) {
        ask(webView, frame, prompt, text: defaultText ?? "", cancel: true) { yes, text in completionHandler(yes ? text : nil) }
    }
}

// MARK: - Sign-in windows

/// The web view of a Popup. WebKit requires the configuration it hands over
/// to be used as is, apart from the content controller: the filters don't
/// belong here.
private final class PopupWindow: NSObject, WKNavigationDelegate, WKUIDelegate {
    let webView: WKWebView
    var onShow: ((Popup) -> Void)?
    var onOpenHere: ((String) -> Void)?
    var onClose: ((PopupWindow, Bool) -> Void)?
    private var popup: Popup?
    private var isOpen = true

    init(configuration: WKWebViewConfiguration) {
        configuration.userContentController = WKUserContentController()
        webView = PlainWebView(frame: .zero, configuration: configuration)
        super.init()
        webView.navigationDelegate = self
        webView.uiDelegate = self
        webView.allowsLinkPreview = false
        // One that never goes anywhere would stay behind unseen.
        DispatchQueue.main.asyncAfter(deadline: .now() + 20) { [weak self] in
            if let self, self.popup == nil { self.close() }
        }
    }

    func show() {
        guard isOpen, popup == nil else { return }
        let popup = Popup(view: webView) { [weak self] in self?.close() }
        self.popup = popup
        onShow?(popup)
    }

    func close() {
        guard isOpen else { return }
        isOpen = false
        webView.navigationDelegate = nil
        webView.uiDelegate = nil
        webView.evaluateJavaScript("window.close()") // tells the page that opened it
        onClose?(self, popup != nil)
        popup = nil
        onShow = nil
        onOpenHere = nil
        onClose = nil
    }

    func webViewDidClose(_ webView: WKWebView) { close() }

    // The address of what is on screen, not of what is still loading.
    func webView(_ webView: WKWebView, didCommit navigation: WKNavigation!) { popup?.host = webView.url?.host ?? "" }

    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping @MainActor (WKNavigationActionPolicy) -> Void) {
        let url = action.request.url?.absoluteString ?? "about:blank"
        let scheme = action.request.url?.scheme?.lowercased() ?? "about"
        guard ["https", "http", "about", "blob", "data"].contains(scheme) else { return decisionHandler(.cancel) }
        if popup == nil, action.targetFrame?.isMainFrame ?? true, scheme != "about" {
            guard Popup.companion.isSignIn(url: url) else {
                decisionHandler(.cancel)
                onOpenHere?(url)
                return close()
            }
            show()
        }
        decisionHandler(.allow)
    }

    func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping @MainActor () -> Void) {
        ask(webView, frame, message, cancel: false) { _, _ in completionHandler() }
    }

    func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping @MainActor (Bool) -> Void) {
        ask(webView, frame, message, cancel: true) { yes, _ in completionHandler(yes) }
    }
}
