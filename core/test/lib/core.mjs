import { readFileSync } from "node:fs";
import { test as nodeTest } from "node:test";

// SHARD=2/3 runs every third test, starting with the second. Every test is in exactly one shard.
const [shard, shards] = (process.env.SHARD || "1/1").split("/").map(Number);
let count = 0;
export const test = (...args) => { if (count++ % shards === shard - 1) nodeTest(...args); };

const root = new URL("../../assets/", import.meta.url);
export const blocker = readFileSync(new URL("Blocker.js", root), "utf8");
export const book = JSON.parse(readFileSync(new URL("Rules.json", root)));

// Same merge the apps do: default-on features, children only with their parent.
// `turnOn` lists features switched on in settings.
export function config(id, turnOn = []) {
  const p = book.platforms.find((x) => x.id === id);
  const all = p.sections.flatMap((s) => s.features);
  const isOn = (f) => f.enabledByDefault || turnOn.includes(f.id);
  const on = all.filter((f) => isOn(f) && (!f.parent || isOn(all.find((x) => x.id === f.parent))));
  const flat = (k) => on.flatMap((f) => f[k] || []);
  return { host: new URL(p.startURL).hostname.split(".").slice(-2).join("."), blockPaths: flat("blockPaths"), hideSelectors: flat("hideSelectors"), hideIfText: flat("hideIfText"),
    redirects: [...(p.redirects || []), ...flat("redirects")], exceptions: flat("exceptions"), cleanupCSS: [p.cleanupCSS, ...on.map((f) => f.css || "")].join("\n"),
    flags: p.flags || [], homePath: p.homePath, wideViewport: p.wideViewport || null, ignoreMedia: p.ignoreMedia || null, feedEnd: p.feedEnd || null, pageCard: p.pageCard || null, fillGaps: p.fillGaps || false, camera: p.camera || null, miniPlayer: p.miniPlayer || null, voiceNotes: p.voiceNotes || null, noAutofocus: p.noAutofocus || null, press: [...(p.press || []), ...flat("press")] };
}
export const script = (id, turnOn) => `window.__SANSCROLL_CONFIG__ = ${JSON.stringify(config(id, turnOn))};\n${blocker}`;
