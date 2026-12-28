"use strict";
// Hides the notices of the common cookie consent tools on the page, in the top frame, while the
// app asks (SPEC, "Cookie notices"). It answers nothing: no button is pressed, no cookie is set,
// and the consent tool is left as it was, so the site has no consent from the person. The
// background puts the rules into the page as a user style sheet (background.js), which goes over
// the page's own and isn't subject to its Content Security Policy.
//
// A consent tool that holds the page still while its notice shows would leave it unscrollable
// once the notice is hidden. So while one of the tools' notices is on the page and the page
// can't scroll, the page is marked with an attribute named anew in each page, which the rules let
// scroll again. A page that reads it learns no browser's name.
var okapiCookieNotices = (() => {
  // Each tool's notice and the layer it puts over the page, by the ids and classes the tool
  // itself gives them. The same in every site that uses the tool.
  const NOTICES = [
    "#onetrust-consent-sdk", "#onetrust-banner-sdk", ".onetrust-pc-dark-filter", // OneTrust
    "#CybotCookiebotDialog", "#CybotCookiebotDialogBodyUnderlay", // Cookiebot
    "#didomi-host", ".didomi-popup-backdrop", // Didomi
    ".qc-cmp2-container", "#qc-cmp2-container", // Quantcast Choice
    "#truste-consent-track", "#consent_blackbar", ".truste_overlay", ".truste_box_overlay", // TrustArc
    "#usercentrics-root", "#usercentrics-cmp-ui", "aside#usercentrics-cmp-ui", // Usercentrics
    "div[id^=\"sp_message_container_\"]", // Sourcepoint
    ".fc-consent-root", // Google's consent tool for publishers
    "#cmpbox", "#cmpbox2", ".cmpboxBG", // consentmanager
    "#iubenda-cs-banner", // iubenda
    "#cmplz-cookiebanner-container", // Complianz
    ".cky-consent-container", ".cky-overlay", // CookieYes
    "#BorlabsCookieBox", // Borlabs Cookie
    ".osano-cm-window", // Osano
    "#cookiescript_injected", "#cookiescript_injected_wrapper", // Cookie Script
    "#axeptio_overlay", // Axeptio
    "#termly-code-snippet-support", // Termly
    "#ccc:has(> #ccc-notify, #ccc-module)", // Civic Cookie Control; "ccc" alone is too common an id
    "#tarteaucitronRoot", // tarteaucitron
    "#cookie-law-info-bar", ".cli-modal-backdrop", // CookieLawInfo
    "#moove_gdpr_cookie_info_bar", // GDPR Cookie Compliance
  ];
  const SELECTOR = NOTICES.join(", ");
  const MARK = "data-" + [...crypto.getRandomValues(new Uint8Array(6))].map((b) => "abcdefghijklmnopqrstuvwxyz"[b % 26]).join("");
  const RULES = SELECTOR + " { display: none !important; }\n"
    + `html[${MARK}], html[${MARK}] > body { overflow: auto !important; overflow-y: auto !important; }\n`;

  let hidden = false;

  function locked(element) {
    if (!element) return false;
    const style = getComputedStyle(element);
    return style.overflowY === "hidden" || style.overflow === "hidden";
  }

  // Lets a page scroll again that a hidden notice held still.
  function unlock() {
    if (!hidden || !document.documentElement || !document.querySelector(SELECTOR)) return;
    if (locked(document.documentElement) || locked(document.body)) document.documentElement.setAttribute(MARK, "");
  }

  function set(hide) {
    hide = !!hide;
    if (hide === hidden) return;
    hidden = hide;
    browser.runtime.sendMessage({ type: hide ? "hideNotices" : "showNotices", css: RULES }).catch(() => {});
    if (!hide && document.documentElement) document.documentElement.removeAttribute(MARK);
    if (hide) unlock();
  }

  // A tool adds its notice, and holds the page, a moment after the page loads.
  document.addEventListener("DOMContentLoaded", unlock);
  window.addEventListener("load", () => {
    unlock();
    setTimeout(unlock, 1500);
    setTimeout(unlock, 4000);
  });

  return { set, SELECTOR };
})();
