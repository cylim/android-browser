# Okapi

Okapi, a browser by JRNY, is an Android web browser that keeps several separate browsing identities on one device, so a person can be signed in to different accounts on the same site at the same time.

## Language

### Profiles and accounts

**Profile**:
An isolated browsing identity with its own web data, Tabs, history, bookmarks and downloads. Nothing in one Profile is visible from another.
_Avoid_: Space, container, persona, user

**Account**:
A person's sign-in on a website. An Account lives inside exactly one Profile, and the same site can hold a different Account in each Profile.
_Avoid_: Profile, login, user

**Active Profile**:
The Profile of the browser window the person used last, or used last before they left the app. Incoming Links open here, unless a Second Window shows their Profile. There is always exactly one.
_Avoid_: Default Profile, current profile, selected profile

### Tabs

**Tab**:
A single open page, owned by exactly one Profile.

**Start Page**:
What a Tab shows while it has no web page: the Profile's Pinned Tabs and recent pages, or, in a Private Tab, what a Private Tab keeps and discards. It belongs to the Tab's Profile and is drawn by the browser, not loaded from the web.
_Avoid_: New Tab Page, home page, speed dial

**Private Tab**:
A Tab whose web data is kept in memory only and that no page can reach once the last Private Tab of its Profile closes, and which never writes to history.
_Avoid_: Incognito tab

**Bookmark**:
An address a person saved in a Profile, with a name, at the top level or in one Folder. A Profile's bookmarks are its Pinned Tabs.
_Avoid_: Favorite, shortcut

**Pinned Tab**:
A bookmark as the Tab list shows it, under "Pinned" above the Profile's other Tabs. It is open while a Tab shows it and closed otherwise. Closing its Tab keeps the bookmark.
_Avoid_: Favorite, pinned site, essential

**Reading list**:
A Profile's list of pages saved to read later, each unread or read. Unlike a bookmark, a page on it isn't a Pinned Tab.
_Avoid_: Read later, saved pages, Pocket

**Folder**:
A named group of a Profile's bookmarks and open Tabs, which the Tab list can show or hide. A Folder can hold Folders, at most 8 deep. Between devices and in files, a Folder is known by its path, the names from the top level down.
_Avoid_: Group, collection

**Move**:
Transferring a Tab to another Profile, carrying only its current address. The page reloads under the target Profile's Accounts, and the original Tab is closed.
_Avoid_: Transfer, send

**Open in Profile**:
Opening a Tab's current address as a new Tab in another Profile while keeping the original.
_Avoid_: Duplicate, copy

**Backup**:
A file the person exports from Okapi with every Profile's bookmarks, reading list, history, open Tabs, Site Rules and Site settings, the app settings and the person's changes to the Link Wrappers, but no web data, so no Account. Importing one either merges it, adding only what is missing, or replaces every Profile on the device with its own.
_Avoid_: Sync, export (as a noun), archive

**Sync**:
Keeping a person's devices the same through a **Sync folder**: each device writes its own encrypted file there and merges the others' into its Profiles. No server of Okapi's takes part.
_Avoid_: Backup, cloud sync, account sync

**Sync folder**:
The folder the person picks for Sync, which a **Carrier app** carries between their devices.
_Avoid_: Sync server, cloud

**Carrier app**:
An app the person already uses that keeps one folder the same on each of their devices, such as Syncthing-Fork or a cloud drive's app. It carries the Sync folder; Okapi reaches no other device itself.
_Avoid_: sync provider, sync service

**Custom Tab**:
A page another app opens over itself, outside the browser window, in the Profile a Site Rule names for it or else the Active Profile. "Open in Okapi" makes it a Tab. An ephemeral one, which the app asks for, keeps its web data apart in memory, as a Private Tab does, until it closes, and no page uses it again after.
_Avoid_: In-app browser, CCT

### Links

