"use strict";
// Debug builds only: lets ExtensionCookiesTest see what an extension with the cookies permission
// can do to the cookies of a Profile (SPEC, "Extensions"). The release extension has no cookies
// permission and no such script.
browser.runtime.onMessage.addListener((message) => {
  if (message?.type === "test-cookies") {
    return browser.cookies.getAll({}).then((all) => all.map((c) => `${c.name}=${c.value}`));
  }
  if (message?.type === "test-remove-cookie") {
    return browser.cookies.remove({ url: message.url, name: message.name }).then(() => true);
  }
  return undefined;
});
