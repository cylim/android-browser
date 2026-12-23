# Okapi v1 specification

This document describes what v1 of Okapi, a browser by JRNY, does. Terms in **bold** are defined in [GLOSSARY.md](../GLOSSARY.md). For the reasons behind major decisions, see [docs/adr](adr/).

## Platform

- Android 15 (API 35) and later. `targetSdk` is the latest stable API level.
- Kotlin, Jetpack Compose, Material 3, Room. Gradle uses the Kotlin DSL and a version catalog.
- Pages render in GeckoView, Mozilla's Gecko engine, shipped inside the app, with one session context for each **Profile** ([ADR 0006](adr/0006-geckoview-as-engine.md)). Okapi takes each GeckoView security release within 7 days ([engine-releases.md](engine-releases.md)).
- No Google Play Services, Firebase, analytics or API keys ([ADR 0002](adr/0002-no-proprietary-dependencies-or-telemetry.md)).
- Application ID: `app.jrny.browser`. Display name: Okapi ([ADR 0005](adr/0005-product-name-okapi.md)). Google Play title: "Okapi Browser by JRNY".

## Profiles

- A **Profile** has a name and a look: a color, how strongly that color shows, and an icon or an emoji for its avatar. It owns its own web data (cookies, site storage, cache, site permissions, service workers), **Tabs**, recently closed Tabs, history, bookmarks, downloads, Site settings and Home Screen Shortcuts.
- App settings (search engine, suggestions, Safe Browsing, Only secure connections, Global Privacy Control, Secure DNS, theme, text size, dark pages, pull to refresh) are shared by all Profiles.
- On first launch the app creates one Profile, which becomes the **Active Profile**.
- There is always exactly one **Active Profile**. Switching Profiles changes it.
- Deleting a Profile:
  1. The person confirms. The dialog warns that every **Account** signed in within that Profile will be signed out.
  2. The Profile disappears from the UI and its Tabs close.
  3. If it was the Active Profile, another Profile becomes active. The last remaining Profile cannot be deleted.
  4. Its web data is wiped at once, and again at the next cold start, in case a page still on screen wrote something meanwhile. Settings show "N profiles pending removal" until then.
  5. Its Site settings and recently closed Tabs are deleted at once, and its Home Screen Shortcuts are disabled.

## Tabs

- Every **Tab** belongs to exactly one Profile.
- **Move**: carries only the Tab's current address. The original Tab closes, and the page reloads in the target Profile ([ADR 0003](adr/0003-move-carries-only-the-address.md)). Before the Move, the UI warns that unsaved form input will be lost.
- **Open in Profile**: opens the current address as a new Tab in another Profile and keeps the original.
- At most 5 Tabs are live at once, across all Profiles: the visible Tab and the 4 most recently used. Other Tabs are unloaded and reload when opened, with their Back and Forward pages and scroll position, which are kept in memory only while the app runs. A Tab whose page opened a new window that is still live stays live too, so the window can still reach it (see "New windows").
- Android can end the engine's page process to free memory while the app lives on. A live Tab then loads its page again by itself, with its Back and Forward pages and scrolled to where it was, once it is shown. A page whose process ends again within 30 seconds of that has crashed: the Tab says "This page stopped working." and waits for the person to reload it, so a page that crashes can't do so in a loop. The engine tells a crash apart only by a crash report, which Okapi never makes.
- After Android kills the app, each normal Tab is restored with its address, title and scroll position. Back/forward history is not restored, and page content is never written to disk.
- A Tab without a web page shows the **Start Page**.
- The address field shows the address of the page on screen. An address the person typed, or a Tab coming back, shows at once while it loads. A load the page starts, through a link, a script or a redirect, shows its address only once its page arrives. A load that brings no page, such as a 204 response, a stopped load or a file, leaves the address of the page still on screen. So a page can't put another site's address over its own content.

### Reopen closed Tab

- Each Profile remembers its last 10 closed Tabs, newest first, with only their address and title. Back/forward history is not kept.
- The list is kept on disk, like the Tabs it restores, so it survives Android killing the app.
- Right after a Tab closes, a bar offers "Undo" for a few seconds, which reopens it in its old place in the Tab list and shows it.
- "Recently closed" sits at the top of the history and lists the same Tabs. Choosing one reopens it at the end of the Tab list and takes it off the list.
- Private Tabs and Pinned Tabs never go on the list. A closed Pinned Tab keeps its bookmark, so it can already be opened again.
- Clearing a Profile's history clears the list too, as does Clear browsing data with history or recently closed Tabs checked.

### Start Page

- The Start Page takes the page's place in a Tab that has no web page: a new Tab, a restored Tab without an address, or `about:blank`. The address field stays empty.
- It belongs to the Tab's Profile. It shows the Profile's avatar and name, and its tiles and cards are tinted with the Profile's color, as strongly as the Profile sets.
- "Pinned" shows the Profile's bookmarks as tiles, in the Tab list's order, with each Folder's tiles under its name. Choosing a tile works like choosing that Pinned Tab, except that a bookmark without an open Tab opens in this Tab, which becomes its Pinned Tab, so no empty Tab is left behind. A bookmark with an open Tab shows that Tab, and this one closes.
- "Recent" lists the Profile's latest 6 pages, each page once, newest first. Choosing one loads it in this Tab. "Show all" opens the history.
- With nothing pinned and no history, a short note says how to pin a Tab and what a Profile is, in place of both sections.
- A Private Tab's Start Page shows neither section. It shows the lock and says what a Private Tab keeps and what it discards (see "Private Tabs").
- The Start Page makes no network requests. A tile or row shows a site's icon only if the Profile already keeps it (see "Site icons"), and the first letter otherwise.

### Pinned Tabs

