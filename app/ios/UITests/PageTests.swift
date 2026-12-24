import XCTest

/// What the app does around a page, on made-up pages.
final class PageTests: FlowTests {
    func testFeedEndButtonWorksWithARealTap() {
        let reels = (0..<14).map { post("R\($0)", "<a href='/reels/R\($0)/'>reel</a>") }.joined()
        app.launchEnvironment["SANSCROLL_testPage"] = """
        <!doctype html><meta name=viewport content='width=device-width'><body><main>
        <div>\(post("AAA", "<p style='height:200px'>A photo from a friend</p>"))\(reels)</div>
        <div id=loader>site loader</div></main></body>
        """
        app.launchArguments += ["-open", "instagram"]
        app.launch()
        let more = web.buttons["Look for older posts"]
        XCTAssertTrue(more.waitForExistence(timeout: 15))
        XCTAssertFalse(web.staticTexts["site loader"].exists)
        sleep(1) // the loading screen fades for 0.3 s
        shot("feed-end")
        more.tap()
        XCTAssertTrue(web.staticTexts["site loader"].waitForExistence(timeout: 5))
    }

    /// Same page in the site's dark theme: the note must be readable on it.
    func testFeedEndInADarkTheme() {
        let reels = (0..<14).map { post("R\($0)", "<a href='/reels/R\($0)/'>reel</a>") }.joined()
        app.launchEnvironment["SANSCROLL_testPage"] = """
        <!doctype html><meta name=viewport content='width=device-width'><body style='background:#0c1014;color:#f5f5f5'><main>
        <div>\(post("AAA", "<p style='height:200px'>A photo from a friend</p>"))\(reels)</div></main></body>
        """
        app.launchArguments += ["-open", "instagram"]
        app.launch()
        XCTAssertTrue(web.buttons["Look for older posts"].waitForExistence(timeout: 15))
        sleep(2)
        shot("feed-end-dark")
    }

    /// The eye button leaves a sign-in form alone: in the corner, and gone while typing.
    func testEyeButtonStaysOffASignInForm() {
        app.launchEnvironment["SANSCROLL_testPage"] = """
        <!doctype html><meta name=viewport content='width=device-width'><body style='font:17px system-ui'>
        <h1>Sign in to the test site</h1><p>Enough words for the page to count as shown, so the loading screen goes away by itself.
        A few more of them, because the limit is a hundred and fifty characters.</p>
        <input type=password aria-label=secret style='display:block;width:100%;height:44px;margin-top:180px'></body>
        """
        app.launchArguments += ["-open", "instagram"]
        app.launch()
        let box = web.secureTextFields.firstMatch
        XCTAssertTrue(box.waitForExistence(timeout: 15))
        sleep(3)
        shot("sign-in-form")
        XCTAssertGreaterThan(eye.frame.minY, app.frame.height * 0.85)
        box.tap()
        sleep(2)
        shot("sign-in-typing")
        XCTAssertTrue(app.keyboards.firstMatch.exists)
        XCTAssertFalse(eye.exists)
        XCTAssertLessThan(box.frame.maxY, app.keyboards.firstMatch.frame.minY, "the password box is behind the keyboard")
    }

    /// Messages a page shouldn't send don't hurt, a question gets a real answer, and a blank
    /// window that then goes to a page opens that page in place.
    func testPageDialogsAndOddMessages() {
        app.launchEnvironment["SANSCROLL_testPage"] = """
        <!doctype html><meta name=viewport content='width=device-width'><body style='font:17px system-ui'>
        <p>Enough words for the page to count as shown, so the loading screen goes away by itself.
        A few more of them, because the limit is a hundred and fifty characters.</p>
        <iframe srcdoc='<script>try{webkit.messageHandlers.sanscroll.postMessage({type:{}});webkit.messageHandlers.sanscroll.postMessage({type:"blocked"})}catch(e){}</script>'></iframe>
        <script>try{webkit.messageHandlers.sanscroll.postMessage({type:{}});webkit.messageHandlers.sanscroll.postMessage({type:[1]})}catch(e){}</script>
        <p><button onclick="out.textContent=confirm('Delete this?')?'said yes':'said no'" style='height:50px'>Ask</button></p><p id=out></p></body>
        """
        app.launchArguments += ["-open", "instagram"]
        app.launch()
        XCTAssertTrue(web.buttons["Ask"].waitForExistence(timeout: 15))
        sleep(1)
        web.buttons["Ask"].tap()
        XCTAssertTrue(app.alerts.buttons["OK"].waitForExistence(timeout: 5))
        shot("page-question")
        app.alerts.buttons["OK"].tap()
        XCTAssertTrue(web.staticTexts["said yes"].waitForExistence(timeout: 5))
    }

