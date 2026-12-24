"use strict";
// A frame inside a page (SPEC, "Dark pages"). page.js talks to the app in the top frame only, so
// a frame asks the background whether its Tab's pages are dark, and hears when that changes.
if (window !== window.top) {
  browser.runtime.onMessage.addListener((message) => {
    if (message && message.type === "dark") okapiDark.set(message.on);
  });
  browser.runtime.sendMessage({ type: "isDark" }).then((on) => okapiDark.set(on), () => {});
}
