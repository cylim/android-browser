"use strict";
// Debug builds only: lets ExtensionCookiesTest see what an extension with the cookies permission
// can do to the cookies of a Profile (SPEC, "Extensions"), LocksUiTest which Tabs an extension
// with the tabs permission lists (SPEC, "Locks"), ProcessIsolationTest which process shows a
// page (SPEC, "Profiles"), and PrivateStorageTest what the network cache holds for a store. The release extension has neither permission, no such script and no
// okapiTest API.
browser.runtime.onMessage.addListener((message, sender) => {
  if (message?.type === "test-cookies") {
    return browser.cookies.getAll({}).then((all) => all.map((c) => `${c.name}=${c.value}`));
  }
  if (message?.type === "test-tabs") {
    return browser.tabs.query({}).then((all) => all.map((t) => `${t.url} ${t.title}`).join("\n"));
  }
  if (message?.type === "test-remove-cookie") {
    return browser.cookies.remove({ url: message.url, name: message.name }).then(() => true);
  }
  if (message?.type === "test-cache") {
    return browser.okapiTest.cacheEntries(message.contextId, message.private);
  }
  if (message?.type === "test-process") {
    return browser.okapiTest.processOf(sender.tab.id);
  }
  return undefined;
});
