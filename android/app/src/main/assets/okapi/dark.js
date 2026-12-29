"use strict";
// Darkens the page or frame it runs in while dark pages are on and it has no dark theme of its
// own (SPEC, "Dark pages"). It runs in every frame: page.js sets it for the top frame from the
// app, and frame.js for a frame from the background. The background inserts the style sheet into
// this frame alone, and the page around a frame turns the frame back to its own colors, so each
// frame shows dark by its own colors and not by its parent's.
var okapiDark = (() => {
  let dark = false;
  let darkened = false;
  // The attribute that marks an element with a background image, named anew in each page, so a
  // page that reads it learns no browser's name and can't look for it by name.
  const MARK = "data-" + [...crypto.getRandomValues(new Uint8Array(6))].map((b) => "abcdefghijklmnopqrstuvwxyz"[b % 26]).join("");

  function luminance(color) {
    const m = /rgba?\(([^)]+)\)/.exec(color || "");
    if (!m) return null;
    const parts = m[1].split(/[ ,/]+/).filter(Boolean).map(parseFloat);
    if (parts.length > 3 && parts[3] === 0) return null;
    const [r, g, b] = parts;
    return (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
  }

  // A page has a dark theme when, asked for one, its background is dark.
  function pageIsDark() {
    const root = document.documentElement;
    if (!root) return true;
    let light = drawnBackground();
    if (light === null) light = document.body ? luminance(getComputedStyle(document.body).backgroundColor) : null;
    if (light === null) light = luminance(getComputedStyle(root).backgroundColor);
    if (light === null) light = shownBackground();
    if (light === null) {
      // No background of its own: the canvas, dark only if the page says it can be.
      const scheme = getComputedStyle(root).colorScheme || "";
      return /dark/.test(scheme) && matchMedia("(prefers-color-scheme: dark)").matches;
    }
    return light < 0.5;
  }

  // The background drawn at the middle of the view, as the person sees it: the topmost element
  // there with a background of its own that covers at least half the view, above <body>. A white
  // body under a full-height dark wrapper shows dark. Null on a page not laid out yet, as a Tab
  // opened behind is, or when only <body> or <html> paint there; the order below decides then.
  function drawnBackground() {
    const width = innerWidth;
    const height = innerHeight;
    if (!(width > 0 && height > 0) || !document.elementsFromPoint) return null;
    for (const element of document.elementsFromPoint(width / 2, height / 2)) {
      if (element === document.body || element === document.documentElement) return null;
      const light = luminance(getComputedStyle(element).backgroundColor);
      if (light === null) continue;
      const box = element.getBoundingClientRect();
      const shown = Math.max(0, Math.min(box.right, width) - Math.max(box.left, 0)) * Math.max(0, Math.min(box.bottom, height) - Math.max(box.top, 0));
      if (shown * 2 >= width * height) return light;
    }
    return null;
  }

  // With no background on <html> or <body>, the background of a wrapper element, as a web app's
  // root <div> paints it: the first with a background of its own down a chain of only children,
  // which needs no layout, so a Tab opened behind, not drawn yet, decides the same; else, on a
  // drawn page, the outermost element that covers at least half the page. Null when none has one.
  function shownBackground() {
    const root = document.documentElement;
    const body = document.body;
    if (!body) return null;
    const IGNORED = /^(SCRIPT|STYLE|LINK|META|NOSCRIPT|TEMPLATE)$/;
    for (let element = body, depth = 0; depth < 4; depth++) {
      const children = Array.from(element.children).filter((e) => !IGNORED.test(e.tagName));
      if (children.length !== 1) break;
      element = children[0];
      const light = luminance(getComputedStyle(element).backgroundColor);
      if (light !== null) return light;
    }
    const page = body.getBoundingClientRect();
    const whole = Math.max(page.width, root.clientWidth) * Math.max(page.height, root.clientHeight);
    if (!(whole > 0)) return null;
    let level = Array.from(body.children);
    for (let depth = 0; depth < 4 && level.length > 0; depth++) {
      const next = [];
      for (const element of level.slice(0, 50)) {
        const box = element.getBoundingClientRect();
        if (box.width * box.height * 2 < whole) continue;
        const light = luminance(getComputedStyle(element).backgroundColor);
        if (light !== null) return light;
        next.push(...element.children);
      }
      level = next;
    }
    return null;
  }

  function updateDark() {
    const want = dark && !pageIsDark();
    if (want) {
      looked = 0;
      markImages(document.body);
    }
    if (want === darkened) return;
    darkened = want;
    browser.runtime.sendMessage({ type: want ? "darken" : "undarken", mark: MARK }).catch(() => {});
  }

  // An element whose style sheet gives it a background image is marked, so the darkening turns
  // it back as it does an <img>, and unmarked when it no longer has one. Each look reads at most
  // MAX_LOOKED elements, to keep a huge page fast, so a page that keeps adding tiles gets each
  // batch marked as it comes.
  const MAX_LOOKED = 20000;
  let looked = 0;

  function markImages(root) {
    if (!root || root.nodeType !== 1) return;
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
    for (let node = walker.currentNode; node && looked < MAX_LOOKED; node = walker.nextNode()) {
      looked++;
      const image = getComputedStyle(node).backgroundImage.indexOf("url(") >= 0;
      if (image && !node.hasAttribute(MARK)) {
        node.setAttribute(MARK, "");
      } else if (!image && node.hasAttribute(MARK)) {
        node.removeAttribute(MARK);
      }
    }
  }

  // A page may set its theme after it has loaded, with a class or style on <html> or <body>, add
  // images later, or give an element a picture by changing its class or style. Changes are looked
  // at once every 100 ms at most, so a page that animates styles doesn't hold the look off.
  let darkTimer = 0;
  let themeChanged = false;
  let added = new Set();
  const watcher = new MutationObserver((changes) => {
    if (!dark) return;
    for (const change of changes) {
      if (change.type === "attributes") {
        if (change.target === document.documentElement || change.target === document.body) themeChanged = true;
        else if (darkened) added.add(change.target);
      } else if (darkened) change.addedNodes.forEach((node) => node.nodeType === 1 && added.add(node));
    }
    if (darkTimer) return;
    darkTimer = setTimeout(() => {
      darkTimer = 0;
      looked = 0;
      if (themeChanged) updateDark();
      else added.forEach((node) => node.isConnected && markImages(node));
      themeChanged = false;
      added = new Set();
    }, 100);
  });
  watcher.observe(document, { subtree: true, childList: true, attributes: true, attributeFilter: ["class", "style"] });

  document.addEventListener("DOMContentLoaded", updateDark);
  window.addEventListener("load", () => {
    updateDark();
    // Pages that style themselves late, once their scripts have run.
    setTimeout(updateDark, 500);
  });
  matchMedia("(prefers-color-scheme: dark)").addEventListener("change", updateDark);

  return {
    set(on) {
      dark = !!on;
      updateDark();
    },
  };
})();
