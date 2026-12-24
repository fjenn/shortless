import XCTest

/// Real taps, signed out. One class per group, so a group can run by itself.
class FlowTests: XCTestCase {
    var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchArguments = ["-resetDefaults", "-eye.hintsShown", "3", "-welcomed", "YES"]
    }

    var web: XCUIElement { app.webViews.firstMatch }

    var eye: XCUIElement { app.descendants(matching: .any)["eyeButton"].firstMatch }

    /// Any element with exactly this label.
    func named(_ label: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", label)).firstMatch
    }

    func back() { app.buttons["Back"].firstMatch.tap() }

    /// Sites ask about cookies in some countries; refuse the optional ones, as a careful person would.
    func refuseCookies() {
        let refuse = web.buttons.matching(NSPredicate(format: "label IN %@", ["Reject all", "Refuse non-essential cookies"])).firstMatch
        if refuse.waitForExistence(timeout: 12) {
            if !refuse.isHittable { web.swipeUp() }
            refuse.tap()
            sleep(3)
        }
    }

    func swipeFromLeftEdge() {
        let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.002, dy: 0.5))
        from.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.5)), withVelocity: .fast, thenHoldForDuration: 0)
    }

    func shot(_ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name
        a.lifetime = .keepAlways
        add(a)
    }

    func post(_ id: String, _ inner: String) -> String {
        "<article><a href='/someone/p/\(id)/'>photo \(id)</a>\(inner)</article>"
    }
}