- A Profile's **bookmarks** are its **Pinned Tabs**: the Tab list shows them under "Pinned", above the Profile's other Tabs, in the Sidebar and in the Tab Overview. With nothing pinned there is no "Pinned" section.
- A Pinned Tab is open while a Tab shows it, and closed otherwise. A closed one is dimmed. Choosing it opens a new Tab with the bookmark's address; choosing an open one shows its Tab. A bookmark has at most one open Tab.
- Closing an open Pinned Tab closes its Tab and keeps the bookmark. Unpinning removes the bookmark, and its Tab stays open as an ordinary Tab.
- A Tab is pinned from its row (hold it, then "Pin Tab") or by bookmarking its page from the page menu. Either bookmarks the page, unless the Profile already has it, and makes that Tab the bookmark's Pinned Tab. Only a Tab with a web page can be pinned, and never a Private Tab.
- A Pinned Tab keeps its bookmark's name and address when its page moves on. Its menu then offers the way back to the pinned page.
- Pinned Tabs can be grouped in **Folders**, one level deep. A Folder can be collapsed, renamed and deleted; deleting it keeps its bookmarks, at the top level.
- New bookmarks and Folders go to the end. A bookmark moved into or out of a Folder goes to that list's end.
- A Pinned Tab or a Folder that is held follows the finger. Dragged past the row next to it, the two change places; a Pinned Tab let go on a Folder's row goes into that Folder, and one dragged past its Folder's first or last row leaves it. Let go without having been dragged, the row opens its menu, where "Move up" and "Move down" do the same without dragging.
- The Bookmarks panel lists the same bookmarks, each Folder under its name. Choosing one there opens its Pinned Tab.

### Styling

- While a Profile is active, the browser wears its color: the Sidebar, the Bottom Bar and the Tab Overview are tinted with it, and the browser's accents (the chosen option, switches, buttons, links in dialogs) take it. Switching Profiles glides from one color to the other.
- Each Profile sets its own color (one of 12) and its color strength: soft, medium or strong. Strength changes the tint of the surfaces, never the text on them.
- A Profile's avatar shows one of 8 icons or any one emoji. Choosing an emoji replaces the icon, and choosing an icon gives the emoji up.
- "Compact rows" (Settings, for all Profiles) makes every row of the Tab list one line and 32dp tall, the "Pinned" and "Tabs" labels included: a Tab shows its title without its site, its site's mark is smaller and closer to the title, and the buttons in the rows are as low as the rows, their icons still in one column under the Sidebar's own buttons.
- The app's own theme stays one setting for all Profiles: the device's, light or dark.

### Site icons

- Every row of the Tab list starts with a mark for its site: the site's own icon once the Profile has shown a page of that site, and until then the first letter of the site's name on a color picked by that name.
- Icons are kept on the device, per Profile, in the app's private storage. A Profile never shows an icon another Profile fetched.
- A Private Tab's icons are never kept.
- Clearing a Profile's history removes the icons of every site it has no bookmark or open Tab of. Deleting a Profile removes all of its icons at once.

### Private Tabs

- Each Profile can open **Private Tabs**. All of a Profile's Private Tabs share one temporary web data store, which is separate from the Profile's normal store.
- Private Tabs never write to history, are never restored after the app is killed, and block screenshots and recent-apps previews (`FLAG_SECURE`).
- Their storage is kept in memory, and is discarded once the last Private Tab of the Profile closes. The next Private Tab gets a new, empty store. The one exception is site databases (IndexedDB): the engine writes them to disk encrypted, with a key it holds only in memory, under names that don't say the site. They are deleted once no Private Tab is open in any Profile. If Android ends the app first, the key goes with it, so what is left can't be read.
- Private Tabs are kept in memory only: they survive the app's window being rebuilt, but not the app being closed or killed. Closing the app's window ends them even while Android keeps the app's process around.
- A Private Tab is listed after the Profile's other Tabs, marked with a lock. Its page is named in the list only while a Private Tab is the one showing, which is when the window can't be captured.
- A Private Tab can't be Moved or opened in another Profile. Its downloads are saved to the device but not put on the Profile's list of downloads.
- In a Private Tab, Share, Copy link and Print work. A printed or saved PDF stays off the Profile's list of downloads, like its downloads. Android's print service, whose notification shows on the lock screen too, gets the page as "Okapi page", never its title, so a saved PDF has that name until the person changes it.
- A photo taken for a Private Tab's file field, and a copy of a file chosen for one, are deleted when the last Private Tab of the Profile closes. An image handed to another app by Share image stays until the next start, because the other app may still be reading it. Add to Home screen is hidden: the shortcut would open a normal Tab and leave the private address on the Home screen.
- A Private Tab never remembers a site permission. Each grant lasts until the page leaves its site or the Tab closes.
- A web page an extension opens while a Private Tab is shown, such as uBlock Origin's form to report the page, opens as a Private Tab.
- Links held in a Private Tab open only in Private Tabs, and handing a link to another app always asks first (see "Links to other apps").

## Incoming Links

- When Okapi is the default browser, an **Incoming Link** opens as a new normal Tab in the Active Profile, unless a Site Rule names another Profile for it. It never opens in a Private Tab, even if the person left the app from one.
- A newly opened Incoming Link shows a one-tap "Move to Profile…" action, until it is dismissed or another Tab is shown.
- Only `http` and `https` links are accepted. Anything else another app sends is ignored.
- A Home Screen Shortcut is not an Incoming Link: it opens in its own Profile (see "Add to Home screen").
- v1 does not provide a Custom Tabs service. Apps that ask for Custom Tabs fall back to opening a normal Tab.

### Site Rules

- A **Site Rule** sends the Incoming Links for the addresses it covers to one Profile, which becomes the Active Profile. The page says a Site Rule opened it and still offers "Move to Profile…".
- A rule names a site, and optionally a path:
  - `example.com` covers that site and every site under it (`www.example.com`, `mail.example.com`).
  - `example.com/work` covers that path and everything under it (`/work/today`, not `/workshop`).
  - `*` stands for any run of characters: `*.example.com` covers only the sites under `example.com`.
