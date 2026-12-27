"use strict";
/* global ExtensionAPI, Services, ChromeUtils, Cc, Ci */
// Debug builds only: tells ProcessIsolationTest and LowMemoryTest which engine process shows a
// Tab's page, by its pid and the engine's name for it (SPEC, "Profiles"), and PrivateStorageTest
// which entries the engine's network cache holds for a session context, in memory for a
// private one (SPEC, "Private Tabs"), and HttpsOnlySitesTest which sites a session context must
// reach only over HTTPS (SPEC, "Clear browsing data"). The release extension has no such script.
const siteSecurity = () => Cc["@mozilla.org/ssservice;1"].getService(Ci.nsISiteSecurityService);
// The attributes the engine gives an HSTS header, as observed on the device: the context, private
// or not, and the site of the page shown as the partition. A test names a host "host" for its own
// page, or "host shown" for one that asked while a page of the site shown was open.
const httpsOnlyAttributes = (contextId, entry, privateMode) => {
  const [host, shown = host] = entry.split(" ");
  return {
    host,
    attributes: {
      geckoViewSessionContextId: contextId,
      privateBrowsingId: privateMode ? 1 : 0,
      partitionKey: `(https,${Services.eTLD.getSchemelessSiteFromHost(shown)})`,
    },
  };
};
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
        // Marks host as reachable only over HTTPS for a day, as the site's header does.
        async markHttpsOnly(contextId, entry, privateMode) {
          const { host, attributes } = httpsOnlyAttributes(contextId, entry, privateMode);
          siteSecurity().processHeader(Services.io.newURI(`https://${host}/`), "max-age=86400", attributes);
        },
        // Those of hosts the engine reaches only over HTTPS in one session context, private or not.
        async httpsOnlySites(contextId, entries, privateMode) {
          return entries.filter(entry => {
            const { host, attributes } = httpsOnlyAttributes(contextId, entry, privateMode);
            return siteSecurity().isSecureURI(Services.io.newURI(`https://${host}/`), attributes);
          });
        },
      },
    };
  }
};
