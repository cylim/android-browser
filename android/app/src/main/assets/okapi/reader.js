"use strict";
// Reader view's side of each page (SPEC, "Reader view"), in the content script's world, after
// page.js and Mozilla's Readability (readability/, version 0.6.0). The app asks two questions:
//   - "readerable": whether the page looks like an article, once it has loaded;
//   - "article": the article, as Readability finds it, with its HTML cleaned to a short list of
//     elements and attributes that can't run anything or load anything but images, and the text
//     of each paragraph by its element's id, for Listen to read aloud.
// The app shows the article in a session of its own with scripts off and a Content Security
// Policy that allows only images and its own style, so a hole in this cleaning still runs nothing.
(() => {
  // The largest article handed to the app, in characters of HTML.
  const MAX_HTML = 1000000;
  // The elements Listen reads aloud, each as one paragraph. One with another of them inside, and
  // any other element, is read piece by piece: its own text between them is a paragraph too.
  const SAID = "p, h1, h2, h3, h4, h5, h6, li, blockquote, pre, figcaption, caption, dt, dd, th, td, summary";
  const MAX_SAY = 5000;

  // Elements kept, with the attributes each may have besides [COMMON]. Any other element is
  // dropped, its text and kept children taking its place, unless it is in [DROPPED].
  const KEPT = {
    a: ["href"], abbr: [], article: [], b: [], bdi: [], bdo: [], blockquote: [], br: [], caption: [],
    cite: [], code: [], dd: [], del: [], details: [], dfn: [], div: [], dl: [], dt: [], em: [],
    figcaption: [], figure: [], h1: [], h2: [], h3: [], h4: [], h5: [], h6: [], hr: [], i: [],
    img: ["src", "alt", "width", "height"], ins: [], kbd: [], li: [], mark: [], ol: ["start", "reversed"],
    p: [], pre: [], q: [], s: [], samp: [], section: [], small: [], span: [], strong: [], sub: [],
    summary: [], sup: [], table: [], tbody: [], td: ["colspan", "rowspan"], tfoot: [],
    th: ["colspan", "rowspan", "scope"], thead: [], time: [], tr: [], u: [], ul: [], var: [], wbr: [],
  };
  const COMMON = ["id", "dir", "lang"];
  // Dropped with everything inside: what runs, loads, takes input or isn't HTML.
  const DROPPED = new Set([
    "script", "noscript", "style", "link", "meta", "base", "title", "head", "template", "iframe",
    "frame", "frameset", "object", "embed", "applet", "param", "form", "input", "button", "select",
    "option", "textarea", "label", "fieldset", "output", "canvas", "video", "audio", "source",
    "track", "picture", "map", "area", "portal", "dialog", "slot", "math", "svg",
  ]);
  const HTML_NS = "http://www.w3.org/1999/xhtml";

  // [value] as an absolute http or https address, or null.
  function webAddress(value, base) {
    try {
      const url = new URL(value, base);
      return url.protocol === "https:" || url.protocol === "http:" ? url.href : null;
    } catch (e) {
      return null;
    }
  }

  function keptAttribute(tag, name, value, base) {
    if (name === "href") {
      // A footnote's link within the article stays one.
      if (/^#[\w.:-]+$/.test(value)) return value;
      return webAddress(value, base);
    }
    if (name === "src") {
      if (/^data:image\/(png|gif|jpeg|webp|avif);base64,[a-z0-9+/=\s]+$/i.test(value)) return value;
      return webAddress(value, base);
    }
    if (name === "dir") return /^(ltr|rtl|auto)$/i.test(value) ? value : null;
    if (name === "lang") return /^[a-z]{1,8}(-[a-z0-9]{1,8})*$/i.test(value) ? value : null;
    if (name === "id") return /^[\w.:-]{1,64}$/.test(value) ? value : null;
    if (name === "alt") return value.slice(0, 1000);
    if (name === "scope") return /^(row|col|rowgroup|colgroup)$/i.test(value) ? value : null;
    if (name === "reversed") return "";
    // width, height, colspan, rowspan, start: a number.
    return /^\d{1,5}$/.test(value) ? value : null;
  }

  // A copy of [source]'s children in [target], made in an inert document, with only what [KEPT] allows.
  function copyClean(source, target, base, out) {
    for (const node of source.childNodes) {
      if (node.nodeType === Node.TEXT_NODE) {
        target.appendChild(out.createTextNode(node.data));
        continue;
      }
      if (node.nodeType !== Node.ELEMENT_NODE) continue;
      const tag = node.localName;
      if (node.namespaceURI !== HTML_NS || DROPPED.has(tag)) continue;
      const allowed = KEPT[tag];
      if (!allowed) {
        copyClean(node, target, base, out);
        continue;
      }
      const copy = out.createElement(tag);
      for (const name of allowed.concat(COMMON)) {
        const value = node.getAttribute(name);
        if (value === null) continue;
        const clean = keptAttribute(tag, name, value.trim(), base);
        if (clean !== null) copy.setAttribute(name, clean);
      }
      // An image with nowhere safe to load from is left out, its words kept.
      if (tag === "img" && !copy.hasAttribute("src")) {
        if (copy.hasAttribute("alt")) target.appendChild(out.createTextNode(copy.getAttribute("alt")));
        continue;
      }
      copyClean(node, copy, base, out);
      target.appendChild(copy);
    }
  }

  // Each paragraph Listen reads in [parent], in order, into [say]: a said element without another
  // inside is one, and other text between such elements is one for each run of it, in a span of
  // its own. Each gets an id, unless it has one, so the reader page can mark it.
  function sayIn(parent, say, out) {
    let run = [];
    const said = (element) => {
      const text = line(element.textContent, 100000);
      if (!text || say.length >= MAX_SAY) return;
      if (!element.id) element.id = "okapi-say-" + say.length;
      say.push({ id: element.id, text });
    };
    const flush = () => {
      if (run.length && line(run.map((node) => node.textContent).join(""), 1)) {
        const span = out.createElement("span");
        parent.insertBefore(span, run[0]);
        for (const node of run) span.appendChild(node);
        said(span);
      }
      run = [];
    };
    for (const node of Array.from(parent.childNodes)) {
      const element = node.nodeType === Node.ELEMENT_NODE ? node : null;
      if (element && (element.matches(SAID) || element.querySelector(SAID))) {
        flush();
        if (element.matches(SAID) && !element.querySelector(SAID)) said(element);
        else sayIn(element, say, out);
      } else if (element && element.localName === "br" && !run.length) {
        // A break that starts a run reads as nothing.
      } else {
        run.push(node);
      }
    }
    flush();
  }

  // Text from the page, on one line and not too long.
  function line(value, max) {
    return typeof value === "string" ? value.replace(/\s+/g, " ").trim().slice(0, max) : "";
  }

  okapiQuestions.readerable = () => /^https?:$/.test(location.protocol) && isProbablyReaderable(document);

  okapiQuestions.article = () => {
    if (!/^https?:$/.test(location.protocol)) return null;
    // Readability changes the document it reads, so it reads a copy, which loads nothing. It
    // hands over the article's element, not its HTML, so nothing is parsed twice.
    const reader = new Readability(document.cloneNode(true), { serializer: (element) => element, maxElemsToParse: 200000 });
    const found = reader.parse();
    if (!found || !found.content) return null;
    const out = document.implementation.createHTMLDocument("");
    const root = out.createElement("div");
    copyClean(found.content, root, document.baseURI, out);
    const say = [];
    sayIn(root, say, out);
    const html = root.innerHTML;
    if (!html.trim() || html.length > MAX_HTML) return null;
    return {
      title: line(found.title, 500) || line(document.title, 500),
      byline: line(found.byline, 300),
      siteName: line(found.siteName, 200),
      lang: keptAttribute("", "lang", line(found.lang, 40), "") || "",
      dir: found.dir === "rtl" ? "rtl" : "ltr",
      html,
      say,
    };
  };
})();