    /// A trip to another app for a code must not lose the sign-in window.
    func testSignInWindowSurvivesLeavingTheApp() {
        app.launchEnvironment["SANSCROLL_testPage"] = """
        <!doctype html><meta name=viewport content='width=device-width'><body style='font:17px system-ui'>
        <p>Enough words for the page to count as shown, so the loading screen goes away by itself.
        A few more of them, because the limit is a hundred and fifty characters.</p>
        <button style='height:50px' onclick="w=window.open('','p','width=400,height=500');w.document.write('<h1>Enter your code</h1>')">Sign in with window</button></body>
        """
        app.launchArguments += ["-open", "instagram"]
        app.launch()
        XCTAssertTrue(web.buttons["Sign in with window"].waitForExistence(timeout: 15))
        sleep(1)
        web.buttons["Sign in with window"].tap()
        XCTAssertTrue(app.staticTexts["Enter your code"].waitForExistence(timeout: 5))
        XCUIDevice.shared.press(.home)
        sleep(2)
        app.activate()
        XCTAssertTrue(app.staticTexts["Enter your code"].waitForExistence(timeout: 5))
        shot("window-after-return")
        app.buttons["Cancel"].tap()
        sleep(1)
        XCTAssertFalse(app.staticTexts["Enter your code"].exists)
    }

    /// "Continue with Google" opens a window that reports back and closes.
    func testSignInWindowHandsTheLoginBack() {
        app.launchEnvironment["SANSCROLL_testPage"] = """
        <!doctype html><meta name=viewport content='width=device-width'><body><p>A page long enough to show. A page long enough to show. A page long enough to show. A page long enough to show. A page long enough to show. A page long enough to show.</p>
        <button style='font-size:30px' onclick="let w=open('','signin','width=400,height=500');w.document.write('<button style=font-size:60px onclick=&quot;opener.postMessage(1,String.fromCharCode(42));window.close()&quot;>Approve</button>')">Continue</button>
        <p id=r>waiting</p><script>addEventListener('message',()=>{r.textContent='signed in'})</script></body>
        """
        app.launchArguments += ["-open", "x"]
        app.launch()
        XCTAssertTrue(web.buttons["Continue"].waitForExistence(timeout: 15))
        sleep(1)
        web.buttons["Continue"].tap()
        let approve = app.webViews.buttons["Approve"]
        XCTAssertTrue(approve.waitForExistence(timeout: 8))
        shot("popup")
        approve.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        XCTAssertTrue(web.staticTexts["signed in"].waitForExistence(timeout: 8))
        XCTAssertTrue(app.buttons["Cancel"].waitForNonExistence(timeout: 5))
    }

    /// X's full-screen videos, in its layout: a real swipe moves on to the
    /// next one on an ordinary page, and stays put in the video viewer.
    func testXVideoViewerDoesNotSwipeOn() {
        let pages = (0..<5).map { "<div style='height:100vh;scroll-snap-align:start;font-size:40px'>video \($0)</div>" }.joined()
        app.launchEnvironment["SANSCROLL_testPage"] = """
        <!doctype html><meta name=viewport content='width=device-width'><body style='margin:0'><main><section><div>
        <div onscroll="if(this.scrollTop>200)document.title=r.textContent='moved'" style='height:100vh;overflow-y:auto;scroll-snap-type:y mandatory'>\(pages)</div>
        </div></section></main><p id=r style='position:fixed;top:90px;left:90px'>stayed</p></body>
        """
        let base = app.launchArguments
        for (url, result) in [("https://x.com/a/status/12", "moved"), ("https://x.com/a/status/12/mediaviewer?source=tweet", "stayed")] {
            app.launchArguments = base + ["-open", "x", "-url", url]
            app.launch()
            XCTAssertTrue(web.staticTexts["stayed"].waitForExistence(timeout: 15))
            sleep(2)
            web.swipeUp()
            sleep(2)
            XCTAssertTrue(web.staticTexts[result].exists, "\(url) should have \(result)")
        }
    }