- Only the site and the path count. The scheme, port, query and fragment of a link are ignored, and so is the case of the site's name. The path's case counts.
- A link is judged by what a browser would load: `\` reads as `/`, `.` and `..` steps in the path are taken first, and a site's name in its own script matches its ASCII spelling.
- When several rules cover a link, the one that names more of the site wins, then the one that names more of the path, then the older rule. A pattern has one rule, so it never names two Profiles.
- Site Rules apply only to Incoming Links. Links followed inside a page, and addresses typed in the address field, stay in their Tab.
- An Incoming Link through a **Link Wrapper**, such as `https://nam12.safelinks.protection.outlook.com/?url=https%3A%2F%2Fgithub.com%2F…`, is judged by the address it carries:
  - A Link Wrapper is a site, written as a rule's pattern, and the names of up to five query parameters that carry the address. A site has one Link Wrapper. Okapi reads the address from the link and fetches nothing.
  - A link the pattern covers carries an address when every value its parameters give in the query (never the fragment) is that one percent-encoded `http` or `https` address. A second address, a value that isn't a web address or is badly encoded, and the link carries none, since the wrapper may read any of them.
  - A parameter written in another case, percent-encoded, or with a tab or line break in its name counts as that parameter, since the wrapper's site may read it so. An empty value names no address, as the empty `q` next to `url` in a link copied from Google's results.
  - A wrapper's pattern names its own site: a `*` can stand only for what comes before the site's registrable name (`*.safelinks.protection.outlook.com`), never for part of it (`*example.com`, `*.com`, `example.*`), and a pattern can't be only the part a registry hands out (`com`, `co.uk`, `github.io`).
  - A wrapper inside a wrapper is read through, up to four deep.
  - The rules judge the innermost address first, then each wrapper outwards: a rule for the carried address wins over a rule for the wrapper's site, and a rule for the wrapper's site still decides when no rule covers the carried address.
  - The Tab still loads the link as it came, so the wrapper's own checks, such as Safe Links' scan, still run.
  - The default list covers Outlook Safe Links (`url`), Google's `/url` redirect (`q` or `url`), Facebook, Messenger and Instagram's link redirects (`u`), YouTube's `/redirect` (`q`), Slack's `slack-redir.net/link` (`url`) and LinkedIn's `/redir/redirect` (`url`). Trackers whose links don't say where they go, such as `t.co`, a newsletter's click tracking, Mimecast or Barracuda, can't be listed.
- Settings → Site Rules leads, once there is a rule, to **Link wrappers**, which says whether the list is the default one or the person's. There each wrapper can be changed or deleted, and new ones added; a wrapper for a site that has one replaces it, and the editor says so. "Use default list" undoes every change, after asking.
- Okapi keeps only the person's changes to the default list: the wrappers they added or changed, and the default ones they deleted. A later version's new default wrappers reach a changed list too. A wrapper changed back to the default one is no change.
- "Check a link" names the address a wrapped link carries before saying where it opens.
- After a wrapped Incoming Link is Moved while its Tab still shows the wrapper's page, "Always" offers a rule for the site the link carries, not the wrapper's.
- Site Rules belong to the app, not to one Profile. They are listed, added, changed and deleted under Settings → Site Rules, where "Check a link" says which Profile a given link would open in.
- After an Incoming Link is Moved to another Profile, the page offers a rule with one tap ("Always"): for that link's site, or, when a rule sent the link elsewhere, a change of that rule.
- Deleting a Profile deletes the rules that name it. Their links open in the Active Profile again.

## Layout

The layout depends on window width, not device type. It switches live when the window resizes (rotation, split screen, folding), and Tabs survive the switch.

### Sidebar (window width ≥ 840dp)

- An Arc-style vertical list that shows only the Active Profile's Tabs: its Pinned Tabs and Folders first, then its other Tabs.
- The Profile switcher sits at the bottom of the Sidebar. Choosing a Profile, or swiping between Profiles, replaces the whole Tab list.
- The Sidebar can be collapsed to give the page the full width.

### Bottom Bar (window width < 840dp)

- A Safari-style address and search field along the bottom edge.
- The Active Profile's avatar sits at the left of the field. Tapping it opens the Profile sheet (switch, create, manage).
- Swiping along the bar switches between the Active Profile's Tabs. A tab overview button shows them all.

### Page menu

The page menu ("More") is the same in the Sidebar, the Rail and the Bottom Bar:

1. A row of icons: Forward (only when the bar has no room for its own Forward button), Bookmark this page, Share and Reload.
2. **Page**: Copy link, Find in page, Desktop site (a switch), Block fingerprinters (a switch), Print, Add to Home screen.
3. **Extensions**: each extension that is on and has a popup, then "Manage extensions".
4. **Profile**: Move, Open in Profile.
5. **Browser**: New Tab, New Private Tab, History, Bookmarks, Downloads, Settings, and "Set as default browser" while Okapi isn't.

Items that need a web page, such as Share and Find in page, are disabled on the Start Page.

## Pages

### Site permissions and Site settings

- A site that asks for the camera, the microphone or the device's location gets a prompt naming the site and what it wants: "Allow once", "Always allow" or "Block". In a Private Tab the prompt offers only "Allow" and "Block", and says the Tab forgets the choice (see "Private Tabs").
- Each Profile keeps its own grants, for each site (scheme, host and port). Allowing meet.google.com the camera in one Profile doesn't allow it in another.
- "Allow once" lasts until the page leaves that site or the Tab closes. "Block" stops the site from asking again; it gets a refusal at once. In a Private Tab, "Allow" and "Block" last only as long as "Allow once" does.
- Android is asked for its own runtime permission when a site the person allowed needs it and the app doesn't have it, never before. If the person refuses there, the site gets a refusal, and the prompt says how to allow it in Android's settings.
- For location, Okapi asks Android for precise location, and Android's dialog lets the person choose approximate instead.
- A site can only ask from a page the person is looking at. A site in a background Tab or an unloaded Tab gets a refusal.
- A video or sound with audio waits for a tap before it plays; one without sound plays by itself. "Sound autoplay" set to Allow for a site in a Profile lets that site's media play with sound by itself, in that Profile's Tabs and its Private Tabs.
- Settings → Site settings lists the Active Profile's sites that have a permission, a sound autoplay or a Desktop site choice. Each permission can be changed to Allow or Block, or reset, which makes the site ask again. "Reset all" resets every site of the Profile.
- The shown site's own settings, every one of them, set or not, can be shown on their own (`SiteSettingsForSite`): a permission without an answer says "Ask", sound autoplay says "Blocked" and Desktop site "Off" until they are set.
- Deleting a Profile deletes its Site settings.

