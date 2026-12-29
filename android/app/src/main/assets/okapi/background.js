"use strict";
// Darkens a page that has no dark theme of its own (SPEC, "Dark pages"), when its content
// script asks. A user style sheet goes over the page's own and isn't subject to its Content
// Security Policy. Images and video are turned back, so they keep their colors. A <picture>
// shows its <img>, which is turned back itself: turning both would undo it. An element whose
// style sheet gives it a background image is marked by the content script, with an attribute
// it names anew in each page (dark.js). A frame
// is turned back to its own colors, and darkens itself by them (dark.js).
const darken = (mark) => `
html { filter: invert(90%) hue-rotate(180deg) !important; background-color: #fff !important; }
img, video, canvas, iframe, embed, object, svg image, [style*="background-image"], [${mark}] {
  filter: invert(100%) hue-rotate(180deg) !important;
}`;

// Whether each Tab's pages are dark, as its top frame last heard from the app, for the frames
// inside its page (frame.js). It holds nothing else, and only while the engine runs.
const darkTabs = new Map();
if (browser.tabs.onRemoved) browser.tabs.onRemoved.addListener((tabId) => darkTabs.delete(tabId));

// The notices the site at [host] wrote itself, by the EasyList Cookie List (cookie-notices/sites.js):
// the selectors for the host, each name it ends in, and "name.*" for a name with a one- or
// two-label ending, as the list writes "example.*".
function siteNotices(host) {
  const found = new Set();
  const add = (key) => {
    if (Object.hasOwn(okapiSiteNotices, key)) okapiSiteNotices[key].split("\n").forEach((selector) => found.add(selector));
  };
  const labels = host.toLowerCase().split(".");
  for (let i = 0; i < labels.length; i++) {
    add(labels.slice(i).join("."));
    for (let k = Math.max(i + 1, labels.length - 2); k < labels.length; k++) add(labels.slice(i, k).join(".") + ".*");
  }
  return [...found];
}

browser.runtime.onMessage.addListener((message, sender) => {
  if (!sender.tab || !message) return undefined;
  // Into the frame that asks alone: each frame decides by its own colors.
  if ((message.type === "darken" || message.type === "undarken") && /^data-[a-z]{6}$/.test(message.mark)) {
    const css = { code: darken(message.mark), cssOrigin: "user", frameId: sender.frameId || 0 };
    return (message.type === "darken" ? browser.tabs.insertCSS(sender.tab.id, css) : browser.tabs.removeCSS(sender.tab.id, css)).catch(() => {});
  }
  if (message.type === "dark" && !sender.frameId) {
    darkTabs.set(sender.tab.id, !!message.on);
    return browser.tabs.sendMessage(sender.tab.id, { type: "dark", on: !!message.on }).catch(() => {});
  }
  if (message.type === "isDark") return Promise.resolve(darkTabs.get(sender.tab.id) === true);
  // The top frame's own site's notices, by the host the engine names, not one the page claims.
  if (message.type === "siteNotices" && !sender.frameId && /^https?:/.test(sender.url || "")) {
    return Promise.resolve(siteNotices(new URL(sender.url).hostname));
  }
  // The cookie notice rules, into the top frame that asks (cookies.js; SPEC, "Cookie notices").
  if ((message.type === "hideNotices" || message.type === "showNotices") && !sender.frameId && typeof message.css === "string") {
    const notices = { code: message.css, cssOrigin: "user", frameId: 0 };
    return (message.type === "hideNotices" ? browser.tabs.insertCSS(sender.tab.id, notices) : browser.tabs.removeCSS(sender.tab.id, notices)).catch(() => {});
  }
  // A frame's link the person opens behind, for the top frame, which alone talks to the app (frame.js).
  if (message.type === "openBehind" && sender.frameId && typeof message.url === "string") {
    return browser.tabs.sendMessage(sender.tab.id, { type: "openBehind", url: message.url }, { frameId: 0 }).catch(() => {});
  }
  // A frame's form fields the person is in, for the top frame, which alone talks to the app
  // (fields.js), with the frame's origin as the engine names it: no frame can claim another's.
  if (message.type === "frameFields" && sender.frameId && /^https?:/.test(sender.url || "")) {
    const origin = new URL(sender.url).origin;
    const fields = { type: "frameFields", frameId: sender.frameId, origin, fields: message.fields, focused: message.focused, set: message.set };
    return browser.tabs.sendMessage(sender.tab.id, fields, { frameId: 0 }).catch(() => {});
  }
  // The person's pick for those fields, from the top frame, into that frame alone.
  if (message.type === "fillFrame" && !sender.frameId && Number.isInteger(message.frameId) && message.frameId > 0) {
    const fill = { type: "fill", values: message.values, set: message.set, origin: message.origin };
    return browser.tabs.sendMessage(sender.tab.id, fill, { frameId: message.frameId }).catch(() => {});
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
    } else if (message.type === "sitesWithData") {
      result = await browser.okapiEngine.sitesWithData(message.contextId, message.private);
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
