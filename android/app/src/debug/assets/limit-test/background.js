"use strict";
// Keeps every web address this extension ever sees, in its storage, so what it saw while it ran
// survives the gate turning it off and on (SPEC, "Extensions").
let seen = browser.storage.local.get("seen").then((kept) => kept.seen || []);

function note(url) {
  if (!url || !url.startsWith("http")) return seen;
  seen = seen.then((all) => {
    if (all.includes(url)) return all;
    const more = all.concat([url]);
    return browser.storage.local.set({ seen: more }).then(() => more);
  });
  return seen;
}

browser.webRequest.onBeforeSendHeaders.addListener((details) => { note(details.url); }, { urls: ["<all_urls>"] });
browser.webRequest.onCompleted.addListener((details) => { note(details.url); }, { urls: ["<all_urls>"] });
browser.webRequest.onErrorOccurred.addListener((details) => { note(details.url); }, { urls: ["<all_urls>"] });
browser.tabs.onUpdated.addListener((id, change, tab) => { note(tab.url); });
browser.tabs.query({}).then((tabs) => tabs.forEach((tab) => note(tab.url)));

browser.runtime.onMessage.addListener((message) => {
  if (message?.type !== "limit-test-report") return undefined;
  return browser.tabs.query({}).then((tabs) => {
    tabs.forEach((tab) => note(tab.url));
    return seen.then((all) => JSON.stringify({ seen: all, tabs: tabs.map((tab) => tab.url) }));
  });
});
