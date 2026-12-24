import AVFoundation
import CryptoKit
import SafariServices
import Shared
import WebKit

/// What the shared app asks of iOS (IosWeb in IosOs.kt).
final class Web: IosWeb {
    private weak var root: RootController?
    init(root: RootController) {
        self.root = root
        // Your sign-ins stay out of backups, as on Android.
        let library = FileManager.default.urls(for: .libraryDirectory, in: .userDomainMask)[0]
        for name in ["WebKit", "Cookies", "HTTPStorages"] {
            var folder = library.appendingPathComponent(name, isDirectory: true)
            try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? folder.setResourceValues(values)
        }
    }

    func doNewPage(spec: PageSpec, events: any PageEvents) -> any IosPage {
        WebPage(spec: spec, events: events)
    }

    func clearSiteData(done: @escaping () -> Void) {
        WKWebsiteDataStore.default().removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) { done() }
    }

    /// Links to other sites open in a Safari sheet instead of leaving the app.
    func openWebsite(url: String) {
        guard let url = URL(string: url), let root, root.presentedViewController == nil else { return }
        root.present(SFSafariViewController(url: url), animated: true)
    }

    func openLink(url: String) {
        if let url = URL(string: url) { UIApplication.shared.open(url) }
    }

    func isSigned(data: Data, signature: Data, publicKey: Data) -> Bool {
        guard let key = try? Curve25519.Signing.PublicKey(rawRepresentation: publicKey) else { return false }
        return key.isValidSignature(signature, for: data)
    }

    func setBarIcons(dark: Bool) {
        root?.setBarStyle(dark ? .darkContent : .lightContent)
    }

    func doNewCamera() -> (any IosCamera)? {
        Camera()
    }

    func pickMedia(picked: any IosPicked) {
        guard let root, root.presentedViewController == nil else { return picked.cancelled() }
        LibraryPicker.show(over: root, picked: picked)
    }

    func doNewVoiceRecorder() -> any IosVoiceRecorder { VoiceRecorder() }

    func askForCamera(microphone: Bool, done: any IosAllowed) {
        AVCaptureDevice.requestAccess(for: .video) { camera in
            let answer = { (mic: Bool) in DispatchQueue.main.async { done.done(camera: camera, microphone: mic) } }
            if microphone && camera { AVCaptureDevice.requestAccess(for: .audio, completionHandler: answer) } else { answer(false) }
        }
    }

    func askForMicrophone(done: any IosAllowed) {
        // Asked while the button is held: the answer comes after it was let go, so a first time only asks.
        let first = AVCaptureDevice.authorizationStatus(for: .audio) == .notDetermined
        AVCaptureDevice.requestAccess(for: .audio) { allowed in
            DispatchQueue.main.async { done.done(camera: false, microphone: allowed && !first) }
        }
    }

    func setIconMenu(ids: [String], names: [String]) {
        UIApplication.shared.shortcutItems = zip(ids, names).map { UIApplicationShortcutItem(type: $0, localizedTitle: $1, localizedSubtitle: nil, icon: .init(systemImageName: "arrow.up.forward.app")) }
    }

    func hapticTap() {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
    }
}
