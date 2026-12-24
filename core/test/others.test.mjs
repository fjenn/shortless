import { before, after } from "node:test";
import assert from "node:assert/strict";
import { webkit, chromium } from "playwright";
import { test, config, script, blocker } from "./lib/core.mjs";

let browser;
before(async () => { browser = await (process.env.ENGINE === "chromium" ? chromium : webkit).launch(); });
after(async () => { await browser.close(); });

const blocked = (id, path) => config(id).blockPaths.some((r) => new RegExp(r, "i").test(path));

test("addresses that must be blocked, and ones that must not", () => {
  const no = { reddit: ["/r/popular/", "/r/all", "/explore/"], facebook: ["/reel/123/", "/reels/", "/watch", "/watch/?ref=tab", "/gaming/play/"],
    linkedin: ["/video/", "/games/queens/", "/news/story/x"], snapchat: ["/spotlight", "/spotlight/abc?x=1", "/discover", "/lens"] };
  const yes = { reddit: ["/", "/r/AskReddit/", "/r/allotment/", "/search/?q=all", "/login/"], facebook: ["/", "/watch/?v=123", "/watch/?ref=x&v=123", "/groups/", "/marketplace/", "/login/"],
    linkedin: ["/feed/", "/messaging/", "/jobs/", "/login/"], snapchat: ["/web", "/web/1234-abcd", "/v2/login?continue=x", "/add/someone"] };
  for (const [id, list] of Object.entries(no)) for (const p of list) assert.ok(blocked(id, p), `${id} ${p} should be blocked`);
  for (const [id, list] of Object.entries(yes)) for (const p of list) assert.ok(!blocked(id, p), `${id} ${p} should open`);
});

// Element names as on reddit.com signed out, 2026-12-17.
const reddit = (feed) => `<!doctype html><html><body><reddit-header-small>reddit</reddit-header-small>
<shreddit-feed reload-url="/svc/shreddit/feeds/${feed}?sort=BEST" style="display:block"><article>post</article><shreddit-ad-post>ad</shreddit-ad-post></shreddit-feed></body></html>`;

async function open(feed) {
  const pg = await (await browser.newContext()).newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: reddit(feed) }));
  await pg.addInitScript(script("reddit"));
  await pg.goto("https://www.reddit.com/");
  await pg.waitForTimeout(1000);
  return pg;
}

test("Reddit: signed out shows the card, not the popular feed", async () => {
  const pg = await open("popular-feed");
  assert.equal(await pg.locator("article").isVisible(), false);
  assert.equal(await pg.locator(".sanscroll-card").isVisible(), true);
});

// Reddit's "Get the app" sheet, 30 seconds into a signed-out visit (2026-12-19).
test("Reddit: the app pop-up is gone and the page scrolls; other dialogs stay", async () => {
  const pg = await browser.newPage();
  const sheet = (id, cls) => `<div id="${id}" class="rpl-bottom-sheet ${cls}" style="position:fixed;inset:0">sheet</div>`;
  const body = (inner) => `<!doctype html><style>.rpl-scroll-lock{overflow:hidden}</style><body class="rpl-scroll-lock"><reddit-header-small>reddit</reddit-header-small>${inner}<p style="height:3000px">post</p></body>`;
  await pg.addInitScript(script("reddit"));
  let html = body(sheet("configured-xpromo-mweb3x--1", "configured-xpromo configured-xpromo-bottom-sheet-v2"));
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: html }));
  const overflow = () => pg.evaluate(() => getComputedStyle(document.body).overflowY);
  await pg.goto("https://www.reddit.com/r/AskReddit/");
  assert.equal(await pg.locator(".rpl-bottom-sheet").isVisible(), false);
  assert.equal(await overflow(), "visible");
  html = body(sheet("hui-user-drawer-bottom-sheet", ""));
  await pg.goto("https://www.reddit.com/r/AskReddit/");
  assert.equal(await pg.locator(".rpl-bottom-sheet").isVisible(), true);
  assert.equal(await overflow(), "hidden");
  await pg.close();
});

test("Reddit: any other home feed stays, ads included", async () => {
  const pg = await open("home-feed");
  assert.equal(await pg.locator("article").isVisible(), true);
  assert.equal(await pg.locator("shreddit-ad-post").isVisible(), true);
  assert.equal(await pg.locator(".sanscroll-card").count(), 0);
});

test("the card reads on the page behind it, whatever the phone's theme", async () => {
  for (const [scheme, back, ink] of [["light", "#0f0f0f", "rgb(255, 255, 255)"], ["dark", "#ffffff", "rgb(0, 0, 0)"]]) {
    const pg = await (await browser.newContext({ colorScheme: scheme })).newPage();
    await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: reddit("popular-feed").replace("<body>", `<body style="background:${back}">`) }));
    await pg.addInitScript(script("reddit"));
    await pg.goto("https://www.reddit.com/");
    await pg.waitForTimeout(1000);
    assert.equal(await pg.locator(".sanscroll-card").evaluate((e) => getComputedStyle(e).color), ink);
  }
});

test("buttons that open the site's own app go, other app links stay", async () => {
  const pg = await (await browser.newContext()).newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: `<!doctype html><body>
    <a id="own" href="intent://m.youtube.com/watch?v=1#Intent;end">Open App</a><a id="ad" href="intent://shop.example/#Intent;end">Advertiser</a></body>` }));
  await pg.addInitScript(script("youtube"));
  await pg.goto("https://m.youtube.com/watch?v=1");
  await pg.waitForTimeout(600);
  assert.equal(await pg.locator("#own").isVisible(), false);
  assert.equal(await pg.locator("#ad").isVisible(), true);
});

