import XCTest

/// The app's own screens.
final class AppTests: FlowTests {
    func testFirstRun() {
        app.launchArguments = ["-resetDefaults"]
        app.launch()
        XCTAssertTrue(app.buttons["Choose your apps"].waitForExistence(timeout: 8))
        sleep(1)
        shot("welcome-1")
        app.buttons["Choose your apps"].tap()
        XCTAssertTrue(app.buttons["Start"].waitForExistence(timeout: 5))
        for name in ["Reddit", "LinkedIn", "TikTok"] { XCTAssertFalse(named(name).exists) }
        named("Snapchat").tap()
        sleep(1)
        shot("welcome-2")
        app.buttons["Start"].tap()
        sleep(2)
        XCTAssertTrue(app.buttons["Snapchat"].exists)
        XCTAssertTrue(app.buttons["Filters and settings"].isHittable)
        shot("welcome-3")
    }

    func testHoldToMoveAndRemove() {
        app.launchArguments += ["-app.x.shown", "YES", "-app.snapchat.shown", "YES"]
        app.launch()
        let tile = { (name: String) in self.app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch }
        XCTAssertTrue(tile("Instagram").waitForExistence(timeout: 10))
        sleep(1)
        tile("Instagram").press(forDuration: 1, thenDragTo: tile("Snapchat"), withVelocity: .slow, thenHoldForDuration: 0.5)
        sleep(1)
        shot("home-moved")
        XCTAssertFalse(app.buttons["Remove"].exists, "the menu should close once you drag")
        XCTAssertGreaterThan(tile("Instagram").frame.minY, tile("YouTube").frame.maxY)
        tile("YouTube").press(forDuration: 1)
        XCTAssertTrue(app.buttons["Remove"].waitForExistence(timeout: 3))
        shot("home-menu")
        app.buttons["Remove"].tap()
        XCTAssertTrue(app.buttons["Undo"].waitForExistence(timeout: 3))
        sleep(1)
        shot("home-undo")
        XCTAssertFalse(tile("YouTube").exists)
        app.buttons["Undo"].tap()
        XCTAssertTrue(tile("YouTube").waitForExistence(timeout: 3))
    }

    func testEveryAppOnHome() {
        app.launch()
        app.buttons["Filters and settings"].tap()
        for name in ["Facebook", "X", "Snapchat"] {
            XCTAssertTrue(app.buttons["Add " + name].waitForExistence(timeout: 5))
            app.buttons["Add " + name].tap()
        }
        shot("settings-all")
        app.buttons["Instagram"].tap()
        sleep(1)
        shot("filters-instagram")
        back()
        sleep(1)
        back()
        sleep(1)
        shot("home-all")
    }

    /// A week of made-up minutes.
    private func seedWeek() {
        func day(_ ago: Int) -> String {
            let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"
            return f.string(from: Calendar.current.date(byAdding: .day, value: -ago, to: .now)!)
        }
        let days = [0: (1500, 900), 1: (3000, 1260), 2: (600, 0), 3: (4200, 2400), 5: (1800, 600), 6: (2700, 300)]
        let json = days.map { "\"\(day($0.key))\":{\"instagram\":\($0.value.0),\"youtube\":\($0.value.1)}" }.joined(separator: ",")
        app.launchArguments += ["-usage.days", "\"" + "{\(json)}".replacingOccurrences(of: "\"", with: "\\\"") + "\""]
    }

    func testHistory() {
        seedWeek()
        app.launch()
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'on social apps today'")).firstMatch.tap()
        let yesterday = app.buttons["Yesterday, 1h 11m"]
        XCTAssertTrue(yesterday.waitForExistence(timeout: 5))
        sleep(1)
        shot("history")
        yesterday.tap()
        sleep(1)
        shot("history-yesterday")
    }

    /// The pictures for the App Store and opena.tech: only our own screens, nobody's account.
    func testStorePictures() {
        seedWeek()
        for id in ["facebook", "x", "snapchat"] { app.launchArguments += ["-app.\(id).shown", "YES"] }
        app.launch()
        XCTAssertTrue(app.buttons["Snapchat"].waitForExistence(timeout: 5))
        sleep(1)
        shot("store-home")
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'on social apps today'")).firstMatch.tap()
        sleep(2)
        shot("store-time")
        back()
        app.buttons["Filters and settings"].tap()
        app.buttons["Instagram"].tap()
        sleep(1)
        shot("store-filters")
    }

