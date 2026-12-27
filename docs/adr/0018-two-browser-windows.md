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

## Proposed amendment: two windows of one Profile

Status: proposed. Nothing of it is built yet. Chrome on a tablet opens several windows of one Profile, and a person with only one Profile can't open a second window in Okapi at all. This section designs who owns what, so the change can be built and proven in steps. Until it is, the decision above stands: a Profile shows in one window only, and SPEC says so.

### Who owns what

- **A Tab belongs to one window at a time.** The `tabs` table gets a `window` column: 0 for the first window (`MainActivity`) and 1 for the second (`SecondWindowActivity`). There are two window classes and at most two windows, so the class is the window's name, and Android's saved state needs nothing more than today.
- **The column counts only while both windows show the Profile.** A window that is the only one showing a Profile lists all of that Profile's Tabs, whatever their column says, so switching Profiles in one window works as today. While both windows show it, each lists only its own Tabs.
- **Each window has its own selected Tab.** A window's selected Tab is the one with the highest `lastUsed` among the Tabs it lists. Selecting a Tab writes only that Tab's `lastUsed`, so the two windows never write the same row, and each Tab has one writer: the window that lists it.
- **Starting to share takes no Tab from anyone.** When a window starts to show a Profile the other window already shows, one database step sets every Tab of that Profile to the other window, and the new window opens a new empty Tab of its own, as Chrome's new window does. The person in the other window sees no change.
- **Closing a window gives its Tabs to the other.** One database step sets the closing window's Tabs of a shared Profile to the other window. Nothing closes.
- **Private Tabs.** The private store keeps one selected Private Tab for each Profile and window pair, keyed by both, and the Private Tabs belong to the window that opened them, as saved Tabs do. "Clear when Okapi closes" and the end of Private Tabs still wait for the last window of that Profile.
- **Pinned Tabs** are bookmarks shown as Tabs. A Pinned Tab's open Tab belongs to one window like any Tab. Tapping a Pinned Tab whose open Tab the other window lists brings that window to the front, so no page is live in two views.

### What doesn't change

- No live page in two views: a Tab is live only in the window that lists it, and `release(profile)` becomes "unload the Tabs you no longer list". `TwoWindowsTest` keeps its claim checks for two Profiles and gets the same checks for one.
- The live-Tab limit counts the live Tabs of both windows, as `BrowserWindows.keepToLimit` already does across windows.
- The locks, the extension gate and the Tab previews belong to the Profile and the services, not to a window, so they need nothing new.
- After Android ends the app, each window comes back with its Profile from its saved state, and its Tabs from the `window` column.
- "Move to the other window" for a Tab of a shared Profile changes its `window` column and keeps its live page and its Back history, since the Profile and its Accounts stay the same.

### Steps, each proven before the next

1. The `window` column, with an auto-migration that sets 0, an exported schema and `MigrationTest`. A backup and Sync leave it out: it is the device's own layout.
2. `TabRepository` takes a window filter for listing, selecting, opening and closing. `BrowserStateTest` with two windows of one Profile on one set of services: separate selections, no Tab in both lists, closing a window hands its Tabs over, Undo and Close all Tabs stay in their own window.
3. `NoSecondWindow.OneProfile` goes, and the Profile sheet offers "Open in new window" for the Profile on screen. `SecondWindowTest` opens two windows of one Profile on the tablet and restores both after the process ends.

### Why it isn't built in round seven

`TabRepository` has 26 calls keyed only by Profile, and `BrowserState` calls them in 39 places, from Undo and Close all Tabs to Folders, Inactive Tabs and Pinned Tabs. The private store has one selection for each Profile. Each needs the window, and a mistake shows a Tab in two windows or none. A broken Tab list costs a person far more than the missing window, so this round records the design and leaves the gap open, and SPEC keeps its limit.