test("a site that needs browser features web views lack gets stand-ins", async () => {
  const pg = await (await browser.newContext()).newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: "<body>snap</body>" }));
  await pg.addInitScript(() => {
    delete Navigator.prototype.serviceWorker;
    delete window.Notification;
    delete window.requestIdleCallback;
    Object.defineProperty(Navigator.prototype, "permissions", { value: undefined, configurable: true });
  });
  await pg.addInitScript(script("snapchat"));
  await pg.goto("https://www.snapchat.com/web");
  assert.deepEqual(await pg.evaluate(async () => [
    await navigator.serviceWorker.register("/sw.js").catch((e) => e.name),
    await Notification.requestPermission(), await new Promise((r) => requestIdleCallback(() => r("idle"))),
    (await navigator.permissions.query({ name: "camera" })).state, (await navigator.permissions.query({ name: "geolocation" })).state]),
  ["NotSupportedError", "denied", "idle", "granted", "prompt"]);
});

// Snapchat as of 2026-12-22 asks for {width: {ideal: 406}, height: {ideal: 720}}, gets the
// camera's 4:3 and draws it into a 9:16 canvas: a squeezed photo on iPhone.
test("without the phone's camera, a web camera that ignores the asked shape is cropped to it, for photos and for recording", async () => {
  const pg = await (await browser.newContext()).newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: "<body>snap</body>" }));
  await pg.addInitScript(() => {
    // A 640x480 "camera": red edges, green in the middle 9:16 (x 185 to 455).
    const fake = async (want) => {
      const c = document.createElement("canvas"); c.width = 640; c.height = 480;
      const g = c.getContext("2d");
      const paint = () => { g.fillStyle = "red"; g.fillRect(0, 0, 640, 480); g.fillStyle = "lime"; g.fillRect(185, 0, 270, 480); };
      paint(); setInterval(paint, 30);
      const s = c.captureStream(30);
      (window.__cams = window.__cams || []).push(s.getVideoTracks()[0]);
      if (want.audio) {
        const ac = new AudioContext(), o = ac.createOscillator(), d = ac.createMediaStreamDestination();
        o.connect(d); o.start(); s.addTrack(d.stream.getAudioTracks()[0]);
      }
      return s;
    };
    if (!navigator.mediaDevices) Object.defineProperty(navigator, "mediaDevices", { value: {}, configurable: true });
    navigator.mediaDevices.getUserMedia = fake;
    window.MediaStreamTrackProcessor = undefined; // as in iPhone web views
  });
  // The web camera is what runs where the phone's own camera isn't wired up.
  const web = config("snapchat"); web.camera = { ...web.camera, native: null };
  await pg.addInitScript(`window.__SANSCROLL_CONFIG__ = ${JSON.stringify(web)};\n${blocker}`);
  await pg.goto("https://www.snapchat.com/web");
  const r = await pg.evaluate(async () => {
    const s = await navigator.mediaDevices.getUserMedia({ audio: true, video: { height: { ideal: 720 }, width: { ideal: 406 } } });
    const v = document.createElement("video"); v.muted = true; v.srcObject = s; await v.play();
    await new Promise((d) => setTimeout(d, 300));
    // Snapchat's capture: a canvas the video's size, the whole video drawn in.
    const c = document.createElement("canvas"); c.width = v.videoWidth; c.height = v.videoHeight;
    const g = c.getContext("2d"); g.drawImage(v, 0, 0, c.width, c.height);
    const px = (x) => [...g.getImageData(x, 240, 1, 1).data.slice(0, 3)].map((n) => (n > 128 ? 1 : 0)).join("");
    const settings = s.getVideoTracks()[0].getSettings();
    const reader = new MediaStreamTrackProcessor({ track: s.getVideoTracks()[0] }).readable.getReader();
    const frame = (await reader.read()).value;
    const out = { size: [v.videoWidth, v.videoHeight], settings: [settings.width, settings.height], edges: [px(1), px(c.width - 2)],
      frame: [frame.displayWidth, frame.displayHeight] };
    frame.close();
    if (window.AudioData && window.AudioEncoder) {
      const a = new MediaStreamTrackProcessor({ track: s.getAudioTracks()[0] }).readable.getReader();
      const d = (await Promise.race([a.read(), new Promise((r) => setTimeout(() => r({}), 3000))])).value;
      out.audio = d ? d.numberOfFrames > 0 : "none";
    }
    // A quick check for a camera passes through; stopping the page's track turns the camera off.
    const check = await navigator.mediaDevices.getUserMedia({ video: true });
    out.check = check.getVideoTracks()[0] === window.__cams[1];
    s.getVideoTracks()[0].stop();
    out.off = window.__cams[0].readyState;
    return out;
  });
  assert.deepEqual(r.size, [271, 480]); // 480 * 406 / 720
  assert.deepEqual(r.settings, [271, 480]);
  assert.deepEqual(r.edges, ["010", "010"]); // green right to the edges: no red, no squeeze
  assert.deepEqual(r.frame, [271, 480]);
  if ("audio" in r) assert.equal(r.audio, true);
  assert.equal(r.check, true);
  assert.equal(r.off, "ended");
});