### File upload

- A page's file field opens Android's file picker. The picker shows the kinds of file the page accepts, and allows several files if the page does.
- When the page accepts images or video, the picker also offers "Take photo" or "Record video", which open the camera app. With `capture` set, the page still gets the choice, not the camera straight away.
- A photo or video the camera app makes is kept in the app's cache, where the page can read it, and removed the next time the app starts, or for a Private Tab when its private session ends (see "Private Tabs"). So is a page's file that a save or a print left behind when Android ended the app mid-way.
- The engine reads only files on disk. A file chosen in the picker is copied into the app's cache first, under the name the picker gives it, and the copy is removed the next time the app starts. A picker app can't hand the page a file of Okapi's own: a file on disk is taken only from the camera's folder, and not through a link or a `..` out of it.

### Fullscreen video

- A video's fullscreen button fills the whole screen with it and hides Android's status and navigation bars.
- On a phone the screen turns to match the video: a wide video shows in landscape, and a tall one in portrait, even with auto-rotate off. The orientation goes back to normal afterwards.
- On a large screen (600dp and wider, such as a tablet or an unfolded foldable) Android 17 ignores an app's orientation, so the video fills the screen the way the screen is held.
- Back, or the video's own button, leaves fullscreen.
- Leaving the app while a fullscreen video plays shrinks it to a floating window (picture-in-picture), shaped like the video. Closing the floating window pauses the video; opening it again brings the window back.
- A page can make any of its elements fullscreen, itself included, and could draw a copy of the browser in it. So for 4 seconds a note over the top names the registrable domain of the page on screen ("example.com is full screen") and says that going back leaves full screen.

### Media playback

- A page that plays sound or video gets Android's media notification and the lock screen's controls: play, pause, and the seek and track buttons the page offers. A headset's buttons reach it too. The controls belong to the Tab whose page last started playing.
- The notification names what the page says it plays (the Media Session API), or else the page's title and site. A Private Tab's page is never named: the notification and the lock screen say only "A Private Tab is playing".
- While the page plays, the sound goes on with the screen off or another app in front. Other apps' sound pauses, and a call pauses the page. The notification goes when the page's media ends, or the Tab closes.
- A page that starts playing by itself while Okapi is in the background gets the lock screen's controls, but no notification, until the person opens the app again: Android lets an app keep playing in the background only from the moment the person was in it.

### HTTP sign-in

- A site that asks for a username and password before it sends the page (HTTP authentication) gets a dialog that names the site and its realm.
- The fields are marked as a username and a password, so a password manager can fill them through Android Autofill.
- Okapi never stores what is typed. Cancelling shows the site's own error page.

### Page dialogs

- What a page's scripts ask the person shows as a dialog: an alert, a question with OK and Cancel, and a line of text to type. Each names the site of the page on screen, not of one still loading, so a page can't pass its words off as Okapi's or another site's.
- A dialog from a frame of another site embedded in the page, such as an ad, also names the page's site, as in Firefox for Android: GeckoView 162 tells Okapi only a dialog's title, message and default text, not the frame it came from. Chrome and Brave say "An embedded page at <site> says".
- A list field (`<select>`) shows its items in a dialog, grouped as the page groups them. A list that takes several items has checkboxes and OK.
- Date, month, week, time and date-and-time fields open Android-style pickers; "Clear" empties the field. A color field offers a set of colors and a color code.
- A page that wants to stop the person leaving (it may have unsaved changes) asks "Leave this page?". Reloading a page a form made asks before the form is sent again.
- When a site's alerts, questions or text prompts come one right after another (the third within 3 seconds of the one before it being answered), the dialog offers "Don't let this site show more dialogs". So does a page's first one after the page came back with its Tab, as after the app was restarted to get away from it. Once it's ticked, the site's dialogs are dismissed at once until the Tab shows a page of another site.
- Dismissing a dialog is the page's "Cancel". One question shows at a time, and only for the Tab on screen: a page dialog, a site's ask for a permission or for its cookies, a sign-in, a file field or a download offer. One that comes while another is open is dismissed or refused.
- A page can raise a question when it chooses, under a finger that was about to tap the page. So the yes of every such question (Allow, Always allow, Download, Open in another app, Sign in, OK on a question or a text prompt, Leave, Resend, adding or allowing an extension) takes no tap for half a second after it shows, and again after its window gets focus back. Block, Cancel and Not now take a tap at once. With TalkBack on there is no wait: a tap only moves the focus there.
- A page's own Share button opens Android's share sheet with what the page shares.
- A popup a page opens without a tap stays blocked (see "New windows").

### New windows

- A link that opens a new window (`target=_blank`) and a page's `window.open` after a tap open a new Tab of the same Profile, right after the Tab that opened it, and show it. From a Private Tab it is a Private Tab.
- It is a Tab like any other: it has its own address, progress, page menu and link menu, and its pages go into the history.
- It starts as an empty page that the page that opened it may write into. Until the address it asked for brings a page, its address field says `about:blank` and its dialogs name no site.
- When its page closes itself (`window.close()`), as a sign-in window does once it is done, the Tab closes and the Tab that opened it shows again. So does Back past its first page. It doesn't go on the Recently closed list.
- A window opened without a tap stays blocked.