**Incoming Link**:
A link that another app hands to Okapi. It opens as a normal Tab in the Active Profile, or in the Profile a Site Rule names, and never as a Private Tab.
_Avoid_: External link, intent

**Handoff**:
Passing a link a page opens to another app, such as a `tel:` link to the phone app. Only the link goes, never the Profile or its cookies.
_Avoid_: Outgoing link, external app

**Home Screen Shortcut**:
A page pinned to the launcher from a Profile. It opens in that Profile, whatever the Active Profile is, and stops working when the Profile is deleted.
_Avoid_: Bookmark

**Web app**:
A Home Screen Shortcut of a site whose manifest asks for a window of its own. It opens in its own task and window, in its Profile, with the app's name and color and no address while it stays on the app's own pages.
_Avoid_: PWA, installed site

**Site Rule**:
A person's rule that sends Incoming Links for matching addresses to a specific Profile instead of the Active Profile. It names a site, optionally with a path, and `*` stands for anything.
_Avoid_: AirControl, Air Traffic Control, routing rule

**Link Wrapper**:
A site whose links carry the address they pass the person on to in one of their query parameters, such as Outlook's Safe Links (`?url=`). A site has one Link Wrapper, which can name several parameters. A Site Rule judges a link through a Link Wrapper by the address it carries. Okapi has a default list; it keeps only the person's changes to it, which "Use default list" undoes.
_Avoid_: Redirector, tracker, unwrapper, link shortener

### Sites

**Site settings**:
What a Profile remembers about each site: the permissions it was given or refused (camera, microphone, location, notifications), whether it may play sound by itself, open pop-ups or run its scripts, whether it gets its desktop version, whether the bar offers to translate its pages, and its zoom. Each Profile has its own.
_Avoid_: Site permissions (for the whole list), content settings

**Push**:
A site's notification that arrives while none of its pages is open, through the UnifiedPush distributor app the person installed and chose. It is off until the person turns it on, and works only in the Profiles they choose, for the sites those Profiles allow notifications.
_Avoid_: Push notifications (for the setting), cloud messaging

**Distributor**:
The UnifiedPush app, such as ntfy, that keeps one connection to a push server and wakes Okapi when a site pushes.
_Avoid_: Push provider, push service (for the app)

**Extension**:
A program from addons.mozilla.org, signed by Mozilla, that the engine runs for every Profile at once, or only while one of the Profiles the person chose for it is shown. It can see and change the pages that its permissions allow, in the Profiles it works in, and in Private Tabs only when the person allows it.
_Avoid_: Add-on (except when naming addons.mozilla.org), plugin

**Content blocker**:
uBlock Origin, the Extension Okapi installs by default, which stops pages from loading what its filter lists name, such as ads and trackers. Its settings and trusted sites apply in every Profile it works in.
_Avoid_: Ad blocker, tracking protection (the engine's own feature, which blocks only fingerprinters and cryptominers)

### Layout

**Sidebar**:
The wide-window layout: a vertical list of the Active Profile's Tabs, with the Profile switcher at its bottom.
_Avoid_: Drawer, tab strip

**Rail**:
The collapsed Sidebar: a narrow column with back, forward, reload, the page menu, the page's connection mark and the Active Profile's avatar, so the page gets almost the full width.
_Avoid_: Mini sidebar, collapsed drawer

**Bottom Bar**:
The narrow-window layout: an address and search field along the bottom edge, with the Active Profile's avatar for switching Profiles.
_Avoid_: Toolbar, omnibox

**Second Window**:
A second browser window beside the first. Each window shows one Profile, and both may show the same one: then each lists only its own Tabs. The locks, the live-Tab limit and the private stores are shared by both.
_Avoid_: New window (a page's window, see "New windows"), instance

**Tab Overview**:
The Bottom Bar's full-screen view of all the Active Profile's Tabs, opened from a button on the bar, as a list or as a grid of page pictures.
_Avoid_: Tab switcher, tab grid
