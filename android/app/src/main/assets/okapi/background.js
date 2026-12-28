"use strict";
// Darkens a page that has no dark theme of its own (SPEC, "Dark pages"), when its content
// script asks. A user style sheet goes over the page's own and isn't subject to its Content
// Security Policy. Images and video are turned back, so they keep their colors. A <picture>
// shows its <img>, which is turned back itself: turning both would undo it. An element whose
// style sheet gives it a background image is marked data-okapi-img by the content script. A frame
// is turned back to its own colors, and darkens itself by them (dark.js).
const DARKEN = `
html { filter: invert(90%) hue-rotate(180deg) !important; background-color: #fff !important; }
img, video, canvas, iframe, embed, object, svg image, [style*="background-image"], [data-okapi-img] {
  filter: invert(100%) hue-rotate(180deg) !important;
}`;

// Whether each Tab's pages are dark, as its top frame last heard from the app, for the frames
// inside its page (frame.js). It holds nothing else, and only while the engine runs.
const darkTabs = new Map();
if (browser.tabs.onRemoved) browser.tabs.onRemoved.addListener((tabId) => darkTabs.delete(tabId));

browser.runtime.onMessage.addListener((message, sender) => {
  if (!sender.tab || !message) return undefined;
  // Into the frame that asks alone: each frame decides by its own colors.
  const css = { code: DARKEN, cssOrigin: "user", frameId: sender.frameId || 0 };
  if (message.type === "darken") return browser.tabs.insertCSS(sender.tab.id, css).catch(() => {});
  if (message.type === "undarken") return browser.tabs.removeCSS(sender.tab.id, css).catch(() => {});
  if (message.type === "dark" && !sender.frameId) {
    darkTabs.set(sender.tab.id, !!message.on);
    return browser.tabs.sendMessage(sender.tab.id, { type: "dark", on: !!message.on }).catch(() => {});
  }
  if (message.type === "isDark") return Promise.resolve(darkTabs.get(sender.tab.id) === true);
  // The cookie notice rules, into the top frame that asks (cookies.js; SPEC, "Cookie notices").
  if ((message.type === "hideNotices" || message.type === "showNotices") && !sender.frameId && typeof message.css === "string") {
    const notices = { code: message.css, cssOrigin: "user", frameId: 0 };
    return (message.type === "hideNotices" ? browser.tabs.insertCSS(sender.tab.id, notices) : browser.tabs.removeCSS(sender.tab.id, notices)).catch(() => {});
  }
  // A frame's link the person opens behind, for the top frame, which alone talks to the app (frame.js).
  if (message.type === "openBehind" && sender.frameId && typeof message.url === "string") {
    return browser.tabs.sendMessage(sender.tab.id, { type: "openBehind", url: message.url }, { frameId: 0 }).catch(() => {});
  }
  // The zoom the app chose for the page's site (SPEC, "Zoom"), which the engine keeps for the
  // session until it is set again.
  if (message.type === "zoom") return browser.okapiEngine.setZoom(sender.tab.id, message.zoom).catch(() => {});
  return undefined;
});

// The engine calls the app asks for (InsecureSites.kt): a site over http while "Only secure
// connections" is on, a refused certificate for a device of the person's own
// (CertificateExceptions.kt), clearing one site's data in one Profile, whether uBlock Origin
// runs yet at the first start (ContentBlockerStart.kt), and whether an extension may frame one
// of its pages into a page (Tab.kt). Each request gets its id back, with whether it worked.
const engine = browser.runtime.connectNative("okapi_engine");
engine.onMessage.addListener(async message => {
  if (!message) return;
  let ok = true;
  let result = null;
  try {
    if (message.type === "allowInsecure") {
      await browser.okapiEngine.allowInsecure(message.url, message.contextId, message.private);
    } else if (message.type === "allowCertificate") {
      await browser.okapiEngine.allowCertificate(message.host, message.port, message.contextId, message.private, message.certificate);
    } else if (message.type === "clearSiteData") {
      await browser.okapiEngine.clearSiteData(message.host, message.contextId, message.private);
    } else if (message.type === "backgroundStarted") {
      result = await browser.okapiEngine.backgroundStarted(message.extension);
    } else if (message.type === "webAccessible") {
      result = await browser.okapiEngine.webAccessible(message.url, message.source);
    } else if (message.type === "cookieCount") {
      result = await browser.okapiEngine.cookieCount(message.contextId, message.private);
    } else if (message.type === "clearContext") {
      await browser.okapiEngine.clearContext(message.contextId);
    } else if (message.type === "forgetClientCertificates") {
      await browser.okapiEngine.forgetClientCertificates(message.contextId);
    } else if (message.type === "inspectCertificate") {
      result = await browser.okapiEngine.inspectCertificate(message.host, message.port, message.contextId, message.private);
    } else {
      return;
    }
  } catch (e) {
    ok = false;
  }
  engine.postMessage({ id: message.id, ok, result });
});
