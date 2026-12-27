---
status: accepted
---

# Two browser windows, each showing a different Profile

Okapi had one browser window. The case people have on a tablet, or a phone in split screen, is two Profiles side by side: a work account beside a personal one on the same site. Okapi now has a second browser window, and each window shows a Profile the other doesn't.

## What GeckoView 162 allows

Read from the GeckoView 162 AAR with `javap` (`org.mozilla.geckoview.WebExtensionController`):

- An extension is turned on or off for the whole engine, with `enable` and `disable`. No call keeps an extension to some sessions, contexts or windows.
- So an extension limited to some Profiles ([ADR 0009](0009-people-install-extensions.md)) can run only while no page of a Profile it doesn't work in is live. With two windows, that has to hold for both at once.

## Why no other browser shows the way

- Firefox for Android has one browser window and no Profiles. Firefox on desktop runs each Profile as its own process with its own engine, which Android's GeckoView can't do: one app process holds one GeckoRuntime.
- Brave for Android has no Profiles. Chrome on a tablet has several windows, all of one Profile.

## Decision

- Two windows at most. The second is `SecondWindowActivity`, a subclass of `MainActivity` with its own task affinity. It is not exported, and Okapi starts it with `FLAG_ACTIVITY_LAUNCH_ADJACENT`, so Android puts it beside the first in split screen, on a wide window, and on a phone in full screen from Android 17. On a phone in full screen with Android 12, Android opens it over the first instead, so Okapi offers it there only once the phone is in split screen.
- Each window shows one Profile, and a Profile shows in one window only. When a window shows a Profile, the other window unloads that Profile's live Tabs.
- The shared services hold what both windows must agree on: `BrowserWindows`, the locks, the live-Tab limit, the Tab previews, and the private stores. The Active Profile in the database is the Profile of the window used last. An Incoming Link goes to the window that shows its Profile, or else to the window used last.
- The locks close once neither window is on screen. Moving between the two windows keeps them open.
- The extension gate counts the live Tabs of both windows. A window that isn't on screen may unload its shown Tab, so a limited extension can start in the other window.
- "Clear when Okapi closes" and the end of Private Tabs wait for the last window to close.
- The window's state that Android saves holds only the Profile id.
- The second window is offered only where the live-Tab limit is 3 or more, so each window keeps its shown Tab live and one more.

## Considered options

- **One window with two Profiles in panes.** It needs a layout of its own for each width, and the locks and the gate would still need two shown Tabs. Android's split screen already gives the panes, the divider and the resizing.
- **Any number of windows.** Each window keeps one Tab live at least, and the memory limit is 2 to 5 live Tabs. Two windows fit the limit and the case people have.
- **The same Profile in both windows.** The database keeps one selected Tab for each Profile, and a Tab can't be live in two windows. Two windows of one Profile would fight over both.

## Consequences

- `BrowserState` stays one window's state, and the shared services hold the rest. `TwoWindowsTest` checks the claim, the limit, the locks, the media notification, the private stores, cookie clearing and Profile deletion with two windows on one set of services. `SecondWindowTest` checks the real windows.
- A window that isn't on screen can lose its shown page while an extension limited to the other window's Profile runs. It loads again when the person comes back.
- A notification opens the window that shows its Profile, or the first window.
- No Tab moves between windows by dragging. A Tab's menu offers "Move to the other window", which is a Move to the other window's Profile ([ADR 0003](0003-move-carries-only-the-address.md)), so the page loads again under that Profile's Accounts. No window holds only Private Tabs.
