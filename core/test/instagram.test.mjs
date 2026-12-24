import { before, after } from "node:test";
import assert from "node:assert/strict";
import { webkit, chromium } from "playwright";
import { test, script } from "./lib/core.mjs";

const post = (id, inner) => `<article id="${id}"><a href="/someone/p/${id}/">time</a>${inner}</article>`;
const reel = (id) => post(id, `<a href="/reels/audio/1/">a</a><a href="/reels/${id}/"><video></video></a>`);
const photo = (id) => post(id, `<img>`);
const page = (body) => `<!doctype html><body><main><div id="list">${body}</div><div id="loader">loading</div></main></body>`;

const engine = process.env.ENGINE === "chromium" ? chromium : webkit;
let browser;
before(async () => { browser = await engine.launch(); });
after(async () => { await browser.close(); });

async function open(path, body) {
  const ctx = await browser.newContext();
  const pg = await ctx.newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: page(body) }));
  await pg.addInitScript(script("instagram"));
  await pg.goto("https://www.instagram.com" + path);
  await pg.waitForTimeout(900);
  return pg;
}
const shown = (pg, sel) => pg.locator(sel).first().isVisible();

test("feed hides reels, keeps photos, photos with music, and ads", async () => {
  const ad = `<article id="ad"><span>Ad</span><video></video>buy</article>`;
  const pg = await open("/?variant=following", photo("AAA") + reel("BBB") + post("CCC", `<a href="/reels/audio/9/">song</a><img>`) + ad);
  assert.equal(await shown(pg, "#AAA"), true);
  assert.equal(await shown(pg, "#BBB"), false);
  assert.equal(await shown(pg, "#CCC"), true);
  assert.equal(await shown(pg, "#ad"), true);
});
test("home opens on the following feed", async () => {
  const pg = await open("/", photo("AAA"));
  assert.equal(new URL(pg.url()).search, "?variant=following");
});
test("suggested posts are hidden", async () => {
  const pg = await open("/?variant=following", photo("AAA") + post("SSS", `<span>Suggested for you</span>`));
  assert.equal(await shown(pg, "#SSS"), false);
});
test("a run of reels ends the feed, and more is a tap", async () => {
  const pg = await open("/?variant=following", photo("AAA") + Array.from({ length: 14 }, (_, i) => reel("R" + i)).join(""));
  assert.equal(await shown(pg, ".sanscroll-feed-end"), true);
  assert.equal(await shown(pg, "#loader"), false);
  // Playwright's WebKit can send mouse input to the wrong coordinates on some
  // Macs (seen 2026-12-17 on a plain page), so press the element itself there.
  // Real taps are checked in the iPhone simulator.
  if (engine === webkit) await pg.locator(".sanscroll-feed-end button").evaluate((b) => b.click());
  else await pg.click(".sanscroll-feed-end button");
  await pg.waitForTimeout(900);
  assert.equal(await shown(pg, "#loader"), true);
});
test("a normal feed is not ended", async () => {
  const pg = await open("/?variant=following", photo("AAA") + reel("B1") + reel("B2") + photo("CCC"));
  assert.equal(await pg.locator(".sanscroll-feed-end").count(), 0);
});
test("every reel address is blocked, including under a profile", async () => {
  for (const path of ["/reels/", "/reels/XYZ/", "/reel/XYZ/", "/someone/reel/XYZ/", "/someone/reels/"]) {
    const pg = await open(path, photo("AAA"));
    await pg.waitForTimeout(900);
    assert.doesNotMatch(new URL(pg.url()).pathname, /reel/, path);
  }
});
test("a reel from a message opens, the next one does not", async () => {
  const pg = await open("/direct/t/1/", `<a id="r" href="/reel/XYZ/">reel</a>`);
  await pg.evaluate(() => history.pushState({}, "", "/reel/XYZ/"));
  await pg.waitForTimeout(700);
  assert.equal(new URL(pg.url()).pathname, "/reel/XYZ/");
  await pg.evaluate(() => history.pushState({}, "", "/reel/NEXT/"));
  await pg.waitForTimeout(1400);
  assert.notEqual(new URL(pg.url()).pathname, "/reel/NEXT/");
});