// Snapchat's computer layout as of 2026-12-18: list and chat side by side, names hidden when narrow.
test("Snapchat: drawing and stickers on a photo go into the picture that's sent", async () => {
  const pg = await (await browser.newContext({ viewport: { width: 390, height: 800 } })).newPage();
  // Only the page itself: in WebKit, routing everything also breaks blob: images.
  await pg.route("https://www.snapchat.com/**", (r) => r.fulfill({ contentType: "text/html", body: "<body style='margin:0'><main id='root'></main></body>" }));
  await pg.addInitScript(script("snapchat"));
  await pg.goto("https://www.snapchat.com/web");
  // The site's preview: a blue photo, and its setter for the picture to send on the component.
  await pg.evaluate(async () => {
    const c = document.createElement("canvas"); c.width = 300; c.height = 600;
    const g = c.getContext("2d"); g.fillStyle = "#0000ff"; g.fillRect(0, 0, 300, 600);
    const blob = await new Promise((ok) => c.toBlob(ok, "image/png"));
    const box = document.createElement("div"); box.id = "snap-preview-container";
    box.innerHTML = `<img style="width:390px;height:780px;object-fit:cover;display:block">`;
    window.__sent = [];
    box.__reactFiber$test = { memoizedProps: {}, return: { memoizedProps: { setSnapOverlay: (slot, b) => __sent.push([slot, b]) } } };
    document.getElementById("root").append(box);
    const img = box.querySelector("img");
    await new Promise((ok, no) => { img.onload = ok; img.onerror = no; img.src = URL.createObjectURL(blob); });
  });
  await pg.waitForFunction(() => document.querySelector("button[title=Draw]")?.offsetWidth > 0);
  await pg.click("button[title=Stickers]");
  await pg.click("button[aria-label='🔥']");
  await pg.waitForFunction(() => __sent.length > 0);
  const out = await pg.evaluate(async () => {
    const [slot, b] = __sent.at(-1);
    const bmp = await createImageBitmap(b);
    const c = document.createElement("canvas"); c.width = bmp.width; c.height = bmp.height;
    const g = c.getContext("2d"); g.drawImage(bmp, 0, 0);
    // The sticker sits in the middle; the corner is untouched photo.
    const mid = g.getImageData(0, Math.round(bmp.height * 0.42) - 40, bmp.width, 80).data;
    let other = 0;
    for (let i = 0; i < mid.length; i += 4) if (!(mid[i] < 40 && mid[i + 1] < 40 && mid[i + 2] > 200)) other++;
    const corner = g.getImageData(5, 5, 1, 1).data;
    return { slot, type: b.type, size: [bmp.width, bmp.height], other, corner: [...corner].slice(0, 3) };
  });
  assert.equal(out.slot, "caption");
  assert.equal(out.type, "image/jpeg");
  assert.deepEqual(out.size, [300, 600]);
  assert.ok(out.other > 200, "the sticker is in the picture");
  assert.ok(out.corner[2] > 200 && out.corner[0] < 40, "the photo is still there");
  // Undo takes it back out: the plain photo is sent again.
  await pg.click("button[title=Undo]");
  await pg.waitForFunction(() => __sent.at(-1)[1] === undefined);
  // Without the site's setter, no tools: edits that wouldn't be sent aren't offered.
  await pg.evaluate(() => { delete document.getElementById("snap-preview-container").__reactFiber$test; });
  await pg.waitForFunction(() => !(document.querySelector("button[title=Draw]")?.offsetWidth > 0));
  await pg.close();
});

test("Snapchat: the phone's camera stands in for the site's, and what it takes goes to the site's preview", async () => {
  const pg = await (await browser.newContext({ viewport: { width: 390, height: 800 } })).newPage();
  await pg.route("https://www.snapchat.com/**", (r) => r.fulfill({ contentType: "text/html", body: "<body style='margin:0'><main id='root'></main></body>" }));
  await pg.addInitScript(() => {
    window.__posts = [];
    window.webkit = { messageHandlers: { sanscroll: { postMessage: (m) => __posts.push(m) } } };
    if (!navigator.mediaDevices) Object.defineProperty(navigator, "mediaDevices", { value: {}, configurable: true });
    navigator.mediaDevices.getUserMedia = async () => { window.__realCamera = true; return new MediaStream(); };
  });
  await pg.addInitScript(script("snapchat"));
  await pg.goto("https://www.snapchat.com/web");
  // The site asks for its tall camera and shows it; the component above holds its setters.
  await pg.evaluate(async () => {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: {}, video: { width: { ideal: 406 }, height: { ideal: 720 } } });
    const box = document.createElement("div");
    box.setAttribute("style", "aspect-ratio: 0.5625 / 1; width: 390px");
    box.innerHTML = "<video autoplay muted style='width:100%;height:100%'></video>";
    window.__set = [];
    box.__reactFiber$test = { memoizedProps: {}, return: { memoizedProps: {
      setBaseImage: (blob, dims) => __set.push(["image", blob, dims]),
      setBaseVideo: (a, b, dims, codec) => __set.push(["video", a, dims, codec, !!b]),
      setRecordingInProgress: (yes) => { window.__inUse = yes; },
    } } };
    box.querySelector("video").__reactFiber$test = { memoizedProps: {}, return: box.__reactFiber$test };
    box.querySelector("video").srcObject = stream;
    document.getElementById("root").append(box);
  });
  await pg.waitForFunction(() => __posts.some((m) => m.type === "camera" && m.open === "true"));
  assert.equal(await pg.evaluate(async () => (await navigator.permissions.query({ name: "camera" })).state), "granted", "no tip on how to allow the camera in Safari");
  assert.equal(await pg.evaluate(() => window.__inUse), true, "the site keeps its camera open while the phone's is used");
  assert.ok(!(await pg.evaluate(() => window.__realCamera)), "the real camera stays free for the phone's own");
  // The phone sends a 400x400 photo, left half red, from the front camera, for a 1:2 screen.
  await pg.evaluate(async () => {
    const c = document.createElement("canvas"); c.width = 400; c.height = 400;
    const g = c.getContext("2d"); g.fillStyle = "#00f"; g.fillRect(0, 0, 400, 400); g.fillStyle = "#f00"; g.fillRect(0, 0, 200, 400);
    const bytes = new Uint8Array(await (await new Promise((ok) => c.toBlob(ok, "image/jpeg", 0.95))).arrayBuffer());
    let text = ""; for (const b of bytes) text += String.fromCharCode(b);
    const m = window.__shortlessMedia;
    m.begin(1, "image/jpeg", { kind: "shot", video: false, mirror: true, aspect: 0.5 });
    m.part(1, btoa(text.slice(0, 1000)));
    m.part(1, btoa(text.slice(1000)));
    m.end(1);
  });
  await pg.waitForFunction(() => __posts.some((m) => m.type === "shot"));
  const out = await pg.evaluate(async () => {
    const [kind, blob, dims] = __set[0];
    const bmp = await createImageBitmap(blob);
    const c = document.createElement("canvas"); c.width = bmp.width; c.height = bmp.height;
    const g = c.getContext("2d"); g.drawImage(bmp, 0, 0);
    const px = (x) => [...g.getImageData(x, bmp.height / 2, 1, 1).data].slice(0, 3);
    return { kind, size: [bmp.width, bmp.height], dims: dims.width / dims.height, left: px(5), right: px(bmp.width - 5), ok: __posts.find((m) => m.type === "shot").ok };
  });
  assert.equal(out.ok, "true");
  assert.equal(out.kind, "image");
  assert.deepEqual(out.size, [200, 400], "cut to the screen's shape");
  assert.ok(Math.abs(out.dims - 0.5) < 0.01);
  // The middle of the photo, mirrored: blue on the left, red on the right.
  assert.ok(out.left[2] > 180 && out.left[0] < 80, "mirrored: " + out.left);
  assert.ok(out.right[0] > 180 && out.right[2] < 80, "mirrored: " + out.right);
  // A wide photo from the library: all of it, on the screen's shape, with black above and below.
  const whole = await pg.evaluate(async () => {
    const c = document.createElement("canvas"); c.width = 400; c.height = 200;
    const g = c.getContext("2d"); g.fillStyle = "#00f"; g.fillRect(0, 0, 400, 200); g.fillStyle = "#f00"; g.fillRect(0, 0, 100, 200);
    const text = atob(c.toDataURL("image/jpeg", 0.95).split(",")[1]);
    const m = window.__shortlessMedia, before = __set.length;
    m.begin(3, "image/jpeg", { kind: "shot", video: false, mirror: false, whole: true, aspect: 0.5 });
    m.part(3, btoa(text)); m.end(3);
    while (__set.length === before) await new Promise((r) => setTimeout(r, 20));
    const bmp = await createImageBitmap(__set[before][1]);
    const o = document.createElement("canvas"); o.width = bmp.width; o.height = bmp.height;
    const k = o.getContext("2d"); k.drawImage(bmp, 0, 0);
    const px = (x, y) => [...k.getImageData(x * bmp.width, y * bmp.height, 1, 1).data].slice(0, 3);
    return { size: [bmp.width, bmp.height], top: px(0.5, 0.1), left: px(0.02, 0.5), right: px(0.98, 0.5) };
  });
  assert.deepEqual(whole.size, [1080, 2160]);
  assert.ok(Math.max(...whole.top) < 30, "black above: " + whole.top);
  assert.ok(whole.left[0] > 180 && whole.right[2] > 180, "both sides kept: " + whole.left + " / " + whole.right);
  // Closing the phone's camera closes the site's.
  await pg.evaluate(() => {
    const b = document.createElement("button"); b.title = "Turn off camera"; b.textContent = "x";
    b.onclick = () => { window.__closed = true; document.querySelector("video").srcObject.getTracks().forEach((t) => t.stop()); };
    document.body.append(b);
    window.__shortlessMedia.closeCamera();
  });
  await pg.waitForFunction(() => window.__closed && window.__inUse === false && __posts.some((m) => m.type === "camera" && m.open === "false"));
  await pg.close();
});

