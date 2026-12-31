"use strict";
// Puts the extension's own page into a page that asks for it by its title, as an extension's
// in-page menu does. The frame tells the page when it has loaded. On a page titled
// okapi-frame-hidden it puts the page it doesn't let pages load.
const pages = { "okapi-frame-test": "frame.html", "okapi-frame-hidden": "hidden.html" };
if (document.title in pages) {
  const frame = document.createElement("iframe");
  frame.src = browser.runtime.getURL(pages[document.title]);
  document.body.appendChild(frame);
}