### Error pages

- A page that can't be loaded shows Okapi's own page in the Tab: what went wrong in plain words (no connection, no such site, a connection that isn't secure, a site that refused, a dangerous site) and "Try again". The Tab keeps the page's address, and the Tab list shows its site, not the error.
- A dangerous site, reported by Safe Browsing, isn't opened. Its page offers only "Go back", which goes to the page before, or shows the Start Page in a Tab with no page before, such as one a link from another app opened.
- A site whose security certificate can't be trusted isn't opened, and there is no way past it. Certificates are checked against Mozilla's list of trusted authorities, which comes with the engine. Authorities installed on the device by the person or an employer aren't trusted.
- The error page is made by Okapi and needs nothing from the network.

### Secure connections

- Every `http` address, in normal and Private Tabs, is tried over `https` first (the engine's HTTPS-First). A site that has no secure connection opens over `http`, which the engine falls back to by itself.
- That fallback is what Firefox and Chrome do, and it has their weakness: someone on the network who blocks a site's `https` makes it open over `http`, and the engine then keeps that site on `http` for 7 days. "Only secure connections" closes it.
- An address typed without a scheme, such as `example.com` or `nas:8080`, is an `http` address, so it gets the same: `https` first, and a site that only has `http` still opens. One typed with credentials (`name:secret@host`) goes to `https` only.
- Settings → "Only secure connections" is off by default. When it's on, a page opens only over `https` (the engine's HTTPS-Only): a site that has no secure connection shows Okapi's error page, which says so, with "Go back" and "Continue over http".
- "Continue over http" lets that site (scheme, host and port) open over `http` in the Tab's store, the Profile's own or its Private Tabs', until the app's process ends. Other Profiles and the Private Tabs still get the error page. GeckoView has no call for this, so Okapi's built-in extension gives the site the engine's own exception, the one Firefox's "Continue to HTTP Site" gives.

### Secure DNS

- Settings → "Secure DNS" is off by default: the engine looks up sites through the network's own resolver ([ADR 0010](adr/0010-secure-dns-through-a-chosen-resolver.md), proposed).
- Its dialog offers Off, Cloudflare, Quad9, NextDNS and Custom. Custom takes an `https` address with a host, and OK stays off until it has one. The Settings row names the provider, or a custom resolver's host.
- With a resolver chosen, the engine looks up every site through it, over `https`, for every Profile and for Private Tabs. When it fails, the network's own resolver answers, unless "Only use secure DNS" is ticked: then a page whose site can't be looked up through it doesn't load.
- The dialog says that the chosen resolver learns every site looked up, in every Profile.
- Search suggestions are fetched by Okapi itself, not the engine, so they look up the search engine's host through Android's own DNS, or Android's Private DNS when it is set. The network learns which search engine is used, never what is typed. The dialog says so.

### Global Privacy Control

- Every page is told that the person doesn't want their data sold or shared: requests carry `Sec-GPC: 1` and pages see `navigator.globalPrivacyControl`. In some places, such as California, the law makes sites follow it.
- Settings → "Tell sites not to sell or share my data" is on by default. Turning it off reaches pages loaded from then on. Private Tabs always send it.

### Tracking parameters

- A tracking parameter is a query parameter that carries an id for one click or one person, such as `fbclid`, `gclid` or `msclkid`. Okapi's list is in `TrackingParameters.kt`. Campaign tags, such as `utm_source`, say the same for everyone who follows a link, so they stay.
- A link the person taps, and a redirect, load without them: the Tab loads the same address with the rest of its query, as written. A load the page starts by itself without a tap keeps them, as does a new window.
- Share, Copy link and the link menu's Copy link and Share link give the address without them.
- The engine has its own stripping, but it fetches its list from Mozilla's servers, so it stays off.

### Fingerprinters and cryptominers

- The engine blocks the scripts on its own lists of fingerprinters and cryptominers when another site embeds them, in every Profile and in Private Tabs, as Firefox for Android does by default. The lists come from Mozilla's servers with Safe Browsing's updates, which the engine fetches anyway. Ads and other trackers are left to uBlock Origin.
- Page menu → "Block fingerprinters" is on for every site. Turned off, the shown site loads them, in that Profile's store or its Private Tabs' (in memory only), and the page loads again. It works the same for an `http` page: the engine keeps its exception under the site's host over `https`, so Okapi sets both.
- The engine's stronger fingerprinting protection (it hides or rounds what scripts read, such as screen size and fonts) is on in Private Tabs only, its default, as in Firefox: in ordinary Profiles it breaks some sites.

### Links to other apps

- A web address (`http` or `https`) always loads in the Tab.
- When the person taps a link to another site that an app opens, such as a video site's own app, the page loads in the Tab and the bar under it offers "Open" in that app, naming it when only one app opens it. A browser never counts as such an app. Android lets an app open a site's links only once the app is verified or approved for that site. The bar stays while the Tab shows that site. In a Private Tab too, nothing leaves the Tab until "Open" is tapped.
- An `intent:` link whose data is a `file:` or `content:` address opens in no app, as in Chrome: the bar says that no app can open it.
- `tel:`, `mailto:`, `sms:`, `smsto:` and `geo:` links that the person taps go to the app that handles them at once.
- Any other scheme, `intent:` and `market:` links included, shows a bar under the page with an "Open" button. It names the app that would open the link when Android tells Okapi which one: Android hides most apps from other apps, so for many links the bar only says that the page wants to open another app. Nothing leaves the browser until "Open" is tapped. The bar goes when the page moves on.
- A link for another app that a page opens without a tap, such as a redirect to `tel:`, also waits for "Open", whatever its scheme. A web address opened without a tap still loads in the Tab.
- In a Private Tab, every link to another app waits for "Open".
- An `intent:` link may only open an app that accepts browsable links. Its component, selector, extras and flags are dropped. An `intent:` link for a web page that names no app loads in the Tab. Android hides most apps from other apps, so whether an app can open a link is known only once "Open" tries: if no app takes it and it names a web fallback address, the Tab loads that address, and otherwise the bar says that no app can open it.
- Only the link goes to the other app. The Profile, its cookies and the page's address do not.

### Link and image menu

Holding a link or an image opens a menu:

- On a link: Open in new Tab, Open in Private Tab, Open in Profile…, Copy link, Share link.
- On an image: Open image in new Tab, Save image, Copy image, Share image. An image that is also a link gets both sets.
- Copy image and Share image fetch the image as the page would. An image that can't be fetched, such as one its site refuses to hand over, says so in a short message.
- "Open in new Tab" opens the address as a new Tab at the end of the Profile's Tab list and stays on the current Tab. A bar offers "Show" to go to it.
- In a Private Tab, "Open in new Tab" opens a Private Tab, "Open in Private Tab" is not offered, and "Open in Profile…" is hidden.
- "Save image" works like a download from the page: it asks first, and it uses the Tab's Profile.

### Share, Copy link and Print

- Share hands the page's address and title to Android's share sheet. Copy link puts the address on the clipboard. Both leave out its tracking parameters (see "Tracking parameters"). Nothing else from the page goes with them.
- Print lays the page out as a PDF, then opens Android's print dialog for it, which can also save the PDF. A page that can't be laid out says so in a short message.
- A page's own Print button (`window.print()`) opens the same print dialog. A page that asks again while its dialog is open, or within 5 seconds of it closing, is ignored, so it can't hold the person in print dialogs.

### Find in page

- Find in page shows a field, a "N of M" count and up and down arrows, and highlights every match on the page.
- In the Bottom Bar layout the field takes the address bar's place at the bottom, above the keyboard. In the Sidebar layout it shows as a bar across the top of the page, which moves the page down so no match hides under it.
- It closes with its own button, with Back, or when the page moves on.

### Desktop site

- "Desktop site" asks sites for their desktop version: the Tab sends the user agent of Firefox on a Linux desktop, and lays out a page that asks for the device's width as a desktop browser would.
- The Tab switches before a page of the site loads, including a link followed or a form sent to that site, and a new window of that site.
- The choice is remembered for each site, in each Profile, and shows in Site settings. It applies to every Tab of that Profile on that site.
- In a Private Tab the choice lasts until the Tab closes.

### Text size

- Settings → "Use Android's font size" is on by default: pages' text follows the font size in Android's settings, and changes with it.
- Turned off, Settings → Text size scales the text of every page, from 50% to 200%. The default is 100%. A text size other than 100% chosen before "Use Android's font size" existed stays. It is one setting for all Profiles.
- Pinch zoom works on top of it, on every page, also one that asks not to be zoomed (`user-scalable=no`), as in Safari.

### Dark pages

- Settings → "Darken pages without a dark theme" is off by default. It applies only while the app's theme is dark.
- When it's on, pages are asked for their dark theme. A web page whose background is still light once it has loaded has no dark theme of its own, and Okapi darkens it: its colors are inverted, and its images and videos, background images from its style sheets included, are turned back so they keep theirs. A page that turns to a dark theme of its own after it has loaded, with a class or style on its `<html>` or `<body>`, is no longer darkened. Turning it on or off, or a change of the app's theme while it's on, reaches open pages at once, without loading them again.

### Pull to refresh

- Pulling down on a page that is scrolled to its very top reloads it. The engine tells, for each touch, whether the page takes it: a pull in a part of the page that scrolls by itself and can still scroll up, such as a chat's message list, scrolls that part, and a pull on a map or another part whose script takes the touch moves it. Neither reloads.
- Settings → "Pull to refresh" turns it off, for sites with their own pull gesture.

### Clear browsing data

- Settings → "Clear browsing data" clears data of the Active Profile only. It names the Profile.
- It offers checkboxes for: history, cookies and site data, cached files, site permissions and Desktop site choices, recently closed Tabs, and site icons. History and cached files are checked at first.
- It clears everything stored, from all time. The engine can't clear a Profile's cookies for a time range, so the dialog offers no range.
- With "cookies and site data" checked, the dialog warns that every Account signed in within the Profile will be signed out. It clears everything sites stored in the Profile's store: cookies, site storage, service workers, Cache Storage and its cached files, and the access to their cookies that embedded sign-ins were given.
- "Cached files" clears the engine's cache of pages and images. Each Profile's cache is kept apart, so no Profile can read another's, but the engine can only clear it for every Profile at once. While it is checked, the dialog says so.
- Site icons of the Profile's bookmarks and open Tabs are kept, as when history is cleared.
- Bookmarks, downloaded files and Site Rules are never cleared here.

### Add to Home screen

- "Add to Home screen" asks the launcher to pin a shortcut to the page, with the page's title as its name and the site's icon (or its letter), marked at the lower left with the Profile's color and its emoji or initial. The launcher's own badge for the app takes the lower right. The launcher asks before it adds the shortcut.
- The shortcut opens the page in a new Tab in the Profile it was made in, which becomes the Active Profile. Site Rules don't apply to it.
- The shortcut carries only an id the app made. The address and the Profile stay in the app, so another app can't use a shortcut's form to open a page in a chosen Profile.
- Deleting the Profile disables its shortcuts. Tapping one then says "This Profile was deleted", and so does a shortcut the app no longer knows.
- The action is hidden in Private Tabs.

## Browsing features

- History, bookmarks and downloads, each per Profile.
  - History keeps web pages the person goes to, not reloads, Back, Forward, or pages restored with a Tab. A redirect's stops on the way are left out, also for a Tab opened for an Incoming Link, a Home Screen Shortcut, Open in Profile or a Move: its visit is the page the link leads to, with that page's title. Each Profile keeps its latest 5,000 visits.
  - History and bookmarks open in the page's place: beside the Sidebar, or full screen above the Bottom Bar layout.
  - Deleting a Profile removes its history, its bookmarks, its Folders and its list of downloads at once. Downloaded files stay on the device.
  - A page can only offer a file: it downloads once the person agrees. The engine asks for it as the page would, with the Profile's cookies, and Okapi starts reading the file only once the person agrees; declining drops it. Okapi saves it to the device's Downloads folder and lists it at once, with its progress. The download belongs to the app: if Android ends the app while it runs, the file is left unfinished and listed as failed. A file that can't be saved at all says so in a bar. A Private Tab's download isn't listed, so a bar says once it is saved, or that it couldn't be.
  - A file the page makes itself (a `blob:` or `data:` address) downloads the same way, with the name the page's link gives it (`download`).
  - "Save image" fetches the image from the page, as the page would, once the person agrees. A bar says once it is saved.
- A PDF a site shows as a page opens in the engine's own PDF viewer, in the Tab. A PDF the site sends as a file to save is offered as a download, like any file.
- Protected video (DRM), as on streaming sites, plays without asking, through Android's own media DRM, in Private Tabs too. Firefox for Android asks once per site. Okapi doesn't, because a question on every streaming site is one people learn to tap through. The cost: the DRM provider's license server can tell the device apart, in every Profile and in Private Tabs, as the privacy policy says.
- Search: Google by default, and the engine can be changed in settings (Google, Bing, DuckDuckGo, Brave Search). Address-bar suggestions are on by default and can be turned off.
  - While the person types, the address field offers matching pages from the Active Profile's bookmarks and history, then searches the search engine suggests.
  - Typed text goes to the search engine only when it would be searched for anyway and typing on can't turn it into credentials. An address, text shaped like credentials, or text with a colon before its first `/`, `?` or `#` (`admin:hunter2`, where an `@` may come next) is never sent. So a search with an early colon, such as `python: list comprehension`, gets only bookmark and history suggestions while it is typed, and Go still searches for it. The request carries no cookies. A Private Tab offers no suggestions at all.
- Safe Browsing: on by default and can be turned off. The change also reaches pages that are already open.
- Theme: the device's, light or dark. It sets the browser's own bars and lists; pages keep following the device's setting, unless "Darken pages without a dark theme" is on (see "Dark pages").
- Settings open in the page's place, like history and bookmarks.
- Password managers work through the Android Autofill framework. Okapi does not store passwords itself.
- Passkeys are not supported until the app is approved as a privileged browser ([ADR 0006](adr/0006-geckoview-as-engine.md)).

## Extensions

- People can add extensions that Mozilla has signed and that work in Firefox for Android ([ADR 0009](adr/0009-people-install-extensions.md)). The engine runs one set of extensions for the whole app, so every extension works in every Profile and can see the pages open in all of them. Okapi says so wherever an extension is added or listed.
- Settings → "Extensions", or Page menu → "Manage extensions", lists them in the page's place, each with its icon, its version and a switch that turns it on or off. From the list:
  - "Find extensions" opens addons.mozilla.org's extensions for Android in a new Tab of the Active Profile. Its "Add to Firefox" button starts the install: Okapi hands the file to the engine instead of offering a download. An extension file that a page loads without the person's tap is dropped.
  - "Install from file" takes a signed `.xpi` file from Android's file picker.
  - "Check for updates" asks every extension's update server, addons.mozilla.org for the ones from there, and says what happened: up to date, updated, ready at the next start (an extension may hold its update until then, as uBlock Origin does), or that it couldn't check.
- Before an extension is added, a dialog shows its icon and lists what it can do in plain words: every site or which sites, and permissions such as seeing the Tabs open in every Profile or reading browsing history. It also says what the extension says it sends its developer, and that it works in every Profile. "Run in Private Tabs" is off unless the person ticks it. An update that asks for more permissions, and an extension that asks for an optional one, ask first the same way.
- Tapping an extension opens its panel: its description and author, "On", "Run in Private Tabs", "Extension settings" when it has a settings page, what it can do, and "Remove", which asks first and deletes its data.
- The page menu lists every extension that is on and has a popup. Tapping one opens its popup for the shown page in a sheet, under the extension's name and "Works in every Profile".
- An extension's settings page, and any page of its own that it opens, open in the page's place. Back shows the page before it, and Close closes them all. Their dialogs look like a page's. Their file fields open Android's file picker, and a file they make, such as an extension's own backup, is saved where the person chooses with Android's file picker. A web page that an extension opens, or that one of its pages links to, opens in a new Tab of the Active Profile. While a Private Tab is shown, or when the extension asks for a private one, it opens as a Private Tab and stays out of the history.
- Okapi checks for updates once a day, when the app starts. An extension from addons.mozilla.org updates from there. One installed from a file may name its own update server in its manifest, and the check goes there.
- Okapi's backup holds no extensions or their settings.

### uBlock Origin, installed by default

- On the first start, Okapi installs uBlock Origin from a signed copy in the APK, and lets it run in Private Tabs ([ADR 0008](adr/0008-ublock-origin-as-content-blocker.md)). It blocks what its filter lists name, such as ads, trackers and known malware sites. If the install fails, Okapi tries again at the next start, and pages load unblocked until then.
- On the first start it also turns on the regional list for the device's language, if it has one, and downloads it.
- After that it is an extension like any other: it can be turned off or removed, and a removed one isn't installed again. It updates from addons.mozilla.org.
- Its default lists are the ones uBlock Origin turns on for Android. All but AdGuard Mobile are inside it, so it blocks before it has downloaded anything. It downloads AdGuard Mobile soon after the first start.
- Its popup has the switch that turns blocking off for the page's site, the blocked count, and the element picker and zapper. Its settings page has its settings, filter lists, own filters, trusted sites, and its own "Back up to file" and "Restore from file".
- It can't tell which Profile a request comes from. Its trusted sites, filters and settings apply in every Profile.
- It downloads list updates by itself, from each list's own servers (see the privacy policy). It checks every hour while the app runs, and fetches a list again once the list's own expiry has passed.
- After any start but the first, it holds a page's requests until its lists are ready. In the first seconds after the app's first install, while it installs and reads its lists, a page can load unblocked.
- The engine's own tracking protection blocks only fingerprinters and cryptominers (see "Fingerprinters and cryptominers"). Everything else a page loads is for uBlock Origin's lists to decide.
- Settings → "Hide cookie notices", shown while uBlock Origin is on, opens uBlock Origin's page for its "EasyList – Cookie Notices" list. Its Subscribe button turns the list on, and uBlock Origin then hides cookie notices and consent walls on every site, in every Profile and in Private Tabs. Hiding a notice answers nothing for the person. The list is off until then: uBlock Origin takes no settings from Okapi, and GeckoView 162 has no cookie banner handling of its own ([ADR 0008](adr/0008-ublock-origin-as-content-blocker.md)).
- No other extension is installed by default. ADR 0008 says which ones were considered and why.

## Backup

- Settings → "Export backup" saves every live Profile's name and look, bookmarks and Folders, history, open Tabs (address, title, scroll position, which is selected and which are Pinned Tabs), Site Rules and Site settings, with the app settings and the person's changes to the default list of Link Wrappers, to one file. The person picks the place with Android's file picker; Okapi sends the file nowhere itself.
- Never in a backup: cookies, site storage and other web data, so no sign-in; Private Tabs; downloaded files and the list of downloads; recently closed Tabs; Home Screen Shortcuts; site icons; extensions and their settings, such as uBlock Origin's filters and trusted sites.
- A backup is encrypted by default, with a password typed twice, of at least 8 characters: AES-256-GCM with a key derived by PBKDF2-HMAC-SHA256 (600,000 iterations). The dialog says that a forgotten password can't be recovered. Turning the password off saves plain JSON, and the dialog warns that anyone with the file can read it.
- Settings → "Import backup" opens a file with Android's file picker. An encrypted one asks for its password and says when it's wrong. The dialog then names the backup's Profiles and counts its bookmarks, visits and open Tabs, and offers two ways to import it, Merge first:
  - **Merge** adds what is missing. Nothing here is changed or removed: a Profile keeps every visit it has, and only the newest incoming visits that fit under its limit are added. A backup Profile joins the Profile here with the same name, ignoring case; the others are added. A bookmark or Folder the Profile already has (same address, or same name), a visit at the same time, a Tab with the same address, a Site Rule's pattern or a site's setting stays as it is here; an added Tab becomes the Pinned Tab only of a bookmark the import added. The backup's own Link Wrappers for sites that have none here are added; the ones here stay as they are. The Active Profile, the selected Tabs and the app settings stay.
  - **Replace** deletes every Profile here, as deleting a Profile does, and adds the backup's Profiles with its settings and its changes to the Link Wrappers (none, when it has the default list); the backup's Active Profile becomes the Active Profile. The dialog warns that every Account will be signed out.
- The Profiles and what they hold are imported in one database transaction: all of it or none of it. Replace's app settings and the Link Wrappers are written right after. The file format is in [ADR 0007](adr/0007-backup-file-format.md). What Okapi wouldn't store itself is left out, such as an address that isn't a web address or an unknown Site setting. A file from a later version of Okapi, or one that isn't a backup, is refused with a message.

## Data protection

- `android:allowBackup="false"`, and `dataExtractionRules` exclude everything from cloud backup and device-to-device transfer. Session cookies must never leave the device, and a backup the person exports holds none (see "Backup").
- The app has no telemetry and no crash-reporting SDK.
- The engine sends no telemetry and no crash reports: Okapi sets up neither in GeckoView.
- Logs never contain addresses, page titles or cookies in release builds. GeckoView's console output and debug logging are off, and release builds strip debug and verbose log calls, GeckoView's included.
- Okapi's own connections, search suggestions only, refuse `http://`. Pages don't go through them: the engine loads the `http://` pages people ask for, after trying `https` (see "Secure connections").
- A site's cookies reach the disk within seconds of being set, so a sign-in survives Android ending the app.
- Cookies follow Total Cookie Protection: a site embedded in another gets its own cookie jar there, so it can't follow the person across sites. Sign-ins still work:
  - A sign-in window a page opens and a sign-in page a site sends the person through and back get their cookies from the engine, as in Firefox.
  - An embedded site that asks for its cookies on the page (`document.requestStorageAccess()`, after a tap in it) gets a dialog: "Let <embedded site> use its cookies on <site>?", with "Allow" and "Block". The engine keeps "Allow" for that pair of sites in the Tab's store, the Profile's or its Private Tabs', and Clear browsing data takes it back. "Block", or dismissing the dialog, refuses this time only. Like a site's other asks, it shows only for the Tab on screen, one at a time (see "Page dialogs").
- WebRTC never gives a page the device's own addresses: a page sees each as a random name ending in `.local` (the engine's default).
- A page can't reach devices on the person's network or on this device, such as a router, a printer or a server on the phone. The engine asks first, and Okapi always refuses without asking the person: a page on the web that wants them is very rarely the person's own, and Firefox's prompt is one more question a page can raise under a finger. A site on the local network itself, opened by its address, still loads.
- Another site that a page loads something from gets only the page's origin as referrer, never its path or query (the engine's default, `strict-origin-when-cross-origin`).
- The engine uses Encrypted Client Hello when a site offers it, so the network doesn't see which site of a shared server a page is from. Recorded on 2026-12-23 with GeckoView 162 on the emulator: https://tls-ech.dev said "You are using ECH". `docs/engine-releases.md` has the check for each engine update.
- `NetworkProtectionsTest` checks the first three, so an engine update that changes them fails.
- The app asks Android for the camera, microphone and location permissions only to pass them on to a site the person allowed (see "Site permissions and Site settings"). It never uses them itself.

## Out of scope for v1

Sync, our own password manager, per-Profile biometric lock, Custom Tabs, and passkeys.