test("Snapchat: hold the mic to record a voice note; let go and the site's own messaging sends it", async () => {
  const pg = await (await browser.newContext({ viewport: { width: 390, height: 800 }, hasTouch: true })).newPage();
  await pg.route("https://www.snapchat.com/**", (r) => r.fulfill({ contentType: "text/html", body: "<body style='margin:0'><main id='root'></main></body>" }));
  await pg.addInitScript(() => {
    window.__posts = [];
    window.webkit = { messageHandlers: { sanscroll: { postMessage: (m) => __posts.push(m) } } };
    // The site's scripts: a webpack chunk list, and its state module with the messaging action.
    window.__sent = [];
    const modules = { 68047: { M: { getState: () => ({ messaging: { sendVoiceNote: async (to, blob, locale) => __sent.push([to, blob.type, blob.size, locale]) } }) } } };
    window.webpackChunk_snapchat_web_calling_app = { push: ([, , run]) => run((id) => modules[id]) };
  });
  await pg.addInitScript(script("snapchat"));
  await pg.goto("https://www.snapchat.com/web");
  await pg.evaluate(() => {
    const bar = document.createElement("div");
    bar.innerHTML = "<div role='textbox' contenteditable='true' style='width:300px;height:38px;margin-top:700px'></div>";
    const field = bar.firstChild;
    field.__reactFiber$test = { memoizedProps: {}, return: { memoizedProps: { conversationId: { str: "chat-1" } } } };
    document.getElementById("root").append(bar);
  });
  const mic = pg.locator("button[aria-label='Hold to record a voice note']");
  await mic.waitFor({ state: "visible" });
  // Typing hides it.
  await pg.evaluate(() => { document.querySelector("[role=textbox]").textContent = "hi"; });
  await mic.waitFor({ state: "hidden" });
  await pg.evaluate(() => { document.querySelector("[role=textbox]").textContent = ""; });
  await mic.waitFor({ state: "visible" });
  const box = await mic.boundingBox();
  const at = { x: box.x + 18, y: box.y + 18 };
  await pg.mouse.move(at.x, at.y);
  await pg.mouse.down();
  await pg.waitForFunction(() => __posts.some((m) => m.type === "voice" && m.action === "start"));
  await pg.evaluate(() => window.__shortlessMedia.recording(true));
  await pg.waitForTimeout(900);
  await pg.mouse.up();
  await pg.waitForFunction(() => __posts.some((m) => m.type === "voice" && m.action === "stop"));
  // The phone hands over the recording.
  await pg.evaluate(() => {
    const m = window.__shortlessMedia;
    m.begin(2, "audio/mp4", { kind: "voice", ms: 900 });
    m.part(2, btoa("fake m4a"));
    m.end(2);
  });
  await pg.waitForFunction(() => __sent.length === 1);
  const [to, type, size] = await pg.evaluate(() => __sent[0]);
  assert.deepEqual(to.conversations, [{ str: "chat-1" }]);
  assert.equal(type, "audio/mp4");
  assert.equal(size, 8);
  // Sliding left cancels.
  await pg.mouse.move(at.x, at.y);
  await pg.mouse.down();
  await pg.evaluate(() => window.__shortlessMedia.recording(true));
  await pg.mouse.move(at.x - 150, at.y, { steps: 5 });
  await pg.waitForFunction(() => __posts.some((m) => m.type === "voice" && m.action === "cancel"));
  await pg.mouse.up();
  // A long press never reaches the site as a context menu, which it takes for a screenshot.
  const reached = await pg.evaluate(() => {
    let seen = false;
    addEventListener("contextmenu", () => { seen = true; });
    document.querySelector("button[aria-label='Hold to record a voice note']").dispatchEvent(new MouseEvent("contextmenu", { bubbles: true, cancelable: true }));
    return seen;
  });
  assert.equal(reached, false);
  await pg.close();
});