test("a reel from a message can't be swiped on to the next, even when the address stays", async () => {
  const pg = await open("/direct/t/1/", "");
  await pg.evaluate(() => history.pushState({}, "", "/reel/XYZ/"));
  // The site's viewer: a snapping list that loads the next reel later.
  await pg.evaluate(() => {
    document.body.innerHTML = `<div id="viewer" style="height:600px;overflow-y:scroll;scroll-snap-type:y mandatory">
      <div class="slide" id="s1" style="height:600px;scroll-snap-align:start"><div><video id="v1" style="width:100px;height:500px"></video></div></div></div>`;
  });
  await pg.waitForTimeout(600);
  await pg.evaluate(() => {
    document.getElementById("viewer").insertAdjacentHTML("beforeend",
      `<div class="slide" id="s2" style="height:600px;scroll-snap-align:start"><div><video id="v2" style="width:100px;height:500px"></video></div></div>`);
  });
  await pg.waitForTimeout(700);
  assert.equal(new URL(pg.url()).pathname, "/reel/XYZ/");
  assert.equal(await shown(pg, "#v1"), true);
  assert.equal(await shown(pg, "#s2"), false);
  assert.equal(await pg.$eval("#viewer", (e) => getComputedStyle(e).overflowY), "hidden");
});

test("the one-video lock only applies to the reel opened from a message", async () => {
  const pg = await open("/someone/p/AAA/", `<div id="viewer" style="height:600px;overflow-y:scroll;scroll-snap-type:y mandatory">
    <div style="height:600px"><video id="v1" style="height:500px"></video></div><div style="height:600px"><video id="v2" style="height:500px"></video></div></div>`);
  await pg.waitForTimeout(600);
  assert.equal(await shown(pg, "#v2"), true);
  assert.equal(await pg.$eval("#viewer", (e) => getComputedStyle(e).overflowY), "scroll");
});

test("the signed-out page's Open Instagram button goes, Log in stays", async () => {
  const pg = await open("/", `<button type="button"><div>Open Instagram</div></button><a href="/accounts/login/">Log in</a><button type="button"><div>Instagram openen</div></button>`);
  await pg.waitForTimeout(400);
  assert.equal(await pg.locator("button").first().isVisible(), false);
  assert.equal(await pg.locator("button").nth(1).isVisible(), false);
  assert.equal(await shown(pg, "a[href='/accounts/login/']"), true);
});

test("For you addresses land on Following", async () => {
  for (const path of ["/?variant=home", "/?__coig_login=1"]) {
    const pg = await open(path, photo("AAA"));
    assert.equal(new URL(pg.url()).search, "?variant=following", path);
  }
});

test("a feed of only hidden reels keeps asking for more instead of spinning", async () => {
  const pg = await open("/?variant=following", reel("R1") + reel("R2") + reel("R3"));
  await pg.evaluate(() => { window.__asked = 0; window.addEventListener("scroll", () => window.__asked++); });
  await pg.waitForTimeout(2600);
  assert.ok(await pg.evaluate(() => window.__asked) >= 2);
});

