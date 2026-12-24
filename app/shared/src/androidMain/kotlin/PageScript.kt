package tech.opena.sanscroll

/**
 * What runs at document start: the shared rules script, unchanged, inside a small wrapper that
 * gives it the one thing Android lacks, `window.webkit.messageHandlers.sanscroll`.
 *
 * The wrapper hands Blocker.js a stand-in for `window` instead of adding `webkit` to the real one,
 * because sites look for that object to detect an iPhone app. It also keeps the browser's own
 * timer functions: Instagram replaces them, and its clearInterval can't stop a timer started
 * before that. Iframes, where document-start scripts run too, are skipped.
 */
internal object PageScript {
    /** Name of the native message channel (WebViewCompat.addWebMessageListener). */
    const val CHANNEL = "sanscrollHost"

    fun wrap(script: String): String = """
        (() => {
          const page = window;
          if (page.top !== page) return;
          const host = page.$CHANNEL;
          const send = (message) => { if (host) host.postMessage(JSON.stringify(message)); };
          const webkit = { messageHandlers: { sanscroll: { postMessage: send } } };
          const view = new Proxy(page, {
            get: (target, key) => {
              if (key === "webkit") return webkit;
              const value = target[key];
              return typeof value === "function" ? value.bind(target) : value;
            },
            set: (target, key, value) => { target[key] = value; return true; },
          });
          if (!page.__sanscrollInstalled) {
            $PULL_PROBE
            $RECORDING
          }
          const timers = [page.setInterval, page.clearInterval, page.setTimeout].map((f) => f.bind(page));
          ((window, setInterval, clearInterval, setTimeout) => {
        $script
          })(view, ...timers);
        })();
    """

    /**
     * Leaving a site ends its camera and microphone, which Android's web view can't do itself.
     * The site hears it as if they were unplugged.
     */
    private const val RECORDING = """const devices = navigator.mediaDevices;
            if (devices && devices.getUserMedia) {
              const tracks = new Set();
              const ask = devices.getUserMedia.bind(devices);
              devices.getUserMedia = (wanted) => ask(wanted).then((stream) => {
                for (const track of stream.getTracks()) tracks.add(track);
                return stream;
              });
              page.__sanscrollStopRecording = () => {
                for (const track of tracks) {
                  if (track.readyState === "live") { track.stop(); track.dispatchEvent(new Event("ended")); }
                }
                tracks.clear();
              };
            }"""

    /**
     * Pull to refresh should start only when nothing under the finger can still scroll up. The
     * web view knows that about the page itself but not about lists inside it (chats, comment
     * panels), so each touch reports it.
     */
    private const val PULL_PROBE = """page.addEventListener("touchstart", (event) => {
            let ok = event.touches.length === 1 && page.scrollY <= 0 && !document.fullscreenElement
              && getComputedStyle(document.documentElement).overscrollBehaviorY !== "none"; // rules or the site say no
            for (let el = event.target; ok && el && el.nodeType === 1 && el !== document.body; el = el.parentElement) {
              if (el === document.documentElement) break;
              if (el.scrollTop !== 0 || el.getAttribute("role") === "dialog") { ok = false; break; }
              const style = getComputedStyle(el);
              if (style.flexDirection === "column-reverse" && el.scrollHeight > el.clientHeight + 1) ok = false;
              if (style.touchAction === "none" || style.overscrollBehaviorY !== "auto") ok = false;
            }
            send({ type: "pull", ok });
          }, { capture: true, passive: true });"""
}
