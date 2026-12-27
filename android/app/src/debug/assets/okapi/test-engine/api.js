"use strict";
/* global ExtensionAPI, Services, ChromeUtils */
// Debug builds only: tells ProcessIsolationTest and LowMemoryTest which engine process shows a
// Tab's page, by its pid and the engine's name for it (SPEC, "Profiles"), and PrivateStorageTest
// which entries the engine's network cache holds for a session context, in memory for a
// private one (SPEC, "Private Tabs"). The release extension has no such script.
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
        async cacheEntries(contextId, privateMode) {
          const attributes = { geckoViewSessionContextId: contextId, privateBrowsingId: privateMode ? 1 : 0 };
          const found = [];
          // A load with credentials and one without are kept apart; a private context's
          // storage is in memory only.
          for (const anonymous of [false, true]) {
            const storage = Services.cache2.diskCacheStorage(Services.loadContextInfo.custom(anonymous, attributes));
            await new Promise(resolve => {
              storage.asyncVisitStorage({
                QueryInterface: ChromeUtils.generateQI(["nsICacheStorageVisitor"]),
                onCacheStorageInfo() {},
                onCacheEntryInfo(uri, idEnhance, size, altSize, fetches, modified, expires, pinned, info) {
                  // The private pool lists every private context's entries.
                  if (info.originAttributes.geckoViewSessionContextId !== contextId) return;
                  const entry = `${uri.spec} ${JSON.stringify(info.originAttributes)}`;
                  if (!found.includes(entry)) found.push(entry);
                },
                onCacheEntryVisitCompleted: resolve,
              }, true);
            });
          }
          return found;
        },
      },
    };
  }
};