test("a reel opened over a chat (address unchanged) can't be swiped on", async () => {
  const pg = await open("/direct/t/1/", `<div id="chat">messages</div>`);
  await pg.evaluate(() => {
    document.body.insertAdjacentHTML("beforeend", `<div id="viewer" style="position:fixed;inset:0;height:600px;overflow-y:scroll;scroll-snap-type:y mandatory"><div id="inner">
      <div id="s1" style="height:600px"><video id="v1" style="height:500px"></video></div>
      <div id="s2" style="height:600px"><video id="v2" style="height:500px"></video></div></div></div>`);
  });
  await pg.waitForTimeout(600);
  await pg.evaluate(() => document.getElementById("inner").insertAdjacentHTML("beforeend", `<div id="s3" style="height:600px"><video id="v3" style="height:500px"></video></div>`));
  await pg.waitForTimeout(300);
  assert.equal(new URL(pg.url()).pathname, "/direct/t/1/");
  assert.equal(await shown(pg, "#v1"), true);
  assert.equal(await shown(pg, "#s2"), false);
  assert.equal(await shown(pg, "#s3"), false);
  assert.equal(await pg.$eval("#viewer", (e) => getComputedStyle(e).overflowY), "hidden");
  // Closing the viewer and opening another reel keeps that one.
  await pg.evaluate(() => document.getElementById("viewer").remove());
  await pg.waitForTimeout(500);
  await pg.evaluate(() => document.body.insertAdjacentHTML("beforeend", `<div id="viewer2" style="height:600px;overflow-y:scroll;scroll-snap-type:y mandatory"><div><div><video id="w1" style="height:500px"></video></div></div></div>`));
  await pg.waitForTimeout(600);
  assert.equal(await shown(pg, "#w1"), true);
});

test("the Use the app bar goes, the tab bar stays", async () => {
  const pg = await open("/explore/", `<section><div id="bar" style="position:fixed;bottom:50px"><div><div><button>Use the app</button></div><button>x</button></div></div><nav><div><div><button id="tab">Home</button></div></div></nav></section>`);
  await pg.waitForTimeout(400);
  assert.equal(await shown(pg, "#bar"), false);
  assert.equal(await shown(pg, "#tab"), true);
});

test("the script's timers survive a site replacing setInterval", async () => {
  const ctx = await browser.newContext();
  const pg = await ctx.newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: page(`<script>
    const real = window.setInterval; let n = 1e6;
    window.setInterval = (f, t) => real(f, t);
    window.clearInterval = () => {}; // a scheduler that can't cancel foreign ids
  </script>` + "x".repeat(300)) }));
  const messages = [];
  await pg.exposeFunction("__note", (m) => messages.push(m));
  await pg.addInitScript(() => { window.webkit = { messageHandlers: { sanscroll: { postMessage: (m) => window.__note && window.__note(m.type) } } }; });
  await pg.addInitScript(script("instagram"));
  await pg.goto("https://www.instagram.com/?variant=following");
  await pg.waitForTimeout(1500);
  assert.equal(messages.filter((m) => m === "painted").length, 1);
});

test("Explore hides tiles in every link form and bare videos", async () => {
  const pg = await open("/explore/", `<input placeholder="Search"><div><a id="a" href="/someone/p/X1/"><img></a><a id="b" href="/someone/reel/X2/"><img></a><div id="c"><video></video></div></div>`);
  await pg.waitForTimeout(400);
  for (const id of ["#a", "#b", "#c"]) assert.equal(await shown(pg, id), false, id);
  assert.equal(await shown(pg, "input"), true);
});

test("a reel from a chat survives a full load and a reload, the next reel doesn't", async () => {
  const pg = await (await browser.newContext()).newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: `<body><main>page ${new URL(r.request().url()).pathname}</main></body>` }));
  await pg.addInitScript(script("instagram"));
  await pg.goto("https://www.instagram.com/direct/t/1/");
  await pg.evaluate(() => sessionStorage.setItem("sanscroll-allowed", "/reel/ABC/")); // what the app does
  await pg.goto("https://www.instagram.com/reel/ABC/");
  await pg.waitForTimeout(1200);
  assert.equal(new URL(pg.url()).pathname, "/reel/ABC/");
  await pg.reload();
  await pg.waitForTimeout(1200);
  assert.equal(new URL(pg.url()).pathname, "/reel/ABC/");
  await pg.goto("https://www.instagram.com/reel/NEXT/");
  await pg.waitForTimeout(1500);
  assert.notEqual(new URL(pg.url()).pathname, "/reel/NEXT/");
  await pg.close();
});

