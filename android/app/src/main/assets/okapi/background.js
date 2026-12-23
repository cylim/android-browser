"use strict";
// Darkens a page that has no dark theme of its own (SPEC, "Dark pages"), when its content
// script asks. A user style sheet goes over the page's own and isn't subject to its Content
// Security Policy. Images and video are turned back, so they keep their colors. A <picture>
// shows its <img>, which is turned back itself: turning both would undo it. An element whose
// style sheet gives it a background image is marked data-okapi-img by the content script.
const DARKEN = `
html { filter: invert(90%) hue-rotate(180deg) !important; background-color: #fff !important; }
img, video, canvas, iframe, embed, object, svg image, [style*="background-image"], [data-okapi-img] {
  filter: invert(100%) hue-rotate(180deg) !important;
}`;

browser.runtime.onMessage.addListener((message, sender) => {
  if (!sender.tab || !message) return undefined;
  const css = { code: DARKEN, cssOrigin: "user" };
  if (message.type === "darken") return browser.tabs.insertCSS(sender.tab.id, css).catch(() => {});
  if (message.type === "undarken") return browser.tabs.removeCSS(sender.tab.id, css).catch(() => {});
  // The zoom the app chose for the page's site (SPEC, "Zoom"), which the engine keeps for the
  // session until it is set again.
  if (message.type === "zoom") return browser.okapiEngine.setZoom(sender.tab.id, message.zoom).catch(() => {});
  return undefined;
});

// Lets one site open over http while "Only secure connections" is on, when the app asks
// (InsecureSites.kt). Each request gets its id back, with whether it worked.
const engine = browser.runtime.connectNative("okapi_engine");
engine.onMessage.addListener(async message => {
  if (!message || message.type !== "allowInsecure") return;
  let ok = true;
  try {
    await browser.okapiEngine.allowInsecure(message.url, message.contextId, message.private);
  } catch (e) {
    ok = false;
  }
  engine.postMessage({ id: message.id, ok });
});
