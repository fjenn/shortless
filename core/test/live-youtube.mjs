// Live check, signed out: node test/live-youtube.mjs
import { webkit, devices } from "playwright";
import { script } from "./lib/core.mjs";
const shots = process.env.SHOTS; const b = await webkit.launch(); let failed = 0;
const c = await b.newContext({ ...devices["iPhone 15 Pro"], locale: "en-US" }); const pg = await c.newPage();
await pg.addInitScript(script("youtube"));
const look = () => pg.evaluate(() => {
  const vis = (e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
  const n = (s) => [...document.querySelectorAll(s)].filter(vis).length;
  return { url: location.pathname, shorts: n("a[href*='/shorts']") + n("[tab-title='Shorts'],.pivot-shorts"), related: n("[section-identifier='related-items'] ytm-media-item"), videos: n("a[href*='/watch']"), card: n(".sanscroll-card"), text: document.body.innerText.trim().length, title: n("ytm-slim-video-metadata-section-renderer") };
});
const check = async (name, url, ok) => {
  await pg.goto(url, { waitUntil: "domcontentloaded" }); await pg.waitForTimeout(6000);
  const r = await look(); const pass = ok(r) && r.text > 40; // a blank page never passes if (!pass) failed++;
  console.log(pass ? "PASS" : "FAIL", name, JSON.stringify(r));
  if (shots) await pg.screenshot({ path: `${shots}/live-yt-${name}.png`, scale: "css" });
};
const yt = "https://m.youtube.com";
await check("home", yt + "/", (r) => r.url === "/" && !r.shorts && r.card === 1);
await check("search", yt + "/results?search_query=cooking", (r) => r.videos > 2 && !r.shorts);
await check("channel", yt + "/@MrBeast", (r) => r.videos > 0 && !r.shorts);
await check("channel-shorts", yt + "/@MrBeast/shorts", (r) => !/shorts/.test(r.url));
await check("watch", yt + "/watch?v=aqz-KE-bpKQ", (r) => r.title === 1 && r.related > 0 && !r.shorts);
await check("short-link", yt + "/shorts/aqz-KE-bpKQ", (r) => r.url === "/watch");
// A fresh visitor: once a video was watched, signed-out Home has a feed instead of the card.
const fresh = await (await b.newContext({ ...devices["iPhone 15 Pro"], locale: "en-US" })).newPage();
await fresh.addInitScript(script("youtube"));
await fresh.goto(yt + "/", { waitUntil: "domcontentloaded" }); await fresh.waitForTimeout(6000);
await fresh.locator(".sanscroll-card a").nth(1).tap(); await fresh.waitForTimeout(1200);
const focus = await fresh.evaluate(() => document.activeElement.outerHTML.slice(0, 80));
const typing = /^<input/.test(focus);
if (!typing) failed++;
console.log(typing ? "PASS" : "FAIL", "card opens search ready to type", focus);
if (shots) await fresh.screenshot({ path: `${shots}/live-yt-card-search.png`, scale: "css" });
await b.close(); process.exit(failed ? 1 : 0);
