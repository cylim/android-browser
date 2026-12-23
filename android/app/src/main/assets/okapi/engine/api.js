"use strict";
/* global ExtensionAPI, Services, Ci */
// Engine settings GeckoView 162 has no call for (InsecureSites.kt). This runs in the engine's
// main process, so only Okapi's built-in extension, which the app installs, can use it.
this.okapiEngine = class extends ExtensionAPI {
  getAPI() {
    return {
      okapiEngine: {
        // The same exception the engine's own "Continue to HTTP Site" gives
        // (Document.reloadWithHttpsOnlyException): for the site's http origin, in one session
        // context, until the process ends.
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
