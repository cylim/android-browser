"use strict";
/* global ExtensionAPI, Services, Ci, Cc, Cr, ChromeUtils */
// Engine settings GeckoView 162 has no call for (InsecureSites.kt). This runs in the engine's
// main process, so only Okapi's built-in extension, which the app installs, can use it.

// The certificate exceptions given in this process, as "host:port" to the session contexts given
// them. The engine lets an excepted certificate through for every context, so every request to
// such a host from another context is cancelled here before it is sent (SPEC, "Error pages").
// The channels that read a certificate for the details are let through: no exception holds for
// their host yet, so their handshake fails and they send nothing.
const certificateExceptions = new Map();
// The certificate each "host:port" was let through with. Another context's details show it,
// as reading it again would send a request: the engine now lets the handshake through.
const exceptedCertificates = new Map();
const inspecting = new WeakSet();
// The session context certificates are read from, which no page uses.
const INSPECT_CONTEXT = "okapi-inspect";
const contextKey = (contextId, privateMode) => `${contextId}|${privateMode ? 1 : 0}`;
const refuseOtherContexts = {
  observe(subject) {
    const channel = subject.QueryInterface(Ci.nsIHttpChannel);
    if (inspecting.has(channel) || !channel.URI.schemeIs("https")) return;
    const allowed = certificateExceptions.get(`${channel.URI.asciiHost}:${channel.URI.port === -1 ? 443 : channel.URI.port}`);
    if (!allowed) return;
    const attributes = channel.loadInfo?.originAttributes;
    if (!attributes) return channel.cancel(Cr.NS_ERROR_ABORT);
    if (!allowed.has(contextKey(attributes.geckoViewSessionContextId, attributes.privateBrowsingId > 0))) {
      channel.cancel(Cr.NS_ERROR_ABORT);
    }
  },
};

// Stops every service worker of the session context contextId, private or not: the active one,
// and one waiting or installing.
function stopServiceWorkers(contextId) {
  const manager = Cc["@mozilla.org/serviceworkers/manager;1"].getService(Ci.nsIServiceWorkerManager);
  const registrations = manager.getAllRegistrations();
  for (let i = 0; i < registrations.length; i++) {
    const registration = registrations.queryElementAt(i, Ci.nsIServiceWorkerRegistrationInfo);
    if (registration.principal.originAttributes.geckoViewSessionContextId !== contextId) continue;
    for (const worker of [registration.activeWorker, registration.waitingWorker, registration.installingWorker]) {
      try {
        worker?.terminateWorker();
      } catch (e) {
        // Not running.
      }
    }
    try {
      registration.forceShutdown();
    } catch (e) {
      // Already shut down.
    }
  }
}

// Drops the entries a private session context keeps in the network cache's memory (SPEC,
// "Private Tabs"). The engine's cleaner matches an entry only by origin attributes without a
// partition key, and every entry has one, so it leaves them all: each one goes by its own key.
// The private cache is one pool, whatever the context a visit asks for, so the context is
// checked entry by entry.
async function dropPrivateCache(contextId) {
  const entries = new Map();
  for (const anonymous of [false, true]) {
    const storage = Services.cache2.diskCacheStorage(Services.loadContextInfo.custom(anonymous, { geckoViewSessionContextId: contextId, privateBrowsingId: 1 }));
    await new Promise(resolve => {
      storage.asyncVisitStorage({
        QueryInterface: ChromeUtils.generateQI(["nsICacheStorageVisitor"]),
        onCacheStorageInfo() {},
        onCacheEntryInfo(uri, idEnhance, size, altSize, fetches, modified, expires, pinned, info) {
          if (info.originAttributes.geckoViewSessionContextId !== contextId) return;
          entries.set(`${info.isAnonymous} ${JSON.stringify(info.originAttributes)} ${idEnhance} ${uri.spec}`, { uri, idEnhance, info });
        },
        onCacheEntryVisitCompleted: resolve,
      }, true);
    });
  }
  for (const { uri, idEnhance, info } of entries.values()) {
    await new Promise(resolve => {
      Services.cache2.diskCacheStorage(info).asyncDoomURI(uri, idEnhance, {
        QueryInterface: ChromeUtils.generateQI(["nsICacheEntryDoomCallback"]),
        onCacheEntryDoomed: resolve,
      });
    });
  }
}

