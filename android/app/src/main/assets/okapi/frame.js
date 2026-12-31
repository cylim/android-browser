"use strict";
// A frame inside a page (SPEC, "Dark pages"). page.js talks to the app in the top frame only, so
// a frame asks the background whether its Tab's pages are dark, and hears when that changes.
if (window !== window.top) {
  browser.runtime.onMessage.addListener((message) => {
    if (message && message.type === "dark") okapiDark.set(message.on);
  });
  browser.runtime.sendMessage({ type: "isDark" }).then((on) => okapiDark.set(on), () => {});

  // A link in a frame the person middle-clicked or Ctrl+clicked opens in a new Tab behind, as one
  // in the top frame does (page.js): the background hands it to the top frame, which tells the
  // app. Only the person's own click counts, and a link the frame's script took the click for
  // stays the frame's.
  const openBehind = (event) => {
    if (!event.isTrusted || event.defaultPrevented) return;
    const link = event.target && event.target.closest ? event.target.closest("a[href], area[href]") : null;
    if (!link || typeof link.href !== "string" || !/^https?:$/.test(link.protocol)) return;
    event.preventDefault();
    browser.runtime.sendMessage({ type: "openBehind", url: link.href }).catch(() => {});
  };
  window.addEventListener("auxclick", (event) => {
    if (event.button === 1) openBehind(event);
  });
  window.addEventListener("click", (event) => {
    if (event.button === 0 && (event.ctrlKey || event.metaKey) && !event.altKey && !event.shiftKey) openBehind(event);
  });
}
