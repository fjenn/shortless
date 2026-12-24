import { test } from "node:test";
import assert from "node:assert/strict";
import { book } from "./lib/core.mjs";

// Ads stay. No rule may target one, wherever in the rule file it hides.
test("no rule hides ads", () => {
  const bad = /promoted-|companion-(ad|slot)|statement-banner|ad-slot|\bsponsored\b|\(Ad\||paid partnership|placementTracking/i;
  for (const p of book.platforms) assert.doesNotMatch(JSON.stringify(p), bad, p.id);
});
