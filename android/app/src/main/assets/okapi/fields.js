"use strict";
// Tells the app of the address, name, phone, card and one-time code fields of the form the
// person is in, so that Android Autofill can fill them (SPEC, "Filling forms"). The engine hands
// Android a form only when it has a password field, so it never shows these. Only fields whose
// autocomplete attribute names what they hold, that the person can see, of the top frame. The
// app hears what each field is for and where it is, never what is typed in it. Filling sets the
// value the person picked in their password manager, as typing would.
var okapiFields = (() => {
  // The autocomplete words Android has a hint for (engine/PageFields.kt).
  const TOKENS = new Set([
    "name", "honorific-prefix", "given-name", "additional-name", "family-name", "honorific-suffix",
    "street-address", "address-line1", "address-line2", "address-line3",
    "address-level1", "address-level2", "address-level3", "country", "country-name", "postal-code",
    "tel", "tel-country-code", "tel-national", "email",
    "cc-name", "cc-number", "cc-exp", "cc-exp-month", "cc-exp-year", "cc-csc", "one-time-code",
  ]);
  // Words before the field's own: which address, and which phone.
  const QUALIFIERS = new Set(["shipping", "billing", "home", "work", "mobile", "fax", "pager"]);
  const MAX_FIELDS = 40;
  const MAX_OPTIONS = 300;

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

  function token(element) {
    const words = (element.getAttribute("autocomplete") || "").toLowerCase().trim().split(/\s+/);
    const own = words.filter((word) => word && !word.startsWith("section-") && !QUALIFIERS.has(word));
    return own.length === 1 && TOKENS.has(own[0]) ? own[0] : null;
  }

  function fillable(element) {
    if (!element || element.disabled || element.readOnly) return false;
    const input = element.localName === "input" && !["hidden", "password", "checkbox", "radio", "file", "submit", "button", "image", "reset", "range", "color"].includes(element.type);
    return (input || element.localName === "select" || element.localName === "textarea") && token(element) !== null;
  }

  // A field the person can't see is never described, so no page can have a hidden one filled:
  // not one without size, nor one made invisible, nor one moved off the page's left or top, nor
  // one cut away by a clip path or lying outside a box that hides what overflows it, the page's
  // own included, so that no scrolling brings it into view.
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

  // Where the field is in the page's view, in device pixels.
  function bounds(element) {
    const box = element.getBoundingClientRect();
    const view = window.visualViewport;
    const scale = (view ? view.scale : 1) * window.devicePixelRatio;
    const left = view ? view.offsetLeft : 0;
    const top = view ? view.offsetTop : 0;
    return [box.left - left, box.top - top, box.right - left, box.bottom - top].map((side) => Math.round(side * scale));
  }

  function describe(element) {
    const field = { token: token(element), kind: element.localName === "input" ? element.type : element.localName, bounds: bounds(element) };
    if (element.localName === "select") field.options = [...element.options].slice(0, MAX_OPTIONS).map((option) => option.text.slice(0, 200));
    return field;
  }

  // A sign-in field that offers the person's passkeys names "webauthn" among its autocomplete
  // words. Okapi has no passkeys, so the app says why that sign-in won't come and what works.
  function reportPasskey(element) {
    if (passkeyTold || !element || element.localName !== "input") return;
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
    const fields = [...(form || document).querySelectorAll("input, select, textarea")]
      .filter((element) => (form || !element.form) && fillable(element) && visible(element))
      .slice(0, MAX_FIELDS);
    return fields.includes(focused) ? fields : [];
  }

  function report() {
    const focused = focusedElement();
    reportPasskey(focused);
    const fields = fieldsAround(focused);
    if (!fields.length) {
      if (shown.length) post({ type: "fields", fields: [], focused: -1 });
      shown = [];
      shownFocus = -1;
      return;
    }
    // The same fields told again would be new ones to Android, and its fill for them would be lost.
    const focus = fields.indexOf(focused);
    if (focus === shownFocus && fields.length === shown.length && fields.every((field, i) => field === shown[i])) return;
    shown = fields;
    shownFocus = focus;
    filling = fields;
    fillingSet++;
    post({ type: "fields", fields: fields.map(describe), focused: focus, set: fillingSet });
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

  // [values]: index of the field to its value, as the person picked it, for the fields told as [set].
  function fill(values, set) {
    if (set !== fillingSet) return;
    for (const [index, value] of Object.entries(values || {})) {
      const element = filling[Number(index)];
      if (element && element.isConnected && typeof value === "string" && fillable(element) && visible(element)) setValue(element, value);
    }
  }

  document.addEventListener("focusin", report, true);
  // Once the focus has moved on, where it went is known.
  document.addEventListener("focusout", () => setTimeout(report, 0), true);

  return { fill, setPost: (send) => { post = send; } };
})();
