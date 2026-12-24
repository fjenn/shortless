// Shortless page script, based on Unreel (MIT). Injected at document start into the main frame.
// The native side prepends `window.__SANSCROLL_CONFIG__ = {...}` with the rules
// for the enabled features, so this file contains no site-specific logic.
(() => {
  "use strict";
  // Sites replace the timer functions with their own schedulers (Instagram
  // does), and theirs can't cancel ours. Keep the browser's originals from
  // before any site code runs.
  const setInterval = window.setInterval.bind(window);
  const clearInterval = window.clearInterval.bind(window);
  const setTimeout = window.setTimeout.bind(window);
  const requestAnimationFrame = window.requestAnimationFrame.bind(window);
  const queueMicrotask = window.queueMicrotask.bind(window);
  const start = () => {
  const cfg = window.__SANSCROLL_CONFIG__;
  if (!cfg || window.__sanscrollInstalled) return;
  // Sign-in hosts open in the same window and share paths like "/".
  if (cfg.host && location.hostname !== cfg.host && !location.hostname.endsWith("." + cfg.host)) return;
  window.__sanscrollInstalled = true;

  // Web views lack some browser features. A site that assumes them crashes on
  // start, so it gets ones that answer "not available", as a browser would
  // when you decline them.
  if (cfg.fillGaps) {
    if (!("serviceWorker" in navigator)) {
      const none = new EventTarget();
      Object.assign(none, {
        controller: null,
        ready: new Promise(() => {}),
        register: () => Promise.reject(new DOMException("Not supported", "NotSupportedError")),
        getRegistration: () => Promise.resolve(undefined),
        getRegistrations: () => Promise.resolve([]),
        startMessages: () => {},
      });
      Object.defineProperty(navigator, "serviceWorker", { value: none, configurable: true });
    }
    // Android's web view has no permissions API; Snapchat's camera waits on it forever.
    // Camera and microphone answer "granted": the app itself asks once when the site
    // starts recording, and a "prompt" here only gets an endless "allow it" tip.
    if (!navigator.permissions) {
      const state = (name) => (name === "camera" || name === "microphone" ? "granted" : "prompt");
      const query = ({ name } = {}) => Promise.resolve(Object.assign(new EventTarget(), { name, state: state(name), onchange: null }));
      Object.defineProperty(navigator, "permissions", { value: { query }, configurable: true });
    }
    if (!("Notification" in window)) {
      window.Notification = class extends EventTarget {
        static permission = "denied";
        static requestPermission(done) {
          if (done) done("denied");
          return Promise.resolve("denied");
        }
        close() {}
      };
    }
    if (!window.PublicKeyCredential) {
      window.PublicKeyCredential = class {
        static isConditionalMediationAvailable() { return Promise.resolve(false); }
        static isUserVerifyingPlatformAuthenticatorAvailable() { return Promise.resolve(false); }
      };
    }
    if (!window.requestIdleCallback) {
      window.requestIdleCallback = (run) => setTimeout(() => run({ didTimeout: false, timeRemaining: () => 10 }), 1);
      window.cancelIdleCallback = clearTimeout;
    }
    if (cfg.camera && cfg.camera.native && cfg.camera.view) nativeCamera(cfg.camera); else cameraFeed();
    if (cfg.camera && cfg.camera.preview && cfg.camera.root && cfg.camera.setter) photoEditor(cfg.camera);
    if (cfg.voiceNotes) voiceNotes(cfg.voiceNotes);
  }

  // Photos, videos and voice notes from the app, in pieces (window.__shortlessMedia).
  function mediaFromApp() {
    if (globalThis.__shortlessMedia) return globalThis.__shortlessMedia;
    const transfers = new Map();
    const on = {};
    const api = {
      on,
      begin(id, mime, meta) { transfers.set(id, { mime, meta, parts: [] }); },
      part(id, text) {
        const t = transfers.get(id);
        if (!t) return;
        const raw = atob(text), bytes = new Uint8Array(raw.length);
        for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
        t.parts.push(bytes);
      },
      end(id) {
        const t = transfers.get(id);
        transfers.delete(id);
        if (t && on[t.meta.kind]) on[t.meta.kind](new Blob(t.parts, { type: t.mime }), t.meta);
      },
      closeCamera() { if (on.close) on.close(); },
      recording(started) { if (on.recording) on.recording(started); },
    };
    globalThis.__shortlessMedia = api;
    return api;
  }

  // React keeps a component's props on its elements; the site's own functions are found there.
  function propUp(el, name, levels = 80) {
    const key = el && Object.keys(el).find((k) => k.startsWith("__reactFiber$"));
    for (let f = key && el[key], i = 0; f && i < levels; f = f.return, i++) {
      const p = f.memoizedProps;
      if (p && typeof p === "object" && p[name] !== undefined && p[name] !== null) return p[name];
    }
    return undefined;
  }

  function hint(text) {
    let el = document.querySelector("[data-shortless-hint]");
    if (!el) {
      el = document.createElement("div");
      el.setAttribute("data-shortless-hint", "");
      el.style.cssText = "position:fixed;left:50%;bottom:96px;transform:translateX(-50%);max-width:80vw;padding:10px 16px;border-radius:18px;background:rgba(20,20,20,.88);color:#fff;font:500 15px/1.3 -apple-system,system-ui,sans-serif;text-align:center;z-index:2147483647;pointer-events:none;transition:opacity .2s;opacity:0";
      document.documentElement.appendChild(el);
    }
    el.textContent = text;
    el.style.opacity = "1";
    clearTimeout(el.__t);
    el.__t = setTimeout(() => { el.style.opacity = "0"; }, 2200);
  }

  // The phone's own camera in place of the site's (Snapchat's is made for computers: one lens,
  // mirrored, small pictures, no zoom). The site gets a dark stand-in while the app's camera
  // covers it; what that takes goes to the site's own preview, to edit and send as usual.
  function nativeCamera(camera) {
    const rule = camera.native;
    const md = navigator.mediaDevices;
    if (!md || !md.getUserMedia || !HTMLCanvasElement.prototype.captureStream) return;
    const media = mediaFromApp();
    const standIns = new Set();
    // The app asks for the camera itself. Without a "granted" here, Snapchat shows how to allow
    // it in Safari on a Mac, again after every update of the app, as web views forget the answer.
    const asked = navigator.permissions;
    if (asked && asked.query) {
      const query = asked.query.bind(asked);
      Object.defineProperty(asked, "query", {
        configurable: true,
        value: (what) => (what && what.name === "camera"
          ? Promise.resolve(Object.assign(new EventTarget(), { name: "camera", state: "granted", onchange: null }))
          : query(what)),
      });
    }
    const num = (x) => (typeof x === "number" ? x : x && typeof x === "object" ? x.exact ?? x.ideal : undefined);
    const gum = md.getUserMedia.bind(md);
    md.getUserMedia = async (want) => {
      const v = want && want.video;
      const ratio = v && typeof v === "object" ? num(v.aspectRatio) || (num(v.width) && num(v.height) && num(v.width) / num(v.height)) : 0;
      // The camera for snaps asks for a tall picture; calls and quick checks get the real one.
      if (!(ratio > 0 && ratio < 1)) return gum(want);
      const c = document.createElement("canvas");
      c.width = 406; c.height = 720;
      const g = c.getContext("2d");
      const paint = () => { g.fillStyle = "#000"; g.fillRect(0, 0, c.width, c.height); };
      paint();
      const stream = c.captureStream(10);
      const track = stream.getVideoTracks()[0];
      const timer = setInterval(() => (track.readyState === "live" ? paint() : clearInterval(timer)), 100);
      if (want.audio) {
        try {
          const ac = new (window.AudioContext || window.webkitAudioContext)();
          stream.addTrack(ac.createMediaStreamDestination().stream.getAudioTracks()[0]);
        } catch (_) {}
      }
      standIns.add(track);
      return stream;
    };

    // Open while the site shows its camera: a stand-in is live, its view is on screen, and no
    // photo is being edited.
    const view = () => [...document.querySelectorAll(camera.view)].find((e) => e.getBoundingClientRect().width > 40);
    let open = false, inUse = null;
    // Snapchat turns its camera off after a while without a touch on its own buttons, unless it
    // is recording. The touches go to the app's camera, or its photo library, so it's told that.
    const using = (yes) => {
      if (yes) inUse = propUp(view(), rule.inUse);
      try { if (typeof inUse === "function") inUse(yes); } catch (_) {}
      if (!yes) inUse = null;
    };
    setInterval(() => {
      for (const t of standIns) if (t.readyState !== "live") standIns.delete(t);
      const now = standIns.size > 0 && !!view() && !document.querySelector(camera.root);
      if (now !== open) {
        open = now;
        using(now);
        post({ type: "camera", open: String(now) });
      }
    }, 250);

    media.on.close = () => {
      for (const sel of rule.close || []) {
        const b = [...document.querySelectorAll(sel)].find((e) => e.getBoundingClientRect().width > 0);
        if (b) { b.click(); break; }
      }
    };

    let codec = 1; // H.264 in the site's list, if it can't be read
    const codecOf = () => {
      try {
        let req;
        const list = globalThis[(cfg.voiceNotes && cfg.voiceNotes.chunks) || ""];
        if (list && list.push && rule.codecModule) list.push([[Symbol("shortless")], {}, (r) => { req = r; }]);
        const h264 = req && req(rule.codecModule)[rule.codecs].H264;
        if (typeof h264 === "number") codec = h264;
      } catch (_) {}
      return codec;
    };
    const loaded = (el, event) => new Promise((ok, no) => {
      el.addEventListener(event, ok, { once: true });
      el.addEventListener("error", no, { once: true });
      setTimeout(() => no(new Error("timeout")), 15000);
    });

    media.on.shot = async (blob, meta) => {
      let ok = false;
      try {
        const at = view() || document.querySelector(camera.view);
        const setImage = propUp(at, rule.baseImage), setVideo = propUp(at, rule.baseVideo);
        const dpr = devicePixelRatio || 1;
        const url = URL.createObjectURL(blob);
        if (!meta.video && typeof setImage === "function") {
          // As it was on screen: cut to the screen's shape, at most phone-screen sized.
          const img = new Image();
          img.src = url;
          await img.decode();
          const w = img.naturalWidth, h = img.naturalHeight, want = meta.aspect > 0 ? meta.aspect : 9 / 16;
          const out = document.createElement("canvas"), g = out.getContext("2d");
          if (meta.whole) {
            // From the library: all of it, on the screen's shape.
            out.width = 1080; out.height = Math.min(2400, Math.round(1080 / want));
            const s = Math.min(out.width / w, out.height / h);
            g.fillStyle = "#000"; g.fillRect(0, 0, out.width, out.height);
            g.drawImage(img, (out.width - w * s) / 2, (out.height - h * s) / 2, w * s, h * s);
          } else {
          const cw = w / h > want ? Math.round(h * want) : w, ch = w / h > want ? h : Math.round(w / want);
          const s = Math.min(1, 1080 / cw, 2400 / ch);
          out.width = Math.round(cw * s); out.height = Math.round(ch * s);
          if (meta.mirror) { g.translate(out.width, 0); g.scale(-1, 1); }
          g.drawImage(img, (w - cw) / 2, (h - ch) / 2, cw, ch, 0, 0, out.width, out.height);
          }
          URL.revokeObjectURL(url);
          const jpeg = await new Promise((done) => out.toBlob(done, "image/jpeg", 0.92));
          if (jpeg) { setImage(jpeg, { width: out.width / dpr, height: out.height / dpr }); ok = true; }
        } else if (meta.video && typeof setVideo === "function") {
          const v = document.createElement("video");
          v.muted = true; v.playsInline = true; v.preload = "metadata"; v.src = url;
          await loaded(v, "loadedmetadata");
          const dims = { width: v.videoWidth, height: v.videoHeight };
          v.removeAttribute("src"); v.load();
          URL.revokeObjectURL(url);
          setVideo(blob, meta.sound ? blob : undefined, dims, codecOf());
          ok = true;
        }
      } catch (_) {}
      post({ type: "shot", ok: String(ok) });
    };
  }

  // Voice notes: hold the mic at the end of the chat's text field, let go to send, slide left
  // to cancel. The phone records (AAC, which every Snapchat app plays); the site's own
  // messaging sends it, as its phone apps do.
  function voiceNotes(rule) {
    const media = mediaFromApp();
    let req = null;
    const send = () => {
      try {
        if (!req) {
          const list = globalThis[rule.chunks];
          if (list && list.push) list.push([[Symbol("shortless")], {}, (r) => { req = r; }]);
        }
        const store = req && req(rule.storeModule)[rule.storeKey];
        const fn = store && store.getState().messaging[rule.action];
        return typeof fn === "function" ? fn : null;
      } catch (_) { return null; }
    };
    const field = () => [...document.querySelectorAll(rule.input)].find((e) => e.getBoundingClientRect().width > 60);
    const mic = document.createElement("button");
    mic.type = "button";
    mic.setAttribute("aria-label", "Hold to record a voice note");
    mic.innerHTML = '<svg width="22" height="22" viewBox="0 0 24 24" fill="currentColor"><path d="M12 14c1.66 0 3-1.34 3-3V5c0-1.66-1.34-3-3-3S9 3.34 9 5v6c0 1.66 1.34 3 3 3zm5.91-3c-.49 0-.9.36-.98.85C16.52 14.2 14.47 16 12 16s-4.52-1.8-4.93-4.15c-.08-.49-.49-.85-.98-.85-.61 0-1.09.54-1 1.14.49 3 2.89 5.35 5.91 5.78V20c0 .55.45 1 1 1s1-.45 1-1v-2.08c3.02-.43 5.42-2.78 5.91-5.78.1-.6-.39-1.14-1-1.14z"/></svg>';
    mic.style.cssText = "position:fixed;width:36px;height:36px;border:0;border-radius:50%;padding:0;margin:0;display:none;align-items:center;justify-content:center;background:transparent;color:#8a8d91;z-index:2147483640;touch-action:none;-webkit-touch-callout:none;-webkit-user-select:none;user-select:none;-webkit-tap-highlight-color:transparent";
    const bar = document.createElement("div");
    bar.style.cssText = "position:fixed;display:none;align-items:center;gap:10px;padding:0 16px;box-sizing:border-box;border-radius:20px;background:#fff;color:#16191c;font:500 16px/1 -apple-system,system-ui,sans-serif;z-index:2147483641;pointer-events:none;box-shadow:0 0 0 1px rgba(0,0,0,.08)";
    bar.innerHTML = '<span data-dot style="width:10px;height:10px;border-radius:50%;background:#ff3b30;flex:none"></span><span data-time style="font-variant-numeric:tabular-nums;min-width:38px">0:00</span><span data-what style="flex:1;text-align:right;color:#8a8d91;font-size:14px">‹ Slide to cancel</span>';
    let attached = false;
    const attach = () => {
      if (attached) return;
      attached = true;
      document.documentElement.append(mic, bar);
    };

    // idle → starting → recording → sending
    let phase = "idle", startX = 0, began = 0, ticker = 0, lastField = null;
    const show = (what) => {
      bar.querySelector("[data-what]").textContent = what;
    };
    const reset = () => {
      phase = "idle";
      clearInterval(ticker);
      bar.style.display = "none";
      bar.querySelector("[data-dot]").style.opacity = "1";
    };
    const conversation = () => propUp(lastField, "conversationId");

    setInterval(() => {
      const f = field();
      if (!f || !send() || !propUp(f, "conversationId")) {
        mic.style.display = "none";
        if (phase === "idle") bar.style.display = "none";
        return;
      }
      attach();
      lastField = f;
      const r = f.getBoundingClientRect();
      const empty = !f.textContent.trim();
      mic.style.display = empty || phase !== "idle" ? "flex" : "none";
      f.style.paddingRight = empty ? "40px" : "";
      Object.assign(mic.style, { left: r.right - 40 + "px", top: r.top + (r.height - 36) / 2 + "px" });
      Object.assign(bar.style, { left: r.left + "px", top: r.top + "px", width: r.width - 42 + "px", height: r.height + "px" });
    }, 250);

    mic.addEventListener("pointerdown", (e) => {
      e.preventDefault();
      if (phase !== "idle") return;
      try { mic.setPointerCapture(e.pointerId); } catch (_) {}
      phase = "starting";
      startX = e.clientX;
      began = Date.now();
      mic.style.color = "#ff3b30";
      bar.style.display = "flex";
      bar.querySelector("[data-time]").textContent = "0:00";
      show("‹ Slide to cancel");
      post({ type: "voice", action: "start" });
    });
    // A long press is also a context menu, which Snapchat takes for a screenshot.
    mic.addEventListener("contextmenu", (e) => { e.preventDefault(); e.stopPropagation(); });
    mic.addEventListener("pointermove", (e) => {
      if ((phase === "starting" || phase === "recording") && e.clientX - startX < -90) {
        post({ type: "voice", action: "cancel" });
        mic.style.color = "#8a8d91";
        reset();
        hint("Voice note canceled");
      }
    });
    const letGo = () => {
      mic.style.color = "#8a8d91";
      if (phase === "starting") { phase = "letgo"; return; }
      if (phase !== "recording") return;
      if (Date.now() - began < 700) {
        post({ type: "voice", action: "cancel" });
        reset();
        hint("Hold to record, let go to send");
        return;
      }
      phase = "sending";
      clearInterval(ticker);
      bar.querySelector("[data-dot]").style.opacity = "0";
      show("Sending…");
      post({ type: "voice", action: "stop" });
    };
    mic.addEventListener("pointerup", letGo);
    mic.addEventListener("pointercancel", letGo);

    media.on.recording = (started) => {
      if (!started) {
        const was = phase;
        reset();
        if (was === "starting" || was === "letgo") hint("Shortless needs the microphone for voice notes");
        return;
      }
      if (phase === "letgo") { post({ type: "voice", action: "cancel" }); reset(); hint("Hold to record, let go to send"); return; }
      if (phase !== "starting") { post({ type: "voice", action: "cancel" }); return; }
      phase = "recording";
      began = Date.now();
      ticker = setInterval(() => {
        const s = Math.floor((Date.now() - began) / 1000);
        bar.querySelector("[data-time]").textContent = Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0");
        bar.querySelector("[data-dot]").style.opacity = s % 2 ? ".35" : "1";
      }, 250);
    };

    media.on.voice = async (blob) => {
      const conv = conversation(), fn = send();
      try {
        if (!conv || !fn) throw new Error("no chat");
        await fn({ phoneNumbers: [], conversations: [conv], stories: [], massSnaps: [] }, blob, navigator.language || "en-US");
      } catch (_) {
        hint("The voice note couldn’t be sent");
      }
      reset();
    };
  }

  // Drawing and stickers on a photo before it's sent. The site's own editor has a caption
  // only. Edits sit over the photo while you make them, and go into the picture the site
  // encodes when you send or save it.
  function photoEditor(rule) {
    const COLORS = ["#ffffff", "#111111", "#ff3b30", "#ff9500", "#ffcc00", "#34c759", "#0a84ff", "#af52de"];
    const EMOJI = "😂 😍 🥹 😭 😎 🤩 😘 🥳 😅 🤔 🙄 😴 🤯 😡 🥶 🤡 👻 💀 👀 🙈 ❤️ 🧡 💛 💚 💙 💜 🖤 💔 💯 🔥 ✨ ⭐ 🌈 ☀️ 🌙 ⚡ 🎉 🎂 🍕 🍔 🍟 🍿 ☕ 🍻 ⚽ 🏀 🎮 🎧 📸 🚗 ✈️ 🏖️ 🐶 🐱 🦄 🐸 🌸 🌵 👍 👎 👏 🙏 💪 🤞 ✌️ 👋".split(" ");
    const BUTTON = "width:36px;height:36px;border-radius:50%;border:0;padding:0;margin:0;display:flex;align-items:center;justify-content:center;background:rgba(0,0,0,.32);pointer-events:auto;-webkit-tap-highlight-color:transparent;cursor:pointer;color:#fff";
    const icon = (path) => `<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">${path}</svg>`;
    const PEN = icon('<path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z"/>');
    const FACE = icon('<circle cx="12" cy="12" r="9"/><path d="M8 14s1.5 2 4 2 4-2 4-2"/><path d="M9 9h.01M15 9h.01"/>');
    const UNDO = icon('<path d="M9 14 4 9l5-5"/><path d="M4 9h10.5a5.5 5.5 0 0 1 0 11H11"/>');
    const BIN = icon('<path d="M3 6h18"/><path d="M8 6V4h8v2"/><path d="M19 6l-1 14H6L5 6"/>');

    let photo = null, size = null, view = null; // the shown photo, its pixel size, where it sits on screen
    let edits = []; // strokes {color, width, points} and stickers {emoji, x, y, size}, in photo pixels
    let drawing = false, color = COLORS[2];

    const layer = document.createElement("div");
    layer.setAttribute("data-shortless-editor", "");
    layer.style.cssText = "position:fixed;left:0;top:0;width:0;height:0;pointer-events:none;z-index:2147483645;display:none;overflow:hidden;touch-action:none";
    const canvas = document.createElement("canvas");
    canvas.style.cssText = "position:absolute;inset:0;width:100%;height:100%;pointer-events:none;touch-action:none";
    layer.appendChild(canvas);
    const tools = document.createElement("div");
    tools.style.cssText = "position:fixed;display:none;flex-direction:column;gap:12px;align-items:center;z-index:2147483646;pointer-events:none";
    const button = (label, svg, act) => {
      const b = document.createElement("button");
      b.type = "button"; b.title = label; b.setAttribute("aria-label", label); b.innerHTML = svg; b.style.cssText = BUTTON;
      b.addEventListener("click", (e) => { e.preventDefault(); e.stopPropagation(); act(); });
      return b;
    };
    const pen = button("Draw", PEN, () => setDrawing(!drawing));
    const smile = button("Stickers", FACE, () => openSheet());
    const undo = button("Undo", UNDO, () => { edits.pop(); paint(); commit(); });
    const palette = document.createElement("div");
    palette.style.cssText = "display:none;flex-direction:column;gap:9px;align-items:center;pointer-events:auto;padding-top:4px";
    for (const c of COLORS) {
      const dot = document.createElement("button");
      dot.type = "button"; dot.setAttribute("aria-label", "Colour " + c); dot.dataset.color = c;
      dot.style.cssText = `width:24px;height:24px;border-radius:50%;padding:0;margin:0;background:${c};border:2px solid rgba(255,255,255,.9);box-shadow:0 1px 4px rgba(0,0,0,.35);pointer-events:auto;cursor:pointer`;
      dot.addEventListener("click", (e) => { e.preventDefault(); e.stopPropagation(); color = c; markColor(); });
      palette.appendChild(dot);
    }
    tools.append(pen, smile, undo, palette);
    const bin = document.createElement("div");
    bin.innerHTML = BIN;
    bin.style.cssText = "position:fixed;left:50%;width:52px;height:52px;margin-left:-26px;border-radius:50%;display:none;align-items:center;justify-content:center;background:rgba(0,0,0,.45);z-index:2147483646;pointer-events:none;transition:transform .15s";
    const sheet = document.createElement("div");
    sheet.style.cssText = "position:fixed;left:0;right:0;bottom:0;height:46%;background:rgba(20,20,20,.94);border-radius:18px 18px 0 0;z-index:2147483647;display:none;flex-wrap:wrap;align-content:flex-start;justify-content:center;gap:4px;padding:16px 10px calc(16px + env(safe-area-inset-bottom));overflow-y:auto;box-sizing:border-box;-webkit-overflow-scrolling:touch";
    for (const e of EMOJI) {
      const b = document.createElement("button");
      b.type = "button"; b.textContent = e; b.setAttribute("aria-label", e);
      b.style.cssText = "width:56px;height:56px;font-size:36px;line-height:56px;background:none;border:0;padding:0;cursor:pointer";
      b.addEventListener("click", (ev) => { ev.preventDefault(); ev.stopPropagation(); addSticker(e); closeSheet(); });
      sheet.appendChild(b);
    }
    sheet.addEventListener("click", (e) => { if (e.target === sheet) closeSheet(); });

    const attach = () => {
      if (layer.isConnected) return;
      document.documentElement.append(layer, tools, bin, sheet);
    };

    function markColor() {
      for (const d of palette.children) d.style.transform = d.dataset.color === color ? "scale(1.3)" : "none";
      pen.style.background = drawing ? color : "rgba(0,0,0,.32)";
    }
    function setDrawing(on) {
      drawing = on;
      palette.style.display = on ? "flex" : "none";
      canvas.style.pointerEvents = on ? "auto" : "none";
      markColor();
    }
    function openSheet() { setDrawing(false); sheet.style.display = "flex"; }
    function closeSheet() { sheet.style.display = "none"; }

    // Screen point <-> photo pixel. The photo fills its frame and is cut at the sides.
    const fit = () => {
      const s = Math.max(view.width / size.w, view.height / size.h);
      return { s, x: view.left + (view.width - size.w * s) / 2, y: view.top + (view.height - size.h * s) / 2 };
    };
    const toPhoto = (cx, cy) => { const f = fit(); return { x: (cx - f.x) / f.s, y: (cy - f.y) / f.s }; };

    function render(g, scale, dx, dy) {
      for (const e of edits) {
        if (e.points) {
          g.strokeStyle = e.color; g.lineWidth = e.width * scale; g.lineCap = "round"; g.lineJoin = "round";
          g.beginPath();
          e.points.forEach((p, i) => (i ? g.lineTo(dx + p.x * scale, dy + p.y * scale) : g.moveTo(dx + p.x * scale, dy + p.y * scale)));
          if (e.points.length === 1) g.lineTo(dx + e.points[0].x * scale + 0.01, dy + e.points[0].y * scale);
          g.stroke();
        } else {
          g.font = `${e.size * scale}px "Apple Color Emoji","Noto Color Emoji","Segoe UI Emoji",sans-serif`;
          g.textAlign = "center"; g.textBaseline = "middle";
          g.fillText(e.emoji, dx + e.x * scale, dy + e.y * scale);
        }
      }
    }
    function paint() {
      undo.style.display = edits.length ? "flex" : "none";
      if (!view) return;
      const dpr = devicePixelRatio || 1;
      const w = Math.round(view.width * dpr), h = Math.round(view.height * dpr);
      if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
      const g = canvas.getContext("2d");
      g.clearRect(0, 0, w, h);
      const f = fit();
      render(g, f.s * dpr, (f.x - view.left) * dpr, (f.y - view.top) * dpr);
    }
    function addSticker(emoji) {
      if (!size) return;
      const mid = toPhoto(view.left + view.width / 2, view.top + view.height * 0.42);
      edits.push({ emoji, x: mid.x, y: mid.y, size: Math.min(size.w, size.h) * 0.22 });
      paint();
      commit();
    }

    // Finger on the photo: drawing, or moving and sizing a sticker.
    let stroke = null, held = null;
    const stickerAt = (p) => {
      for (let i = edits.length - 1; i >= 0; i--) {
        const e = edits[i];
        if (!e.points && Math.abs(p.x - e.x) < e.size * 0.6 && Math.abs(p.y - e.y) < e.size * 0.6) return e;
      }
      return null;
    };
    const overBin = (t) => {
      const r = bin.getBoundingClientRect();
      return t.clientX > r.left - 20 && t.clientX < r.right + 20 && t.clientY > r.top - 20 && t.clientY < r.bottom + 20;
    };
    const gap = (ts) => Math.hypot(ts[0].clientX - ts[1].clientX, ts[0].clientY - ts[1].clientY);
    addEventListener("touchstart", (e) => {
      if (!view || sheet.style.display !== "none" || (e.target && e.target.closest && e.target.closest("button, textarea, [contenteditable], [role=dialog]"))) return;
      const t = e.touches[0];
      if (t.clientX < view.left || t.clientX > view.right || t.clientY < view.top || t.clientY > view.bottom) return;
      if (held && e.touches.length === 2) { held.pinch = { d: gap(e.touches), size: held.sticker.size }; e.preventDefault(); return; }
      if (e.touches.length !== 1) return;
      const p = toPhoto(t.clientX, t.clientY);
      const s = stickerAt(p);
      if (s) {
        held = { sticker: s, from: p, x: s.x, y: s.y, pinch: null };
        edits.splice(edits.indexOf(s), 1); edits.push(s); // to the front
        bin.style.display = "flex";
        e.preventDefault(); e.stopPropagation();
      } else if (drawing) {
        stroke = { color, width: 6 / fit().s, points: [p] };
        edits.push(stroke);
        paint();
        e.preventDefault(); e.stopPropagation();
      }
    }, { capture: true, passive: false });
    addEventListener("touchmove", (e) => {
      if (!held && !stroke) return;
      e.preventDefault(); e.stopPropagation();
      const t = e.touches[0];
      if (held) {
        if (held.pinch && e.touches.length === 2) {
          held.sticker.size = Math.max(16, held.pinch.size * (gap(e.touches) / held.pinch.d));
        } else if (e.touches.length === 1) {
          const p = toPhoto(t.clientX, t.clientY);
          held.sticker.x = held.x + p.x - held.from.x; held.sticker.y = held.y + p.y - held.from.y;
          bin.style.transform = overBin(t) ? "scale(1.25)" : "none";
        }
      } else {
        stroke.points.push(toPhoto(t.clientX, t.clientY));
      }
      paint();
    }, { capture: true, passive: false });
    const lift = (e) => {
      if (held) {
        if (e.touches.length) return; // one finger of a pinch lifted
        const t = e.changedTouches[0];
        if (overBin(t)) edits.splice(edits.indexOf(held.sticker), 1);
        held = null; bin.style.display = "none"; bin.style.transform = "none";
        paint();
        commit();
        e.stopPropagation();
      } else if (stroke) {
        stroke = null;
        commit();
        e.stopPropagation();
      }
    };
    addEventListener("touchend", lift, { capture: true, passive: true });
    addEventListener("touchcancel", lift, { capture: true, passive: true });

    // Follow the shown photo; a new or closed one starts clean.
    setInterval(() => {
      const img = [...document.querySelectorAll(rule.preview)].find((i) => i.naturalWidth && i.getBoundingClientRect().width > innerWidth * 0.5);
      if (!img) {
        if (photo) { photo = null; view = null; edits = []; setDrawing(false); closeSheet(); }
        layer.style.display = tools.style.display = "none";
        return;
      }
      if (!setter()) { layer.style.display = tools.style.display = "none"; return; }
      attach();
      if (img !== photo || img.currentSrc !== photo.__shortlessSrc) {
        photo = img; img.__shortlessSrc = img.currentSrc; edits = []; handed = false; setDrawing(false);
      }
      size = { w: img.naturalWidth, h: img.naturalHeight };
      const r = img.getBoundingClientRect();
      const moved = !view || r.left !== view.left || r.top !== view.top || r.width !== view.width || r.height !== view.height;
      view = r;
      Object.assign(layer.style, { display: "block", left: r.left + "px", top: r.top + "px", width: r.width + "px", height: r.height + "px" });
      // Under the site's own caption button at the top right.
      const top = Math.max(r.top, 0), right = Math.min(r.right, innerWidth);
      Object.assign(tools.style, { display: "flex", top: top + 12 + 36 + 14 + "px", left: right - 12 - 36 + "px" });
      bin.style.top = Math.min(r.bottom, innerHeight) - 130 + "px";
      if (moved) paint();
    }, 200);

    // The site makes the picture it sends or saves by painting the shown photo on a canvas
    // (with the caption when there is one); our edits are painted along with it. A photo
    // without a caption is sent as it was taken, so then the edited picture is handed to
    // the site as the one to send, the same way a caption's picture is.
    const paintImage = CanvasRenderingContext2D.prototype.drawImage;
    CanvasRenderingContext2D.prototype.drawImage = function (src, ...rest) {
      const out = paintImage.call(this, src, ...rest);
      try {
        const c = this.canvas;
        if (src === photo && edits.length && size && c && rest.length === 4 && !rest[0] && !rest[1] &&
            Math.abs(rest[2] - c.width) < 2 && Math.abs(rest[3] - c.height) < 2) {
          this.save();
          render(this, c.width / size.w, 0, 0);
          this.restore();
        }
      } catch (_) {}
      return out;
    };
    // The site's own setter for the picture to send, from its preview component.
    const setter = () => {
      const root = document.querySelector(rule.root);
      if (!root) return null;
      const key = Object.keys(root).find((k) => k.startsWith("__reactFiber$"));
      for (let f = key && root[key], i = 0; f && i < 40; f = f.return, i++) {
        const fn = f.memoizedProps && f.memoizedProps[rule.setter];
        if (typeof fn === "function") return fn;
      }
      return null;
    };
    const captionBox = () => document.querySelector(rule.root + " textarea");
    let handed = false, timer = 0;
    // Hand over the edited picture, or have the site paint its caption picture again.
    function commit() {
      clearTimeout(timer);
      timer = setTimeout(() => {
        try {
          const set = setter();
          if (!set || !photo || !size) return;
          const box = captionBox();
          if (box && box.value) {
            // Typing makes the site paint the caption picture again, edits included.
            const own = Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, "value").set;
            const text = box.value;
            own.call(box, text + " "); box.dispatchEvent(new Event("input", { bubbles: true }));
            own.call(box, text); box.dispatchEvent(new Event("input", { bubbles: true }));
            handed = false;
            return;
          }
          if (!edits.length) { if (handed) { set(rule.slot, undefined); handed = false; } return; }
          const c = document.createElement("canvas");
          c.width = size.w; c.height = size.h;
          c.getContext("2d").drawImage(photo, 0, 0, c.width, c.height);
          c.toBlob((b) => { if (b && edits.length) { set(rule.slot, b); handed = true; } }, "image/jpeg", 0.95);
        } catch (_) {}
      }, 250);
    }
    // Deleting the caption sends the plain photo again; put the edits back.
    let hadCaption = false;
    setInterval(() => {
      const now = !!(captionBox() && captionBox().value);
      if (hadCaption && !now && edits.length) commit();
      hadCaption = now;
    }, 300);
    paint();
  }

  // Cameras. A phone camera gives 4:3 frames whatever shape the site asks for, and a
  // site built for computers (Snapchat) squeezes them into its tall frame. And a
  // computer site's camera lacks what a phone camera has: zoom, filters, flipping.
  // So the page gets a camera track this script paints from the real one: cropped to
  // the asked shape, zoomed and filtered. Everything that reads it (preview, photo,
  // lenses, recording) sees the same picture.
  function cameraFeed() {
    const md = navigator.mediaDevices;
    if (!md || !md.getUserMedia || !window.HTMLCanvasElement || !HTMLCanvasElement.prototype.captureStream) return;
    const feeds = []; // live ones, newest last
    const outIds = new Set();
    const num = (x) => (typeof x === "number" ? x : x && typeof x === "object" ? x.exact ?? x.ideal : undefined);
    const cut = (w, h, ratio) => {
      if (!ratio || Math.abs(w / h - ratio) < 0.02) return { x: 0, y: 0, w, h };
      return w / h > ratio
        ? { x: Math.round((w - h * ratio) / 2), y: 0, w: Math.round(h * ratio), h }
        : { x: 0, y: Math.round((h - w / ratio) / 2), w, h: Math.round(w / ratio) };
    };
    const look = { filter: 0 }; // kept when the camera flips or reopens
    const trace = [];
    if (cfg.debug) window.__shortlessCamera = { feeds: () => feeds.map((f) => [f.cam.label, f.users.size, f.ended]), trace };
    const stopTrack = MediaStreamTrack.prototype.stop;
    const gum = md.getUserMedia.bind(md);
    md.getUserMedia = async (want) => {
      const real = await gum(want);
      if (cfg.debug) trace.push("gum " + JSON.stringify(want) + " " + new Error().stack.split("\n").slice(2, 5).join("|"));
      const v = want && want.video;
      if (!v || !real.getVideoTracks().length) return real;
      const ratio = typeof v === "object" ? num(v.aspectRatio) || (num(v.width) && num(v.height) && num(v.width) / num(v.height)) : 0;
      // Only the camera itself asks for a shape; quick checks for a camera (Snapchat makes
      // several, and leaves them open) pass through untouched.
      if (!(ratio > 0)) return real;
      try { return await feedOf(real, ratio); } catch (_) { return real; }
    };

    async function feedOf(real, ratio) {
      const cam = real.getVideoTracks()[0];
      const el = document.createElement("video");
      el.muted = true; el.playsInline = true; el.setAttribute("playsinline", "");
      // In the page, barely visible: some web views stop painting videos that aren't.
      el.style.cssText = "position:fixed;left:0;top:0;width:2px;height:2px;opacity:.01;pointer-events:none;z-index:-1";
      el.srcObject = new MediaStream([cam]);
      (document.body || document.documentElement).appendChild(el);
      try {
        await el.play();
        for (let i = 0; !el.videoWidth; i++) {
          if (i > 80) throw new Error("no frames");
          await new Promise((d) => setTimeout(d, 50));
        }
      } catch (e) { el.remove(); throw e; }
      const canvas = document.createElement("canvas");
      const f = { cam, el, canvas, ctx: canvas.getContext("2d"), ratio, zoom: 1, base: 0, ended: false };
      const caps = cam.getCapabilities ? cam.getCapabilities() : {};
      if (caps.zoom && caps.zoom.max > caps.zoom.min) f.hw = { min: caps.zoom.min, max: caps.zoom.max, base: cam.getSettings().zoom || caps.zoom.min };
      paint(f);
      const out = canvas.captureStream().getVideoTracks()[0];
      f.out = out;
      outIds.add(out.id);
      f.users = new Set([out]);
      Object.defineProperties(out, {
        stop: { configurable: true, value: () => release(f, out) },
        label: { configurable: true, get: () => cam.label },
        enabled: { configurable: true, get: () => cam.enabled, set: (on) => { cam.enabled = on; } },
        getSettings: { configurable: true, value: () => Object.assign({}, cam.getSettings(), { width: canvas.width, height: canvas.height, aspectRatio: canvas.width / canvas.height, zoom: undefined }) },
        getCapabilities: { configurable: true, value: () => (cam.getCapabilities ? cam.getCapabilities() : {}) },
        getConstraints: { configurable: true, value: () => cam.getConstraints() },
        applyConstraints: { configurable: true, value: (c) => cam.applyConstraints(c) },
      });
      cam.addEventListener("ended", () => end(f));
      feeds.push(f);
      const next = () => {
        if (f.ended) return;
        paint(f);
        if (el.requestVideoFrameCallback) el.requestVideoFrameCallback(next); else setTimeout(next, 33);
      };
      next();
      tools();
      return new MediaStream([out, ...real.getAudioTracks()]);
    }

    function paint(f) {
      const w = f.el.videoWidth, h = f.el.videoHeight;
      if (!w || !h) return;
      const c = cut(w, h, f.ratio);
      if (f.canvas.width !== c.w || f.canvas.height !== c.h) { f.canvas.width = c.w; f.canvas.height = c.h; }
      const z = f.hw ? 1 : f.zoom, zw = c.w / z, zh = c.h / z;
      if (canFilter) f.ctx.filter = FILTERS[look.filter][1];
      f.ctx.drawImage(f.el, c.x + (c.w - zw) / 2, c.y + (c.h - zh) / 2, zw, zh, 0, 0, c.w, c.h);
    }

    // The camera stays on while the page holds the track or a copy of it.
    function release(f, t) {
      if (cfg.debug) trace.push("stop " + (t === f.out ? "out" : "copy") + " " + f.cam.label);
      f.users.delete(t);
      if (t !== f.out) stopTrack.call(t);
      if (!f.users.size) end(f);
    }
    const feedOf_ = (t) => feeds.find((f) => f.users.has(t));
    const cloneTrack = MediaStreamTrack.prototype.clone;
    MediaStreamTrack.prototype.clone = function () {
      const copy = cloneTrack.call(this);
      const f = feedOf_(this);
      if (f) {
        f.users.add(copy);
        outIds.add(copy.id);
        Object.defineProperty(copy, "stop", { configurable: true, value: () => release(f, copy) });
        copy.addEventListener("ended", () => f.users.delete(copy));
      }
      return copy;
    };
    const cloneStream = MediaStream.prototype.clone;
    MediaStream.prototype.clone = function () {
      if (!this.getTracks().some(feedOf_)) return cloneStream.call(this);
      return new MediaStream(this.getTracks().map((t) => t.clone()));
    };

    function end(f) {
      if (f.ended) return;
      f.ended = true;
      stopTrack.call(f.cam);
      f.el.pause(); f.el.srcObject = null; f.el.remove();
      feeds.splice(feeds.indexOf(f), 1);
      if (f.out.readyState !== "ended") { stopTrack.call(f.out); f.out.dispatchEvent(new Event("ended")); }
    }

    // A preview of your own camera never needs sound, and Android's web view only
    // starts unmuted video after a tap, which leaves Snapchat's camera black.
    const isCamera = (t) => outIds.has(t.id) || !!(t.getSettings && t.getSettings().deviceId);
    const muteCamera = (el) => {
      const s = el.srcObject;
      if (s && typeof s.getVideoTracks === "function" && s.getVideoTracks().some(isCamera)) el.muted = true;
    };
    const play = HTMLMediaElement.prototype.play;
    HTMLMediaElement.prototype.play = function () {
      muteCamera(this);
      return play.call(this);
    };
    const source = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, "srcObject");
    if (source && source.set) {
      Object.defineProperty(HTMLMediaElement.prototype, "srcObject", {
        configurable: true,
        get() { return source.get.call(this); },
        set(value) {
          source.set.call(this, value);
          muteCamera(this);
          if (this.autoplay && this.paused && this.muted) this.play().catch(() => {});
        },
      });
    }

    // Swipe sideways on the camera for these, as in Snapchat's app.
    const FILTERS = [
      ["Normal", "none"],
      ["Vivid", "saturate(1.5) contrast(1.08)"],
      ["Warm", "sepia(0.3) saturate(1.35) brightness(1.03)"],
      ["Cool", "hue-rotate(12deg) saturate(0.9) brightness(1.05) contrast(1.05)"],
      ["Vintage", "sepia(0.55) contrast(0.9) brightness(1.07)"],
      ["Fade", "contrast(0.82) brightness(1.12) saturate(0.75)"],
      ["Drama", "contrast(1.35) saturate(1.15) brightness(0.94)"],
      ["Black & white", "grayscale(1) contrast(1.12)"],
    ];
    const canFilter = (() => {
      try { const g = document.createElement("canvas").getContext("2d"); g.filter = "grayscale(1)"; return g.filter === "grayscale(1)"; } catch (_) { return false; }
    })();

    const live = () => feeds[feeds.length - 1];

    function setZoom(f, z) {
      const max = f.hw ? Math.min(10, f.hw.max / f.hw.base) : 4;
      f.zoom = Math.max(1, Math.min(max, z));
      if (f.hw) f.cam.applyConstraints({ advanced: [{ zoom: f.hw.base * f.zoom }] }).catch(() => { f.hw = null; });
      return f.zoom;
    }

    // Flipping uses the site's own camera list, so the site knows which way the camera
    // faces (lenses and the mirrored selfie view depend on it).
    let flipping = false;
    async function flip() {
      const toggle = cfg.camera && document.querySelector(cfg.camera.chooser);
      const f = live();
      if (!toggle || flipping) return;
      flipping = true;
      document.documentElement.setAttribute("data-shortless-flipping", "");
      try {
        if (toggle.getAttribute("aria-expanded") !== "true") toggle.click();
        const list = () => document.getElementById(toggle.id.replace(/toggle-button$/, "menu")) || toggle.parentElement;
        let options = [];
        for (let i = 0; i < 20 && !options.length; i++) {
          options = [...list().querySelectorAll("[role=option]")];
          if (!options.length) await new Promise((d) => setTimeout(d, 50));
        }
        if (!options.length) return;
        const front = /front|user|facetime|selfie|voor|frontal|avant/i;
        const facing = f && f.cam.getSettings().facingMode;
        const nowFront = facing ? facing === "user" : f ? front.test(f.cam.label) : false;
        const named = (o) => o.textContent.trim();
        const fits = options.filter((o) => front.test(named(o)) !== nowFront);
        const plain = fits.find((o) => !/ultra|tele|dual|triple|wide|depth|infrared/i.test(named(o)));
        const chosen = plain || fits[0] || options.find((o) => o.getAttribute("aria-selected") !== "true" && !o.querySelector("svg")) || options[0];
        chosen.click();
        if (toggle.getAttribute("aria-expanded") === "true") toggle.click();
      } finally {
        setTimeout(() => { flipping = false; document.documentElement.removeAttribute("data-shortless-flipping"); }, 400);
      }
    }

    // Buttons and gestures over the camera, while one shows.
    let layer = null, flipButton = null, label = null, labelTimer = 0, watching = 0;
    function tools() {
      if (!cfg.camera || layer) return;
      layer = document.createElement("div");
      layer.setAttribute("data-shortless-camera", "");
      layer.style.cssText = "position:fixed;inset:0;pointer-events:none;z-index:2147483646;display:none";
      flipButton = document.createElement("button");
      flipButton.type = "button";
      flipButton.title = "Flip camera";
      flipButton.setAttribute("aria-label", "Flip camera");
      flipButton.innerHTML = '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M20 11a8 8 0 0 0-14.3-4.9L4 8"/><path d="M4 4v4h4"/><path d="M4 13a8 8 0 0 0 14.3 4.9L20 16"/><path d="M20 20v-4h-4"/></svg>';
      flipButton.style.cssText = "position:absolute;width:36px;height:36px;border-radius:50%;border:0;padding:0;margin:0;display:flex;align-items:center;justify-content:center;background:rgba(0,0,0,.32);pointer-events:auto;-webkit-tap-highlight-color:transparent;cursor:pointer";
      flipButton.addEventListener("click", (e) => { e.preventDefault(); e.stopPropagation(); flip(); });
      label = document.createElement("div");
      label.style.cssText = "position:absolute;left:50%;transform:translate(-50%,-50%);padding:8px 16px;border-radius:18px;background:rgba(0,0,0,.4);color:#fff;font:600 17px/1.2 -apple-system,system-ui,sans-serif;opacity:0;transition:opacity .25s;white-space:nowrap";
      layer.append(flipButton, label);
      document.documentElement.appendChild(layer);
      addEventListener("touchstart", onStart, { capture: true, passive: true });
      addEventListener("touchmove", onMove, { capture: true, passive: false });
      addEventListener("touchend", onEnd, { capture: true, passive: true });
      watching = setInterval(place, 250);
      place();
    }

    // The camera preview: the biggest video showing while a camera is live.
    let view = null;
    function place() {
      view = null;
      if (live()) {
        for (const v of document.querySelectorAll("video")) {
          if (feeds.some((f) => f.el === v)) continue;
          const r = v.getBoundingClientRect();
          if (r.width * r.height < innerWidth * innerHeight * 0.25 || getComputedStyle(v).visibility === "hidden") continue;
          if (!view || r.width * r.height > view.width * view.height) view = r;
        }
      }
      layer.style.display = view ? "block" : "none";
      if (!view) return;
      const top = Math.max(view.top, 0), right = Math.min(view.right, innerWidth);
      flipButton.style.top = top + 12 + 36 + 12 + "px";
      flipButton.style.left = right - 12 - 36 + "px";
      flipButton.style.display = cfg.camera && document.querySelector(cfg.camera.chooser) ? "flex" : "none";
      label.style.top = top + (Math.min(view.bottom, innerHeight) - top) * 0.4 + "px";
    }

    function say(text) {
      label.textContent = text;
      label.style.opacity = "1";
      clearTimeout(labelTimer);
      labelTimer = setTimeout(() => { label.style.opacity = "0"; }, 900);
    }

    const onControl = (t) => t && t.closest && t.closest("button, a, input, textarea, [role=button], [role=option], [role=listbox], [contenteditable]");
    const inside = (x, y) => view && x >= view.left && x <= view.right && y >= view.top && y <= view.bottom;
    let pinch = null, swipe = null, lastTap = 0;
    const gap = (ts) => Math.hypot(ts[0].clientX - ts[1].clientX, ts[0].clientY - ts[1].clientY);
    function onStart(e) {
      if (!view || !live()) return;
      const ts = e.touches;
      if (ts.length === 2 && inside(ts[0].clientX, ts[0].clientY) && inside(ts[1].clientX, ts[1].clientY)) {
        pinch = { d: gap(ts), z: live().zoom }; swipe = null; return;
      }
      if (ts.length !== 1) { swipe = null; return; }
      const t = ts[0];
      // The bottom of the preview holds the shutter and lenses, which scroll sideways themselves.
      if (!inside(t.clientX, t.clientY) || onControl(e.target) || t.clientY > view.bottom - view.height * 0.25) { swipe = null; return; }
      swipe = { x: t.clientX, y: t.clientY, at: Date.now() };
    }
    function onMove(e) {
      if (!pinch || e.touches.length !== 2 || !live()) return;
      e.preventDefault();
      const z = setZoom(live(), pinch.z * (gap(e.touches) / pinch.d));
      say(z.toFixed(1).replace(/\.0$/, "") + "×");
    }
    function onEnd(e) {
      if (pinch) { if (e.touches.length < 2) pinch = null; swipe = null; return; }
      if (!swipe || !live()) return;
      const t = e.changedTouches[0], dx = t.clientX - swipe.x, dy = t.clientY - swipe.y, dt = Date.now() - swipe.at;
      swipe = null;
      if (canFilter && Math.abs(dx) > 50 && Math.abs(dx) > Math.abs(dy) * 2 && dt < 700) {
        look.filter = (look.filter + (dx < 0 ? 1 : FILTERS.length - 1)) % FILTERS.length;
        say(FILTERS[look.filter][0]);
        lastTap = 0;
        return;
      }
      if (Math.abs(dx) < 12 && Math.abs(dy) < 12 && dt < 300) {
        const now = Date.now();
        if (now - lastTap < 320) { lastTap = 0; flip(); } else lastTap = now;
      }
    }

    // Some web views (iPhone's) have no MediaStreamTrackProcessor, which recording needs.
    if (window.MediaStreamTrackProcessor || !window.VideoFrame) return;
    window.MediaStreamTrackProcessor = function MediaStreamTrackProcessor(init) {
      const track = init && init.track;
      if (!track) throw new TypeError("A track is required");
      return track.kind === "video" ? videoFrames(track) : audioFrames(track);
    };

    function videoFrames(track) {
      const el = document.createElement("video");
      el.muted = true; el.playsInline = true; el.srcObject = new MediaStream([track]);
      el.play().catch(() => {});
      const canvas = document.createElement("canvas");
      const ctx = canvas.getContext("2d");
      let last = -1;
      const next = () => new Promise((done) => {
        if (el.requestVideoFrameCallback) el.requestVideoFrameCallback(() => done());
        else setTimeout(done, 33);
      });
      const stop = () => { el.pause(); el.srcObject = null; };
      return {
        readable: new ReadableStream({
          async pull(out) {
            for (;;) {
              if (track.readyState === "ended") { stop(); out.close(); return; }
              await next();
              const w = el.videoWidth, h = el.videoHeight;
              if (!w || !h || el.currentTime === last) continue;
              last = el.currentTime;
              if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
              ctx.drawImage(el, 0, 0, w, h);
              out.enqueue(new VideoFrame(canvas, { timestamp: Math.round(performance.now() * 1000) }));
              return;
            }
          },
          cancel: stop,
        }, { highWaterMark: 1 }),
      };
    }

    function audioFrames(track) {
      const s = track.getSettings();
      const channels = Math.max(1, Math.min(2, s.channelCount || 1));
      const Ctx = window.AudioContext || window.webkitAudioContext;
      const ac = s.sampleRate ? new Ctx({ sampleRate: s.sampleRate }) : new Ctx();
      const source = ac.createMediaStreamSource(new MediaStream([track]));
      const tap = ac.createScriptProcessor(2048, channels, channels);
      const mute = ac.createGain(); mute.gain.value = 0;
      source.connect(tap); tap.connect(mute); mute.connect(ac.destination);
      let push = null, ended = false, at = 0;
      const stop = () => { ended = true; tap.onaudioprocess = null; source.disconnect(); ac.close().catch(() => {}); };
      track.addEventListener("ended", stop);
      return {
        readable: new ReadableStream({
          start(out) {
            push = out;
            tap.onaudioprocess = (e) => {
              if (ended) return;
              const n = e.inputBuffer.length;
              const data = new Float32Array(n * channels);
              for (let c = 0; c < channels; c++) data.set(e.inputBuffer.getChannelData(Math.min(c, e.inputBuffer.numberOfChannels - 1)), c * n);
              push.enqueue(new AudioData({ format: "f32-planar", sampleRate: ac.sampleRate, numberOfFrames: n, numberOfChannels: channels, timestamp: Math.round((at / ac.sampleRate) * 1e6), data }));
              at += n;
            };
            ac.resume().catch(() => {});
          },
          cancel: stop,
        }),
      };
    }
  }

  // Custom rules come from the user, so skip anything that doesn't compile
  // instead of letting one typo break the whole script.
  const compile = (pattern) => {
    try { return new RegExp(pattern); } catch (_) { return null; }
  };
  const blockPaths = cfg.blockPaths.map(compile).filter(Boolean);
  const redirects = cfg.redirects
    .map((r) => ({ from: compile(r.from), to: r.to }))
    .filter((r) => r.from);
  const exceptions = cfg.exceptions
    .map((e) => ({ path: compile(e.path), from: compile(e.from) }))
    .filter((e) => e.path && e.from);
  const textRules = cfg.hideIfText
    .map((r) => ({ selector: r.selector, within: r.within, text: compile(r.text), scanned: new WeakMap() }))
    .filter((r) => r.text)
    // The same pattern unanchored, to test a whole post's text at once.
    .map((r) => ({ ...r, loose: compile(r.text.source.replace(/^\^/, "").replace(/\$$/, "")) }));

  const post = (message) => {
    try { window.webkit.messageHandlers.sanscroll.postMessage(message); } catch (_) {}
  };
  // Tell the app once the page shows real content (text or a large
  // picture that isn't hidden), so it can drop its loading screen without
  // waiting for every image and script to finish.
  if (cfg.debug) {
    try {
      new PerformanceObserver((list) => {
        for (const e of list.getEntries()) post({ type: "timing", name: e.name, t: Math.round(e.startTime) });
      }).observe({ type: "paint", buffered: true });
    } catch (_) {}
  }
  // A page that is mostly hidden on purpose (Search without its grid) has
  // little text or media: count it as shown once it has loaded and its
  // controls are on screen.
  let completeAt = 0;
  const sparseButReady = () => {
    if (document.readyState !== "complete") return false;
    completeAt = completeAt || performance.now();
    if (performance.now() - completeAt < 600) return false;
    return [...document.querySelectorAll("a[href],button,input")]
      .filter((e) => e.getClientRects().length).length >= 4;
  };
  const painted = setInterval(() => {
    const body = document.body;
    if (!body) return;
    const text = (body.innerText || "").replace(/\s+/g, " ").trim().length;
    const media = text > 150 || [...document.querySelectorAll("img,video")].some((m) => {
      const r = m.getBoundingClientRect();
      return r.width * r.height > 20000 && r.top < innerHeight && r.bottom > 0;
    }) || sparseButReady();
    if (media) {
      clearInterval(painted);
      post({ type: "painted" });
      if (cfg.debug) post({ type: "timing", name: "content", t: Math.round(performance.now()) });
    }
  }, 100);
  setTimeout(() => clearInterval(painted), 20000);

  // Pages that came before your first touch were redirects, not places to go back to.
  const touched = (event) => {
    if (!event.isTrusted) return;
    for (const type of ["pointerdown", "keydown"]) window.removeEventListener(type, touched, true);
    post({ type: "touched" });
  };
  for (const type of ["pointerdown", "keydown"]) window.addEventListener(type, touched, true);

  // On iPhones a tap that makes something appear on hover only does that, so a
  // reel in a chat took two taps. Pictures and videos you can tap don't hover.
  const inMedia = (el) => !!el?.closest?.("a, button, [role=button], [role=link]")?.querySelector("img, video");
  const noHover = (event) => {
    // Sites also read "left A for B" as entering B.
    if (inMedia(/out$/.test(event.type) ? event.relatedTarget : event.target)) event.stopImmediatePropagation();
  };
  for (const type of ["mouseover", "mouseenter", "mousemove", "mouseout", "pointerover", "pointerenter", "pointerout"]) {
    window.addEventListener(type, noHover, true);
  }

  // A chat puts the cursor in its message box as it opens, which would throw the
  // keyboard over it, and again behind a reel you open. Then only a tap on the box counts.
  const quiet = cfg.noAutofocus && compile(cfg.noAutofocus);
  if (quiet) {
    const firstAsked = new WeakMap();
    let lastDown = { at: -1e9, x: 0, y: 0, media: false };
    window.addEventListener("pointerdown", (event) => {
      lastDown = { at: performance.now(), x: event.clientX, y: event.clientY, media: inMedia(event.target) };
    }, true);
    window.addEventListener("focusin", (event) => {
      const field = event.target;
      if (!quiet.test(location.pathname) || !(field.isContentEditable || /^(INPUT|TEXTAREA)$/.test(field.tagName))) return;
      const now = performance.now();
      if (!firstAsked.has(field)) firstAsked.set(field, now);
      const box = field.getBoundingClientRect();
      const tapped = now - lastDown.at < 1000 && lastDown.x >= box.left - 24 && lastDown.x <= box.right + 24 &&
        lastDown.y >= box.top - 24 && lastDown.y <= box.bottom + 24;
      if (!tapped && (lastDown.media || now - firstAsked.get(field) < 1500)) field.blur();
    }, true);
  }

  // The page shrinks to make room for the keyboard, which would lift the site's
  // tab bar on top of it. Apps keep theirs underneath, so it goes meanwhile.
  let fullHeight = 0;
  let fullWidth = 0;
  const keyboardOpen = () => {
    // iPhones zoom in on small text fields, which shrinks both numbers; undo that.
    const zoom = window.visualViewport?.scale || 1;
    const width = innerWidth * zoom;
    const height = innerHeight * zoom;
    if (Math.abs(width - fullWidth) > 8) [fullWidth, fullHeight] = [width, 0];
    fullHeight = Math.max(fullHeight, height);
    return fullHeight - height >= 150;
  };
  const tuckTabBar = () => {
    const tucked = document.querySelector("[data-sanscroll-tabbar]");
    if (!keyboardOpen()) return tucked?.removeAttribute("data-sanscroll-tabbar");
    if (tucked) return;
    const tabs = "a[href], [role=tab]";
    const seen = new Set();
    for (const tab of document.querySelectorAll(tabs)) {
      for (let el = tab; el && el !== document.body && !seen.has(el); el = el.parentElement) {
        seen.add(el);
        if (!/fixed|sticky/.test(getComputedStyle(el).position)) continue;
        const box = el.getBoundingClientRect();
        // A bar with a text field or only buttons belongs to what you're typing.
        if (box.height > 0 && box.height <= 120 && box.width >= innerWidth * 0.9 && Math.abs(box.bottom - innerHeight) < 3 &&
          el.querySelectorAll(tabs).length >= 3 && !el.querySelector("input, textarea, [contenteditable]")) {
          el.setAttribute("data-sanscroll-tabbar", "");
          return;
        }
      }
    }
  };
  // iPhones scroll to the field before the page shrinks, which can leave it under the edge.
  const showField = () => {
    const field = document.activeElement;
    if (!keyboardOpen() || !field || !(field.isContentEditable || /^(INPUT|TEXTAREA)$/.test(field.tagName))) return;
    const view = window.visualViewport;
    const box = field.getBoundingClientRect();
    if (box.height < view.height && (box.bottom > view.offsetTop + view.height || box.top < view.offsetTop)) field.scrollIntoView({ block: "center" });
  };
  window.addEventListener("resize", () => {
    tuckTabBar();
    for (const wait of [350, 800, 1300]) setTimeout(() => { tuckTabBar(); showField(); }, wait);
  });

  // Dragging the page down closes the keyboard, as in any messages app.
  let dragFrom = null;
  window.addEventListener("touchstart", (event) => {
    const field = document.activeElement;
    const typing = field && (field.isContentEditable || /^(INPUT|TEXTAREA)$/.test(field.tagName));
    dragFrom = typing && event.touches.length === 1 && !field.contains(event.target) ? event.touches[0].clientY : null;
  }, { capture: true, passive: true });
  window.addEventListener("touchmove", (event) => {
    if (dragFrom === null || event.touches[0].clientY - dragFrom < 40) return;
    dragFrom = null;
    document.activeElement?.blur();
  }, { capture: true, passive: true });

  const toURL = (href) => {
    try { return new URL(href, location.href); } catch (_) { return null; }
  };
  // Rules match the path plus query string, e.g. "/?variant=following".
  const targetOf = (url) => url.pathname + url.search;

  const redirectFor = (url) => {
    if (!url) return null;
    for (const r of redirects) {
      const target = targetOf(url);
      if (!r.from.test(target)) continue;
      const to = target.replace(r.from, r.to);
      return r.from.test(to) ? null : to; // a rule that matches its own result would never stop
    }
    return null;
  };

  // A blocked page you were allowed into via an exception (e.g. a reel
  // opened from DMs). Only that exact page is allowed, not the next swipe.
  // The app notes it for full page loads, and it holds when that page is reloaded.
  let allowedTarget = null;
  try {
    const noted = sessionStorage.getItem("sanscroll-allowed");
    if (noted === location.pathname + location.search) allowedTarget = noted;
  } catch (_) {}
  const allow = (target) => {
    allowedTarget = target;
    try { sessionStorage.setItem("sanscroll-allowed", target); } catch (_) {}
  };
  const isException = (target, fromTarget) =>
    exceptions.some((e) => e.path.test(target) && e.from.test(fromTarget));
  const isBlocked = (url) => {
    if (!url) return false;
    const target = targetOf(url);
    if (target === allowedTarget) return false;
    return blockPaths.some((re) => re.test(target));
  };

  // 1. Hide elements with CSS. Selectors match new content automatically,
  //    so infinite scroll is covered without watching the DOM. One rule per
  //    selector, so an invalid selector only drops itself.
  const installStyle = () => {
    if (document.getElementById("sanscroll-style")) return;
    const style = document.createElement("style");
    style.id = "sanscroll-style";
    (document.head || document.documentElement).appendChild(style);
    const sheet = style.sheet;
    const add = (rule) => {
      try { sheet.insertRule(rule, sheet.cssRules.length); } catch (_) {}
    };
    for (const selector of cfg.hideSelectors) add(`${selector} { display: none !important; }`);
    add("html { -webkit-tap-highlight-color: transparent; }");
    add("[data-sanscroll-tabbar] { display: none !important; }");
    if (cfg.pageCard) {
      add(".sanscroll-card { position: fixed; inset: 0; margin: auto; height: max-content; max-width: 300px; padding: 0 24px; z-index: 1; text-align: center; font: 15px/1.45 -apple-system, system-ui, sans-serif; color: var(--sanscroll-ink); }");
      add(".sanscroll-card strong { display: block; font-size: 20px; font-weight: 700; letter-spacing: -.01em; }");
      add(".sanscroll-card p { margin: 8px 0 22px; opacity: .65; }");
      add(".sanscroll-card a { display: block; padding: 14px 20px; border-radius: 999px; font-weight: 600; text-decoration: none; color: inherit; }");
      add(".sanscroll-card a:first-of-type { background: var(--sanscroll-ink); color: var(--sanscroll-paper); }");
    }
    if (cfg.feedEnd) {
      // Everything after the note (the site's own loader) goes, so nothing
      // is left on screen to trigger another fetch.
      add("html[data-sanscroll-feed-end] .sanscroll-feed-end ~ * { display: none !important; }");
      // The site's own spinner may sit elsewhere on the page; it would spin forever.
      add("html[data-sanscroll-feed-end] [role=progressbar] { display: none !important; }");
      add(".sanscroll-feed-end { padding: 48px 32px 120px; text-align: center; font: 15px/1.4 -apple-system, system-ui, sans-serif; }");
      add(".sanscroll-feed-end strong { display: block; font-size: 17px; font-weight: 600; }");
      add(".sanscroll-feed-end p { margin: 6px 0 18px; opacity: .6; }");
      add(".sanscroll-feed-end button { font: inherit; font-weight: 600; color: inherit; background: none; border: 1px solid color-mix(in srgb, currentColor 25%, transparent); border-radius: 999px; padding: 11px 20px; min-height: 44px; }");
    }
    if (cfg.cleanupCSS) {
      // cleanupCSS may hold several rules; split on closing braces.
      cfg.cleanupCSS.split("}").filter((r) => r.trim()).forEach((r) => add(r + "}"));
    }
  };

  // Some pages (TikTok Studio's upload page) only work at desktop width.
  // There, lay the page out wide and let the phone scale it to fit.
  const wide = cfg.wideViewport && compile(cfg.wideViewport.path);
  // Pages can carry several viewport tags (the last wins), so rewrite them
  // all, keeping each one's own value to restore on other pages.
  const applyViewport = () => {
    if (!wide || !document.head) return;
    const want = wide.test(location.pathname);
    const content = `width=${cfg.wideViewport.width}, user-scalable=yes`;
    let metas = [...document.querySelectorAll("meta[name=viewport]")];
    if (want && !metas.length) {
      const meta = document.createElement("meta");
      meta.name = "viewport";
      document.head.appendChild(meta);
      metas = [meta];
    }
    for (const meta of metas) {
      const own = meta.getAttribute("data-sanscroll-own");
      if (want) {
        if (own === null) meta.setAttribute("data-sanscroll-own", meta.getAttribute("content") || "");
        if (meta.getAttribute("content") !== content) meta.setAttribute("content", content);
      } else if (own !== null) {
        meta.setAttribute("content", own || "width=device-width, initial-scale=1");
        meta.removeAttribute("data-sanscroll-own");
      }
    }
  };

  // Switches off one of the site's own media queries on some pages, e.g. the
  // one that drops names from a list that now has the whole screen.
  const skip = cfg.ignoreMedia && compile(cfg.ignoreMedia.path);
  const ownMedia = new Map(); // rule -> the site's query
  const applyMedia = () => {
    if (!skip) return;
    const off = skip.test(targetOf(location));
    for (const sheet of document.styleSheets) {
      let rules;
      try { rules = sheet.cssRules; } catch (_) { continue; }
      for (const rule of rules) {
        if (!rule.media) continue;
        if (!ownMedia.has(rule) && rule.media.mediaText.includes(cfg.ignoreMedia.query)) ownMedia.set(rule, rule.media.mediaText);
      }
    }
    for (const [rule, own] of ownMedia) {
      const want = off ? "not all" : own;
      if (rule.media.mediaText !== want) rule.media.mediaText = want;
    }
  };
  if (skip) document.addEventListener("load", (e) => { if (e.target.tagName === "LINK") applyMedia(); }, true);

  // Lets CSS rules target a page, e.g. html[data-sanscroll-path='/'] article.
  const markPath = () => {
    document.documentElement.setAttribute("data-sanscroll-path", location.pathname);
    document.documentElement.setAttribute("data-sanscroll-query", location.search);
    applyViewport();
    applyMedia();
  };

  // 2. Hide elements by their text, for labels CSS can't see ("Sponsored").
  // Scanning runs while the reader scrolls, so skip what can't match: an
  // element whose text is unchanged since the last look, or whose text
  // doesn't contain the label anywhere.
  const scanText = () => {
    for (const rule of textRules) {
      let candidates;
      try { candidates = document.querySelectorAll(`${rule.selector}:not([data-sanscroll-hidden])`); } catch (_) { continue; }
      for (const el of candidates) {
        const text = el.textContent;
        if (rule.scanned.get(el) === text.length) continue;
        rule.scanned.set(el, text.length);
        if (rule.loose && !rule.loose.test(text)) continue;
        for (const label of el.querySelectorAll(rule.within)) {
          if (rule.text.test(label.textContent.trim())) {
            el.setAttribute("data-sanscroll-hidden", "");
            el.style.setProperty("display", "none", "important");
            break;
          }
        }
      }
    }
  };
  // 3. Flags: words on <html data-sanscroll-flags> that say what the page is
  //    showing (e.g. which feed tab is selected), so CSS rules can depend
  //    on things a selector alone can't see.
  const flagRules = (cfg.flags || [])
    .map((f) => ({ name: f.name, selector: f.selector, text: compile(f.text) }))
    .filter((f) => f.text);
  const updateFlags = () => {
    if (!flagRules.length) return;
    const on = [];
    for (const f of flagRules) {
      let els;
      try { els = document.querySelectorAll(f.selector); } catch (_) { continue; }
      for (const el of els) {
        if (f.text.test(el.textContent.trim())) { on.push(f.name); break; }
      }
    }
    const value = on.join(" ");
    if (document.documentElement.getAttribute("data-sanscroll-flags") !== value) {
      document.documentElement.setAttribute("data-sanscroll-flags", value);
    }
  };

  let scanQueued = false;
  const queueScan = () => {
    if (scanQueued || (!textRules.length && !flagRules.length)) return;
    scanQueued = true;
    setTimeout(() => { scanQueued = false; scanText(); updateFlags(); }, 200);
  };

  const install = () => {
    installStyle();
    markPath();
    updateFlags();
    queueScan();
  };
  install();
  document.addEventListener("DOMContentLoaded", install);
  // Some apps rebuild <head>; put the style back if it disappears. Also
  // rescan text rules as new posts load.
  new MutationObserver(() => {
    installStyle();
    applyViewport();
    queueScan();
  }).observe(document.documentElement, { childList: true, subtree: true });

  // 3b. Feed end. When most of a feed is hidden, the site keeps fetching more
  //     to fill the screen: an endless spinner for the reader and a stream of
  //     requests from their account. After a run of hidden posts with nothing
  //     new to show, close the feed with a short note. Asking for more is a
  //     deliberate tap, never a scroll.
  const end = cfg.feedEnd && compile(cfg.feedEnd.path) ? cfg.feedEnd : null;
  const endPath = end && compile(end.path);
  const seenPosts = new Map(); // key -> was it visible
  let endBudget = end ? end.maxHiddenRun : 0;
  let endNote = null;
  const postKey = (post) => {
    const link = post.querySelector(end.key);
    return link ? link.getAttribute("href") : null;
  };
  const openFeed = () => {
    if (endNote) endNote.remove();
    endNote = null;
    document.documentElement.removeAttribute("data-sanscroll-feed-end");
  };
  // With most posts hidden, what's left may not fill the screen. Then there
  // is nothing to scroll, and a site that loads more on scroll never does:
  // the reader sees an endless spinner. Prod it the way a scroll would,
  // at most once a second. The feed-end budget still caps how much loads.
  let lastNudge = 0;
  const nudgeLoading = (posts) => {
    const root = document.scrollingElement || document.documentElement;
    if (root.scrollHeight - root.scrollTop > innerHeight * 1.5) return; // enough left to scroll
    const now = Date.now();
    if (now - lastNudge < 1000) return;
    lastNudge = now;
    window.dispatchEvent(new Event("scroll"));
    document.dispatchEvent(new Event("scroll"));
    // Loaders watched by an IntersectionObserver only report a change, so
    // take whatever follows the posts out of view for a frame.
    const list = posts[posts.length - 1].parentElement;
    const after = [list && list.nextElementSibling, list && list.parentElement && list.parentElement.nextElementSibling]
      .filter((e) => e && !e.classList.contains("sanscroll-feed-end"));
    for (const e of after) e.style.setProperty("display", "none");
    requestAnimationFrame(() => requestAnimationFrame(() => {
      for (const e of after) e.style.removeProperty("display");
    }));
  };

  const updateFeedEnd = () => {
    if (!end) return;
    if (!endPath.test(targetOf(location))) {
      if (endNote) openFeed();
      seenPosts.clear();
      endBudget = end.maxHiddenRun;
      return;
    }
    let posts;
    try { posts = [...document.querySelectorAll(end.post)]; } catch (_) { return; }
    for (const post of posts) {
      const key = postKey(post);
      if (key && !seenPosts.has(key)) {
        seenPosts.set(key, getComputedStyle(post).display !== "none");
      }
    }
    if (endNote) {
      if (!endNote.isConnected) openFeed(); else return;
    }
    let run = 0;
    for (const visible of [...seenPosts.values()].reverse()) {
      if (visible) break;
      run++;
    }
    if (!posts.length) return;
    if (run < endBudget) {
      nudgeLoading(posts);
      return;
    }
    const list = posts[posts.length - 1].parentElement;
    if (!list) return;
    endNote = document.createElement("div");
    endNote.className = "sanscroll-feed-end";
    // Match the site's own text, whatever theme it is in.
    const sample = posts.find((p) => getComputedStyle(p).display !== "none") || list;
    endNote.style.color = getComputedStyle(sample).color;
    const title = document.createElement("strong");
    title.textContent = end.title;
    const detail = document.createElement("p");
    detail.textContent = end.detail;
    const more = document.createElement("button");
    more.type = "button";
    more.textContent = end.more;
    more.addEventListener("click", () => {
      endBudget = run + end.maxHiddenRun;
      openFeed();
      window.dispatchEvent(new Event("scroll"));
    });
    endNote.append(title, detail, more);
    list.after(endNote);
    document.documentElement.setAttribute("data-sanscroll-feed-end", "");
  };

  // 3c. Page card: a short note with one or two links on a page that would
  //     otherwise be blank, such as Subscriptions while signed out.
  const card = cfg.pageCard;
  const cardPath = card && compile(card.path);
  let cardEl = null;
  // Black or white, whichever reads on what is really behind the card. Sites
  // have their own themes, so the phone's setting doesn't decide this.
  const tintCard = () => {
    const behind = document.elementsFromPoint(innerWidth / 2, innerHeight / 2)
      .filter((e) => !cardEl.contains(e)).concat(document.body, document.documentElement)
      .map((e) => (getComputedStyle(e).backgroundColor.match(/[\d.]+/g) || []).map(Number))
      .find((c) => c.length === 3 || c[3] > 0.5);
    const light = (c) => 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2] > 140;
    const dark = behind ? !light(behind)
      : light((getComputedStyle(document.body).color.match(/[\d.]+/g) || [0, 0, 0]).map(Number));
    cardEl.style.setProperty("--sanscroll-ink", dark ? "#fff" : "#000");
    cardEl.style.setProperty("--sanscroll-paper", dark ? "#000" : "#fff");
  };
  const updatePageCard = () => {
    if (!cardPath) return;
    const wanted = document.body && document.readyState !== "loading" &&
      cardPath.test(targetOf(location)) &&
      document.querySelector(card.ready) &&
      // Content a rule has hidden leaves the page just as blank.
      ![...document.querySelectorAll(card.unless)].some((e) => e.getClientRects().length);
    if (!wanted) {
      if (cardEl) { cardEl.remove(); cardEl = null; }
      return;
    }
    if (cardEl && cardEl.isConnected) { tintCard(); return; }
    cardEl = document.createElement("div");
    cardEl.className = "sanscroll-card";
    const title = document.createElement("strong");
    title.textContent = card.title;
    const detail = document.createElement("p");
    detail.textContent = card.detail;
    cardEl.append(title, detail);
    for (const link of card.links) {
      const el = document.createElement("a");
      el.href = link.href || "#";
      el.textContent = link.label;
      // Presses one of the site's own buttons instead of loading a page.
      if (link.press) {
        el.addEventListener("click", (event) => {
          event.preventDefault();
          event.stopPropagation();
          const target = document.querySelector(link.press);
          if (target) target.click();
        });
      }
      cardEl.append(el);
    }
    tintCard();
    document.body.append(cardEl);
  };

  // 3d. Press one of the site's own controls when it lands on the wrong view,
  //     e.g. the Following tab when X opens on For You. A few tries per page
  //     visit, so a control that does nothing can't be pressed forever.
  const presses = (cfg.press || [])
    .map((p) => ({ path: compile(p.path), when: p.when, target: p.target, unasked: p.unasked, tries: 0 }))
    .filter((p) => p.path);
  // `unasked` ones leave alone what your own tap just opened.
  let tappedAt = -Infinity;
  document.addEventListener("click", (e) => { if (e.isTrusted) tappedAt = performance.now(); }, true);
  const updatePresses = () => {
    for (const p of presses) {
      if (!p.path.test(targetOf(location)) || !document.querySelector(p.when)) { p.tries = 0; continue; }
      const target = document.querySelector(p.target);
      if (!target || p.tries >= 5) continue;
      if (p.unasked && performance.now() - tappedAt < 3000) { p.tries = 5; continue; }
      p.tries++;
      target.click();
    }
  };

  // A video hidden by a rule keeps playing its sound, so pause any video
  // that isn't rendered at all.
  const pauseHidden = () => {
    document.querySelectorAll("video").forEach((v) => {
      if (!v.paused && v.getClientRects().length === 0) {
        try { v.muted = true; v.pause(); } catch (_) {}
      }
    });
  };

  // 3e. One video only. A reel sent in a DM opens in the site's reel
  //     viewer, which lets you swipe on to the next reel, sometimes without
  //     changing the address. On a page reached through an exception, keep
  //     the first video, stop and remove every other one, and freeze the
  //     viewer's swipe so there is nothing to scroll to.
  let keptVideo = null;
  let lockOn = false;
  const frozen = [];
  const onException = () => allowedTarget !== null && targetOf(location) === allowedTarget;
  // Instagram opens a reel from a chat as a viewer over the chat, without
  // changing the address: a snapping list of videos.
  const onExceptionSource = () => exceptions.some((e) => e.from.test(targetOf(location)));
  const snapOf = (el) => {
    for (let a = el.parentElement; a; a = a.parentElement) {
      const t = getComputedStyle(a).scrollSnapType;
      if (t && t !== "none") return a;
    }
    return null;
  };
  const unlockSingle = () => {
    keptVideo = null;
    while (frozen.length) frozen.pop().style.removeProperty("overflow");
  };
  const lockSingle = () => {
    const page = onException();
    const source = !page && onExceptionSource();
    lockOn = page || source;
    if (!lockOn) { if (keptVideo || frozen.length) unlockSingle(); return; }
    let videos = [...document.querySelectorAll("video")];
    if (source) videos = videos.filter((v) => snapOf(v));
    if (!videos.length) { if (keptVideo || frozen.length) unlockSingle(); return; }
    if (!keptVideo || !keptVideo.isConnected) {
      unlockSingle();
      const mid = innerHeight / 2;
      keptVideo = videos.find((v) => {
        const r = v.getBoundingClientRect();
        return r.height && r.top <= mid && r.bottom >= mid;
      }) || videos[0];
      // Stop the viewer's own scrolling: anything above the video that
      // snaps from one item to the next.
      for (let a = keptVideo.parentElement; a; a = a.parentElement) {
        const css = getComputedStyle(a);
        if (css.scrollSnapType && css.scrollSnapType !== "none") {
          a.style.setProperty("overflow", "hidden", "important");
          frozen.push(a);
        }
      }
    }
    for (const v of videos) {
      if (v === keptVideo || v.hasAttribute("data-sanscroll-extra")) continue;
      v.setAttribute("data-sanscroll-extra", "");
      try { v.muted = true; v.pause(); } catch (_) {}
      // Remove the whole slide: the largest branch that holds this video
      // but not the one being watched.
      let slide = v;
      while (slide.parentElement && !slide.parentElement.contains(keptVideo)) slide = slide.parentElement;
      if (slide !== document.documentElement && !slide.contains(keptVideo)) {
        slide.setAttribute("data-sanscroll-hidden", "");
        slide.style.setProperty("display", "none", "important");
      }
    }
  };
  document.addEventListener("play", (event) => {
    if (!lockOn || !keptVideo || event.target === keptVideo) return;
    if (!onException() && !snapOf(event.target)) return;
    try { event.target.muted = true; event.target.pause(); } catch (_) {}
  }, true);
  // New slides arrive as the viewer loads; deal with them before they show.
  let lockQueued = false;
  new MutationObserver(() => {
    if (!lockOn || lockQueued) return;
    lockQueued = true;
    requestAnimationFrame(() => { lockQueued = false; lockSingle(); });
  })
    .observe(document.documentElement, { childList: true, subtree: true });

  const stopMedia = () => {
    document.querySelectorAll("video, audio").forEach((m) => {
      try { m.pause(); } catch (_) {}
    });
  };

  // 4. Stop taps on blocked links before the site's router sees them.
  const onActivate = (event) => {
    const link = event.target && event.target.closest && event.target.closest("a[href]");
    if (!link) return;
    const url = toURL(link.getAttribute("href"));
    if (!url || url.host !== location.host) return;
    const target = redirectFor(url);
    if (target) {
      event.preventDefault();
      event.stopImmediatePropagation();
      location.assign(target);
      return;
    }
    if (isException(targetOf(url), targetOf(location))) {
      allow(targetOf(url));
      return;
    }
    if (isBlocked(url)) {
      event.preventDefault();
      event.stopImmediatePropagation();
      post({ type: "blocked", target: targetOf(url) });
    }
  };
  window.addEventListener("click", onActivate, true);

  // 5. Catch client-side route changes that don't come from a link tap
  //    (swipes, programmatic navigation, back/forward).
  let backAttempted = false;
  let lastHref = location.href;
  let lastTarget = targetOf(location);

  const guard = () => {
    const previous = lastTarget;
    lastHref = location.href;
    lastTarget = targetOf(location);
    markPath();
    updateFlags();
    if (cfg.debug) post({ type: "route", href: location.href, from: previous });
    if (mini && mini.moved()) return;

    const url = toURL(location.href);
    const target = redirectFor(url);
    if (target) {
      location.replace(target);
      return;
    }
    if (isException(lastTarget, previous)) allow(lastTarget);
    if (!isBlocked(url)) {
      backAttempted = false;
      return;
    }
    stopMedia();
    post({ type: "blocked", target: targetOf(url) });
    if (!backAttempted && history.length > 1) {
      backAttempted = true;
      history.back();
      // If going back landed somewhere blocked too, give up and go home.
      setTimeout(() => {
        if (isBlocked(toURL(location.href))) location.replace(cfg.homePath);
        backAttempted = false;
      }, 800);
    } else {
      location.replace(cfg.homePath);
    }
  };

  // A video that keeps playing in a corner while you look around, as in YouTube's app:
  // swipe down on the player and the app shrinks this page into a small player, with a
  // second page of the site for browsing. Videos chosen there play up here.
  const mini = cfg.miniPlayer ? miniPlayer(cfg.miniPlayer) : null;
  function miniPlayer(rule) {
    const watch = compile(rule.watchPath);
    if (!watch) return null;
    const html = document.documentElement;
    const onWatch = (url) => watch.test(targetOf(url));
    let browsing = false, from = null;
    const video = () => document.querySelector(rule.player + " video") || document.querySelector("video");
    addEventListener("touchstart", (e) => {
      from = null;
      if (browsing || !onWatch(location) || e.touches.length !== 1 || html.hasAttribute("data-shortless-mini")) return;
      if (document.fullscreenElement || document.webkitFullscreenElement) return;
      const player = document.querySelector(rule.player);
      if (!player) return;
      const r = player.getBoundingClientRect(), t = e.touches[0];
      if (r.height < 40 || t.clientY < r.top || t.clientY > r.bottom || t.clientX < r.left || t.clientX > r.right) return;
      from = { x: t.clientX, y: t.clientY, at: Date.now() };
    }, { capture: true, passive: true });
    addEventListener("touchmove", (e) => {
      if (!from || e.touches.length !== 1) return;
      const t = e.touches[0], dy = t.clientY - from.y, dx = t.clientX - from.x;
      if (Date.now() - from.at > 900) { from = null; return; }
      if (dy > 56 && Math.abs(dx) < dy * 0.7) { from = null; post({ type: "minimize" }); }
    }, { capture: true, passive: true });
    // While browsing, a video opens in the player above instead of here.
    addEventListener("click", (e) => {
      if (!browsing || e.defaultPrevented) return;
      const a = e.target && e.target.closest && e.target.closest("a[href]");
      const url = a && toURL(a.href);
      if (!url || url.host !== location.host || !onWatch(url)) return;
      e.preventDefault();
      e.stopImmediatePropagation();
      post({ type: "watch", href: url.href });
    }, true);
    const style = document.createElement("style");
    const shown = `html[data-shortless-mini] ${rule.player}`;
    style.textContent = `html[data-shortless-mini], html[data-shortless-mini] body { overflow: hidden !important; }
      html[data-shortless-mini] body * { visibility: hidden !important; pointer-events: none !important; }
      ${shown}, ${shown} video, ${shown} :has(video) { visibility: visible !important; }
      ${shown} { position: fixed !important; inset: 0 !important; width: 100vw !important; height: 100vh !important; max-height: none !important; margin: 0 !important; z-index: 2147483647 !important; background: #000 !important; transform: none !important; }`;
    (document.head || html).appendChild(style);
    // The small window is wider than tall, which the site takes for a phone turned sideways,
    // and it asks for full screen. Not while small.
    const small = () => html.hasAttribute("data-shortless-mini");
    for (const [proto, key] of [[Element.prototype, "requestFullscreen"], [Element.prototype, "webkitRequestFullscreen"], [window.HTMLVideoElement && HTMLVideoElement.prototype, "webkitEnterFullscreen"]]) {
      const original = proto && proto[key];
      if (typeof original !== "function") continue;
      proto[key] = function (...args) {
        if (small()) return key === "requestFullscreen" ? Promise.reject(new DOMException("Not now", "NotAllowedError")) : undefined;
        return original.apply(this, args);
      };
    }
    // It also takes a small window for the phone's picture-in-picture, and stops the video.
    // The small player is on screen in the app, not floating over others: report the size it
    // had before shrinking.
    let full = null;
    for (const key of ["outerWidth", "outerHeight"]) {
      const own = Object.getOwnPropertyDescriptor(globalThis, key);
      if (!own || !own.get || !own.configurable) continue;
      Object.defineProperty(globalThis, key, { configurable: true, enumerable: own.enumerable, get() { return small() && full ? full[key] : own.get.call(globalThis); }, set: own.set });
    }
    const say = () => post({ type: "page", href: location.href });
    say();
    window.__shortlessMini = {
      set(on) {
        const v = video();
        if (on && v && !v.paused) {
          // The swipe that shrank it may end as a tap on the player, which pauses it.
          const until = Date.now() + 1500;
          const keep = () => { if (Date.now() < until) v.play().catch(() => {}); };
          v.addEventListener("pause", keep, { once: true });
          setTimeout(() => v.removeEventListener("pause", keep), 1500);
        }
        if (on && !small()) full = { outerWidth: Math.max(outerWidth, screen.width), outerHeight: Math.max(outerHeight, screen.height) };
        if (on) html.setAttribute("data-shortless-mini", ""); else html.removeAttribute("data-shortless-mini");
        dispatchEvent(new Event("resize"));
      },
      browse(on) { browsing = !!on; },
      toggle() {
        const v = video();
        if (!v) return "none";
        if (v.paused) v.play().catch(() => {}); else v.pause();
        return v.paused ? "paused" : "playing";
      },
      pause() { const v = video(); if (v) v.pause(); },
      // Another video in the same player, as a tap on it would, so it starts as the last one
      // played (with sound) instead of muted like a page that loads by itself.
      open(href) {
        const url = toURL(href);
        if (!url || url.host !== location.host || !document.body) return "no";
        const a = document.createElement("a");
        a.href = url.href;
        a.style.display = "none";
        document.body.appendChild(a);
        a.click();
        a.remove();
        return "ok";
      },
      play() { const v = video(); if (v && v.paused) v.play().catch(() => {}); },
      state() {
        const v = video();
        const title = (document.title || "").replace(rule.titleSuffix || "", "").trim();
        return (v && !v.paused ? "playing" : "paused") + "|" + title;
      },
    };
    return {
      // True when this move is handled here: browsing never stays on a video.
      moved() {
        say();
        if (!browsing || !onWatch(location)) return false;
        post({ type: "watch", href: location.href });
        history.back();
        return true;
      },
    };
  }

  for (const method of ["pushState", "replaceState"]) {
    const original = history[method];
    history[method] = function (...args) {
      const result = original.apply(this, args);
      queueMicrotask(guard);
      return result;
    };
  }
  window.addEventListener("popstate", guard);
  // Safety net for routers that cache the original history functions.
  let ticks = 0;
  setInterval(() => {
    if (location.href !== lastHref) guard();
    updateFlags();
    updateFeedEnd();
    updatePageCard();
    updatePresses();
    lockSingle();
    keyboardOpen();
    // Checking whether a video is drawn forces a layout, so do it rarely.
    if (++ticks % 5 === 0) pauseHidden();
  }, 400);
  guard();
  };

  // Some web views run this before <html> exists. Start the moment it does,
  // which is still before anything is drawn.
  if (document.documentElement) {
    start();
  } else {
    const ready = new MutationObserver(() => {
      if (!document.documentElement) return;
      ready.disconnect();
      start();
    });
    ready.observe(document, { childList: true });
  }
})();