    /// X asks for the chat PIN again after every load, so a pull in a chat must not reload it.
    func testPullReloadsTheFeedButNotAChat() {
        app.launchEnvironment["SANSCROLL_testPage"] = "<meta name=viewport content='width=device-width'><body style='height:100vh'><p style='margin-top:40vh'>Still here</p>"
        for (path, stays) in [("/i/chat/1", true), ("/home", false)] {
            app.launchArguments = ["-resetDefaults", "-eye.hintsShown", "3", "-welcomed", "YES", "-open", "x", "-url", "https://x.com" + path]
            app.launch()
            let marker = web.staticTexts["Still here"]
            XCTAssertTrue(marker.waitForExistence(timeout: 15))
            sleep(1)
            let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3))
            from.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.85)), withVelocity: .default, thenHoldForDuration: 0.3)
            sleep(5)
            XCTAssertEqual(marker.exists, stays, path)
        }
    }

    /// The note says which filter did it, and a tap on it opens that app's filters.
    func testABlockedPageLeadsToItsFilter() {
        app.launchEnvironment["SANSCROLL_testPage"] = """
        <!doctype html><meta name=viewport content='width=device-width'><body style='font:17px system-ui'>
        <p>Enough words for the page to count as shown, so the loading screen goes away by itself.
        A few more of them, because the limit is a hundred and fifty characters.</p>
        <button onclick="location.href='/reels/'" style='height:80px;width:200px;margin:40px'>Go to reels</button></body>
        """
        app.launchArguments += ["-open", "instagram"]
        app.launch()
        XCTAssertTrue(web.buttons["Go to reels"].waitForExistence(timeout: 15))
        sleep(1)
        web.buttons["Go to reels"].tap()
        let note = app.buttons.matching(NSPredicate(format: "label CONTAINS 'No Reels'")).firstMatch
        XCTAssertTrue(note.waitForExistence(timeout: 3))
        usleep(700_000)
        shot("blocked-note")
        note.tap()
        XCTAssertTrue(app.switches.matching(NSPredicate(format: "label BEGINSWITH 'No Reels'")).firstMatch.waitForExistence(timeout: 5))
        back()
        XCTAssertTrue(web.buttons["Go to reels"].waitForExistence(timeout: 5))
    }

    /// Snapchat's camera opens the phone's own, and something from the photo library goes to the page.
    func testPhotoLibraryFromTheCamera() {
        app.launchEnvironment["SANSCROLL_testPage"] = """
        <meta name=viewport content='width=device-width'><body><p id=out style='margin-top:30vh'>waiting</p>
        <div id=cam style='aspect-ratio: 0.5625 / 1; width: 90vw'><video autoplay muted playsinline style='width:100%;height:100%'></video></div>
        <script>
        const v = document.querySelector('video'), out = document.getElementById('out');
        const got = (kind, d) => { out.textContent = 'got ' + kind + ' ' + (d.width / d.height).toFixed(2); document.getElementById('cam').remove(); v.srcObject.getTracks().forEach(t => t.stop()); };
        v.__reactFiber$t = { memoizedProps: { setBaseImage: (b, d) => got('image', d), setBaseVideo: (a, b, d) => got('video', d) } };
        navigator.mediaDevices.getUserMedia({ video: { width: { ideal: 406 }, height: { ideal: 720 } } }).then(s => { v.srcObject = s; }, e => { out.textContent = 'no camera ' + e; });
        </script></body>
        """
        app.launchArguments += ["-app.snapchat.shown", "YES", "-open", "snapchat"]
        app.launch()
        let library = app.buttons["Photo library"]
        for _ in 0..<20 where !library.exists {
            let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow"]
            if allow.exists { allow.tap() }
            _ = library.waitForExistence(timeout: 1)
        }
        XCTAssertTrue(library.exists)
        shot("camera-library")
        library.tap()
        let items = app.images.matching(NSPredicate(format: "identifier == 'PXGGridLayout-Info'"))
        XCTAssertTrue(items.firstMatch.waitForExistence(timeout: 20))
        items.firstMatch.tap()
        let got = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'got '")).firstMatch
        XCTAssertTrue(got.waitForExistence(timeout: 40))
        print("LIBRARY", got.label)
        shot("camera-library-done")
    }
}