test("Snapchat shows one thing at a time: the list, or what you opened from it", async () => {
  const pg = await (await browser.newContext({ viewport: { width: 390, height: 800 } })).newPage();
  // As of 2026-12-22: a 9:16 camera tile (tap it to open the camera), stories, and a Spotlight button.
  const tile = `<div style="aspect-ratio: 0.5625 / 1"><div style="aspect-ratio: 0.5625 / 1"><div><div id="cam"><img alt=""><span>Camera</span></div></div></div></div>`;
  const rest = `<div><div><div><img><div>${tile}</div><div><div title="View stories"><svg width="20" height="20"></svg><div><span class="nonIntl">No Stories</span></div></div>
    <div title="View Spotlight Stories" id="spot"><button>play</button></div></div></div></div></div>`;
  const body = `<body style="margin:0"><style>.g{display:grid;grid-template-columns:300px 1fr}@media screen and (max-width: 850px){.g{grid-template-columns:82px 1fr}.name{display:none}}</style>
    <main id="root"><div class="g"><div></div><div id="list"><nav><span class="name">Ana</span></nav></div><div id="pane">${rest}</div></div></main></body>`;
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body }));
  await pg.addInitScript(script("snapchat"));
  await pg.goto("https://www.snapchat.com/web");
  const see = () => pg.evaluate(() => [document.querySelector(".name").offsetWidth > 0, list.offsetWidth]);
  const open = (html) => pg.evaluate((h) => { pane.innerHTML = h; }, html);
  assert.deepEqual(await see(), [true, 390]);
  // Nothing open: the camera and stories float over the list, and the list can be tapped.
  const hit = (x, y) => pg.evaluate(([x, y]) => document.elementFromPoint(x, y)?.closest("[id], [title]")?.id, [x, y]);
  assert.equal(await hit(346, 752), "cam");
  assert.equal(await pg.evaluate(() => spot.offsetWidth), 0);
  // The camera open: still no Spotlight button beside it.
  await pg.evaluate(() => { cam.innerHTML = "<video></video>"; });
  await pg.waitForTimeout(100);
  assert.equal(await pg.evaluate(() => [pane.offsetWidth, spot.offsetWidth].join()), "390,0");
  await pg.evaluate(() => { cam.innerHTML = "<span>Camera</span>"; });
  assert.notEqual(await pg.evaluate(() => document.elementFromPoint(100, 5)?.closest("#pane")?.id), "pane");
  // A snap, with its close button.
  await open(`<div><div><img><div><button>close</button><ul><li>love</li></ul></div></div></div>`);
  assert.deepEqual(await see(), [false, 0]);
  assert.equal(await pg.evaluate(() => pane.offsetWidth), 390);
  // Closed again, then a chat.
  await open(rest);
  assert.deepEqual(await see(), [true, 390]);
  await open(`<div><button>back</button><div role="textbox" contenteditable></div></div>`);
  await pg.evaluate(() => history.pushState({}, "", "/web/1234-abcd"));
  await pg.waitForTimeout(300);
  assert.deepEqual(await see(), [false, 0]);
  assert.equal(await pg.evaluate(() => pane.offsetWidth), 390);
});

// Facebook's phone feed as of 2026-12-19: no links, so suggestions are told apart by the "•" before Follow or Join.
test("Facebook keeps friends, your groups and ads, and drops suggestions, Reels and the app bar", async () => {
  const pg = await (await browser.newContext({ viewport: { width: 400, height: 800 } })).newPage();
  const text = (t) => `<div data-mcomponent="TextArea"><div><span>${t}</span></div></div>`;
  const unit = (id, inner) => `<div id="${id}" data-dcm-id="1" data-tracking-duration-id="1">${inner}</div><div data-actual-height="1" style="height:1px"></div>`;
  const tab = (n, i) => `<div role="tab" aria-label="${n}" style="height:50px;width:67px;margin-left:${i * 67}px;${i ? "margin-top:-50px" : ""}">x</div>`;
  const body = `<body style="margin:0"><div role="tablist">${["Home", "Friends", "Messages", "Reels, 100 new", "Notifications", "Marketplace"].map(tab).join("")}</div>
    ${unit("friend", text("Ana") + text("2 d") + text("Milk • eggs • bread"))}
    ${unit("group", text("My garden group") + text("Bob"))}
    ${unit("ad", text("Shop") + text("Sponsored"))}
    ${unit("follow", text("Some page") + text(" • ") + text("Follow"))}
    ${unit("join", text("Some group") + text("•") + text("Join"))}
    ${unit("reel", `<h2>Reels</h2><div role="button" aria-label="Reel by Los with 1M views">x</div>`)}
    ${unit("people", `<div><h2>Cas</h2><div role="button">Add</div></div><div><h2>Dee</h2></div>`)}
    <div id="bar" class="fixed-container bottom"><div role="button">${text("Open app")}</div></div>
    <div id="reply" class="fixed-container bottom">${text("Write a comment")}</div></body>`;
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html; charset=utf-8", body }));
  await pg.addInitScript(script("facebook"));
  await pg.goto("https://m.facebook.com/");
  await pg.waitForTimeout(500);
  const shown = await pg.evaluate(() => [...document.querySelectorAll("body > [id]")].filter((e) => e.offsetHeight > 0).map((e) => e.id));
  assert.deepEqual(shown, ["friend", "group", "ad", "reply"]);
  const tabs = await pg.evaluate(() => [...document.querySelectorAll("[role=tab]")].filter((e) => e.offsetWidth).map((e) => { const r = e.getBoundingClientRect(); return [Math.round(r.x + r.width / 2), r.y]; }));
  assert.deepEqual(tabs.map((t) => t[1]), [0, 0, 0, 0, 0]);
  for (let i = 0; i < 5; i++) assert.ok(Math.abs(tabs[i][0] - (40 + 80 * i)) <= 2, `tab ${i} at ${tabs[i][0]}`);
});

