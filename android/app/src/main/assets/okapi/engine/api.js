"use strict";
/* global ExtensionAPI, Services, Ci */
// Engine settings GeckoView 162 has no call for (InsecureSites.kt). This runs in the engine's
// main process, so only Okapi's built-in extension, which the app installs, can use it.
this.okapiEngine = class extends ExtensionAPI {
  getAPI() {
    const { extension } = this;
    return {
      okapiEngine: {
        // The same exception the engine's own "Continue to HTTP Site" gives
        // (Document.reloadWithHttpsOnlyException): for the site's http origin, in one session
        // context, until the process ends.
        // The Tab's zoom (SPEC, "Zoom"): the engine's full zoom, as Firefox's own per-site zoom
        // sets it, on the session that shows the content script's page. GeckoView 162 has no
        // call for it, and its tabs.setZoom is unsupported.
        async setZoom(tabId, zoom) {
          if (!(zoom >= 0.3 && zoom <= 3)) throw new Error("zoom out of range");
          // The browser element's own fullZoom setter isn't there in GeckoView: the browsing
          // context's is, and its pages and frames follow it.
          extension.tabManager.get(tabId).browser.browsingContext.fullZoom = zoom;
        },
        async allowInsecure(url, contextId, privateMode) {
          const uri = Services.io.newURI(url).mutate().setScheme("http").finalize();
          const principal = Services.scriptSecurityManager.createContentPrincipal(uri, {
            geckoViewSessionContextId: contextId,
            privateBrowsingId: privateMode ? 1 : 0,
          });
          Services.perms.addFromPrincipal(
            principal,
            "https-only-load-insecure",
            Ci.nsIHttpsOnlyModePermission.LOAD_INSECURE_ALLOW_SESSION,
            Ci.nsIPermissionManager.EXPIRE_SESSION,
          );
        },
      },
    };
  }
};
