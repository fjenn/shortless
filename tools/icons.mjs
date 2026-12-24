// Renders brand/icon.svg into the iPhone app's icon set. Run from core/: node ../tools/icons.mjs
import { createRequire } from "node:module";
import { readFileSync, writeFileSync } from "node:fs";
const { chromium } = createRequire(new URL("../core/", import.meta.url))("playwright");
const root = new URL("../", import.meta.url);
const set = new URL("app/ios/Sanscroll/Assets.xcassets/AppIcon.appiconset/", root);
const svg = readFileSync(new URL("brand/icon.svg", root), "utf8");
const paint = { AppIcon: ["#F7F4EC", "#141411"], AppIconDark: ["#161512", "#FFFFF9"], AppIconTinted: ["#000000", "#FFFFFF"] };
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1024, height: 1024 } });
for (const [name, [back, front]] of Object.entries(paint)) {
  const art = svg.replace("#F7F4EC", back).replace("#141411", front).replace("<svg ", '<svg width="1024" height="1024" ');
  await page.setContent(`<body style="margin:0">${art}`);
  await page.screenshot({ path: new URL(name + ".png", set).pathname });
}
await browser.close();
const image = (filename, value) => ({ filename, idiom: "universal", platform: "ios", size: "1024x1024",
  ...(value && { appearances: [{ appearance: "luminosity", value }] }) });
writeFileSync(new URL("Contents.json", set), JSON.stringify({ images: [image("AppIcon.png"), image("AppIconDark.png", "dark"),
  image("AppIconTinted.png", "tinted")], info: { author: "xcode", version: 1 } }, null, 2) + "\n");