async function show(id, url, html, turnOn) {
  const pg = await (await browser.newContext()).newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: `<!doctype html><body>${html}</body>` }));
  await pg.addInitScript(script(id, turnOn));
  await pg.goto(url);
  await pg.waitForTimeout(900);
  return { pg, sees: (selector) => pg.locator(selector).first().isVisible() };
}

// The phone player's own names, 2026-12-19.
const player = `<player-autonav-toggle><button aria-pressed="true" onclick="this.setAttribute('aria-pressed','false')">auto</button></player-autonav-toggle>
  <div><button class="player-middle-controls-prev-next-button">next</button></div><div><button class="player-control-play-pause-icon">play</button></div>
  <player-fullscreen-controls><ytm-slim-metadata-button-renderer>share</ytm-slim-metadata-button-renderer>
  <ytm-fullscreen-related-videos-entry-point-view-model>More videos</ytm-fullscreen-related-videos-entry-point-view-model>
  <div class="fullscreen-controls style-recommendations-in-portrait">more</div></player-fullscreen-controls>`;

test("YouTube: suggestions are kept by default", async () => {
  const { pg, sees } = await show("youtube", "https://m.youtube.com/watch?v=abc", player);
  assert.equal(await pg.locator("player-autonav-toggle button").getAttribute("aria-pressed"), "true");
  assert.equal(await sees("ytm-fullscreen-related-videos-entry-point-view-model"), true);
});

test("YouTube with suggestions off: nothing follows a video, but a playlist plays on", async () => {
  const one = await show("youtube", "https://m.youtube.com/watch?v=abc", player, ["related"]);
  assert.equal(await one.pg.locator("player-autonav-toggle button").getAttribute("aria-pressed"), "false");
  for (const gone of [".player-middle-controls-prev-next-button", "ytm-fullscreen-related-videos-entry-point-view-model", ".style-recommendations-in-portrait"]) assert.equal(await one.sees(gone), false, gone);
  for (const kept of [".player-control-play-pause-icon", "ytm-slim-metadata-button-renderer"]) assert.equal(await one.sees(kept), true, kept);
  const list = await show("youtube", "https://m.youtube.com/watch?v=abc&list=PL1", player, ["related"]);
  assert.equal(await list.pg.locator("player-autonav-toggle button").getAttribute("aria-pressed"), "true");
  assert.equal(await list.sees(".player-middle-controls-prev-next-button"), true);
});

test("Reddit: no app button, trending searches or posts from elsewhere", async () => {
  const { sees } = await show("reddit", "https://www.reddit.com/r/espresso/comments/1/x/", `<a id="open-app-header-cta" href="#">Open App</a>
    <div id="mosaic-pdp-feed"><div id="t3_1_comments">comments</div><div id="t3_1_related">related</div></div>
    <ul id="reddit-trending-searches-partial-container"><div id="recent">recent</div><div id="section_0_pipeline_1_trending_query">trend</div><div id="subreddit_typeahead_section">r/x</div></ul>
    <a id="pop" href="https://applink.reddit.com/r/popular/?utm=1">Popular</a><a id="sub" href="https://applink.reddit.com/r/popularmechanics/">sub</a>`);
  for (const gone of ["#open-app-header-cta", "#t3_1_related", "[id$=_trending_query]", "#subreddit_typeahead_section", "#pop"]) assert.equal(await sees(gone), false, gone);
  for (const kept of ["#t3_1_comments", "#recent", "#sub"]) assert.equal(await sees(kept), true, kept);
});

test("TikTok and X: no way into a store or the real app", async () => {
  const box = (view, name) => `<div><div data-e2e="channel-item" role="link"><svg viewBox="${view}" width="9" height="9"></svg>${name}</div></div>`;
  const tt = await show("tiktok", "https://www.tiktok.com/login", `<div><div data-e2e="login-desc">x</div>${box("0 0 25 42", "Use TikTok app")}${box("0 0 48 48", "Use phone")}</div>`);
  assert.equal(await tt.pg.getByText("Use TikTok app").isVisible(), false);
  assert.equal(await tt.pg.getByText("Use phone").isVisible(), true);
  const x = await show("x", "https://x.com/", `<a id="get" href="https://play.google.com/store/apps/details?id=com.twitter.android">Get the app</a><a id="in" href="/login">Sign in</a>`);
  assert.equal(await x.sees("#get"), false);
  assert.equal(await x.sees("#in"), true);
});

test("dragging the page down closes the keyboard; tapping or dragging in the field doesn't", async () => {
  const ctx = await browser.newContext();
  const pg = await ctx.newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: `<!doctype html><body><div id="chat">hi</div><div id="box" contenteditable>text</div></body>` }));
  await pg.addInitScript(script("instagram"));
  await pg.goto("https://www.instagram.com/p/1/");
  const typingAfter = (id, by) => pg.evaluate(([id, by]) => {
    const el = document.getElementById(id);
    document.getElementById("box").focus();
    const send = (type, y) => {
      const event = new Event(type, { bubbles: true });
      Object.defineProperty(event, "touches", { value: [{ clientY: y }] });
      el.dispatchEvent(event);
    };
    send("touchstart", 100); send("touchmove", 100 + by);
    return document.activeElement.id === "box";
  }, [id, by]);
  assert.equal(await typingAfter("chat", 5), true);
  assert.equal(await typingAfter("chat", -80), true);
  assert.equal(await typingAfter("box", 80), true);
  assert.equal(await typingAfter("chat", 80), false);
});

