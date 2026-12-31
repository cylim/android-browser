"use strict";
/* global ExtensionAPI, Services, Ci, Cc, Cr, ChromeUtils, IOUtils, PathUtils */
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

// The wipes whose earlier requests may still be answered: the session context, the site when only
// one was cleared, and until when, in ms since 1970, a request counts as sent before the wipe
// (Infinity while it runs).
const wipes = new Set();
// How long the engine waits for an answer (network.http.response.timeout), and half a minute more.
const ANSWER_MS = 330000;
// Drops each answer to a request sent before a wipe of its session context, before the engine
// takes its cookies. A request can outlive its page: a fetch with keepalive, a beacon, or one of a
// service worker that was just stopped.
const dropLateAnswers = {
  observe(subject) {
    const now = Date.now();
    for (const wipe of wipes) if (wipe.before + ANSWER_MS < now) wipes.delete(wipe);
    if (!wipes.size) return Services.obs.removeObserver(dropLateAnswers, "http-on-examine-response");
    const channel = subject.QueryInterface(Ci.nsIHttpChannel);
    const contextId = channel.loadInfo?.originAttributes.geckoViewSessionContextId;
    if (!contextId) return;
    const sent = subject.QueryInterface(Ci.nsITimedChannel).channelCreationTime / 1000;
    for (const wipe of wipes) {
      if (wipe.contextId !== contextId || sent >= wipe.before) continue;
      if (wipe.site && Services.eTLD.getSchemelessSiteFromHost(channel.URI.host) !== wipe.site) continue;
      return channel.cancel(Cr.NS_ERROR_ABORT);
    }
  },
};
// Runs wipe, which deletes what contextId keeps, of one site when site is given. Whatever is on
// its way there gets no answer that could write back.
async function withoutLateAnswers(contextId, site, wipe) {
  if (!wipes.size) Services.obs.addObserver(dropLateAnswers, "http-on-examine-response");
  const running = { contextId, site, before: Infinity };
  wipes.add(running);
  try {
    await wipe();
  } finally {
    running.before = Date.now();
  }
}

// Whether principal belongs to the session context contextId and, when site is given, to that
// site: its own host and subdomains, or another host's part of a page of the site.
function inStore(principal, contextId, site) {
  const { geckoViewSessionContextId, partitionKey } = principal.originAttributes;
  if (geckoViewSessionContextId !== contextId) return false;
  if (!site) return true;
  const shownOn = /^\([^,]+,([^,)]+)/.exec(partitionKey)?.[1];
  return shownOn === site || principal.host === site || principal.host.endsWith(`.${site}`);
}

