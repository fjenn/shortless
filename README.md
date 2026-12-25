# Shortless

Instagram, YouTube, X, Facebook and Snapchat without Reels and Shorts. Free and open source, for iPhone and Android.

Each app opens its own mobile website full screen. Shortless removes the short-video feeds and suggested posts and leaves the rest: the people you follow, stories, messages, search, and ads.

- **No account with us.** You sign in on the sites themselves. Time spent is counted on your phone and stays there. Once a day the app tells us it was used, without who you are or what you open; a switch in Settings turns that off ([privacy](PRIVACY.md)).
- **Every filter is a switch.** Hold an app on the home screen to change its filters. YouTube keeps its Home feed and suggested videos until you switch them off.
- **Links still work.** A Short or a reel a friend sends you opens as a single video.

## Get it

- **Android 9 or newer:** download the APK from the [latest release](https://github.com/fjenn/shortless/releases/latest) and open it. Android asks once to allow installs from your browser.
- **iPhone, iOS 17 or newer:** add `https://github.com/fjenn/shortless/releases/latest/download/altstore.json` as a source in AltStore or SideStore, or sideload the IPA from the same page.

Something broken? [Open an issue](https://github.com/fjenn/shortless/issues). Leave names, messages and other private details out of screenshots.

## Layout

| Folder | What |
|---|---|
| `core/` | The rules (`Rules.json`) and the page script (`Blocker.js`), with tests |
| `app/shared/` | The app: every screen, setting and decision, once for both phones (Kotlin, Compose Multiplatform) |
| `app/ios/`, `app/android/` | Only what differs per system: the web view, pickers, app start |
| `docs/` | What it is built on |

## Develop

```sh
(cd core && npm install)                # once
tools/check.sh                          # rules in WebKit and Chromium, and the app's own tests
tools/ios-run.sh                        # build and start on the iPhone simulator
cd app && ./gradlew :android:assembleDebug
cd app/ios && xcodegen && open Sanscroll.xcodeproj
tools/ios-ui-tests.sh /tmp/shots        # iPhone app, real taps plus screenshots
```

To sign the iPhone app yourself, put your team in `app/ios/Local.xcconfig`.

Most fixes after a site changes are a line in `core/assets/Rules.json`. Raise `version` with every change. No rule may hide ads; a test checks this.

## Credits

Built on [Unreel](https://github.com/rt-wang/unreel) and [Free Social](https://github.com/K3vinb5/free-social), both MIT. See `docs/COMPONENTS.md`.

Not affiliated with any of the services it opens.