test("the site's tab bar makes way for the keyboard, a message box stays", async () => {
  const ctx = await browser.newContext({ viewport: { width: 390, height: 780 } });
  const pg = await ctx.newPage();
  const bar = "position:fixed;left:0;right:0;bottom:0;height:50px;display:flex;justify-content:space-around";
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: `<!doctype html><body><p>results</p><div id="bar" style="${bar}"><a href="/">a</a><a href="/explore/">b</a><a href="/direct/inbox/">c</a></div></body>` }));
  await pg.addInitScript(script("instagram"));
  await pg.goto("https://www.instagram.com/explore/");
  await pg.waitForTimeout(600);
  const visible = () => pg.locator("#bar").isVisible();
  assert.equal(await visible(), true);
  await pg.setViewportSize({ width: 390, height: 440 });
  await pg.waitForTimeout(600);
  assert.equal(await visible(), false);
  await pg.setViewportSize({ width: 390, height: 780 });
  await pg.waitForTimeout(600);
  assert.equal(await visible(), true);
  await pg.evaluate(() => document.getElementById("bar").append(document.createElement("textarea")));
  await pg.setViewportSize({ width: 390, height: 440 });
  await pg.waitForTimeout(600);
  assert.equal(await visible(), true);
});

test("Facebook: search opens without people you may know", async () => {
  const c = (id, style, inner) => `<div data-mcomponent="MContainer" id="${id}" style="${style}">${inner}</div>`;
  const { sees } = await show("facebook", "https://m.facebook.com/search/", `${c("recent", "height:54px;", "recent")}${c("head", "height:37px;", "People you may know")}
    ${c("people", "height:90px; overflow:hidden;", "<div role=button>Add</div>")}<div role="button" id="all">See all</div>`);
  for (const gone of ["#head", "#people", "#all"]) assert.equal(await sees(gone), false, gone);
  assert.equal(await sees("#recent"), true);
});

test("Facebook: no Reels tab on pages or in search, the others close up", async () => {
  const { sees } = await show("facebook", "https://m.facebook.com/natgeo/", `<div role="tablist"><div role="tab" id="all">All</div><div role="tab" id="reels"><div><div role="tab" aria-label="Reels">Reels</div></div></div><div role="tab" id="tags">Mentions</div></div>
    <div><div role="tab" aria-label="People, 2 of 7" id="people">People</div><div role="tab" aria-label="Reels, 3 of 7" id="chip">Reels</div><div role="tab" aria-label="Groups, 4 of 7" id="groups">Groups</div></div>`);
  for (const gone of ["#reels", "#chip"]) assert.equal(await sees(gone), false, gone);
  for (const stays of ["#all", "#tags", "#people", "#groups"]) assert.equal(await sees(stays), true, stays);
});

test("Facebook: a video you open has nothing after it", async () => {
  const { sees } = await show("facebook", "https://m.facebook.com/watch/?v=1", `<div data-type="vscroller"><div id="head">More videos</div><div data-tracking-duration-id="1" id="mine">mine</div><div data-tracking-duration-id="2" id="next">next</div><div id="more">Videos on Facebook</div></div>`);
  for (const stays of ["#head", "#mine"]) assert.equal(await sees(stays), true, stays);
  for (const gone of ["#next", "#more"]) assert.equal(await sees(gone), false, gone);
});

test("Facebook: Messages says why it's empty instead of spinning forever", async () => {
  const { pg, sees } = await show("facebook", "https://m.facebook.com/messages/?x=1", `<div id="screen-root"><div class="startup-spinner-wrapper"><div id="spin">…</div></div></div>`);
  assert.equal(await sees("#spin"), false);
  assert.equal(await pg.getByText("Messages are in Messenger").isVisible(), true);
});

test("Facebook and X, signed out: no popup or button asking for their app", async () => {
  const fb = await show("facebook", "https://m.facebook.com/natgeo", `<div class="wbloks_1" role="button" aria-label="Open app" id="top">Open app</div><div class="wbloks_1" role="button" aria-label="Log in" id="login">Log in</div>
    <div id="page"><p id="text">page</p><div role="dialog" aria-modal="true"><div id="wall" style="position:fixed;inset:0"><div role="dialog" aria-modal="true"><div class="wbloks_1" role="button" aria-label="App openen">App openen</div></div></div></div></div>
    <div id="cookies"><div role="dialog" aria-modal="true"><div class="wbloks_1" role="button" aria-label="Allow all cookies">Allow all cookies</div></div></div>`);
  for (const gone of ["#top", "#wall"]) assert.equal(await fb.sees(gone), false, gone);
  for (const stays of ["#login", "#cookies", "#text"]) assert.equal(await fb.sees(stays), true, stays);
  const x = await show("x", "https://x.com/NASA", `<a id="open" href="https://m.x.com/NASA?launch_app_store=true">Open app</a><div role="dialog" data-state="open" id="wall"><div></div><div><a href="https://m.x.com/NASA?launch_app_store=true&ct=profile-modal">Open X</a></div><button onclick="document.body.dataset.closed=1">x</button></div><div role="dialog" id="other">Share</div>`);
  for (const gone of ["#open", "#wall"]) assert.equal(await x.sees(gone), false, gone);
  assert.equal(await x.sees("#other"), true);
  await x.pg.waitForFunction(() => document.body.dataset.closed === "1", null, { timeout: 5000 });
});

test("Instagram: a popup for its app closes by itself, unless your tap opened it", async () => {
  const popup = `<div id="pop"><div><div><div><div role="dialog"><a href="intent://instagram.com/_u/natgeo">Open Instagram</a></div></div></div></div><div><div role="button" onclick="this.closest('#pop').remove()"><svg></svg></div></div></div>`;
  const { pg, sees } = await show("instagram", "https://www.instagram.com/natgeo/", `<button id="follow">Follow</button>${popup}`);
  await pg.waitForFunction(() => !document.querySelector("#pop"), null, { timeout: 5000 });
  await pg.evaluate((html) => document.querySelector("#follow").addEventListener("click", () => document.body.insertAdjacentHTML("beforeend", html)), popup);
  await pg.click("#follow", { force: true });
  await pg.waitForTimeout(4500);
  assert.equal(await sees("#pop [role=button]") || (await pg.locator("#pop").count()) === 1, true);
});

