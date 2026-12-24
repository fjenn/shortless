import XCTest

/// The real sites, signed out.
final class SiteTests: FlowTests {
    /// Swiping back goes back inside the site first, then to the home screen.
    func testSwipeBack() {
        app.launchArguments += ["-open", "youtube"]
        app.launch()
        refuseCookies()
        let search = web.links["Search without signing in"]
        XCTAssertTrue(search.waitForExistence(timeout: 30))
        sleep(1)
        search.tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 8))
        shot("swipe-keyboard")
        app.typeText("big buck bunny\n")
        let video = web.links.matching(NSPredicate(format: "label CONTAINS[c] 'bunny'")).firstMatch
        XCTAssertTrue(video.waitForExistence(timeout: 20))
        for step in 1...5 {
            swipeFromLeftEdge()
            sleep(2)
            shot("swipe-\(step)")
            if app.buttons["Filters and settings"].exists { return XCTAssertGreaterThan(step, 1, "the first swipe should stay in the site") }
        }
        XCTFail("never got home")
    }

    /// The real X page, up to Google's own sign-in form. Never signs in.
    func testXContinueWithGoogleOpensGoogle() {
        app.launchArguments += ["-open", "x"]
        if let p = ProcessInfo.processInfo.environment["PROBE"] { app.launchArguments += ["-probeLoop", "YES", "-probe64", p] }
        app.launch()
        refuseCookies()
        let signIn = web.links["Sign in"]
        XCTAssertTrue(signIn.waitForExistence(timeout: 30))
        sleep(2)
        signIn.tap()
        XCTAssertTrue(web.buttons["Continue with phone"].waitForExistence(timeout: 20))
        sleep(4) // Google's button loads in its own frame
        shot("x-login")
        // Google's button is a frame without a name; it sits right under this one, keyboard or not.
        web.buttons["Continue with phone"].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).withOffset(CGVector(dx: 0, dy: 66)).tap()
        sleep(6)
        shot("x-after-tap")
        if ProcessInfo.processInfo.environment["PROBE"] != nil {
            web.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.357)).tap()
            sleep(8); shot("x-after-apple")
        }
        XCTAssertTrue(named("accounts.google.com").waitForExistence(timeout: 15))
        sleep(4)
        shot("x-google")
    }

    func testYouTubeSearchFromTheSignedOutCard() {
        app.launch()
        app.buttons["YouTube"].tap()
        refuseCookies()
        let search = web.links["Search without signing in"]
        XCTAssertTrue(search.waitForExistence(timeout: 30))
        search.tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 8), "keyboard should be up")
        shot("yt-search-open")
        app.typeText("big buck bunny\n")
        XCTAssertTrue(web.links.matching(NSPredicate(format: "label CONTAINS[c] 'bunny'")).firstMatch.waitForExistence(timeout: 20))
        shot("yt-results")
        eye.tap()
        XCTAssertTrue(app.buttons["Filters and settings"].waitForExistence(timeout: 5))
        shot("home-after")
    }

    func testAShortLinkOpensAsANormalVideo() {
        app.launchArguments += ["-open", "youtube", "-url", "https://m.youtube.com/shorts/aqz-KE-bpKQ"]
        app.launch()
        XCTAssertTrue(web.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] 'Big Buck Bunny'")).firstMatch.waitForExistence(timeout: 30))
        sleep(3)
        shot("yt-short-as-video")
    }

    func testYouTubeVideoShrinksIntoAMiniPlayer() {
        app.launchArguments += ["-open", "youtube", "-url", "https://m.youtube.com/watch?v=aqz-KE-bpKQ"]
        app.launch()
        refuseCookies()
        XCTAssertTrue(web.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] 'Big Buck Bunny'")).firstMatch.waitForExistence(timeout: 30))
        sleep(3)
        let window = app.windows.firstMatch
        window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2))
            .press(forDuration: 0.05, thenDragTo: window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)), withVelocity: .fast, thenHoldForDuration: 0)
        let close = app.buttons["Close video"]
        XCTAssertTrue(close.waitForExistence(timeout: 8))
        sleep(3)
        shot("yt-mini")
        app.buttons["Open video"].tap()
        sleep(2)
        XCTAssertFalse(close.exists)
        shot("yt-mini-opened")
        window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2))
            .press(forDuration: 0.05, thenDragTo: window.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)), withVelocity: .fast, thenHoldForDuration: 0)
        XCTAssertTrue(close.waitForExistence(timeout: 8))
        close.tap()
        sleep(2)
        XCTAssertFalse(close.exists)
        shot("yt-mini-closed")
        // The page browsed under it is the site now, and still answers.
        XCTAssertTrue(web.exists)
        eye.tap()
        XCTAssertTrue(app.buttons["Filters and settings"].waitForExistence(timeout: 5))
    }

    /// A changed filter must work on an app that is already open.
    func testFilterChangeAppliesToAnOpenApp() {
        app.launch()
        app.buttons["YouTube"].tap()
        refuseCookies()
        XCTAssertTrue(web.links["Search without signing in"].waitForExistence(timeout: 30))
        eye.tap()
        app.buttons["Filters and settings"].tap()
        let row = app.buttons["YouTube"]
        XCTAssertTrue(named("Settings").waitForExistence(timeout: 5))
        let found = row.waitForExistence(timeout: 5)
        shot("settings-after-app")
        XCTAssertTrue(found, "settings should open right after leaving an app")
        row.tap()
        let home = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Open on Subscriptions'")).firstMatch
        XCTAssertTrue(home.waitForExistence(timeout: 5))
        home.tap()
        sleep(1)
        shot("filters-youtube")
        back()
        sleep(1)
        back()
        sleep(1)
        app.buttons["YouTube"].tap()
        sleep(6)
        shot("filter-applied")
        // Home is the Subscriptions page now; signed out, both show the sign-in card.
        XCTAssertTrue(web.links["Search without signing in"].waitForExistence(timeout: 20))
        eye.tap()
        app.buttons["Filters and settings"].tap()
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        row.tap()
        XCTAssertEqual((app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Open on Subscriptions'")).firstMatch.value as? String), "1")
    }

    func testFailedLoadCanBeRetried() {
        app.launchArguments += ["-open", "youtube", "-url", "https://does-not-exist.youtube.com/"]
        app.launch()
        let retry = app.buttons["Try again"]
        XCTAssertTrue(retry.waitForExistence(timeout: 20))
        sleep(1)
        shot("load-failed")
        retry.tap()
        refuseCookies()
        XCTAssertTrue(web.links["Search without signing in"].waitForExistence(timeout: 30))
    }

    /// X's links go through a page that only sends you on; it must not be what you come back to.
    func testALinkToAnotherSiteComesBackToWhereYouWere() {
        app.launchArguments += ["-open", "x", "-url", "https://x.com/BBCWorld"]
        app.launch()
        let link = web.links.matching(NSPredicate(format: "label CONTAINS 'bbc.com/news'")).firstMatch
        XCTAssertTrue(link.waitForExistence(timeout: 30))
        sleep(2)
        link.tap()
        let close = app.buttons.matching(NSPredicate(format: "label IN {'Done', 'Close'}")).firstMatch
        XCTAssertTrue(close.waitForExistence(timeout: 20))
        sleep(2)
        // By place: a page can have a "Close" of its own.
        app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 38, dy: 87)).tap()
        XCTAssertTrue(link.waitForExistence(timeout: 10))
        sleep(1)
        shot("back-from-link")
        XCTAssertTrue(link.isHittable)
    }

    func testAChangedFilterKeepsYourPlace() {
        app.launchArguments += ["-open", "youtube", "-url", "https://m.youtube.com/results?search_query=big+buck+bunny"]
        app.launch()
        refuseCookies()
        let result = web.links.matching(NSPredicate(format: "label CONTAINS[c] 'bunny'")).firstMatch
        XCTAssertTrue(result.waitForExistence(timeout: 30))
        sleep(1)
        eye.press(forDuration: 1)
        XCTAssertTrue(app.buttons["Filters"].waitForExistence(timeout: 5))
        sleep(1)
        shot("apps-menu")
        app.buttons["Filters"].tap()
        let comments = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'No comments'")).firstMatch
        XCTAssertTrue(comments.waitForExistence(timeout: 5))
        while !comments.isHittable { app.swipeUp() }
        comments.tap()
        sleep(1)
        back()
        XCTAssertTrue(result.waitForExistence(timeout: 30))
        sleep(1)
        shot("kept-place")
    }
}
