"use strict";
// Tells the app of the address, name, phone, card and one-time code fields of the form the
// person is in, so that Android Autofill can fill them (SPEC, "Filling forms"). The engine hands
// Android a form only when it has a password field, so it never shows these. Only fields the
// person can see, whose autocomplete attribute names what they hold or, without one, whose id,
// name, placeholder or label do by Firefox's own rules (heuristics/rules.js). The app hears what
// each field is for and where it is, never what is typed in it. Filling sets the value the person
// picked in their password manager, as typing would.
//
// It runs in every frame. The top frame alone talks to the app (page.js). A frame in it, such as
// a payment provider's card form, tells the top frame of its fields through the background, only
// while the person is in one of them, and the top frame tells the app with the frame's own
// origin, which the background read from the engine. A fill reaches that frame only while it
// still shows that origin.
var okapiFields = (() => {
  // The autocomplete words Android has a hint for (engine/PageFields.kt).
  const TOKENS = new Set([
    "name", "honorific-prefix", "given-name", "additional-name", "family-name", "honorific-suffix",
    "street-address", "address-line1", "address-line2", "address-line3",
    "address-level1", "address-level2", "address-level3", "country", "country-name", "postal-code",
    "tel", "tel-country-code", "tel-national", "email",
    "cc-name", "cc-number", "cc-exp", "cc-exp-month", "cc-exp-year", "cc-csc", "one-time-code",
  ]);
  // Autocomplete words that say what a field holds, which no rule may guess over.
  const OWN_WORDS = new Set([...TOKENS, "username", "current-password", "new-password", "webauthn", "organization",
    "organization-title", "nickname", "sex", "bday", "bday-day", "bday-month", "bday-year", "url", "photo", "impp",
    "language", "transaction-amount", "transaction-currency", "cc-type", "cc-given-name", "cc-additional-name",
    "cc-family-name", "tel-area-code", "tel-local", "tel-extension"]);
  // Words before the field's own: which address, and which phone.
  const QUALIFIERS = new Set(["shipping", "billing", "home", "work", "mobile", "fax", "pager"]);
  // A form whose fields Okapi named only by guessing is described when it has a card number, or
  // at least this many fields of an address, a name or a way to reach the person, as Firefox
  // asks before it offers to fill one: so a search or newsletter field alone is never guessed.
  const MIN_GUESSED_FORM = 3;
  const MAX_FIELDS = 40;
  const MAX_OPTIONS = 300;
  const inFrame = window !== window.top;

  let post = () => {};
  // Whether the app heard that this page offers a passkey sign-in (SPEC, "Passkeys").
  let passkeyTold = false;
  // The fields the app heard of last, by the index it knows them by.
  let shown = [];
  // Which of [shown] had the focus when the app heard of them.
  let shownFocus = -1;
  // The last fields the app heard of, kept after the focus leaves them: picking what to fill
  // can take the focus away before the fill arrives. [filling] numbers them, and a fill names
  // the fields it is for.
  let filling = [];
  let fillingSet = 0;
  // In the top frame: the frame whose fields the app heard of last, while they are the ones it
  // knows, as { frameId, set, origin }, with [fillingSet] the number the app knows them by.
  let frameShown = null;

  function words(element) {
    return (element.getAttribute("autocomplete") || "").toLowerCase().trim().split(/\s+/)
      .filter((word) => word && !word.startsWith("section-") && !QUALIFIERS.has(word));
  }

  function token(element) {
    const own = words(element);
    return own.length === 1 && TOKENS.has(own[0]) ? own[0] : null;
  }

  // --- Fields without an autocomplete word -----------------------------------------------------
  const rules = typeof okapiFieldRules === "undefined" ? null : okapiFieldRules;
  const compiled = new Map();
  function rule(set, name) {
    const source = rules && rules[set][name];
    if (!source) return null;
    const key = set + " " + name;
    if (!compiled.has(key)) compiled.set(key, new RegExp(source, "gu"));
    return compiled.get(key);
  }
  // Firefox's test (FormAutofillHeuristics.testRegex): a match counts unless all it matched is
  // its "neg" group, which stands for a lookbehind it can't write.
  function matches(regexp, text) {
    if (!regexp || !text) return false;
    for (const match of text.toLowerCase().normalize("NFKC").matchAll(regexp)) {
      if (match.some((part, i) => i > 0 && part && part !== (match.groups && match.groups.neg))) return true;
    }
    return false;
  }
  function labelsOf(element) {
    const labels = [...(element.labels || [])].map((label) => label.textContent.trim().slice(0, 200));
    const aria = element.getAttribute("aria-label");
    if (aria) labels.push(aria.slice(0, 200));
    return labels;
  }
  // What Firefox's rules take [element] for, among the words Android has a hint for, or null.
  const lookup = rules ? new RegExp(rules.lookup, "iu") : null;
  function guess(element) {
    if (!rules || words(element).some((word) => OWN_WORDS.has(word))) return null;
    if (element.localName === "input" && element.type === "email") return "email";
    const own = [element.id, element.name, element.getAttribute("placeholder")].map((text) => (text || "").trim());
    const labels = labelsOf(element);
    if (own.some((text) => text && lookup.test(text))) return null;
    for (const [set, texts] of [["rules", [...own, ...labels]], ["labelRules", labels]]) {
      const found = rules.order.find((name) => texts.some((text) => matches(rule(set, name), text)));
      if (found) return TOKENS.has(found) ? found : null;
    }
    if (element.localName === "input" && element.type === "tel") return "tel";
    return null;
  }

  function kindOf(element) {
    return token(element) || guess(element);
  }

  function fillable(element) {
    if (!element || element.disabled || element.readOnly) return false;
    const input = element.localName === "input" && !["hidden", "password", "checkbox", "radio", "file", "submit", "button", "image", "reset", "range", "color", "search"].includes(element.type);
    return (input || element.localName === "select" || element.localName === "textarea") && kindOf(element) !== null;
  }

  // A field the person can't see is never described, so no page can have a hidden one filled:
  // not one without size, nor one made invisible, nor one moved off the page's left or top, nor
  // one cut away by a clip path or lying outside a box that hides what overflows it, the page's
  // own included, so that no scrolling brings it into view. A frame is checked the same way by
  // the page around it.
  function visible(element) {
    const box = element.getBoundingClientRect();
    if (!(box.width >= 8 && box.height >= 8 && box.right + window.scrollX > 0 && box.bottom + window.scrollY > 0
      && element.checkVisibility({ opacityProperty: true, visibilityProperty: true }))) return false;
    for (let at = element; at; at = at.parentElement) {
      const style = getComputedStyle(at);
      if (style.clipPath !== "none") return false;
      if (at === element) continue;
      const hidesX = style.overflowX === "hidden" || style.overflowX === "clip";
      const hidesY = style.overflowY === "hidden" || style.overflowY === "clip";
      if (!hidesX && !hidesY) continue;
      const shown = at.getBoundingClientRect();
      if (hidesX && (box.right <= shown.left || box.left >= shown.right)) return false;
      if (hidesY && (box.bottom <= shown.top || box.top >= shown.bottom)) return false;
    }
    return true;
  }

  function focusedElement() {
    let element = document.activeElement;
    while (element && element.shadowRoot && element.shadowRoot.activeElement) element = element.shadowRoot.activeElement;
    return element;
  }

  // Where a box of the top frame's page is in its view, in device pixels.
  function bounds(box) {
    const view = window.visualViewport;
    const scale = (view ? view.scale : 1) * window.devicePixelRatio;
    const left = view ? view.offsetLeft : 0;
    const top = view ? view.offsetTop : 0;
    return [box.left - left, box.top - top, box.right - left, box.bottom - top].map((side) => Math.round(side * scale));
  }

  // What a field holds, and its box in its own frame's page, in CSS pixels.
  function describe(element) {
    const box = element.getBoundingClientRect();
    const field = { token: kindOf(element), kind: element.localName === "input" ? element.type : element.localName };
    field.box = [box.left, box.top, box.right, box.bottom];
    if (element.localName === "select") field.options = [...element.options].slice(0, MAX_OPTIONS).map((option) => option.text.slice(0, 200));
    return field;
  }

  // A field [describe] told, at its place in the top frame's view, its frame's page starting at
  // [left] and [top] of the top frame's page.
  function placed(field, left, top) {
    const [l, t, r, b] = field.box;
    const out = { token: field.token, kind: field.kind, bounds: bounds({ left: l + left, top: t + top, right: r + left, bottom: b + top }) };
    if (field.options) out.options = field.options;
    return out;
  }

  // A sign-in field that offers the person's passkeys names "webauthn" among its autocomplete
  // words. Okapi has no passkeys, so the app says why that sign-in won't come and what works.
  // Only the top frame tells it, so no frame can make the bar name the site.
  function reportPasskey(element) {
    if (inFrame || passkeyTold || !element || element.localName !== "input") return;
    if (!(element.getAttribute("autocomplete") || "").toLowerCase().split(/\s+/).includes("webauthn")) return;
    passkeyTold = true;
    post({ type: "passkey" });
  }

  // The fillable fields of the form [focused] is in, or none.
  function fieldsAround(focused) {
    if (!fillable(focused) || !visible(focused)) return [];
    const form = focused.form;
    // The engine describes a form with a password field itself, a sign-in or a new account.
    if ((form || document).querySelector("input[type=password]")) return [];
    let fields = [...(form || document).querySelectorAll("input, select, textarea")]
      .filter((element) => (form || !element.form) && fillable(element) && visible(element));
    // Guessed fields count only in a form that is clearly an address or a card.
    const kinds = fields.map(kindOf);
    const card = kinds.includes("cc-number");
    const reach = new Set(kinds.filter((kind) => !kind.startsWith("cc-") && kind !== "one-time-code"));
    if (!card && reach.size < MIN_GUESSED_FORM) fields = fields.filter((element) => token(element) !== null);
    fields = fields.slice(0, MAX_FIELDS);
    return fields.includes(focused) ? fields : [];
  }

  function report() {
    const focused = focusedElement();
    reportPasskey(focused);
    // The person is in a frame: the frame tells of its own fields.
    if (!inFrame && focused && (focused.localName === "iframe" || focused.localName === "frame")) {
      if (shown.length) post({ type: "fields", fields: [], focused: -1 });
      shown = [];
      shownFocus = -1;
      return;
    }
    const fields = fieldsAround(focused);
    if (!fields.length) {
      if (shown.length || frameShown) send({ fields: [], focused: -1 });
      shown = [];
      shownFocus = -1;
      frameShown = null;
      return;
    }
    // The same fields told again would be new ones to Android, and its fill for them would be lost.
    const focus = fields.indexOf(focused);
    if (focus === shownFocus && fields.length === shown.length && fields.every((field, i) => field === shown[i])) return;
    shown = fields;
    shownFocus = focus;
    filling = fields;
    frameShown = null;
    fillingSet = inFrame ? crypto.getRandomValues(new Uint32Array(1))[0] : fillingSet + 1;
    send({ fields: fields.map(describe), focused: focus, set: fillingSet });
  }

  function send(message) {
    if (inFrame) {
      browser.runtime.sendMessage(Object.assign({ type: "frameFields" }, message)).catch(() => {});
    } else {
      post({ type: "fields", fields: (message.fields || []).map((field) => placed(field, 0, 0)), focused: message.focused, set: message.set });
    }
  }

  // In the top frame: [message] tells of the fields of the frame [message.frameId], whose
  // origin the background read from the engine. Only a frame of this page that has the focus
  // and that the person can see; its fields are placed where the frame shows them.
  function frameReport(message) {
    if (inFrame || !message || !Array.isArray(message.fields) || typeof message.origin !== "string") return;
    if (!message.fields.length) {
      if (frameShown && frameShown.frameId === message.frameId) {
        frameShown = null;
        post({ type: "fields", fields: [], focused: -1 });
      }
      return;
    }
    // The frame element of this page that shows that frame. The page hears of the focus in the
    // frame a moment after the frame does, so it isn't asked.
    const frame = [...document.querySelectorAll("iframe, frame")].find((element) => {
      try {
        return browser.runtime.getFrameId(element) === message.frameId;
      } catch (e) {
        return false;
      }
    });
    if (!frame || !visible(frame) || message.fields.length > MAX_FIELDS) return;
    const box = frame.getBoundingClientRect();
    const style = getComputedStyle(frame);
    const left = box.left + frame.clientLeft + parseFloat(style.paddingLeft || "0");
    const top = box.top + frame.clientTop + parseFloat(style.paddingTop || "0");
    const fields = message.fields.filter((field) => field && Array.isArray(field.box) && field.box.length === 4 && field.box.every(Number.isFinite));
    if (fields.length !== message.fields.length) return;
    shown = [];
    shownFocus = -1;
    filling = [];
    fillingSet++;
    frameShown = { frameId: message.frameId, set: message.set, origin: message.origin };
    post({ type: "fields", fields: fields.map((field) => placed(field, left, top)), focused: message.focused, set: fillingSet, origin: message.origin });
  }

  function setValue(element, value) {
    if (element.localName === "select") {
      const wanted = value.trim().toLowerCase();
      const index = [...element.options].findIndex((option) => option.value.toLowerCase() === wanted || option.text.trim().toLowerCase() === wanted);
      if (index < 0 || index === element.selectedIndex) return;
      element.selectedIndex = index;
    } else {
      element.value = value;
    }
    element.dispatchEvent(new Event("input", { bubbles: true }));
    element.dispatchEvent(new Event("change", { bubbles: true }));
  }

  // [values]: index of the field to its value, as the person picked it, for the fields told as
  // [set]. In a frame, only while it shows [origin], the one the app was told.
  function fill(values, set, origin) {
    if (set !== fillingSet) return;
    if (!inFrame && frameShown) {
      browser.runtime.sendMessage({ type: "fillFrame", frameId: frameShown.frameId, values, set: frameShown.set, origin: frameShown.origin }).catch(() => {});
      return;
    }
    if (inFrame && origin !== location.origin) return;
    for (const [index, value] of Object.entries(values || {})) {
      const element = filling[Number(index)];
      if (element && element.isConnected && typeof value === "string" && fillable(element) && visible(element)) setValue(element, value);
    }
  }

  document.addEventListener("focusin", report, true);
  // Once the focus has moved on, where it went is known.
  document.addEventListener("focusout", () => setTimeout(report, 0), true);

  // Only the extension's own background sends these, never a page.
  browser.runtime.onMessage.addListener((message) => {
    if (!message) return;
    if (!inFrame && message.type === "frameFields") frameReport(message);
    if (inFrame && message.type === "fill") fill(message.values, message.set, message.origin);
  });

  return { fill: (values, set) => fill(values, set), setPost: (send) => { post = send; } };
})();