test("Facebook on iPhone, signed out: the popup for its app closes by itself", async () => {
  const { pg, sees } = await show("facebook", "https://m.facebook.com/natgeo", `<div role="button" data-log-comp-type="navbar:open_app" id="open">Open app</div>
    <div role="dialog" aria-modal="true" id="pop"><div role="button" aria-label="Close" onclick="document.querySelector('#pop').remove()">x</div><div role="button" aria-label="Open Facebook">Open Facebook</div><div role="button" aria-label="Log in">Log in</div></div>`);
  assert.equal(await sees("#open"), false);
  await pg.waitForFunction(() => !document.querySelector("#pop"), null, { timeout: 5000 });
});

test("X: its account menu shows, though it links to the app too", async () => {
  const x = await show("x", "https://x.com/home", `<div role="dialog" aria-label="Account menu" id="menu"><a href="/me" id="me">Profile</a><div id="app">Never miss a thing<a href="https://m.x.com/?launch_app_store=true">Get app</a></div></div>`);
  assert.equal(await x.sees("#menu"), true);
  assert.equal(await x.sees("#me"), true);
  assert.equal(await x.sees("#app"), false);
});

// Snapchat's chat header as of 2026-12-21: a play button opens Spotlight in a side panel.
test("Snapchat hides the Spotlight button and panel in a chat", async () => {
  const pg = await (await browser.newContext({ viewport: { width: 390, height: 800 } })).newPage();
  const play = `<svg width="24" height="24" viewBox="0 0 24 24"><path d="M5 4.99c0-.972 0-1.457.202-1.725Z"></path></svg>`;
  const body = `<body><button id=shut title="Close Chat">x</button><button id=a title="Open Spotlight">${play}</button><button id=b title="Spotlight openen">${play}</button>
    <div id=panel><div class="swiper swiper-vertical"><div class=swiper-wrapper><video></video></div></div></div></body>`;
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body }));
  await pg.addInitScript(script("snapchat"));
  await pg.goto("https://www.snapchat.com/web/1234-abcd");
  await pg.waitForTimeout(300);
  assert.deepEqual(await pg.evaluate(() => [a, b, panel, shut].map((e) => e.offsetWidth > 0)), [false, false, false, true]);
});

// Snapchat's camera pane as of 2026-12-22: Spotlight sits next to the camera, thumbnails first, videos later.
test("Snapchat hides Spotlight next to the camera, even before its videos load", async () => {
  const pg = await (await browser.newContext({ viewport: { width: 390, height: 800 } })).newPage();
  const body = `<body><div id=pane><div id=cam>Click the Camera to send Snaps</div>
    <div id=column><div><div class="swiper swiper-virtual swiper-vertical"><div class=swiper-wrapper><img alt=""></div></div></div></div></div></body>`;
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body }));
  await pg.addInitScript(script("snapchat"));
  await pg.goto("https://www.snapchat.com/web");
  await pg.waitForTimeout(300);
  assert.deepEqual(await pg.evaluate(() => [cam, column].map((e) => e.offsetWidth > 0)), [true, false]);
});

// YouTube's phone site has no mini player; the app makes one from the video's own page.
test("YouTube: swipe down on a video asks to shrink it; small, only the video shows and it isn't taken for picture-in-picture", async () => {
  const ctx = await browser.newContext({ viewport: { width: 390, height: 800 }, hasTouch: true, isMobile: true });
  const pg = await ctx.newPage();
  const body = `<body style="margin:0"><div id="player-container-id" style="height:220px;background:#111"><video id="v" muted playsinline style="width:100%;height:100%"></video></div>
    <div id="rest" style="height:900px">Comments <a id="next" href="/watch?v=two">Next video</a></div></body>`;
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body }));
  const messages = [];
  await pg.exposeFunction("__note", (m) => messages.push(m));
  await pg.addInitScript(() => { window.webkit = { messageHandlers: { sanscroll: { postMessage: (m) => window.__note && window.__note(JSON.stringify(m)) } } }; });
  await pg.addInitScript(script("youtube"));
  await pg.goto("https://m.youtube.com/watch?v=one");
  // Desktop WebKit can't make touches; the iPhone tests swipe for real.
  const touch = (type, y) => pg.evaluate(([type, y]) => {
    try {
      const t = new Touch({ identifier: 1, target: document.getElementById("v"), clientX: 200, clientY: y });
      document.getElementById("v").dispatchEvent(new TouchEvent(type, { touches: type === "touchend" ? [] : [t], changedTouches: [t], bubbles: true }));
      return true;
    } catch (_) { return false; }
  }, [type, y]);
  if (await touch("touchstart", 60)) {
    await touch("touchmove", 90); await touch("touchmove", 160); await touch("touchend", 160);
    await pg.waitForTimeout(100);
    assert.ok(messages.map((m) => JSON.parse(m).type).includes("minimize"));
  }
  const state = await pg.evaluate(() => {
    const wide = outerWidth;
    __shortlessMini.set(true);
    const seen = (id) => getComputedStyle(document.getElementById(id)).visibility;
    return { player: seen("v"), rest: seen("rest"), wide: outerWidth === Math.max(wide, screen.width), full: getComputedStyle(document.getElementById("player-container-id")).position };
  });
  assert.deepEqual(state, { player: "visible", rest: "hidden", wide: true, full: "fixed" });
  // Under the player, a video picked on the page goes up there.
  await pg.evaluate(() => { __shortlessMini.set(false); __shortlessMini.browse(true); });
  await pg.evaluate(() => document.getElementById("next").click());
  await pg.waitForTimeout(100);
  const watch = messages.map((m) => JSON.parse(m)).find((m) => m.type === "watch");
  assert.equal(watch && new URL(watch.href).search, "?v=two");
  assert.equal(new URL(pg.url()).search, "?v=one");
  await ctx.close();
});
