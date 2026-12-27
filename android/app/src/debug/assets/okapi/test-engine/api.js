"use strict";
/* global ExtensionAPI */
// Debug builds only: tells ProcessIsolationTest and LowMemoryTest which engine process shows a
// Tab's page, by its pid and the engine's name for it (SPEC, "Profiles"). The release extension
// has no such script.
this.okapiTest = class extends ExtensionAPI {
  getAPI() {
    const { extension } = this;
    return {
      okapiTest: {
        async processOf(tabId) {
          const browser = extension.tabManager.get(tabId).browser;
          return {
            pid: browser.browsingContext.currentWindowGlobal?.osPid ?? -1,
            remoteType: browser.remoteType ?? "",
          };
        },
      },
    };
  }
};
