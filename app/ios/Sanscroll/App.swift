import SafariServices
import Shared
import UIKit

// The whole app is the shared Kotlin code. This puts it in a window and
// gives it what only iOS has: WebKit (Page.swift), Safari and the status bar.
@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    func application(_ application: UIApplication, configurationForConnecting session: UISceneSession,
                     options: UIScene.ConnectionOptions) -> UISceneConfiguration {
        let configuration = UISceneConfiguration(name: nil, sessionRole: session.role)
        configuration.delegateClass = SceneDelegate.self
        return configuration
    }
}

final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?

    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
        guard let scene = scene as? UIWindowScene else { return }
        let window = UIWindow(windowScene: scene)
        window.backgroundColor = UIColor(named: "LaunchBackground")
        let root = RootController()
        window.rootViewController = root
        window.makeKeyAndVisible()
        self.window = window
        if let picked = options.shortcutItem { root.app.open(id: picked.type) }
    }

    /// Picked from the icon's menu while the app was still running.
    func windowScene(_ windowScene: UIWindowScene, performActionFor item: UIApplicationShortcutItem, completionHandler: @escaping (Bool) -> Void) {
        (window?.rootViewController as? RootController)?.app.open(id: item.type)
        completionHandler(true)
    }
}

/// Holds the shared app and answers for the status bar, which follows the
/// colour of the open page.
final class RootController: UIViewController {
    private(set) lazy var app = IosApp(web: Web(root: self))
    private var barStyle = UIStatusBarStyle.default
    override var preferredStatusBarStyle: UIStatusBarStyle { barStyle }

    override func viewDidLoad() {
        super.viewDidLoad()
        let screen = app.controller
        addChild(screen)
        screen.view.frame = view.bounds
        screen.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(screen.view)
        screen.didMove(toParent: self)
    }

    func setBarStyle(_ style: UIStatusBarStyle) {
        guard style != barStyle else { return }
        barStyle = style
        UIView.animate(withDuration: 0.2) { self.setNeedsStatusBarAppearanceUpdate() }
    }
}
