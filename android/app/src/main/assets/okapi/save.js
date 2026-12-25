"use strict";
// Shared with page.js, which answers the app with it.
var okapiSavePage = null;
// "Save page": the page as it is shown, as one document that loads nothing (SPEC, "Saved
// pages"). Its style sheets and pictures are written into it as text and data: addresses; its
// scripts, frames, plug-ins, links to other files and refreshes are left out, and so is what
// the person typed into its fields. The app adds its own policy, which lets the copy load
// nothing, and shows it in a session that runs no scripts.
(() => {
  // Whether [url] is a file the copy may take in: one from the web, or the page's own.
  const takes = (url) => /^(https?|blob|data):/i.test(url);

  async function savePage(message) {
    if (!/^https?:$/.test(location.protocol)) return null;
    let left = message.max;
    const files = new Map();

    // [url] as a data: address, or "" when it can't be had or the copy has no room for it.
    function dataOf(url) {
      if (!url || !takes(url)) return Promise.resolve("");
      if (/^data:/i.test(url)) {
        if (url.length > left) return Promise.resolve("");
        left -= url.length;
        return Promise.resolve(url);
      }
      if (!files.has(url)) {
        files.set(url, (async () => {
          try {
            // As the page asked for it: its own origin with its cookies, any other without.
            const own = new URL(url).origin === location.origin;
            const response = await fetch(url, { credentials: own ? "include" : "omit", referrer: location.href });
            if (!response.ok) return "";
            const blob = await response.blob();
            // A data: address takes four characters for each three bytes.
            if (blob.size * 4 / 3 + 64 > left) return "";
            const data = await new Promise((resolve, reject) => {
              const reader = new FileReader();
              reader.onload = () => resolve(reader.result);
              reader.onerror = reject;
              reader.readAsDataURL(blob);
            });
            if (data.length > left) return "";
            left -= data.length;
            return data;
          } catch (e) {
            return "";
          }
        })());
      }
      return files.get(url);
    }

    // [css] with each url() it names, relative to [base], written in, or emptied.
    async function inlineCss(css, base) {
      const found = [];
      css.replace(/url\(\s*(["']?)([^"')]*)\1\s*\)/gi, (match, quote, address) => {
        found.push(address);
        return match;
      });
      const data = new Map();
      for (const address of new Set(found)) {
        let absolute = "";
        try {
          absolute = new URL(address, base).href;
        } catch (e) {
          // Not an address: it loads nothing.
        }
        data.set(address, await dataOf(absolute));
      }
      return css.replace(/url\(\s*(["']?)([^"')]*)\1\s*\)/gi, (match, quote, address) => 'url("' + (data.get(address) || "") + '")');
    }

    // A style sheet's rules as text, its imports in their place, or null when the engine keeps them from the content script.
    function rulesOf(sheet) {
      try {
        return Array.from(sheet.cssRules, (rule) => (rule.styleSheet ? rulesOf(rule.styleSheet) || "" : rule.cssText)).join("\n");
      } catch (e) {
        return null;
      }
    }

    // A style element's text is raw: "</style" in it would end the element when the copy is read
    // again. "<\/" is the same text to CSS.
    const rawText = (css) => css.replace(/<\//g, "<\\/");

    async function sheetText(node) {
      const sheet = node.sheet;
      if (!sheet) return "";
      const base = sheet.href || document.baseURI;
      let text = rulesOf(sheet);
      if (text === null && sheet.href && takes(sheet.href)) {
        try {
          const response = await fetch(sheet.href, { credentials: new URL(sheet.href).origin === location.origin ? "include" : "omit", referrer: location.href });
          text = response.ok ? await response.text() : "";
        } catch (e) {
          text = "";
        }
      }
      const media = sheet.media && sheet.media.mediaText;
      const css = await inlineCss(text || "", base);
      return media ? "@media " + media + " {\n" + css + "\n}" : css;
    }

    const source = document.documentElement;
    const copy = source.cloneNode(true);
    // The copy has the same elements in the same order, so each pairs with its original.
    const originals = [source, ...source.querySelectorAll("*")];
    const copies = [copy, ...copy.querySelectorAll("*")];
    const doomed = [];

    for (let i = 0; i < originals.length; i++) {
      const original = originals[i];
      const element = copies[i];
      const tag = element.localName;
      // The raw-text elements xmp, noembed, noframes and plaintext go too: a page could write
      // markup into their text that the copy would read as markup.
      if (/^(script|noscript|iframe|frame|frameset|object|embed|applet|base|meta|portal|template|xmp|noembed|noframes|plaintext)$/.test(tag)) {
        doomed.push(element);
        continue;
      }
      if (tag === "link") {
        if (original.sheet && /stylesheet/i.test(original.rel) && !original.disabled) {
          const style = document.createElement("style");
          style.textContent = rawText(await sheetText(original));
          element.replaceWith(style);
        } else {
          doomed.push(element);
        }
        continue;
      }
      if (tag === "style") {
        element.textContent = rawText(await sheetText(original));
        continue;
      }
      for (const attribute of Array.from(element.attributes)) {
        const name = attribute.name.toLowerCase();
        if (/^on/.test(name) || /^(ping|srcset|sizes|integrity|nonce|target|loading|formaction|action|autofocus)$/.test(name)) element.removeAttribute(attribute.name);
      }
      if (element.hasAttribute("style")) element.setAttribute("style", await inlineCss(element.getAttribute("style"), document.baseURI));
      if ((tag === "a" || tag === "area") && element.hasAttribute("href")) {
        // A link keeps its address in full, and only to a web page.
        if (typeof original.href === "string" && /^https?:/i.test(original.href)) element.setAttribute("href", original.href);
        else element.removeAttribute("href");
      } else if (tag === "img" || (tag === "input" && /^image$/i.test(original.type))) {
        element.setAttribute("src", await dataOf(original.currentSrc || original.src));
      } else if (tag === "source" || tag === "track") {
        doomed.push(element);
      } else if (tag === "video" || tag === "audio") {
        // Media stays out: it is too large. A video keeps its picture.
        element.removeAttribute("src");
        element.removeAttribute("autoplay");
        if (original.poster) element.setAttribute("poster", await dataOf(original.poster));
      } else if (tag === "image" || tag === "use" || tag === "feimage") {
        for (const name of ["href", "xlink:href"]) {
          const value = element.getAttribute(name);
          if (value === null || value.startsWith("#")) continue;
          let absolute = "";
          try {
            absolute = new URL(value, document.baseURI).href;
          } catch (e) {
            // Not an address.
          }
          element.setAttribute(name, await dataOf(absolute));
        }
      } else if (tag === "canvas") {
        // A canvas keeps the picture it shows, unless it is another site's.
        try {
          const image = document.createElement("img");
          image.src = original.toDataURL();
          for (const name of ["id", "class", "style", "width", "height"]) {
            if (element.hasAttribute(name)) image.setAttribute(name, element.getAttribute(name));
          }
          if (image.src.length <= left) {
            left -= image.src.length;
            element.replaceWith(image);
          }
        } catch (e) {
          // A tainted canvas stays empty.
        }
      } else if (tag === "input" && !/^(submit|button|reset)$/i.test(original.type)) {
        // What was typed, even where a script wrote it into the field's markup, and hidden values.
        element.removeAttribute("value");
      } else if (tag === "textarea") {
        element.textContent = "";
      }
      // A box the person types in, as a message box of webmail or chat is: what is in it stays out.
      if (original.isContentEditable && !original.parentElement?.isContentEditable) element.replaceChildren();
    }
    for (const element of doomed) element.remove();

    const attributes = (element) => (element ? Array.from(element.attributes, (a) => [a.name, a.value]).filter(([name]) => !/^on/i.test(name)) : []);
    const head = copy.querySelector(":scope > head");
    const body = copy.querySelector(":scope > body");
    const viewport = document.querySelector("meta[name=viewport]");
    const page = {
      title: document.title,
      html: attributes(copy),
      body: attributes(body),
      viewport: viewport ? viewport.content : "",
      head: head ? head.innerHTML : "",
      content: body ? body.innerHTML : "",
    };
    const size = page.head.length + page.content.length;
    return size <= message.max ? page : null;
  }

  // page.js sends it to the app in pieces, as it does files: one message would be too large.
  okapiSavePage = savePage;
})();