    func testAddAndRemoveAnApp() {
        app.launch()
        app.buttons["Filters and settings"].tap()
        XCTAssertTrue(app.buttons["Add Snapchat"].waitForExistence(timeout: 5))
        app.buttons["Add Snapchat"].tap()
        sleep(1)
        back()
        let tile = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Snapchat'")).firstMatch
        XCTAssertTrue(tile.waitForExistence(timeout: 5))
        shot("home-three")
        app.buttons["Filters and settings"].tap()
        XCTAssertTrue(tile.waitForExistence(timeout: 5))
        sleep(1)
        tile.tap()
        let show = app.switches["Show on the home screen"]
        XCTAssertTrue(show.waitForExistence(timeout: 5))
        while !show.isHittable { app.swipeUp() }
        show.tap()
        sleep(1)
        shot("filters-off-home")
        back()
        XCTAssertTrue(app.buttons["Add Snapchat"].waitForExistence(timeout: 5))
    }

    func testPrivacyIsInTheAppAndHelpOpensASheet() {
        app.launch()
        app.buttons["Filters and settings"].tap()
        XCTAssertTrue(named("Version 1.1").waitForExistence(timeout: 5))
        while !named("Privacy").exists || !named("Privacy").isHittable { app.swipeUp() }
        let count = app.switches["Count my use"]
        while !count.exists || !count.isHittable { app.swipeUp() }
        XCTAssertEqual(count.value as? String, "1")
        count.tap()
        XCTAssertEqual(count.value as? String, "0")
        count.tap()
        shot("settings-about")
        named("Privacy").tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'We count how many people use Shortless'")).firstMatch.waitForExistence(timeout: 5))
        sleep(1)
        shot("privacy")
        back()
        sleep(1)
        named("Report a problem").tap()
        XCTAssertTrue(app.buttons["Done"].waitForExistence(timeout: 10) || app.buttons["Close"].exists)
    }

    /// The same gesture on the app's own pages.
    func testSwipeBackFromSettings() {
        app.launch()
        app.buttons["Filters and settings"].tap()
        XCTAssertTrue(named("Settings").waitForExistence(timeout: 5))
        sleep(1)
        swipeFromLeftEdge()
        sleep(1)
        XCTAssertFalse(named("Settings").exists)
        XCTAssertTrue(app.buttons["Filters and settings"].isHittable)
    }

    /// Holding the app's icon offers your apps, also when Shortless isn't running. Slow: the home screen takes its time to settle.
    func testHoldingTheIconOpensAnApp() {
        // Through the real first run: from the icon the app starts without the tests' options.
        app.launchArguments = ["-resetDefaults"]
        app.launch()
        XCTAssertTrue(app.buttons["Choose your apps"].waitForExistence(timeout: 8))
        sleep(1)
        app.buttons["Choose your apps"].tap()
        XCTAssertTrue(app.buttons["Start"].waitForExistence(timeout: 5))
        sleep(1)
        app.buttons["Start"].tap()
        XCTAssertTrue(app.buttons["Filters and settings"].waitForExistence(timeout: 10))
        let phone = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let name = "YouTube"
        XCUIDevice.shared.press(.home)
        sleep(1)
        app.terminate()
        let icon = phone.icons["Shortless"].firstMatch
        if !icon.isHittable { phone.swipeLeft() }
        XCTAssertTrue(icon.waitForExistence(timeout: 5))
        icon.press(forDuration: 1.5)
        let item = phone.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
        XCTAssertTrue(item.waitForExistence(timeout: 5))
        let menu = XCTAttachment(screenshot: phone.screenshot())
        menu.name = "icon-menu-" + name
        menu.lifetime = .keepAlways
        add(menu)
        item.tap()
        XCTAssertTrue(eye.waitForExistence(timeout: 20))
        sleep(4)
        shot("icon-opened-" + name)
    }
}