test("filters stay off other hosts in the same window", async () => {
  const pg = await browser.newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: "<body>Log in</body>" }));
  await pg.addInitScript(script("instagram"));
  await pg.goto("https://www.facebook.com/reel/1/");
  await pg.waitForTimeout(600);
  assert.equal(await pg.locator("#sanscroll-style").count(), 0);
  assert.equal(new URL(pg.url()).pathname, "/reel/1/");
  await pg.close();
});

// Signed out, Search is a page of popular topics without a search box (2026-12-19).
test("signed out, Search asks to log in instead of showing popular topics", async () => {
  const pg = await open("/explore/", `<a href="/accounts/login/?next=%2F">Log in</a><a id="pop" href="/popular/x/?utm_source=popular_home">X</a>`);
  assert.equal(await shown(pg, "#pop"), false);
  assert.equal(await pg.getByText("Search needs an account").isVisible(), true);
  const signedIn = await open("/explore/", `<input placeholder="Search">`);
  assert.equal(await signedIn.locator(".sanscroll-card").count(), 0);
});

test("a chat doesn't open the keyboard by itself, a tap on the message box does", async () => {
  const pg = await open("/direct/t/1/", `<p id="row" style="height:200px">hi</p><div id="box" contenteditable style="height:40px">x</div>`);
  const typing = () => pg.evaluate(() => document.activeElement.id === "box");
  await pg.evaluate(() => document.getElementById("box").focus());
  assert.equal(await typing(), false);
  await pg.click("#box", { force: true });
  assert.equal(await typing(), true);
  await pg.evaluate(() => document.getElementById("box").blur());
  await pg.waitForTimeout(1600);
  await pg.evaluate(() => document.getElementById("box").focus()); // "Reply" on a message
  assert.equal(await typing(), true);
  await pg.evaluate(() => {
    document.getElementById("box").blur();
    document.getElementById("row").innerHTML = '<div role="button" id="reel" style="width:90px;height:90px"><img></div>';
  });
  await pg.click("#reel", { force: true });
  await pg.evaluate(() => document.getElementById("box").focus());
  assert.equal(await typing(), false);
});
test("photo grids get three columns on a profile, Notifications and single posts keep their rows", async () => {
  const row = (id) => `<div id="${id}" style="display:flex"><div><a href="/someone/p/${id}/"><img width="40" height="40"></a></div><div>someone liked your photo</div></div>`;
  const box = `<div id="box">${row("AAA")}${row("BBB")}</div>`;
  const display = (pg, sel) => pg.locator(sel).evaluate((e) => getComputedStyle(e).display);
  assert.equal(await display(await open("/someone/", box), "#box"), "grid");
  const pg = await open("/notifications/", box);
  assert.equal(await display(pg, "#box"), "block");
  assert.equal(await display(pg, "#AAA"), "flex");
  const single = `<div id="box"><div id="AAA" style="display:flex"><div><a href="/someone/p/AAA/"><time>December 11</time></a></div><div>caption</div></div></div>`;
  for (const path of ["/p/AAA/", "/someone/p/AAA/", "/someone/"]) assert.equal(await display(await open(path, single), "#AAA"), "flex");
});
test("a reel opened from a message as a post shows, other reels on that page don't", async () => {
  const pg = await open("/direct/t/1/", reel("XYZ") + `<div id="tile"><a href="/someone/reel/ABC/"><img></a></div>`);
  await pg.evaluate(() => { document.querySelector("#XYZ a").href = "/reel/XYZ/"; history.pushState({}, "", "/reel/XYZ/"); });
  await pg.waitForTimeout(700);
  assert.equal(await shown(pg, "#XYZ"), true);
  assert.equal(await shown(pg, "#tile"), false);
});
