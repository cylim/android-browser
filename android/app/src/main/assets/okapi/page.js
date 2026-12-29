"use strict";
// Okapi's side of each page, in the top frame only. It talks to the app over one port and does
// only what the app asks, or what the app needs to show the page:
//   - "icon": the site's icon, once the page has loaded, for the Tab list;
//   - "dark": darken the page while it has no dark theme of its own (dark.js);
//   - "fetch": a file the person chose to save or share, fetched as the page would;
//   - "measureVideo": the size of the video the page shows fullscreen;
//   - "scrollTo": scroll a page that comes back to where it was;
//   - "zoom": zoom the page as the app chose for its site;
//   - "savePage": the page as it is shown, as one document that loads nothing (save.js);
//   - "searchEngine": the address of the site's own search engine's description, if it names one,
//     with the name the page gives it;
//   - "pageSize": how large the whole page is, in device pixels, before it is taken as one image;
//   - "cookieNotices": hide the notices of the common cookie consent tools, or show them (cookies.js);
//   - "fill": fill the fields of the form the person is in with what they picked (fields.js).
// It also tells the app of a link the person middle-clicked or Ctrl+clicked with a mouse
// ("openBehind"), which opens in a new Tab behind, as in Firefox, and whether the page has a
// password field and the person types in one ("password"), for the address field's warning on
// a page that isn't secure.
// The page itself can't reach the port, so nothing on the page can send the app anything.
//
// The questions the app may ask, by type. Each gets the message and gives its answer, or a
// Promise of it. Debug builds add one for tests (src/debug/assets/okapi/test.js).
var okapiQuestions = {};
(() => {
  let port = null;

  function connect() {
    port = browser.runtime.connectNative("okapi");
    port.onMessage.addListener(onMessage);
    port.onDisconnect.addListener(() => { port = null; });
  }

  function post(message) {
    if (port) port.postMessage(message);
  }

  function onMessage(message) {
    if (!message) return;
    if (message.type === "dark") {
      okapiDark.set(message.on);
      // The page's frames darken themselves too, each by its own colors (frame.js).
      browser.runtime.sendMessage({ type: "dark", on: !!message.on }).catch(() => {});
    } else if (message.type === "cookieNotices") {
      okapiCookieNotices.set(message.hide);
    } else if (message.type === "fill") {
      okapiFields.fill(message.values, message.set);
    } else if (message.type === "zoom") {
      browser.runtime.sendMessage({ type: "zoom", zoom: message.zoom }).catch(() => {});
    } else if (message.type === "fetch") {
      fetchFile(message);
    } else if (message.type === "savePage") {
      sendPage(message);
    } else if (Object.hasOwn(okapiQuestions, message.type)) {
      new Promise((resolve) => resolve(okapiQuestions[message.type](message)))
        .then((value) => answer(message, true, value), (error) => answer(message, false, String(error)));
    }
  }

  okapiQuestions.measureVideo = measureVideo;
  // [width, height] of the whole page in device pixels, as the engine draws it for one image.
  okapiQuestions.pageSize = () => {
    const root = document.documentElement;
    const width = Math.max(root.scrollWidth, document.body ? document.body.scrollWidth : 0);
    const height = Math.max(root.scrollHeight, document.body ? document.body.scrollHeight : 0);
    return [Math.ceil(width * window.devicePixelRatio), Math.ceil(height * window.devicePixelRatio)];
  };
  // The page's OpenSearch description, which the person may add as a search engine, and the
  // name the page gives it, or null.
  okapiQuestions.searchEngine = () => {
    const link = Array.from(document.querySelectorAll("link[rel][href][type]"))
      .find((l) => /(^|\s)search(\s|$)/i.test(l.rel) && l.type.trim().toLowerCase() === "application/opensearchdescription+xml");
    return link ? [link.href, link.title] : null;
  };
  // For a load of message.url that the app would load again without its click ids
  // (Tab.decidePage): whether a form of the page sends a body there, which a load the app starts
  // can't carry, and the referrer policy the page's markup sets, or "".
  okapiQuestions.leaving = (message) => {
    const forms = Array.from(document.forms).some((form) => form.method === "post" && form.action === message.url);
    const buttons = Array.from(document.querySelectorAll("[formmethod]")).some((button) => button.formMethod === "post" && button.formAction === message.url);
    const metas = document.querySelectorAll("meta[name='referrer' i][content]");
    return [forms || buttons, metas.length ? metas[metas.length - 1].content : ""];
  };
  // A page coming back scrolls to where it was, in CSS pixels.
  okapiQuestions.scrollTo = (message) => {
    window.scrollTo(0, message.y);
    return window.scrollY;
  };

  // The answer to the question [message] asked, as JSON.
  function answer(message, ok, value) {
    let json = "null";
    try {
      json = JSON.stringify(value === undefined ? null : value);
    } catch (e) {
      // Not something JSON can hold.
    }
    post({ type: "answer", id: message.id, ok, value: json });
  }

  // --- Fullscreen video ---------------------------------------------------------------------
  // What the page shows fullscreen: [width, height] of the fullscreen video, or of the first
  // video that covers at least half of the fullscreen element, as a player's own box does; a
  // small clip somewhere in a page shown whole doesn't count; "video" for one whose size isn't known; "frame" for a frame
  // that fills it, whose video can't be seen from here when it comes from another site; "other"
  // for anything else, as a game, a picture or the whole page; null when nothing is fullscreen.
  // A video still loading is waited for, a few seconds at most.
  function measureVideo() {
    const element = document.fullscreenElement;
    if (!element) return Promise.resolve(null);
    const video = element.tagName === "VIDEO" ? element : covering(element, "video");
    if (!video) return Promise.resolve(element.tagName === "IFRAME" || covering(element, "iframe") ? "frame" : "other");
    const size = () => (video.videoWidth > 0 && video.videoHeight > 0 ? [video.videoWidth, video.videoHeight] : "video");
    if (Array.isArray(size())) return Promise.resolve(size());
    return new Promise((resolve) => {
      const done = () => {
        video.removeEventListener("loadedmetadata", done);
        video.removeEventListener("resize", done);
        clearTimeout(timer);
        resolve(size());
      };
      const timer = setTimeout(done, 3000);
      video.addEventListener("loadedmetadata", done);
      video.addEventListener("resize", done);
    });
  }

  // The first element inside [element] that [selector] matches and covers at least half of it, or null.
  function covering(element, selector) {
    const area = (e) => { const r = e.getBoundingClientRect(); return r.width * r.height; };
    const whole = area(element);
    if (!(whole > 0)) return null;
    return Array.from(element.querySelectorAll(selector)).find((e) => area(e) * 2 >= whole) || null;
  }

  // --- Icon -------------------------------------------------------------------------------
  function iconCandidates() {
    const links = Array.from(document.querySelectorAll("link[rel][href]"))
      .filter((l) => /(^|\s)(icon|apple-touch-icon|apple-touch-icon-precomposed)(\s|$)/i.test(l.rel));
    const svg = (l) => /svg/i.test(l.type || "") || /\.svg(\?|#|$)/i.test(l.href);
    // A picture at its own size comes first; an SVG, drawn at any size, only when there is none.
    const size = (l) => {
      if (svg(l)) return 1000;
      const m = /(\d+)x(\d+)/.exec(l.getAttribute("sizes") || "");
      return m ? parseInt(m[1], 10) : (/apple-touch/i.test(l.rel) ? 180 : 32);
    };
    // Closest to 96px wins: big enough for a tile, small enough to send.
    links.sort((a, b) => Math.abs(size(a) - 96) - Math.abs(size(b) - 96));
    const hrefs = links.map((l) => l.href);
    hrefs.push(new URL("/favicon.ico", location.href).href);
    return Array.from(new Set(hrefs));
  }

  // The SVG picture [blob] drawn as a PNG of the largest size kept. The engine's
  // createImageBitmap refuses SVG, so it goes through an image element and a canvas.
  async function drawSvg(blob) {
    const url = URL.createObjectURL(blob);
    try {
      const image = new Image(96, 96);
      image.src = url;
      await image.decode();
      const canvas = document.createElement("canvas");
      canvas.width = canvas.height = 96;
      canvas.getContext("2d").drawImage(image, 0, 0, 96, 96);
      return await new Promise((resolve, reject) => canvas.toBlob((png) => (png ? resolve(png) : reject()), "image/png"));
    } finally {
      URL.revokeObjectURL(url);
    }
  }

  async function sendIcon() {
    if (!/^https?:$/.test(location.protocol)) return;
    for (const href of iconCandidates()) {
      try {
        // As the page's own image would be asked for: its cookies go only to its own origin,
        // and another origin learns only which site the page is on (SPEC, "Site icons"). Without
        // the page as referrer, a content script's fetch sends none, which sites that keep their
        // images to their own pages refuse. A
        // content script may fetch any origin, so the engine counts every one as its own:
        // "same-origin" would send cookies everywhere.
        const own = new URL(href).origin === location.origin;
        const response = await fetch(href, { credentials: own ? "include" : "omit", referrer: location.href, referrerPolicy: "strict-origin-when-cross-origin" });
        if (!response.ok) continue;
        let blob = await response.blob();
        if (!blob.size || blob.size > 512 * 1024) continue;
        if (/svg/i.test(blob.type)) {
          blob = await drawSvg(blob);
        } else {
          // Not an image, such as a page sent in its place: the next candidate.
          await createImageBitmap(blob);
        }
        const data = await new Promise((resolve, reject) => {
          const reader = new FileReader();
          reader.onload = () => resolve(reader.result);
          reader.onerror = reject;
          reader.readAsDataURL(blob);
        });
        post({ type: "icon", page: location.href, data });
        return;
      } catch (e) {
        // The next candidate, or none.
      }
    }
  }

  // --- Files --------------------------------------------------------------------------------
  function base64(bytes) {
    let text = "";
    for (let i = 0; i < bytes.length; i += 0x8000) {
      text += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
    }
    return btoa(text);
  }

  // How long a file may take to arrive before the app is told it can't be had.
  const FETCH_LIMIT_MS = 60000;

  async function fetchFile(message) {
    const abort = new AbortController();
    const timer = setTimeout(() => abort.abort(), FETCH_LIMIT_MS);
    try {
      // As the page would ask for it: with its cookies, and the page as referrer. The engine
      // sends a content script's referrer as the page's origin only, which is what sites that
      // keep their images to their own pages check.
      const response = await fetch(message.url, { credentials: "include", referrer: location.href, signal: abort.signal });
      if (!response.ok) throw new Error("status " + response.status);
      const blob = await response.blob();
      if (blob.size > message.max) throw new Error("too large");
      const bytes = new Uint8Array(await blob.arrayBuffer());
      const mime = blob.type || response.headers.get("content-type") || "";
      const piece = 1536 * 1024;
      let at = 0;
      do {
        post({ type: "fetched", id: message.id, ok: true, mime, data: base64(bytes.subarray(at, at + piece)), last: at + piece >= bytes.length });
        at += piece;
      } while (at < bytes.length);
    } catch (e) {
      post({ type: "fetched", id: message.id, ok: false });
    } finally {
      clearTimeout(timer);
    }
  }

  // The saved page as JSON, in pieces of at most 1.5 million characters.
  async function sendPage(message) {
    let json = null;
    try {
      const page = okapiSavePage ? await okapiSavePage(message) : null;
      json = page ? JSON.stringify(page) : null;
    } catch (e) {
      json = null;
    }
    if (json === null) return post({ type: "saved", id: message.id, ok: false });
    const piece = 1536 * 1024;
    let at = 0;
    do {
      post({ type: "saved", id: message.id, ok: true, data: json.substring(at, at + piece), last: at + piece >= json.length });
      at += piece;
    } while (at < json.length);
  }

  // --- Links opened behind ------------------------------------------------------------------
  // The engine leaves a middle click or a Ctrl+click on a link to the browser, as Firefox's own
  // window handles it, and GeckoView does nothing with it. Only the person's own click counts:
  // a click the page sends itself isn't trusted, so a page can't open Tabs. A link the page's
  // own script took the click for (preventDefault) stays the page's.
  function openBehind(event) {
    if (!event.isTrusted || event.defaultPrevented) return;
    const link = event.target && event.target.closest ? event.target.closest("a[href], area[href]") : null;
    if (!link || typeof link.href !== "string" || !/^https?:$/.test(link.protocol)) return;
    event.preventDefault();
    post({ type: "openBehind", url: link.href });
  }
  window.addEventListener("auxclick", (event) => {
    if (event.button === 1) openBehind(event);
  });
  window.addEventListener("click", (event) => {
    if (event.button === 0 && (event.ctrlKey || event.metaKey) && !event.altKey && !event.shiftKey) openBehind(event);
  });

  // --- Password fields ----------------------------------------------------------------------
  // "none", "present" or "typing": whether the page has a password field, and whether one has
  // the focus. Only a change is sent. A field in a frame isn't seen from here.
  let password = "none";
  function focusedElement() {
    let element = document.activeElement;
    while (element && element.shadowRoot && element.shadowRoot.activeElement) element = element.shadowRoot.activeElement;
    return element;
  }
  function isPassword(element) {
    return !!element && element.localName === "input" && element.type === "password";
  }
  function reportPassword() {
    // A page that lost the keyboard, to the address field for one, keeps its focused element:
    // the app knows when the page has the keyboard.
    const now = isPassword(focusedElement()) ? "typing"
      : password !== "none" || document.querySelector("input[type=password]") ? "present" : "none";
    if (now === password) return;
    password = now;
    post({ type: "password", state: now });
  }
  document.addEventListener("focusin", reportPassword, true);
  // Once the focus has moved on, where it went is known.
  document.addEventListener("focusout", () => setTimeout(reportPassword, 0), true);

  // A frame's link the person opened behind, which the background hands over (frame.js). Only
  // the extension's own background can send this, never the page.
  browser.runtime.onMessage.addListener((message) => {
    if (message && message.type === "openBehind" && typeof message.url === "string") post({ type: "openBehind", url: message.url });
  });

  connect();
  okapiFields.setPost(post);
  // A page coming back from the back-forward cache needs its port again, and the app hears of
  // its password field anew.
  window.addEventListener("pageshow", (event) => {
    if (event.persisted && !port) connect();
    if (event.persisted) {
      password = "none";
      reportPassword();
    }
  });
  window.addEventListener("load", sendIcon);
  window.addEventListener("load", reportPassword);
})();
