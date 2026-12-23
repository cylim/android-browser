"use strict";
// Marks the page, and leaves on it what the extension has seen, for ExtensionProfilesTest to read.
document.documentElement.dataset.limitTest = "on";
browser.runtime.sendMessage({ type: "limit-test-report" }).then((report) => {
  document.documentElement.dataset.limitTestReport = report;
});
