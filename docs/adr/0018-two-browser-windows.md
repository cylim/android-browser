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
- Each window shows one Profile. When a window shows a Profile the other window doesn't, the other window unloads that Profile's live Tabs. Both windows may show one Profile: see the amendment below.
- The shared services hold what both windows must agree on: `BrowserWindows`, the locks, the live-Tab limit, the Tab previews, and the private stores. The Active Profile in the database is the Profile of the window used last. An Incoming Link goes to the window that shows its Profile, or else to the window used last.
- The locks close once neither window is on screen. Moving between the two windows keeps them open.
- The extension gate counts the live Tabs of both windows. A window that isn't on screen may unload its shown Tab, so a limited extension can start in the other window.
- "Clear when Okapi closes" and the end of Private Tabs wait for the last window to close.
- The window's state that Android saves holds the Profile id and, while an Undo is offered, the row numbers of what it would bring back, but no address, title or page (amended 2026-12-29).
- The second window is offered only where the live-Tab limit is 3 or more, so each window keeps its shown Tab live and one more.

## Considered options

- **One window with two Profiles in panes.** It needs a layout of its own for each width, and the locks and the gate would still need two shown Tabs. Android's split screen already gives the panes, the divider and the resizing.
- **Any number of windows.** Each window keeps one Tab live at least, and the memory limit is 2 to 5 live Tabs. Two windows fit the limit and the case people have.
- **The same Profile in both windows.** At first the database kept one selected Tab for each Profile, and a Tab can't be live in two windows, so two windows of one Profile would have fought over both. The amendment below gives each Tab a window.

## Consequences

- `BrowserState` stays one window's state, and the shared services hold the rest. `TwoWindowsTest` checks the claim, the limit, the locks, the media notification, the private stores, cookie clearing and Profile deletion with two windows on one set of services. `SecondWindowTest` checks the real windows.
- A window that isn't on screen can lose its shown page while an extension limited to the other window's Profile runs. It loads again when the person comes back.
- A notification opens the window that shows its Profile, or the first window.
- No Tab moves between windows by dragging. A Tab's menu offers "Move to the other window", which is a Move to the other window's Profile ([ADR 0003](0003-move-carries-only-the-address.md)), so the page loads again under that Profile's Accounts. No window holds only Private Tabs.

## Amendment: two windows of one Profile

Status: accepted and built. Chrome on a tablet opens several windows of one Profile, and a person with only one Profile couldn't open a second window in Okapi at all. This section says who owns what, as the code has it.

### Who owns what

- **A Tab belongs to one window.** The `tabs` table has a `windowSlot` column, 0 for the first window (`MainActivity`) and 1 for the second (`SecondWindowActivity`): `WindowSlot` in code. There are two window classes and at most two windows, so the class names the window, and Android's saved state still holds only the Profile id.
- **Every Tab list is asked for with a `TabList`:** the Profile, the window, and whether the other window shows the Profile too. A window that is the only one showing a Profile lists all its Tabs, whatever their column says, so switching Profiles in one window works as before. While both windows show it, each lists only the Tabs of its own column. `TabRepository.tabs` takes nothing else, and its opens, reopens, Moves and Undo take the list they write into, so a call that forgets the window doesn't compile. What belongs to the whole Profile reads `tabsOfProfile`.
- **Each window has its own selected Tab:** the one with the highest `lastUsed` among its own Tabs, or among all of the Profile's while none is its own yet. Selecting a Tab writes its `lastUsed` and its column, so the Tab belongs to the window that selected it, and each Tab has one writer.
- **A window that joins the other one's Profile takes no Tab** (`WindowChange.joins`). In one step, every Tab of the Profile becomes the other window's, whose selected Tab stays selected, and the new window gets an empty Tab of its own, as Chrome's new window does. A window Android rebuilt keeps its own Tabs instead.
- **A window that leaves the Profile, or closes, gives its Tabs to the other** (`WindowChange.handsOver`), in one step, and the other window's selected Tab stays selected. Nothing closes. A closing window's write runs in the services' scope, which outlives it.
- **Private Tabs** follow the same rules in memory: each has a window, each window selects its own, and the Profile's session and store are shared. A closing window's Private Tabs go on in the other window, and they end with the last window of the Profile, as "Clear when Okapi closes" does.
- **No page is live in two views.** Before a Tab goes live in one window, the other unloads it, keeping its pages in memory (`BrowserWindows.goingLive`), and a window unloads the live Tabs it no longer lists. "Move to the other window" for a Tab of a shared Profile sets its column and selects it there, so the page comes back there with its Back pages, since its Profile and Accounts stay the same.

### What the code says for each case

- **A link from another app, a launcher shortcut, the search widget, a sent Tab:** the window that receives it opens it in its own list while it shows the Profile; otherwise the window used last of those that show it, as `BrowserWindows.listFor` says. Its Move offer shows in that window.
- **A notification:** the window used last of those that show its Profile. When the Tab it shows is the other window's, that window shows it and comes to the front (`BrowserWindows.lister`).
- **A Move to another Profile, and its Undo:** the new Tab goes into the list of the window that shows the target Profile, or the window used last. Undo reopens the originals in the window that moved them.
- **Undo of a close, Close all Tabs and Recently closed:** they reopen in the window that asked. Recently closed belongs to the Profile, so both windows list it.
- **Folders and Pinned Tabs** belong to the Profile. A Tab keeps its Folder in either window. A Pinned Tab whose open Tab the other window has shows there, and that window comes to the front.
- **Inactive Tabs** gather in each window's own list. "Close Tabs after 30 days" counts all of the Profile's Tabs and never closes the Tab either window shows.
- **Sync and backups** leave the column out: it is the device's layout. A Tab a backup restores belongs to the first window.
- **Locks, the extension gate, the live-Tab limit and the Tab previews** belong to the Profile and the services, not to a window, so they needed nothing new.
- **After Android ends the app**, each window comes back with its Profile from its saved state, and its Tabs from the column.

### How it is proven

1. Database 30 adds the column with an auto-migration that puts every Tab in the first window, and `MigrationTest#version30PutsEveryTabInTheFirstWindow` checks it.
2. `WindowTabListsTest` walks 12 random orders of 60 steps over the repository (open, close, select, move, switch Profiles, close a window, Close all with Undo, the app ending) and checks after each that every Tab of a Profile on screen is in exactly one window's list, each list has one selected Tab, and the other window's selected Tab holds. `OneProfileTwoWindowsTest` checks two `BrowserState`s of one Profile on one set of services: separate selections, Close all Tabs and its Undo in their own window, a closed window's Tabs in the other, a moved Tab live only where it went, with its Back page. Without `goingLive`, the move test fails with "still live in the first window".
3. `NoSecondWindow.OneProfile` is gone. `SecondWindowTest` opens the Profile on screen in the second window and checks that both windows come back with their own Tabs after Android rebuilds them, and that Ctrl+N with one Profile opens it there.