this.okapiEngine = class extends ExtensionAPI {
  // An exception without the guard would reach every Profile: the engine forgets it with the guard.
  onShutdown() {
    if (!certificateExceptions.size) return;
    Services.obs.removeObserver(refuseOtherContexts, "http-on-modify-request");
    const overrides = Cc["@mozilla.org/security/certoverride;1"].getService(Ci.nsICertOverrideService);
    // The engine keeps a Private Tab's exception apart from the others (privateBrowsingId), so
    // each is cleared with the attributes it was given, and the plain ones besides.
    for (const [hostPort, contexts] of certificateExceptions) {
      const host = hostPort.substring(0, hostPort.lastIndexOf(":"));
      const port = Number(hostPort.substring(hostPort.lastIndexOf(":") + 1));
      const given = [...contexts].map(key => ({
        geckoViewSessionContextId: key.substring(0, key.lastIndexOf("|")),
        privateBrowsingId: Number(key.substring(key.lastIndexOf("|") + 1)),
      }));
      for (const attributes of [{}, { privateBrowsingId: 1 }, ...given]) {
        overrides.clearValidityOverride(host, port, attributes);
      }
    }
    certificateExceptions.clear();
    exceptedCertificates.clear();
  }

  getAPI() {
    const { extension } = this;
    return {
      okapiEngine: {
        // The Tab's zoom (SPEC, "Zoom"): the engine's full zoom, as Firefox's own per-site zoom
        // sets it, on the session that shows the content script's page. GeckoView 162 has no
        // call for it, and its tabs.setZoom is unsupported.
        async setZoom(tabId, zoom) {
          if (!(zoom >= 0.3 && zoom <= 3)) throw new Error("zoom out of range");
          // The browser element's own fullZoom setter isn't there in GeckoView: the browsing
          // context's is, and its pages and frames follow it.
          extension.tabManager.get(tabId).browser.browsingContext.fullZoom = zoom;
        },
        // The certificate the site at host and port shows, read the way Firefox's "Add
        // Exception" dialog reads it: a channel in the session context, without cookies, that
        // stops before any request is sent. Its error category says the engine may let it through.
        async inspectCertificate(host, port, contextId, privateMode) {
          const attributes = { geckoViewSessionContextId: contextId, privateBrowsingId: privateMode ? 1 : 0 };
          const uri = Services.io.newURI(`https://${host}:${port}/`);
          const sss = Cc["@mozilla.org/ssservice;1"].getService(Ci.nsISiteSecurityService);
          const hsts = sss.isSecureURI(uri, attributes);
          const hostPort = `${uri.asciiHost}:${port}`;
          const allowed = certificateExceptions.get(hostPort);
          if (allowed && !allowed.has(contextKey(contextId, privateMode))) {
            return { certificate: exceptedCertificates.get(hostPort), overridable: true, hsts };
          }
          const { NetUtil } = ChromeUtils.importESModule("resource://gre/modules/NetUtil.sys.mjs");
          // Read from a context of its own that sends no client certificate: a site that asks for
          // one would otherwise wait for a chooser that a request without a page can't show.
          const reading = { geckoViewSessionContextId: INSPECT_CONTEXT, privateBrowsingId: attributes.privateBrowsingId };
          try {
            Cc["@mozilla.org/security/clientAuthRememberService;1"].getService(Ci.nsIClientAuthRememberService)
              .rememberDecisionScriptable(uri.asciiHost, reading, null, Ci.nsIClientAuthRememberService.Session);
          } catch (e) {
            // Read as before: a site that asks for none still shows its certificate.
          }
          const channel = NetUtil.newChannel({
            uri,
            loadingPrincipal: Services.scriptSecurityManager.createContentPrincipal(uri, reading),
            securityFlags: Ci.nsILoadInfo.SEC_ALLOW_CROSS_ORIGIN_SEC_CONTEXT_IS_NULL,
            contentPolicyType: Ci.nsIContentPolicy.TYPE_OTHER,
          });
          channel.loadFlags |= Ci.nsIRequest.LOAD_BYPASS_CACHE | Ci.nsIRequest.INHIBIT_CACHING | Ci.nsIRequest.LOAD_ANONYMOUS;
          inspecting.add(channel);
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
            // The engine's own reason, as Firefox's error page names it: the worst of trust,
            // name and time, and its error code.
            category: info.overridableErrorCategory,
            code: info.errorCodeString || "",
            hsts,
          };
        },
        // A certificate the engine refused, let through for one host and port in one session
        // context until the process ends, as Firefox's "Accept the risk" does with a temporary
        // exception (SPEC, "Error pages"). Never for a host that asked for HTTPS only (HSTS).
        async allowCertificate(host, port, contextId, privateMode, certificate) {
          const attributes = { geckoViewSessionContextId: contextId, privateBrowsingId: privateMode ? 1 : 0 };
          const sss = Cc["@mozilla.org/ssservice;1"].getService(Ci.nsISiteSecurityService);
          if (sss.isSecureURI(Services.io.newURI(`https://${host}/`), attributes)) throw new Error("hsts");
          const cert = Cc["@mozilla.org/security/x509certdb;1"].getService(Ci.nsIX509CertDB).constructX509FromBase64(certificate);
          Cc["@mozilla.org/security/certoverride;1"].getService(Ci.nsICertOverrideService)
            .rememberValidityOverride(host, port, attributes, cert, true);
          const hostPort = `${Services.io.newURI(`https://${host}:${port}/`).asciiHost}:${port}`;
          if (!certificateExceptions.size) Services.obs.addObserver(refuseOtherContexts, "http-on-modify-request");
          if (!certificateExceptions.has(hostPort)) certificateExceptions.set(hostPort, new Set());
          certificateExceptions.get(hostPort).add(contextKey(contextId, privateMode));
          exceptedCertificates.set(hostPort, certificate);
        },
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
        // The cookies and storage (local storage, IndexedDB, caches, service workers) of the
        // site of host, its subdomains included, in one session context only, as Firefox's
        // "Clear cookies and site data" clears them (SPEC, "Connection security"). The cleaners
        // that ignore the context, such as the network cache's and HSTS's, are left out, so
        // other Profiles keep everything of theirs.
        // The engine remembers a client certificate choice, or a refusal, for each host and session
        // context until the process ends, and its wipe of a context leaves them
        // (ClientAuthRememberCleaner has no way to delete by origin attributes).
        async forgetClientCertificates(contextId) {
          const service = Cc["@mozilla.org/security/clientAuthRememberService;1"].getService(Ci.nsIClientAuthRememberService);
          for (const { entryKey } of service.getDecisions()) {
            const suffix = entryKey.split(",")[2];
            if (!suffix) continue;
            let attributes = null;
            try {
              attributes = ChromeUtils.CreateOriginAttributesFromOriginSuffix(decodeURIComponent(suffix));
            } catch (e) {
              continue;
            }
            if (attributes.geckoViewSessionContextId === contextId) service.forgetRememberedDecision(entryKey);
          }
        },
        // Everything one session context keeps, as GeckoView's clearDataForSessionContext
        // deletes it, with the same pattern and the same second call to the quota manager, but
        // answered once every cleaner and the quota manager have finished (SPEC, "Clear browsing
        // data"). GeckoView's own call passes no callback.
        async clearContext(contextId) {
          const pattern = { geckoViewSessionContextId: contextId };
          // The engine's wipe unregisters the context's service workers, and a worker still
          // running, kept alive by a task it waits for, goes on and writes back, as its site's
          // answers set cookies again. So each of them stops first.
          stopServiceWorkers(contextId);
          // The cookie service keeps a private store's cookies apart, in memory, and reaches them
          // only with privateBrowsingId set: the pattern without it, GeckoView's own, leaves them.
          for (const each of [pattern, { ...pattern, privateBrowsingId: 1 }]) {
            await new Promise((resolve, reject) => {
              Services.clearData.deleteDataFromOriginAttributesPattern(each, {
                onDataDeleted: failed => (failed ? reject(new Error(`failed ${failed}`)) : resolve()),
              });
            });
          }
          await new Promise((resolve, reject) => {
            const request = Services.qms.clearStoragesForOriginAttributesPattern(JSON.stringify(pattern));
            request.callback = () => (request.resultCode === Cr.NS_OK ? resolve() : reject(new Error("quota")));
          });
          await dropPrivateCache(contextId);
        },
        // Whether the extension with this id has started its background page, waiting while it
        // starts: from then on, uBlock Origin holds a page's requests until its lists are ready
        // (ContentBlockerStart.kt).
        async backgroundStarted(id) {
          const started = WebExtensionPolicy.getByID(id)?.extension;
          if (!started) return false;
          if (started.backgroundState !== "running") {
            await new Promise(resolve => {
              const done = () => {
                for (const event of ["background-script-started", "background-script-aborted", "shutdown"]) started.off(event, done);
                resolve();
              };
              for (const event of ["background-script-started", "background-script-aborted", "shutdown"]) started.on(event, done);
            });
          }
          return started.backgroundState === "running";
        },
        async cookieCount(contextId, privateMode) {
          const pattern = { geckoViewSessionContextId: contextId, privateBrowsingId: privateMode ? 1 : 0 };
          return Services.cookies.getCookiesWithOriginAttributes(JSON.stringify(pattern)).length;
        },
        async clearSiteData(host, contextId, privateMode) {
          const site = Services.eTLD.getSchemelessSiteFromHost(host);
          const pattern = { geckoViewSessionContextId: contextId, privateBrowsingId: privateMode ? 1 : 0 };
          const service = Cc["@mozilla.org/clear-data-service;1"].getService(Ci.nsIClearDataService);
          await new Promise((resolve, reject) => {
            service.deleteDataFromSite(
              site,
              pattern,
              true,
              Ci.nsIClearDataService.CLEAR_COOKIES | Ci.nsIClearDataService.CLEAR_DOM_QUOTA,
              { onDataDeleted: failed => (failed ? reject(new Error(`failed ${failed}`)) : resolve()) },
            );
          });
        },
      },
    };
  }
};
