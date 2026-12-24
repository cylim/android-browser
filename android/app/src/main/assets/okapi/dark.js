"use strict";
// Darkens the page or frame it runs in while dark pages are on and it has no dark theme of its
// own (SPEC, "Dark pages"). It runs in every frame: page.js sets it for the top frame from the
// app, and frame.js for a frame from the background. The background inserts the style sheet into
// this frame alone, and the page around a frame turns the frame back to its own colors, so each
// frame shows dark by its own colors and not by its parent's.
var okapiDark = (() => {
  let dark = false;
  let darkened = false;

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
    let light = document.body ? luminance(getComputedStyle(document.body).backgroundColor) : null;
    if (light === null) light = luminance(getComputedStyle(root).backgroundColor);
    if (light === null) {
      // No background of its own: the canvas, dark only if the page says it can be.
      const scheme = getComputedStyle(root).colorScheme || "";
      return /dark/.test(scheme) && matchMedia("(prefers-color-scheme: dark)").matches;
    }
    return light < 0.5;
  }

  function updateDark() {
    const want = dark && !pageIsDark();
    if (want) markImages(document.body);
    if (want === darkened) return;
    darkened = want;
    browser.runtime.sendMessage({ type: want ? "darken" : "undarken" }).catch(() => {});
  }

  // An element whose style sheet gives it a background image is marked, so the darkening turns
  // it back as it does an <img>. The first MAX_MARKED of a page are, to keep a huge page fast.
  const MAX_MARKED = 500;
  let marked = 0;

  function markImages(root) {
    if (!root || marked >= MAX_MARKED) return;
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
    for (let node = walker.currentNode; node && marked < MAX_MARKED; node = walker.nextNode()) {
      if (!node.hasAttribute("data-okapi-img") && getComputedStyle(node).backgroundImage.indexOf("url(") >= 0) {
        node.setAttribute("data-okapi-img", "");
        marked++;
      }
    }
  }

  // A page may set its theme after it has loaded, with a class or style on <html> or <body>, and
  // add images later. Each is looked at a moment after the last change.
  let darkTimer = 0;
  let themeChanged = false;
  let added = [];
  const watcher = new MutationObserver((changes) => {
    if (!dark) return;
    for (const change of changes) {
      if (change.type === "attributes") themeChanged = true;
      else if (darkened) change.addedNodes.forEach((node) => node.nodeType === 1 && added.push(node));
    }
    clearTimeout(darkTimer);
    darkTimer = setTimeout(() => {
      if (themeChanged) updateDark();
      else added.forEach(markImages);
      themeChanged = false;
      added = [];
    }, 100);
  });
  const theme = { attributes: true, attributeFilter: ["class", "style"] };
  watcher.observe(document, { subtree: true, childList: true });
  if (document.documentElement) watcher.observe(document.documentElement, theme);
  document.addEventListener("DOMContentLoaded", () => document.body && watcher.observe(document.body, theme));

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
