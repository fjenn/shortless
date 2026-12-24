import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { webkit, chromium } from "playwright";
import { script, book } from "./lib/core.mjs";

let browser;
before(async () => { browser = await (process.env.ENGINE === "chromium" ? chromium : webkit).launch(); });
after(async () => { await browser.close(); });

// Tab markup as on x.com with the site in Dutch, 2026-12-17.
const page = `<!doctype html><html lang="nl"><body><div data-testid="primaryColumn"><div role="tablist">
<button role="tab" data-pinned-timeline="for-you" aria-selected="true">Voor jou</button>
<button role="tab" data-pinned-timeline="following" aria-selected="false">Volgend</button></div>
<section role="region" id="feed">posts</section></div><script>
for (const t of document.querySelectorAll("[role=tab]")) t.onclick = () => {
  for (const o of document.querySelectorAll("[role=tab]")) o.setAttribute("aria-selected", o === t);
};</script></body></html>`;

test("X opens on Following in any language, and the feed shows", async () => {
  const pg = await (await browser.newContext()).newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: page }));
  await pg.addInitScript(script("x"));
  await pg.goto("https://x.com/home");
  await pg.waitForTimeout(1200);
  assert.equal(await pg.locator("[data-pinned-timeline=following]").getAttribute("aria-selected"), "true");
  assert.equal(await pg.locator("[data-pinned-timeline=for-you]").isVisible(), false);
  assert.equal(await pg.locator("#feed").isVisible(), true);
});

test("no rule depends on English text alone", () => {
  for (const p of book.platforms) {
    assert.ok(!p.flags, p.id + " uses text flags");
    for (const f of p.sections.flatMap((s) => s.features)) {
      // Several languages, Dutch among them (the owner's phone is in Dutch).
      for (const r of f.hideIfText || []) {
        if (!/\p{L}/u.test(r.text)) continue; // a symbol reads the same in every language
        assert.ok(r.text.split("|").length >= 5, `${p.id}.${f.id} has too few languages`);
        assert.match(r.text, /Voorgesteld|openen|Gebruik/, `${p.id}.${f.id} has no Dutch`);
      }
    }
  }
});

async function open(path, body) {
  const pg = await (await browser.newContext()).newPage();
  await pg.route("**/*", (r) => r.fulfill({ contentType: "text/html", body: `<!doctype html><body>${body}</body>` }));
  await pg.addInitScript(script("x"));
  await pg.goto("https://x.com" + path);
  return pg;
}
const shown = (pg, sel) => pg.locator(sel).first().isVisible();

test("signed-in X: Explore and the video viewer in the rebuilt layout", async () => {
  const explore = await open("/explore", `<main><div><input placeholder="Zoeken"><div role="tablist"><a role="tab">Trending</a></div></div><div><section><ul><li><article>trend</article></li></ul></section></div></main>`);
  await explore.waitForTimeout(400);
  assert.equal(await shown(explore, "article"), false);
  assert.equal(await shown(explore, "[role=tablist]"), false);
  assert.equal(await shown(explore, "input"), true);
  const viewer = await open("/a/status/12/mediaviewer?currentTweet=12", `<main><section><div><div id="s" style="overflow-y:auto;height:300px;scroll-snap-type:y mandatory"><div style="height:300px">one</div><div style="height:300px">two</div></div></div></section></main>`);
  await viewer.waitForTimeout(400);
  assert.equal(await viewer.evaluate(() => getComputedStyle(document.getElementById("s")).overflowY), "hidden");
});