// Stops every service worker of the session context contextId, private or not, or only those of
// site: the active one, and one waiting or installing.
function stopServiceWorkers(contextId, site) {
  const manager = Cc["@mozilla.org/serviceworkers/manager;1"].getService(Ci.nsIServiceWorkerManager);
  const registrations = manager.getAllRegistrations();
  for (let i = 0; i < registrations.length; i++) {
    const registration = registrations.queryElementAt(i, Ci.nsIServiceWorkerRegistrationInfo);
    if (!inStore(registration.principal, contextId, site)) continue;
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

// How long a clear waits for workers to end, in ms.
const WORKERS_END_MS = 3000;
let workerWaits = 0;
// Runs in a process that may run workers: tells reply once none is left that writes to the store.
function tellWhenWorkersEnded(inStore, contextId, site, reply, waitMs) {
  const { setTimeout } = ChromeUtils.importESModule("resource://gre/modules/Timer.sys.mjs");
  const manager = Cc["@mozilla.org/dom/workers/workerdebuggermanager;1"].getService(Ci.nsIWorkerDebuggerManager);
  const until = Date.now() + waitMs;
  const look = () => {
    // The pages of one site stay open while it is cleared, and their own workers with them.
    const left = [...manager.getWorkerDebuggerEnumerator()].some(
      worker => (!site || worker.type === Ci.nsIWorkerDebugger.TYPE_SERVICE) && inStore(worker.principal, contextId, site),
    );
    if (left && Date.now() < until) setTimeout(look, 10);
    else sendAsyncMessage(reply);
  };
  look();
}
// Waits until the workers of the session context contextId, or the service workers of site, have
// ended. The engine only asks their processes to end them, and a busy device can take longer for
// that than for the whole wipe: a request sent after the wipe would set its cookie again.
async function workersEnded(contextId, site) {
  const reply = `okapi:workers-ended:${++workerWaits}`;
  const given = [inStore, JSON.stringify(contextId), JSON.stringify(site), JSON.stringify(reply), WORKERS_END_MS];
  const script = `data:,${encodeURIComponent(`(${tellWhenWorkersEnded})(${given.join(",")})`)}`;
  const processes = new Set();
  for (let i = 0; i < Services.ppmm.childCount; i++) processes.add(Services.ppmm.getChildAt(i));
  await new Promise(resolve => {
    const timer = Cc["@mozilla.org/timer;1"].createInstance(Ci.nsITimer);
    const end = () => {
      timer.cancel();
      Services.ppmm.removeMessageListener(reply, answered);
      Services.obs.removeObserver(gone, "message-manager-disconnect");
      resolve();
    };
    const without = process => {
      processes.delete(process);
      if (!processes.size) end();
    };
    const answered = message => without(message.target);
    // A process that ends takes its workers with it.
    const gone = subject => without(subject);
    Services.ppmm.addMessageListener(reply, answered);
    Services.obs.addObserver(gone, "message-manager-disconnect");
    timer.initWithCallback(end, WORKERS_END_MS + 500, Ci.nsITimer.TYPE_ONE_SHOT);
    for (const process of processes) process.loadProcessScript(script, false);
  });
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

// The engine's file of the sites to reach only over HTTPS (HSTS): slots of a checksum, a score and
// a day, each a big-endian 16-bit number, then a 256-byte key and a 24-byte value, both padded
// with zeros. A key is the host and the origin attributes' suffix. The engine writes each change
// to it as it happens.
const HSTS_FILE = "SiteSecurityServiceState.bin";
const HSTS_SLOT = 2 + 2 + 2 + 256 + 24;

// The keys the HSTS file holds, skipping empty and broken slots as the engine does.
async function httpsOnlyKeys() {
  let bytes;
  try {
    bytes = await IOUtils.read(PathUtils.join(PathUtils.profileDir, HSTS_FILE));
  } catch (e) {
    return []; // No site has asked yet.
  }
  const keys = [];
  for (let at = 0; at + HSTS_SLOT <= bytes.length; at += HSTS_SLOT) {
    let sum = 0;
    for (let i = at; i < at + HSTS_SLOT; i += 2) sum ^= (bytes[i] << 8) | bytes[i + 1];
    const score = (bytes[at + 2] << 8) | bytes[at + 3];
    const day = (bytes[at + 4] << 8) | bytes[at + 5];
    if (sum !== 0 || score === 0 || day === 0) continue;
    const key = bytes.subarray(at + 6, at + 6 + 256);
    const end = key.indexOf(0);
    // A key is ASCII: a host in its ASCII form and a percent-encoded suffix. The scripts' global
    // has no TextDecoder.
    keys.push(String.fromCharCode(...(end < 0 ? key : key.subarray(0, end))));
  }
  return keys;
}

// Forgets the sites a Profile's store was told to reach only over HTTPS (HSTS), all of them or
// those of one site: its own host and subdomains, and the hosts that asked while a page of the
// site was shown, as Firefox's cleaner of a site does. That cleaner resets them in every store at
// once, and the engine has no call that lists them, so each entry of the store is read from the
// engine's file and reset with its own origin attributes. A private store's entries are in memory
// only, and they go once the last Private Tab closes; a private session never reuses its store.
async function forgetHttpsOnlySites(contextId, site) {
  const sss = Cc["@mozilla.org/ssservice;1"].getService(Ci.nsISiteSecurityService);
  for (const key of await httpsOnlyKeys()) {
    const mark = key.indexOf("^");
    if (mark < 0) continue;
    const host = key.substring(0, mark);
    let attributes;
    try {
      // An entry from before the engine's current format ends in ":HSTS".
      attributes = ChromeUtils.CreateOriginAttributesFromOriginSuffix(key.substring(mark).replace(/:HSTS$/, ""));
    } catch (e) {
      continue;
    }
    if (attributes.geckoViewSessionContextId !== contextId) continue;
    const shownOn = /^\([^,]+,([^,)]+)/.exec(attributes.partitionKey)?.[1];
    if (site && host !== site && !host.endsWith(`.${site}`) && shownOn !== site) continue;
    sss.resetState(Services.io.newURI(`https://${host}`), attributes, Ci.nsISiteSecurityService.ExactDomain);
  }
}

// A private store's HSTS entries are in memory only, where nothing lists them, so a site's clear
// in a Private Tab resets the hosts it knows: the one the person cleared and its site, each as
// its own page and as a page of the site, whose partition the engine names "(https,<site>)".
// Other hosts that asked on the site's pages stay until the last Private Tab closes.
function forgetPrivateHttpsOnlySite(contextId, host, site) {
  const sss = Cc["@mozilla.org/ssservice;1"].getService(Ci.nsISiteSecurityService);
  for (const name of new Set([host, site])) {
    for (const partitionKey of ["", `(https,${site})`]) {
      const attributes = { geckoViewSessionContextId: contextId, privateBrowsingId: 1, partitionKey };
      sss.resetState(Services.io.newURI(`https://${name}`), attributes, Ci.nsISiteSecurityService.ExactDomain);
    }
  }
}

this.okapiEngine = class extends ExtensionAPI {
  // An exception without the guard would reach every Profile: the engine forgets it with the guard.
  onShutdown() {
    if (wipes.size) Services.obs.removeObserver(dropLateAnswers, "http-on-examine-response");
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
          await withoutLateAnswers(contextId, null, async () => {
            const pattern = { geckoViewSessionContextId: contextId };
            // The engine's wipe unregisters the context's service workers, and a worker still
            // running, kept alive by a task it waits for, goes on and writes back, as its site's
            // answers set cookies again. So each of them stops first.
            stopServiceWorkers(contextId);
            await workersEnded(contextId, null);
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
          });
          await dropPrivateCache(contextId);
          await forgetHttpsOnlySites(contextId);
        },
        // Whether the extension page at url may be put into the page at source as a frame its
        // extension's script asked for: only what its web_accessible_resources let that page
        // load, as for the page's own frame, or any page of the extension into one of its own
        // (SPEC, "Extensions"). The engine itself lets an extension's script frame any of its pages.
        async webAccessible(url, source) {
          const uri = Services.io.newURI(url);
          const policy = uri.schemeIs("moz-extension") && WebExtensionPolicy.getByHostname(uri.host);
          if (!policy) return false;
          return policy.sourceMayAccessPath(Services.io.newURI(source), uri.filePath);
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
        // The sites, as their registrable domains, that keep cookies or storage (local storage,
        // IndexedDB, caches, service workers) in one session context, for its Site settings.
        async sitesWithData(contextId, privateMode) {
          const privateBrowsingId = privateMode ? 1 : 0;
          const sites = new Set();
          const add = host => {
            const bare = host.replace(/^\./, "");
            if (!bare) return;
            try {
              sites.add(Services.eTLD.getSchemelessSiteFromHost(bare));
            } catch (e) {
              sites.add(bare);
            }
          };
          const pattern = { geckoViewSessionContextId: contextId, privateBrowsingId };
          for (const cookie of Services.cookies.getCookiesWithOriginAttributes(JSON.stringify(pattern))) add(cookie.host);
          const usage = await new Promise((resolve, reject) => {
            const request = Services.qms.getUsage(done => (done.resultCode === Cr.NS_OK ? resolve(done.result) : reject(new Error("quota"))));
            if (!request) reject(new Error("quota"));
          });
          for (const each of usage) {
            if (!each.usage && !each.persisted) continue;
            let principal;
            try {
              principal = Services.scriptSecurityManager.createContentPrincipalFromOrigin(each.origin);
            } catch (e) {
              continue;
            }
            const attributes = principal.originAttributes;
            if (attributes.geckoViewSessionContextId !== contextId || attributes.privateBrowsingId !== privateBrowsingId) continue;
            if (principal.schemeIs("http") || principal.schemeIs("https")) add(principal.host);
          }
          return [...sites].sort();
        },
        async cookieCount(contextId, privateMode) {
          const pattern = { geckoViewSessionContextId: contextId, privateBrowsingId: privateMode ? 1 : 0 };
          return Services.cookies.getCookiesWithOriginAttributes(JSON.stringify(pattern)).length;
        },
        // The cookies and storage (local storage, IndexedDB, caches, service workers) of the
        // site of host, its subdomains included, in one session context only, as Firefox's
        // "Clear cookies and site data" clears them (SPEC, "Connection security"). The cleaners
        // that ignore the context, such as the network cache's and HSTS's, are left out, so
        // other Profiles keep everything of theirs; the store's HSTS entries go one by one.
        async clearSiteData(host, contextId, privateMode) {
          const site = Services.eTLD.getSchemelessSiteFromHost(host);
          const pattern = { geckoViewSessionContextId: contextId, privateBrowsingId: privateMode ? 1 : 0 };
          const service = Cc["@mozilla.org/clear-data-service;1"].getService(Ci.nsIClearDataService);
          await withoutLateAnswers(contextId, site, async () => {
            // A service worker still running would write back, as in clearContext.
            stopServiceWorkers(contextId, site);
            await workersEnded(contextId, site);
            await new Promise((resolve, reject) => {
              service.deleteDataFromSite(
                site,
                pattern,
                true,
                Ci.nsIClearDataService.CLEAR_COOKIES | Ci.nsIClearDataService.CLEAR_DOM_QUOTA,
                { onDataDeleted: failed => (failed ? reject(new Error(`failed ${failed}`)) : resolve()) },
              );
            });
          });
          if (privateMode) forgetPrivateHttpsOnlySite(contextId, host, site);
          else await forgetHttpsOnlySites(contextId, site);
        },
      },
    };
  }
};
