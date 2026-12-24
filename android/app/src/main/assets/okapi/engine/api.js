"use strict";
/* global ExtensionAPI, Services, Ci, Cc, Cr, ChromeUtils */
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
        // A certificate the engine refused, let through for one host and port in one session
        // context until the process ends, as Firefox's "Accept the risk" does with a temporary
        // exception (SPEC, "Error pages"). Never for a host that asked for HTTPS only (HSTS).
        // The certificate the site at host and port shows, read the way Firefox's "Add
        // Exception" dialog reads it: a channel in the session context, without cookies, that
        // stops before any request is sent. Its error category says the engine may let it through.
        async inspectCertificate(host, port, contextId, privateMode) {
          const attributes = { geckoViewSessionContextId: contextId, privateBrowsingId: privateMode ? 1 : 0 };
          const uri = Services.io.newURI(`https://${host}:${port}/`);
          const sss = Cc["@mozilla.org/ssservice;1"].getService(Ci.nsISiteSecurityService);
          const hsts = sss.isSecureURI(uri, attributes);
          const { NetUtil } = ChromeUtils.importESModule("resource://gre/modules/NetUtil.sys.mjs");
          const channel = NetUtil.newChannel({
            uri,
            loadingPrincipal: Services.scriptSecurityManager.createContentPrincipal(uri, attributes),
            securityFlags: Ci.nsILoadInfo.SEC_ALLOW_CROSS_ORIGIN_SEC_CONTEXT_IS_NULL,
            contentPolicyType: Ci.nsIContentPolicy.TYPE_OTHER,
          });
          channel.loadFlags |= Ci.nsIRequest.LOAD_BYPASS_CACHE | Ci.nsIRequest.INHIBIT_CACHING | Ci.nsIRequest.LOAD_ANONYMOUS;
          await new Promise(resolve => {
            channel.asyncOpen({
              onStartRequest(request) {
                request.cancel(Cr.NS_BINDING_ABORTED);
              },
              onDataAvailable() {},
              onStopRequest() {
                resolve();
              },
            });
          });
          const info = channel.securityInfo;
          const cert = info && info.serverCert;
          if (!cert) throw new Error("no certificate");
          return {
            certificate: cert.getBase64DERString(),
            overridable: info.overridableErrorCategory !== Ci.nsITransportSecurityInfo.ERROR_UNSET,
            hsts,
          };
        },
        async allowCertificate(host, port, contextId, privateMode, certificate) {
          const attributes = { geckoViewSessionContextId: contextId, privateBrowsingId: privateMode ? 1 : 0 };
          const sss = Cc["@mozilla.org/ssservice;1"].getService(Ci.nsISiteSecurityService);
          if (sss.isSecureURI(Services.io.newURI(`https://${host}/`), attributes)) throw new Error("hsts");
          const cert = Cc["@mozilla.org/security/x509certdb;1"].getService(Ci.nsIX509CertDB).constructX509FromBase64(certificate);
          Cc["@mozilla.org/security/certoverride;1"].getService(Ci.nsICertOverrideService)
            .rememberValidityOverride(host, port, attributes, cert, true);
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
