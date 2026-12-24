# Okapi v1 specification

This document describes what v1 of Okapi, a browser by JRNY, does. Terms in **bold** are defined in [GLOSSARY.md](../GLOSSARY.md). For the reasons behind major decisions, see [docs/adr](adr/).

## Platform

- Android 12 (API 31) and later. `targetSdk` is the latest stable API level. The device tests run on Android 12 and Android 17. What differs on older versions:
  - Android 12: a Profile with its lock on is kept out of the recent apps' previews by making the window secure, as a Private Tab's is, so it also can't be captured while it shows. Android 12 can't leave out only the preview (see "Locks").
  - Android 12: notifications need no permission, so neither Okapi nor a site's ask asks Android for one. They show until the person turns them off in Android's settings; a site's ask made then gets the dialog that says where to allow them (see "Web notifications").
  - Android 12 and 13: Back works, but without the predictive back preview. A panel or sheet closes when Back is let go.
- Kotlin, Jetpack Compose, Material 3, Room. Gradle uses the Kotlin DSL and a version catalog.
- Pages render in GeckoView, Mozilla's Gecko engine, shipped inside the app, with one session context for each **Profile** ([ADR 0006](adr/0006-geckoview-as-engine.md)). Okapi takes each GeckoView security release within 7 days ([engine-releases.md](engine-releases.md)).
- No Google Play Services, Firebase, analytics or API keys ([ADR 0002](adr/0002-no-proprietary-dependencies-or-telemetry.md)).
- Performance: `TypingAndStartTest`, in every device test run, fills a Profile with the 5,000 visits history keeps, over 400 sites, and 300 bookmarks. It times the address field's suggestions for each letter of a word, which take about 15 ms each on the emulator against a budget of 200 ms for the median and 1 second for any letter, and checks that no history query the suggestions, the history search or the Start Page run reads the whole history: SQLite's plan for each must use the (profileId, visitedAt) index, and the test sees the full scan once that index is dropped. It also times the window from its start to showing the Tabs, in a process whose engine already runs, about 0.7 s on the emulator against 3 s. Each run prints its timings. A cold start, with the engine's own start, is not measured by a test.
- Application ID: `app.jrny.browser`. Display name: Okapi ([ADR 0005](adr/0005-product-name-okapi.md)). Google Play title: "Okapi Browser by JRNY".

## Languages

- Okapi shows its text in Android's language for it. On Android 13 and later, Settings → Language opens Android's language screen for Okapi, which offers the languages Okapi has (`xml/locales_config.xml`); on Android 12 Okapi follows the device's language and the row is left out. A language Okapi lacks shows English.
- No sentence is built from pieces in English order. A list of names is joined the way the language joins lists ("Personal and Work", "Personal und Work", "Personal、Work"), alternatives the way it says "or" (on Android 12, with Okapi's own "or"), and two details of a row with a pattern each language can change. Counts use the language's plural forms. Numbers, file sizes and dates come from Android in the language's own form.
- In a right-to-left language the layout, the arrows and the swipes between Tabs are mirrored. An address, and the site name in the address field, stay left to right. Okapi's error pages are written right to left too.
- Text wraps by the language's own rules and hyphenates a word that does not fit, so a long German word at 200% font size breaks between syllables.
- The languages are English, Spanish, Portuguese (Brazil), French, German, Italian, Dutch, Polish, Turkish, Indonesian, Vietnamese, Japanese, Korean, Chinese (Simplified and Traditional), Hindi, Arabic and Russian. Claude wrote every one but English; CONTRIBUTING.md says how a person corrects one.
- [GLOSSARY.md](../GLOSSARY.md) terms keep one word in each language, listed in [docs/translations.md](translations.md). A unit test, `LanguagesTest`, checks that every language has every string, the same placeholders and the plural forms its language needs, and lint's MissingTranslation and ExtraTranslation checks are errors.

## Profiles

- A **Profile** has a name and a look: a color, how strongly that color shows, and an icon or an emoji for its avatar. It owns its own web data (cookies, site storage, cache, site permissions, service workers, connections, HTTP sign-ins and the sites it must reach only over HTTPS), **Tabs**, recently closed Tabs, history, bookmarks, reading list, downloads, Site settings and Home Screen Shortcuts.
- App settings (search engine, suggestions, Safe Browsing, Only secure connections, Global Privacy Control, Secure DNS, the push distributor, theme, text size, dark pages, pull to refresh, Desktop site everywhere) are shared by all Profiles.
- On first launch the app creates one Profile, which becomes the **Active Profile**. It does so off the main thread, so opening or migrating the database never holds up the first frame.
- There is always exactly one **Active Profile**. Switching Profiles changes it.
- The Profile list shows Profiles in the order the person gives them, and swiping between Profiles follows it. A new Profile goes last. Holding a Profile's row offers "Move up" and "Move down".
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
- The device's memory sets how many Tabs are live at once, across all Profiles: 2 below 2.2 GB as Android reports it, or on a device Android marks as low on memory, 3 below 3.2 GB, 4 below 4.8 GB and 5 above ([measurements](research/live-tab-memory.md)). They are the visible Tab and the most recently used. The pages that Custom Tab and web app windows keep live count toward the same limit, so the browser keeps that many fewer Tabs live, and always at least the one on screen. Other Tabs are unloaded and reload when opened, with their Back and Forward pages and scroll position. A Tab whose page opened a new window that is still live stays live too, so the window can still reach it (see "New windows"). Private Tabs unload as other Tabs do and keep their sign-ins: the engine empties the private stores once no private session is open, so Okapi keeps one session open, without a page, for each store that still has Private Tabs, and closes it with the last one.
- When Android warns that memory runs short, the live Tabs not on screen unload, least recently used first: all of them once the app is in the background or memory is critically short, and down to half the limit, rounded up, when it runs low. A Tab whose page opened a live window and a Tab playing sound stay. They load again when shown, as above. A Custom Tab or web app window not on screen unloads its pages too, and loads the page it showed when it comes back. Since Android 14, Android sends these warnings only once the app is hidden, so while it is in front Okapi takes the engine's page process ending, which Android does first when memory runs short, as the warning that memory runs low.
- Android can end the engine's page process to free memory while the app lives on. Sign-ins stay, in normal and Private Tabs alike: cookies live in the app's own process. A live Tab then loads its page again by itself, with its Back and Forward pages and scrolled to where it was, once it is shown. A page whose process ends again within 30 seconds of that has crashed: the Tab says "This page stopped working." and waits for the person to reload it, so a page that crashes can't do so in a loop. The engine tells a crash apart only by a crash report, which Okapi never makes.
- After Android kills the app, each normal Tab is restored with its address, title, scroll position and Back and Forward pages. Page content is never written to disk: of each Back and Forward page Okapi keeps only its address, its title and the engine's marks for it, never what was typed into its forms, what the page stored, its scroll position or its frames. A page that isn't a web page, such as a `data:` page, is left out, as its address is its content. A Tab keeps at most 50 pages, at most 10 of them ahead of the shown one, and at most 32 KB, the pages farthest from the shown one going first. They are written a second after they change and when the person leaves the app, so a kill within that second loses the newest page. They go with the Tab when it closes, with the Profile, and with its history, from Settings or Clear browsing data, which also empties the Back and Forward pages of the Profile's open Tabs, as Chrome does. A Private Tab's are kept in memory only. Neither a backup nor sync carries them, as neither carries recently closed Tabs. `KeptHistoryTest` checks what is kept, and `BrowserStateTest` that Back works after a kill.
- A Tab without a web page shows the **Start Page**.
- A new Tab goes at the end of its Profile's Tab list, and a new window's Tab right after the Tab whose page opened it (see "New windows"). A Tab that is held follows the finger, and dragged past the row next to it, the two change places. Let go without having been dragged, the row opens its menu: "Pin Tab", "Move up", "Move down" and "Close Tab". A screen reader's long press opens the menu at once. Private Tabs stay after the other Tabs, in the order they opened, and can't be moved.
- The address field shows the address of the page on screen. An address the person typed, or a Tab coming back, shows at once while it loads. A load the page starts, through a link, a script or a redirect, shows its address only once its page arrives. A load that brings no page, such as a 204 response, a stopped load or a file, leaves the address of the page still on screen. So a page can't put another site's address over its own content.

### Inactive Tabs

- An ordinary Tab not shown for 14 days is an Inactive Tab. The Tab list gathers them at its end, under "Inactive", with their count, hidden until the label is tapped. The shown Tab, Pinned Tabs and Private Tabs never are.
- "Close all" on the label closes every Inactive Tab. They go on "Recently closed" like any closed Tab.
- Showing a Tab, or opening one, makes it active again. Tabs from before this version count as shown when the app updated.
- Settings → Theme → "Inactive Tabs", on at first, turns it off, and every Tab is listed as before. A backup carries neither the setting nor when a Tab was shown.
- Settings → Theme → "Close Tabs after 30 days", off at first, closes each Profile's ordinary Tabs not shown for 30 days, outside any Folder, when it is turned on and each time Okapi comes to the front. They go on that Profile's "Recently closed". The shown Tab, Pinned Tabs, Tabs in Folders and Private Tabs never close so. A backup doesn't carry the setting. `BrowserStateTest#closeTabsAfter30DaysClosesEveryProfilesOldTabsOntoItsRecentlyClosedList` checks it.

### Tab search

- While the person types in the address field, the Active Profile's other open Tabs whose title or address match come first among the suggestions, at most 2, each marked "Switch to Tab", matched and ordered as pages are (see "Browsing features"). Their pages aren't offered a second time from the history. Choosing one shows that Tab instead of loading its page again, and closes the Tab typed in if it had no page yet. Private Tabs are never offered, and a Private Tab offers no suggestions at all.
- From 8 Tabs on, the Tab list in the Sidebar and the Tab Overview starts with a "Search Tabs" field. While it holds text, the list shows only the open Tabs whose title or address match, Pinned Tabs among them, in the list's order and without sections, or says that no Tab matches. A Private Tab is found only while a Private Tab shows, as only then is it named. Clearing the field shows every Tab again.

### Reopen closed Tab

- Each Profile remembers its last 10 closed Tabs, newest first, with only their address and title. Back/forward history is not kept.
- The list is kept on disk, like the Tabs it restores, so it survives Android killing the app.
- Right after a Tab closes, a bar offers "Undo" for 6 seconds, longer when the person asked Android for more time to act (Accessibility, "Time to take action"). "Undo" reopens it in its old place in the Tab list and shows it. The bar shows over the page, and in the Tab Overview when the Tab was closed there.
- Tabs that one action closes together, the Inactive Tabs' "Close all" or a Folder's "Close its Tabs", get one bar, "Closed N Tabs", whose "Undo" reopens every one in its place, and shows again the one that was on screen, if it was among them. Until the bar goes, "Recently closed" holds them all, past its 10, and if Android ends the app first, until the next Tab closes. A Pinned Tab's open Tab among them isn't reopened: its bookmark keeps it, as for any closed Pinned Tab.
- Every bar over the page (a Tab closed, a link opened in a new Tab, a download, a link for another app) is read out by a screen reader as it appears.
- "Recently closed" sits at the top of the history and lists the same Tabs. Choosing one reopens it at the end of the Tab list and takes it off the list.
- Private Tabs and Pinned Tabs never go on the list. A closed Pinned Tab keeps its bookmark, so it can already be opened again.
- Clearing a Profile's history clears the list too, over the same time, as does Clear browsing data with history or recently closed Tabs checked.

### Launcher shortcuts and search widget

- Holding Okapi's icon in the launcher offers "New Tab" and "New Private Tab". Okapi's search widget, a bar for the Home screen, opens a New Tab.
- Each opens an empty Tab in the Active Profile, with the address field focused and the keyboard up. When the shown Tab is a normal Tab that has no page yet, "New Tab" uses it, so empty Tabs don't pile up. In the Rail, which has no address field, the Tab opens without the focus.
- Like a Home Screen Shortcut, they name nothing but what to open: no address and no Profile.

### Start Page

- The Start Page takes the page's place in a Tab that has no web page: a new Tab, a restored Tab without an address, or `about:blank`. The address field stays empty.
- It belongs to the Tab's Profile. It shows the Profile's avatar and name, and its tiles and cards are tinted with the Profile's color, as strongly as the Profile sets.
- "Pinned" shows the Profile's bookmarks as tiles, in the Tab list's order, with each Folder's tiles under its name. Choosing a tile works like choosing that Pinned Tab, except that a bookmark without an open Tab opens in this Tab, which becomes its Pinned Tab, so no empty Tab is left behind. A bookmark with an open Tab shows that Tab, and this one closes.
- "Recent" lists the Profile's latest 6 pages, each page once, newest first. Choosing one loads it in this Tab. "Show all" opens the history.
- With nothing pinned and no history, a short note says how to pin a Tab and what a Profile is, in place of both sections.
- A Private Tab's Start Page shows neither section. It shows the Private Tab mark, a crossed-out eye, and says what a Private Tab keeps and what it discards (see "Private Tabs").
- The Start Page makes no network requests. A tile or row shows a site's icon only if the Profile already keeps it (see "Site icons"), and the first letter otherwise.

### Pinned Tabs

- A Profile's **bookmarks** are its **Pinned Tabs**: the Tab list shows them under "Pinned", above the Profile's other Tabs, in the Sidebar and in the Tab Overview. With nothing pinned there is no "Pinned" section.
- A Pinned Tab is open while a Tab shows it, and closed otherwise. A closed one is dimmed. Choosing it opens a new Tab with the bookmark's address; choosing an open one shows its Tab. A bookmark has at most one open Tab.
- Closing an open Pinned Tab closes its Tab and keeps the bookmark. Unpinning removes the bookmark, and its Tab stays open as an ordinary Tab.
- Right after a Pinned Tab is unpinned, from its row or the Bookmarks panel, a bar offers "Undo" as long as for a closed Tab (see "Reopen closed Tab"). "Undo" puts the bookmark back with its name, in its place and Folder, and makes its Tab, if still open, its Pinned Tab again. A Folder deleted meanwhile leaves it at the top level, and an address bookmarked again meanwhile keeps the new bookmark. One "Undo" shows at a time: the newest.
- A Tab is pinned from its row (hold it, then "Pin Tab") or by bookmarking its page from the page menu. Either bookmarks the page, unless the Profile already has it, and makes that Tab the bookmark's Pinned Tab. Only a Tab with a web page can be pinned, and never a Private Tab.
- A Pinned Tab keeps its bookmark's name and address when its page moves on. Its menu then offers the way back to the pinned page.
- Pinned Tabs can be grouped in **Folders**, one level deep. A Folder can be collapsed, renamed and deleted; deleting it keeps its bookmarks, at the top level.
- New bookmarks and Folders go to the end. A bookmark moved into or out of a Folder goes to that list's end.
- A Pinned Tab or a Folder that is held follows the finger. Dragged past the row next to it, the two change places; a Pinned Tab let go on a Folder's row goes into that Folder, and one dragged past its Folder's first or last row leaves it. Held near the top or bottom of the list, the list scrolls under it, faster nearer the edge, so it can go past what is in view. Let go without having been dragged, the row opens its menu, where "Move up" and "Move down" do the same without dragging.
- The Bookmarks panel lists the same bookmarks, each Folder under its name. Choosing one there opens its Pinned Tab.
- A search field at the top of the Bookmarks panel shows only the bookmarks whose name or address contains what is typed, ignoring case, in one list.
- Each bookmark's edit button there offers "Rename…", "Edit address…" and "Move to Folder…", as its Pinned Tab's menu does. A new address is read as the address field reads it (`example.com/new` is `http://example.com/new`). Text the field would search for, another scheme and an address with a password are refused, and so is an address the Profile has a bookmark of already, with a word why. The bookmark keeps its name, place, Folder and Pinned Tab.
- Each Folder's heading there has a button that renames or deletes the Folder, as its menu in the Tab list does.

### Tabs in Folders

- A Folder also holds open Tabs that aren't pinned. They are listed under its Pinned Tabs, set in as those are, in the Sidebar and in the Tab Overview, and collapsing the Folder hides them too, except the Tab on screen, which stays listed under it. A collapsed Folder's count includes them. A Folder that holds open Tabs and no Pinned Tab is listed at the top of the Tabs, under their label, not under "Pinned"; with nothing else pinned there is no "Pinned" section. Its place among the Pinned Tabs is kept for when it holds one again.
- A Tab goes into a Folder from its row: hold it, then "Move to Folder…", which offers the Profile's Folders, "Out of Folder" for a Tab already in one, and "New Folder…". A Tab held and let go on a Folder's row goes into it; a Folder's Tab dragged above its Folder's row or past its last row leaves it.
- A Folder's menu offers "Close its Tabs" while it has open Tabs: it closes its Tabs and its Pinned Tabs' open Tabs together, and keeps the Folder and its bookmarks. So a group of Tabs ends the way a Tab does, and the Folder stays, as it does for Pinned Tabs.
- A Folder holds only its own Profile's Tabs, and never a Private Tab. A Tab in a Folder isn't an Inactive Tab. A closed Tab that is reopened goes back in its Folder, if that is still there. Deleting a Folder leaves its Tabs open, outside any Folder.

### Reading list

- Each Profile has a **Reading list**: pages saved to read later, which aren't bookmarks, so they don't show as Pinned Tabs and stay out of the Tab list. A "Read later" Folder couldn't do this: a Profile's bookmarks are its Pinned Tabs, so every saved article would sit in the Tab list until removed.
- Page menu → "Add to reading list" saves the shown page with its title, unread, at the top. On a page already there it reads "Remove from reading list". A Private Tab can't add one, so nothing of it reaches the disk.
- When the page looks like an article, as for Reader view, the list also keeps Reader view's copy of it: the cleaned article, with the addresses of its pictures but not the pictures. It is made from the page as it is loaded at that moment, so it needs no second request. The row says "Saved to read offline". A copy over a million characters isn't kept, and a Profile keeps the copies of the 100 pages it added last. The copy goes with its page: removing it, a sync or backup that removes it, and deleting the Profile. Backups and Sync never carry copies.
- A page on the list that then fails to load because the device is offline, the site's name isn't found or the site refuses the connection shows its copy in Reader view over the error page, under a line that says it is the copy kept when it was added and may be out of date. Closing Reader view shows the error page with Retry. A Private Tab never shows a copy. `ReadingListTest` and `BrowserStateTest` check the copy, its bounds, that it goes with its page and its Profile, and that a Private Tab's page is never kept.
- Page menu → "Reading list" opens it in the page's place, like the bookmarks: "Unread", then "Read", each newest first. Choosing a page loads it in the shown Tab and marks it read, except from a Private Tab, which leaves the list as it was. Each row's buttons mark it read or unread and remove it. Saving a page that is there brings it back to the top, unread.
- The list belongs to the Profile: deleting the Profile removes it at once, a backup carries it, and Clear browsing data leaves it, as it does bookmarks.

### Styling

- While a Profile is active, the browser wears its color: the Sidebar, the Bottom Bar and the Tab Overview are tinted with it, and the browser's accents (the chosen option, switches, buttons, links in dialogs) take it. Switching Profiles glides from one color to the other.
- Each Profile sets its own color (one of 12) and its color strength: soft, medium or strong. Strength changes the tint of the surfaces, never the text on them. Every color reaches 4.5:1 against a light surface, and its accent against the light and dark surfaces the device's palette makes from any wallpaper, so text and buttons in it can be read. `ProfileColorContrastTest` samples those surfaces at every hue.
- In the Tab list, the selected Tab's card is ringed in the Profile's accent, which stands out at least 3:1 from the tinted list at every strength, light or dark, whatever the wallpaper.
- The Profile editor names each color and icon in words a screen reader says in the person's language ("Icon: Heart"), and each choice is a 48dp target.
- A Profile's avatar shows one of 8 icons or any one emoji. Choosing an emoji replaces the icon, and choosing an icon gives the emoji up.
- "Compact rows" (Settings, for all Profiles) makes every row of the Tab list one line and 32dp tall, the "Pinned" and "Tabs" labels included: a Tab shows its title without its site, its site's mark is smaller and closer to the title, and the buttons in the rows are as low as the rows but 48dp wide, their icons still in one column under the Sidebar's own buttons. The setting's description says the buttons are harder to hit.
- The app's own theme stays one setting for all Profiles: the device's, light or dark.

### Site icons

- Every row of the Tab list starts with a mark for its site: the site's own icon once the Profile has shown a page of that site, and until then the first letter of the site's name on a color picked by that name.
- Icons are kept on the device, per Profile, in the app's private storage. A Profile never shows an icon another Profile fetched.
- A site's icon is the picture its page names closest to 96 pixels, or its `/favicon.ico`. A site that offers only an SVG icon gets it drawn at 96 pixels. An icon that hasn't changed isn't written again when the site's next page loads.
- A Private Tab's icons are never kept.
- Okapi asks for the icon itself, as the page would ask for its own image. An icon on another origin gets no cookies and, as referrer, only the page's origin, never its address.
- Clearing a Profile's history removes the icons of every site it has no visit left, bookmark or open Tab of. Deleting a Profile removes all of its icons at once, and an icon its page still on screen reports afterwards isn't kept. Each start removes the icons of any Profile that isn't live, in case Android ended the app between deleting the Profile and its icons.

### Private Tabs

- Each Profile can open **Private Tabs**. All of a Profile's Private Tabs share one temporary web data store, which is separate from the Profile's normal store.
- Private Tabs never write to history, are never restored after the app is killed, and block screenshots and recent-apps previews (`FLAG_SECURE`). So do the dialogs and menus over a Private Tab, such as a page's alert and the page menu: `PrivateTabsUiTest` checks each window the app has open then.
- Their storage is kept in memory, and is discarded once the last Private Tab of the Profile closes. The next Private Tab gets a new, empty store. The one exception is site databases (IndexedDB): the engine writes them to disk encrypted, with a key it holds only in memory, under names that don't say the site. They are deleted once no Private Tab is open in any Profile. If Android ends the app first, the key goes with it, so what is left can't be read.
- Private Tabs are kept in memory only: they survive the app's window being rebuilt, but not the app being closed or killed. Closing the app's window ends them even while Android keeps the app's process around.
- A Private Tab is listed after the Profile's other Tabs, marked with a crossed-out eye, never a lock, which means a secure connection (see "Connection security"). The address field shows the same mark. Its page is named in the list only while a Private Tab is the one showing, which is when the window can't be captured.
- A Private Tab can't be Moved or opened in another Profile. Its downloads are saved to the device but not put on the Profile's list of downloads.
- In a Private Tab, Share, Copy link and Print work. A printed or saved PDF stays off the Profile's list of downloads, like its downloads. Android's print service, whose notification shows on the lock screen too, gets the page as "Okapi page", never its title, so a saved PDF has that name until the person changes it.
- A photo taken for a Private Tab's file field, and a copy of a file chosen for one, are deleted when the last Private Tab of the Profile closes. An image handed to another app by Share image stays until the next start, because the other app may still be reading it. Add to Home screen is hidden: the shortcut would open a normal Tab and leave the private address on the Home screen.
- A Private Tab's fields don't go to the password manager through Android Autofill (see "Browsing features").
- In a Private Tab, the keyboard is asked not to learn what is typed (`IME_FLAG_NO_PERSONALIZED_LEARNING`): in the address field, Find in page and every dialog a page opens, as the engine asks for the page's own fields. Keyboards that honor it don't suggest those words later in other apps.
- A Private Tab never remembers a site permission. Each grant lasts until the page leaves its site or the Tab closes.
- A web page an extension opens while a Private Tab is shown, such as uBlock Origin's form to report the page, opens as a Private Tab.
- Links held in a Private Tab open only in Private Tabs, and handing a link to another app always asks first (see "Links to other apps").

### Locks

- "Lock this Profile", in the Profile editor, and Settings → Safety → "Lock Private Tabs when you leave" are off at first. Each needs a screen lock on the device; without one the switch is off and says to set one in Android's settings.
- Once the person leaves the app, every lock that is on closes. A locked Profile, while it is the Active Profile, and a locked Private Tab, while it is the one showing, are covered by a screen that names only the Profile and offers "Unlock". Unlock shows Android's own prompt: a fingerprint or face the device knows, or the screen lock's PIN, pattern or password. One unlock opens everything that screen covers, until the person leaves the app again.
- While covered, nothing of the Profile shows: no page, title, address, Tab list, history, bookmark, download, icon or suggestion. Its page isn't loaded either: an Incoming Link or a Home Screen Shortcut that opens in it, a Tab moved into it and an address opened in it with Open in Profile all wait behind the screen until the unlock, as does a Tab that a launcher shortcut or the search widget opens in it. Keyboard shortcuts do nothing while the screen shows. The screen offers the other Profiles to switch to, and for Private Tabs "Show other Tabs".
- Extensions list every live Tab of every Profile, so a closed lock unloads what it covers: leaving the app unloads the live Tabs of every locked Profile, and the locked Private Tabs, except the Tab on screen. That one keeps its page for the unlock, since no extension's menu opens behind the screen, and unloads once the person switches to another Profile or to "Show other Tabs". Unloaded Tabs load again after the unlock, with their Back and Forward pages, and Private Tabs are still signed in. An extension that runs in Private Tabs lists one empty Tab in their place, the session without a page that keeps their store (see "Tabs"). An extension keeps what it read before the lock closed; the lock's explanation says so. While the cover shows, an extension's background script can still read the one Tab on screen, its address, title and page, since that page stays loaded. Firefox for Android keeps its locked private tabs loaded behind its lock too. Unloading that Tab as well would lose what the person typed in it, and on a page that can't be loaded again, such as one reached by a form, the page itself. `LocksUiTest` checks this with the debug build's own extension, which has the tabs permission.
- A Profile with its lock on is kept out of the recent apps' previews; on Android 12 its window is secure instead, which blocks screenshots too. Its downloads' notifications name no file, as a Private Tab's don't, and a tap on a finished one opens Okapi, behind the lock, not the file. The same holds for a Private Tab's file while Private Tabs lock. A lock can't hide files already in the shared Downloads folder, where a file manager shows them; the switch's explanation says so.
- Turning a lock off, deleting a locked Profile, exporting a backup while a Profile is locked, and importing one with Replace all ask for the unlock first. A backup carries no lock, and Replace keeps the Private Tabs' lock as it is here.
- Turning a lock on doesn't close it at once: the person who turned it on is looking at what it covers.

## Incoming Links

- When Okapi is the default browser, an **Incoming Link** opens as a new normal Tab in the Active Profile, unless a Site Rule names another Profile for it. It never opens in a Private Tab, even if the person left the app from one.
- Settings → "Default browser" says whether Okapi opens the links tapped in other apps. While it doesn't, the row shows Android's dialog that makes Okapi the default; once it does, the row opens Android's default apps screen, where another browser can be chosen. `DefaultBrowserUiTest` checks the first.
- A newly opened Incoming Link shows a one-tap "Move to Profile…" action, until it is dismissed or another Tab is shown.
- Only `http` and `https` links are accepted.
- Okapi also takes text: text another app shares with it, a web search another app asks for, and "Search in Okapi" in the menu of text selected in another app. Only the text is read, at most 16,384 characters of it. Text that holds one `http` or `https` address, such as "Look at this: https://example.com/a.", or that is an address as typed (`example.com`), opens that address as an Incoming Link, Site Rules and all. Any other text, two addresses included, is searched for on one line, at most 1,000 characters, with the search engine, in a new normal Tab of the Active Profile. Anything else another app sends is ignored.
- A Home Screen Shortcut is not an Incoming Link: it opens in its own Profile (see "Add to Home screen").
- An app that asks for a Custom Tab gets one over itself instead (see "Custom Tabs").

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

### Custom Tabs

- A **Custom Tab** is a page another app opens over itself, such as a link tapped in a mail or chat app, when Okapi is the default browser. It opens in the Profile a Site Rule names for its address, or else the Active Profile, which stays the Active Profile. It is never a Private Tab.
- Its bar shows a close button, the page's connection mark (see "Connection security"), its site, with its title above when the app asks for it, the app's one action button when its icon is small (at most 256 pixels a side), and a menu: Share, Find in page, "Open in Okapi" with the Profile's name, then the app's own items, at most 5. The bar takes the app's color, opaque, with black or white on it, whichever stands out more.
- "Open in Okapi" opens the page as a new Tab of the same Profile in the browser window, and closes the Custom Tab. A link's menu offers it too, as "Open in new Tab"; Open in Private Tab and Open in Profile aren't offered.
- Back goes back in the page's history, then closes the Custom Tab. A window its page opens (a sign-in window) shows on top, up to 3 pages, and closes back to the page under it.
- Its pages go into the Profile's history, and its downloads, site permissions and Site settings are the Profile's. Page dialogs, file fields, sign-ins, downloads, fullscreen video and links for other apps work as in a Tab. A site's ask to show notifications is refused there; it is asked in the browser window. Leaving it while a fullscreen video plays floats the video in picture-in-picture, as in a Tab, and a locked Profile's lock closes when the person opens the floating window again.
- A Profile with its lock on shows only its name and "Unlock" until the person unlocks, and loads nothing before. Leaving the Custom Tab locks it again and unloads its pages, so no extension lists them; after the next unlock it loads the page it showed, without its Back and Forward pages. It stays out of the recent apps' previews (see "Locks").
- The app learns nothing about the Profile, its sign-ins or its lock. It gets no result and Okapi never calls it back. Its own item or button, when the person taps it, gets the address of the page on screen, nothing else. The Custom Tabs service, which apps bind to first, keeps only which app made each session, so when an app made its session there, only items that app made itself show. It refuses to load or preload a page ("may launch", prefetch), to open a message channel to a page, to take a file and to report what the page does. Headers, a referrer and other extras the app sends are ignored.
- At most 3 Custom Tabs or web app windows are open; a new one closes the oldest.

## Layout

The layout depends on window width, not device type. It switches live when the window resizes (rotation, split screen, folding), and Tabs survive the switch. Changing Android's dark mode, text size, bold text or language doesn't rebuild the window either: live Tabs keep their pages, their Back history and what was typed in them.

In both layouts, the address field shows a web page's site, not its whole address, until it is tapped. The site's registrable domain (who owns it, by the Public Suffix List) shows whole on one line. The part before it is cut first, from its start; then the owner's text gets smaller, down to 12dp whatever the font scale, so at 200% text a phone's field shows `wikipedia.org` for `fr.wikipedia.org`. Only an owner too long even then is cut from its start, keeping its end and public suffix. So `accounts.google.com.signin-verify.com` shows `…signin-verify.com`. A host is written left to right in every language, and a name that mixes scripts shows as the engine gives it, in punycode (`xn--pple-43d.com`). Tapping the field shows and selects the whole address. A screen reader always reads the whole address.

Back follows Android's predictive back gesture. While the person swipes back, an open panel (History, Bookmarks, Downloads, Settings and the pages under it) and the Tab Overview shrink with the swipe and show what Back leads to; letting go closes them, and giving up the swipe leaves them as they were. Sheets, such as the connection sheet and the Profile sheet, follow the swipe the same way.

### Sidebar (window width ≥ 840dp)

- An Arc-style vertical list that shows only the Active Profile's Tabs: its Pinned Tabs and Folders first, then its other Tabs. When a Tab out of view is selected, such as a new Tab at the end, the list scrolls to it.
- The Profile switcher sits at the bottom of the Sidebar. Choosing a Profile, or swiping between Profiles (toward the start edge for the next one), replaces the whole Tab list.
- The Sidebar can be collapsed to give the page the full width.

### Bottom Bar (window width < 840dp)

- A Safari-style address and search field along the bottom edge.
- The Active Profile's avatar sits at the left of the field. Tapping it opens the Profile sheet (switch, create, manage).
- While the person scrolls a page down with a finger, the bar slides down out of the way with it, and scrolling up brings it back, as in Chrome and Firefox. Let go halfway, it goes the rest of the way. The engine's dynamic toolbar keeps a page's fixed footer right above the bar as it slides, and once the bar is back all the way the page ends above it again, so the end of a page is never left under it. The bar stays while the person types in it, while Find in page, a page's question or a site's ask shows, on the Start Page, with the keyboard up, with a video in fullscreen and while TalkBack is on.
- A page can't hide the bar, or keep it hidden to show its own copy of the bar in its place: only a scroll the engine makes under the person's finger slides it, never one a page's script makes. The bar comes back at the person's next touch that the page takes for itself or that scrolls a part of the page, on a page with nothing to scroll, at a tap along the bottom edge where the bar belongs, and with each new page, address or Tab. `DynamicBarTest` drags real touches across pages that scroll themselves, go to their end, and stop the person scrolling once the bar is gone.
- Settings → Theme → "Address bar at the top", off at first, puts the bar along the top edge under the status bar instead, as Chrome on Android does, and the page starts under it; a backup carries the choice. Suggestions open below it, and it doesn't slide away, so a page has no bar to hide. `DynamicBarTest` checks that the page starts under the bar and that a drag leaves the bar in place.
- While the person types in the field, Back and Forward leave the bar, so the field's hint shows whole beside the QR code and voice buttons, in every language, on a phone 411dp wide. A test checks each language's hint.
- Swiping along the bar switches between the Active Profile's Tabs, in the order the Tab list shows them: toward the screen's start edge to the next one (to the left, or to the right in a right-to-left language). It skips what the list hides, as Chrome skips a collapsed tab group: the Tabs of a collapsed Folder, except the one on screen, and the Inactive Tabs. A tab overview button shows them all, with their number in a square that keeps its size at any font size.
- The Tab Overview opens with the selected Tab in view. Swiping a Tab's row to either side closes it, as its close button does.
- Its bar's grid button ("Show Tabs as a grid") shows the open Tabs as cards instead of the list, two or more to a row, as Chrome and Firefox do, and the overview stays the one the person picked last; a backup carries the choice. Each card shows the Tab's site mark, title and close button over a picture of its page, in the Tab list's order, collapsed Folders and Inactive Tabs included; bookmarks without an open Tab stay in the list. The picture is taken as the Tab Overview opens, waiting at most 0.3 seconds for it, and a second after a page loads, only while the grid is chosen. A Tab without one shows its site's mark.
- The pictures are kept in memory only, never on disk, 256 pixels wide, about 350 KB each, and at most 4 MB of them for each Tab the device keeps live (8 MB on a phone that keeps 2): past that the least recently shown go first. They go when Android warns that memory runs short, half of them when it runs low, with their Tab when it closes, and with the Profile. A picture shows only while its Tab still shows the address it was taken of. A locked Profile keeps none, and turning its lock on drops them. A Private Tab's card is named and pictured only while a Private Tab shows, as in the list, and its picture goes with it, or when the person leaves the app while Private Tabs lock. `TabsUiTest` checks a real picture and the Private Tab's card, and `BrowserStateTest` the locks. Its menu has "Close all Tabs", which asks first, then closes every Tab of the Active Profile, its Private Tabs and open Pinned Tabs included; Pinned Tabs keep their bookmarks, the web pages go on Recently closed (which keeps the last 10), and an empty Tab takes their place.

### Keyboard shortcuts

With a hardware keyboard, these work in both layouts, also while the page has the focus, and Android's shortcut list (Meta+/) shows them. They are Chrome's:

- Ctrl+T: New Tab. Ctrl+Shift+N: New Private Tab. Ctrl+W: close the Tab.
- Ctrl+Shift+T: open the Tab that just closed again, or else the newest of Recently closed.
- Ctrl+Tab and Ctrl+Shift+Tab, or Ctrl+Page Down and Ctrl+Page Up: the next and the previous Tab, round the list, in the order swiping along the Bottom Bar follows.
- Ctrl+1 to Ctrl+8: the Tab at that place in the same order, if there is one. Ctrl+9: the last Tab.
- Ctrl+L or Alt+D: the address field, with the whole address selected. In the Rail, which has none, it does nothing.
- Alt+Left and Alt+Right: Back and Forward. Alt means the left Alt: the right one is AltGr on many keyboards, which types letters.
- Ctrl+R or F5: Reload. Esc: stop loading, while the page loads; otherwise Esc goes to the page or the address field.
- Ctrl+F: Find in page. Ctrl+D: bookmark the page, or remove its bookmark, as the star in the page menu does. Ctrl+P: Print. These need a web page.
- Ctrl+H: History. Ctrl+J: Downloads. Ctrl+Shift+O: Bookmarks.
- Ctrl+= or Ctrl++, Ctrl+- and Ctrl+0: zoom the site in, out, and back to 100%, as Zoom in the page menu does (see "Zoom"). The number pad's keys work too.

Neither a page nor the keyboard app gets these keys: Okapi takes them before the keyboard app does. Behind a lock's screen they do nothing. `KeyboardShortcutsTest` presses them on a page that has the focus.

### Mouse

- Over a row of the Tab list, in the Sidebar and the Tab Overview, the pointer turns to a hand and the row is highlighted. The right button opens the row's menu, as holding the row does, without choosing the Tab. The middle button closes the Tab; on a Pinned Tab it closes its open Tab and keeps the bookmark. The left button chooses the row as a tap does.
- The mouse's Back button goes back, as Android's Back does, and its Forward button goes forward. Android sends Forward as a key, `KEYCODE_FORWARD`, which Okapi takes before the page, as it takes its shortcuts.

### Drag and drop

- Text or a link dragged from another app, in split screen or a window, and dropped on the address field goes as if typed and sent with Go: an address opens, other text is searched for.
- A link dropped on the page opens in its Tab. Anything else dropped on the page, such as a phrase dropped into one of its fields, goes on to the page.
- Only the dragged text is read. A dragged file, or a `content:` address another app holds, is never opened.

### Scan a QR code

- While the person types, a QR code button sits in the address field, on a device with a camera. It opens a screen of its own that shows what the back camera sees. Android is asked for the camera as the screen opens, the first time; if the person refuses, the screen says why it needs it and offers to allow it, in Android's settings once Android no longer asks.
- A code is read on the device, with the open-source ZXing decoder, from frames kept in memory only. Once one is read, the screen shows its text whole: "Open" for a web address, "Search" for other text, and "Scan again". Nothing opens until the person chooses; then it goes as if typed and sent with Go, in the Tab the scanner was opened from.
- Opened from a Private Tab, the scanner's screen can't be captured, as the browser window can't: no screenshot, and a blank card in the recent-apps list.
- The camera is closed when the screen goes, even when the screen goes while the camera is still opening.

### Page menu

The page menu ("More") is the same in the Sidebar, the Rail and the Bottom Bar:

1. A row of icons: Forward (only when the bar has no room for its own Forward button), Bookmark this page, Share and Reload.
2. **Page**: Copy link, Find in page, Add to reading list, Desktop site and Block fingerprinters (switches, which a screen reader reads as on or off), Zoom (see "Zoom") and Translate page (see "Translate pages") between them, Print, Save as PDF, Add to Home screen.
3. **Extensions**: each extension that is on and has a button for the page, with its badge, then "Manage extensions".
4. **Profile**: Move, Open in Profile.
5. **Browser**: New Tab, New Private Tab, Bookmarks, Reading list, History, Downloads, Settings, and "Set as default browser" while Okapi isn't.

Items that need a web page, such as Share and Find in page, are disabled on the Start Page. At twice the font size every row still shows in this order, and the menu scrolls (`PageToolsUiTest`).

## Pages

### Site permissions and Site settings

- A site that asks for the camera, the microphone or the device's location gets a prompt naming the site and what it wants: "Allow once", "Always allow" or "Block". In a Private Tab the prompt offers only "Allow" and "Block", and says the Tab forgets the choice (see "Private Tabs").
- Each Profile keeps its own grants, for each site (scheme, host and port). Allowing meet.google.com the camera in one Profile doesn't allow it in another.
- "Allow once" lasts until the page leaves that site or the Tab closes. "Block" stops the site from asking again; it gets a refusal at once. In a Private Tab, "Allow" and "Block" last only as long as "Allow once" does.
- Android is asked for its own runtime permission when a site the person allowed needs it and the app doesn't have it, never before. If the person refuses there, the site gets a refusal, and the prompt says how to allow it in Android's settings.
- For location, Okapi asks Android for precise location, and Android's dialog lets the person choose approximate instead.
- A site can only ask from a page the person is looking at. A site in a background Tab or an unloaded Tab gets a refusal.
- A video or sound with audio waits for a tap before it plays; one without sound plays by itself. "Sound autoplay" set to Allow for a site in a Profile lets that site's media play with sound by itself, in that Profile's Tabs and its Private Tabs.
- Settings → Site settings lists the Active Profile's sites that have a permission (camera, microphone, location, notifications), a sound autoplay, a pop-ups choice, a JavaScript choice, a Desktop site choice or a zoom. Each permission can be changed to Allow or Block, or reset, which makes the site ask again. "Reset all" resets every site of the Profile.
- The shown site's own settings, every one of them, set or not, can be shown on their own (`SiteSettingsForSite`): a permission without an answer says "Ask", sound autoplay and pop-ups say "Blocked", JavaScript "Allowed" and Desktop site "Off" until they are set.
- Deleting a Profile deletes its Site settings.

### Web notifications

- A site's page can ask to show notifications after a tap on it. The dialog says "Let example.com show notifications?" and that its notifications name the Profile and show while one of its pages is open, or at any time when push is on for the Profile, with "Allow" and "Block". Android is asked for its notifications permission only after "Allow". Each Profile keeps the answer with the site's Site settings, where it can be changed or reset; a blocked site gets a refusal at once and isn't asked again.
- A notification shows the site's title and text, and under them "example.com in <Profile>", with the site's icon and up to two of its buttons. On the lock screen it reads only "A site sent a notification". A tap, on it or a button, shows the Tab at the page that sent it, or another of the site's Tabs in that Profile, or opens that page in a new Tab there, and the page or service worker hears the click and which button. Swiping it away tells the page it was closed. A site's notification with the same tag replaces its last one, and one the page closes goes.
- The icon is fetched by the engine without cookies, only from the site itself or over https, at most 512 KB, within 5 seconds, and shown at most 256 pixels a side; a `data:` image is read on the device. Anything else shows no icon.
- A Private Tab is never asked and never shows one. A locked Profile's notification reads "A site in a locked Profile has a notification": no site, text, icon, button or Profile name. Turning the lock on changes the Profile's notifications already on screen the same way, quietly, and turning it off shows their text again.
- Blocking or resetting a site in Site settings, "Reset all", Clear browsing data's Site settings and deleting the Profile take its notifications back, and the engine's own answer follows.
- Without push, notifications come only from open pages (see "Push"). A notification left from an earlier run of the app goes at the next start, since a tap on it would have nothing to open.
- `WebNotificationsTest` asks, allows, checks the notification's text and lock-screen version, taps it from another Tab, blocks the site, and checks a locked Profile's and a Private Tab's. `NotificationSourceTest` checks which origins name a Profile.

### Push

- Push lets a site the Profile allows notifications notify while all its pages are closed, through UnifiedPush, without a Google service ([ADR 0013](adr/0013-web-notifications-and-push-without-google.md), proposed, [#35](https://github.com/cylim/android-browser/issues/35)). Okapi needs no library and no key, and contacts no push server itself.
- Settings → "Push" is off by default. Its dialog lists the UnifiedPush distributor apps installed, such as ntfy, and says that the distributor's server learns which sites send notifications, and when, but not what they say. With none installed it says to install one. Choosing a distributor shows the Profiles, each ticked at first, whose sites may push, and says that a locked Profile gets no push: a message for it is dropped, not kept for later. The Settings row names the distributor.
- A site's service worker subscribes through the engine. Okapi refuses, and the site falls back to notifications for open pages, unless a distributor is chosen and still installed, the Profile takes push and has no lock, and the Profile's Site settings allow the site's notifications. A Private Tab never subscribes.
- A subscription has a random token, a P-256 key pair and a 16-byte auth secret, which Okapi makes and keeps in its database. Okapi sends the distributor the token and the site's public key (VAPID), never the site's address, and names itself to it: with the protocol's `pi` extra, an empty `PendingIntent` whose creator Android names on every version, and from Android 14 also with `FLAG_SHARE_IDENTITY`. The distributor has 20 seconds to give an `https` endpoint, which goes to the site with the public key and auth secret.
- The private keys stay in Okapi's database, not in Android's keystore, as Firefox for Android keeps them in its push database and Chrome in its profile folder. They are in the app's private storage, which Android's backup and transfers never take (see "Data protection"), next to the cookies, which are worth more to an attacker than a key that only reads a site's notifications. A keystore key would still be usable by any code in Okapi's process, so it would protect only against someone who can read the app's files, who also gets every sign-in.
- The distributor delivers a message to Okapi's exported receiver. Okapi takes it only for a token it made and keeps, whose Profile is live, takes push, has no lock and still allows the site, from the chosen distributor when Android names the sender (Android 14 and later; before that the token alone vouches for it), when it is 1 to 4,096 bytes, within 20 messages a minute for the subscription and 60 for all, when its salt isn't among the last 64 the subscription took, and when it decrypts with the subscription's keys (RFC 8291, `aes128gcm`, `PushCrypto`). GeckoView passes messages to the service worker as they come, so Okapi decrypts them. Anything else does nothing visible, a message for a locked Profile too: it is not kept for later.
- The engine then wakes the site's service worker with the text, and it shows its notification as in "Web notifications". An extension that doesn't work in the Profile stops first, and starts again only once the notification shows (see "Works in"). The receiver keeps the process awake until then, or 8 seconds at most.
- A tap on a service worker's notification shows the site's Tab in its Profile, or opens the site's first page there: the engine names the worker's script as its sender, and Okapi never opens a script.
- The distributor hears that each message for a known token arrived. A new endpoint for a subscription tells its service worker that its subscription changed, and so does a registration the distributor ends.
- Turning push off or choosing another distributor ends every subscription; leaving a Profile out ends its own. Blocking or resetting a site's notifications, "Reset all", Clear browsing data's Site settings or cookies, and deleting the Profile end the site's or the Profile's subscriptions. Each end tells the distributor.
- Backups carry which Profiles take push, never the distributor, an app on this device, nor the subscriptions, whose keys never leave it.
- `PushTest` subscribes a real service worker through `TestDistributor`, a distributor app of the test APK's own, closes the page, and sees the pushed notification with its icon, its button and the click and swipe the service worker hears. A message for an unknown token, one changed on the way, one too large, one for other keys, one sent twice and one for a locked Profile show nothing, and a Profile left out unregisters. `PushCryptoTest` decrypts RFC 8291's example message, and `PushLimitsTest` checks the limits.

### File upload

- A page's file field opens Android's file picker. The picker shows the kinds of file the page accepts, and allows several files if the page does.
- When the page accepts images or video, the picker also offers "Take photo" or "Record video", which open the camera app. With `capture` set, the page still gets the choice, not the camera straight away.
- A photo or video the camera app makes is kept in the app's cache, where the page can read it. It is removed once a later page has loaded in the Tab, so the form that sent it is done, or when the Tab closes, and at the latest the next time the app starts, or for a Private Tab when its private session ends (see "Private Tabs"). So is a page's file that a save or a print left behind when Android ended the app mid-way.
- The engine reads only files on disk. A file chosen in the picker is copied into the app's cache first, under the name the picker gives it, and the copy is removed as a camera photo is. When the copy fails, as on a full device, the page gets no file and a message says so. A picker app can't hand the page a file of Okapi's own: a file on disk is taken only from the camera's folder, and not through a link or a `..` out of it.

### Fullscreen video

- A video's fullscreen button fills the whole screen with it and hides Android's status and navigation bars.
- On a phone the screen turns to match the video: a wide video shows in landscape, and a tall one in portrait, even with auto-rotate off. The orientation goes back to normal afterwards.
- On a large screen (600dp and wider, such as a tablet or an unfolded foldable) Android 17 ignores an app's orientation, so the video fills the screen the way the screen is held.
- Back, or the video's own button, leaves fullscreen.
- Leaving the app while a fullscreen video plays shrinks it to a floating window (picture-in-picture), shaped like the video. Closing the floating window pauses the video; opening it again brings the window back, and since the person had left the app, the locks that are on close (see "Locks").
- A page can make any of its elements fullscreen, itself included, and could draw a copy of the browser in it. So for 4 seconds a note over the top names the registrable domain of the page on screen ("example.com is full screen") and says that going back leaves full screen.

### Media playback

- A page that plays sound or video gets Android's media notification and the lock screen's controls: play, pause, and the seek and track buttons the page offers. A headset's buttons reach it too. The controls belong to the Tab whose page last started playing.
- The notification names what the page says it plays (the Media Session API), or else the page's title and site. A Private Tab's page is never named: the notification and the lock screen say only "A Private Tab is playing". A locked Profile's page isn't either: they say "A page is playing".
- While the page plays, the sound goes on with the screen off or another app in front. Other apps' sound pauses, and a call pauses the page. The notification goes when the page's media ends, or the Tab closes.
- A page that starts playing by itself while Okapi is in the background gets the lock screen's controls, but no notification, until the person opens the app again: Android lets an app keep playing in the background only from the moment the person was in it.

### Camera and microphone

- While a page uses the camera or the microphone, its Tab's row in the Tab list shows a camera or a microphone mark, read out as "Using your camera", "Using your microphone" or both.
- Each such Tab also has an ongoing notification, as in Firefox for Android: "Using your camera" over "example.com in <Profile>". A Private Tab's says "In a Private Tab" and a locked Profile's "In a locked Profile", with no site or Profile name; turning the lock on or off changes the notification at once. On the lock screen it says only which device is on.
- A tap on it shows the Tab in its Profile, behind the Profile's lock when it has one. "Stop" loads the page again, which ends every capture it holds, and the site's next ask in that Tab goes to the person even when the Profile allows it. The notification goes when the page stops recording or the Tab closes or unloads.
- The notification's intents carry a random key that only the app's process knows, so another app can't show or stop a Tab. `RecordingTest` checks the mark, the text, the lock-screen version, the locked Profile's and the Private Tab's text, and Stop.

### HTTP sign-in

- A site that asks for a username and password before it sends the page (HTTP authentication) gets a dialog that names the site and its realm.
- The fields are marked as a username and a password, so a password manager can fill them through Android Autofill.
- The dialog says when the last try was wrong, when the password goes out without encryption (plain `http`), and when a frame from another site asks from inside the page, naming both sites. A site that asks for a password alone gets no username field.
- Okapi never stores what is typed. Cancelling shows the site's own error page.
- The engine sends a sign-in again by itself only from the Profile it was typed in. Another Profile, or a Private Tab, gets its own dialog.

### Page dialogs

- What a page's scripts ask the person shows as a dialog: an alert, a question with OK and Cancel, and a line of text to type. Each names the site of the page on screen, not of one still loading, so a page can't pass its words off as Okapi's or another site's.
- A dialog from a frame of another site embedded in the page, such as an ad, names the frame's site. The engine puts the calling frame's origin in a script dialog's title ("The page at <origin> says:"), and Okapi reads it from there. A title with no origin in it ("This page says:") leaves the page's site as the name. "Don't let this site show more dialogs" still counts and stops the page's dialogs, its frames' included.
- A list field (`<select>`) shows its items in a dialog, grouped as the page groups them. A list that takes several items has checkboxes and OK.
- Date, month, week, time and date-and-time fields open Android-style pickers; "Clear" empties the field. A color field offers a set of colors and a color code.
- A page that wants to stop the person leaving (it may have unsaved changes) asks "Leave this page?". Reloading a page a form made asks before the form is sent again.
- When a site's alerts, questions or text prompts come one right after another (the third within 3 seconds of the one before it being answered), the dialog offers "Don't let this site show more dialogs". So does a page's first one after the page came back with its Tab, as after the app was restarted to get away from it. Once it's ticked, the site's dialogs are dismissed at once until the Tab shows a page of another site.
- Dismissing a dialog is the page's "Cancel". One question shows at a time, and only for the Tab on screen: a page dialog, a site's ask for a permission or for its cookies, a sign-in, a file field or a download offer. One that comes while another is open is dismissed or refused.
- A page can raise a question when it chooses, under a finger that was about to tap the page. So the yes of every such question (Allow, Always allow, Download, Open in another app, Sign in, OK on a question or a text prompt, Leave, Resend, adding or allowing an extension, Show and Always allow on a blocked pop-up) takes no tap for half a second after it shows, and again after its window gets focus back. Block, Cancel and Not now take a tap at once. With TalkBack on there is no wait: a tap only moves the focus there.
- A page's own Share button opens Android's share sheet with what the page shares.
- A popup a page opens without a tap stays blocked, with a bar that offers it (see "New windows").

### New windows

- A link that opens a new window (`target=_blank`) and a page's `window.open` after a tap open a new Tab of the same Profile, right after the Tab that opened it, and show it. From a Private Tab it is a Private Tab.
- It is a Tab like any other: it has its own address, progress, page menu and link menu, and its pages go into the history.
- It starts as an empty page that the page that opened it may write into. Until the address it asked for brings a page, its address field says `about:blank` and its dialogs name no site.
- When its page closes itself (`window.close()`), as a sign-in window does once it is done, the Tab closes and the Tab that opened it shows again. So does Back past its first page. It doesn't go on the Recently closed list.
- A window opened without a tap stays blocked, and a bar under the page says "Blocked a pop-up from example.com", as Firefox for Android and Chrome tell it. "Show" lets the engine open that pop-up as the page asked, as a new window. "Always allow" lets the site open pop-ups in the Profile from now on, in its Tabs, its Private Tabs and its Custom Tabs, and opens this one. A Private Tab's bar has no "Always allow", and a pop-up with no address of its own, an empty window the page would write into, has no "Show": "Always allow" loads the page again instead. The page gets no window back from its call either way; one the engine opens afterwards has the page as its opener.
- A page gets one bar: its later pop-ups neither replace it nor bring it back once the person closed or answered it, until the Tab shows another page. So a page can't keep the bar under the person's finger, and its buttons wait half a second, as in "Page dialogs". `NewWindowTest` checks the bar, its wait, Show and Always allow.
- Site settings list "Pop-ups" for each site, blocked until set, where they can be allowed, blocked or reset. Backups carry the choice.

### Error pages

- A page that can't be loaded shows Okapi's own page in the Tab: what went wrong in plain words (no connection, no such site, a connection that isn't secure, a site that refused, a dangerous site) and "Try again". The Tab keeps the page's address, and the Tab list shows its site, not the error.
- A dangerous site, reported by Safe Browsing, isn't opened. Its page offers only "Go back", which goes to the page before, or shows the Start Page in a Tab with no page before, such as one a link from another app opened.
- A site whose security certificate can't be trusted isn't opened. Certificates are checked against Mozilla's list of trusted authorities, which comes with the engine. Authorities installed on the device by the person or an employer aren't trusted.
- A person's own router, NAS or printer often signs its certificate itself, so the error page of such a device has a way past. It shows only for an address on the local network: a private IPv4 or IPv6 address, a loopback or link-local address, a name with no dot, or a name ending in `.local`, `.lan`, `.home.arpa`, `.internal` or `.localdomain`. A public site never gets one. The page's "Details" opens a dialog that says what is wrong with the certificate: expired, not valid yet, made for another name, signed by itself, or signed by an unknown authority. Its "Continue" takes no tap for half a second after the dialog shows. Okapi reads the certificate itself, in a request with no cookies, so the page's own script can't call up the dialog or answer it. A host the engine knows from HSTS never gets the way past, and neither does an error the engine marks as not overridable.
- The exception holds for that host and port in that Profile, or in that Private Tab's session, until Okapi ends. It is never written to disk or into a backup. While it holds, the address field says "Not secure" in the error color before the site, and the connection sheet shows the crossed-out lock.
- The engine keeps one list of certificate exceptions for all Profiles, so Okapi refuses a page load of an excepted host from any other Profile or Private Tab before the request goes out; that one gets its own error page and its own two steps. Every other request to the excepted host and port from another Profile or Private Tab, such as a page's image, script or fetch, is cancelled in the engine before it is sent, by Okapi's built-in extension, which sees each request's Profile. If that extension stops, the exceptions it gave end with it. `CertificatesTest` serves a real self-signed certificate on the device and checks the refusal, the two steps, the other Profile and Private Tab, and a picture that a page of another Profile or a Private Tab asks the device for.
- The error page is made by Okapi and needs nothing from the network. It takes the app's theme, dark or light, whether or not pages are darkened.

### Connection security

- The address field starts with a mark for the page's connection, in both layouts: a lock when the page and everything it loaded came over `https`; an info mark when the page came over `https` but loaded images or other files over plain `http`; and a crossed-out lock, read out as "Connection is not secure", for a plain `http` page, or an `https` page that loaded a script over `http`. An `http` page shows the crossed-out lock from the start of its load; an `https` page shows its lock only once the engine has checked the connection. A new address never shows the mark of the page before it. The mark belongs to the page on screen, as the address does: a load that brings no page leaves the page's own mark.
- The Start Page and pages that aren't on the web (`data:`, `about:blank`) have no mark. While the person types, the mark gives way to the text.
- Tapping the mark opens a sheet with the site's host, the connection in plain words (an `http` page warns not to type passwords or card numbers), the certificate's owner, issuer and expiry date when the site has one, and "Site settings", which opens the Profile's Site settings at that site. A Private Tab's sheet has no "Site settings", since a Private Tab remembers nothing for its sites.
- In a Private Tab the Private Tab mark comes first, then the connection's.
- Certificate Transparency: a certificate from a CA in Mozilla's root program must come with proof that it was logged publicly, or the page doesn't open. This is the engine's default on Android since Firefox 145, mode 2 of `security.pki.certificate_transparency.mode`, and `EngineProtectionsTest` fails if an engine update changes it. Chrome refuses such a certificate too, while its list of logs is less than 70 days old. The engine's list of logs is built into it and comes with each engine update, and Okapi's notice of an old engine (see "Browsing features") tells the person when that update is due.
- The sheet's "Clear cookies and site data" clears the site's cookies and what it stored (local storage, IndexedDB, caches and service workers), for the site and its subdomains, in the Tab's Profile only, as Firefox's "Clear cookies and site data" does. A dialog names the site and asks first. The page then loads again. Other Profiles keep theirs, and so do the Profile's Private Tabs. In a Private Tab it clears the site in the Profile's Private Tabs only. A Custom Tab's sheet has it too. The engine's own clearing is used, limited to the store's context; its network cache and HSTS clearing ignore the context, so Okapi leaves them out. `SiteDataTest` checks two Profiles and a Private Tab on one site, and `SiteSecurityUiTest` the dialog.

### Secure connections

- Every `http` address, in normal and Private Tabs, is tried over `https` first (the engine's HTTPS-First). A site that has no secure connection opens over `http`, which the engine falls back to by itself.
- That fallback is what Firefox and Chrome do, and it has their weakness: someone on the network who blocks a site's `https` makes it open over `http`, and the engine then keeps that site on `http` for 7 days. "Only secure connections" closes it.
- An address typed without a scheme, such as `example.com` or `nas:8080`, is an `http` address, so it gets the same: `https` first, and a site that only has `http` still opens. One typed with credentials (`name:secret@host`) goes to `https` only.
- Settings → "Only secure connections" is off by default. When it's on, a page opens only over `https` (the engine's HTTPS-Only): a site that has no secure connection shows Okapi's error page, which says so, with "Go back" and "Continue over http".
- "Continue over http" lets that site (scheme, host and port) open over `http` in the Tab's store, the Profile's own or its Private Tabs', until the app's process ends. Other Profiles and the Private Tabs still get the error page. GeckoView has no call for this, so Okapi's built-in extension gives the site the engine's own exception, the one Firefox's "Continue to HTTP Site" gives.

### Secure DNS

- Settings → "Secure DNS" is off by default: the engine looks up sites through the network's own resolver ([ADR 0011](adr/0011-secure-dns-through-a-chosen-resolver.md), proposed).
- Its dialog offers Off, Cloudflare, Quad9, NextDNS and Custom. Custom takes an `https` address with a host, and OK stays off until it has one. The Settings row names the provider, or a custom resolver's host.
- With a resolver chosen, the engine looks up every site through it, over `https`, for every Profile and for Private Tabs. When it fails, the network's own resolver answers, unless "Only use secure DNS" is ticked: then a page whose site can't be looked up through it doesn't load.
- The dialog says that the chosen resolver learns every site looked up, in every Profile.
- Search suggestions go through the engine's own network stack, as in Firefox for Android, so the chosen resolver looks up the search engine's host too, and with "Only use secure DNS" the network's resolver is never asked. `SecureDnsTest` checks it with a resolver that can't be reached.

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

### Bounce tracking

- The engine's bounce tracking protection only records bounce trackers, its release default and what Firefox for Android ships. It deletes nothing. A site that sets a cookie while it redirects the person on, and that the person never taps or types in, keeps its cookies.
- Why not purge them: staying signed in is what Okapi promises. A sign-in provider that a work app reaches only by redirect, never by a tap, counts as a bounce tracker 45 days after the person last used it there. A purge then deletes its session and its "trust this device" cookie, and the person has to sign in again with their second step at a moment nothing explains.
- Against redirect trackers, uBlock Origin stays on in every Profile and in Private Tabs. A redirect through a tracker on its lists, such as Peter Lowe's list or EasyPrivacy, never reaches the tracker, so it sets no cookie. Its privacy list names some known redirect links, such as Google's `/url?url=` links, which it skips to the address they carry without loading them. Okapi takes the tracking parameters off a link the person taps (see "Tracking parameters").
- A tracker on no list that only redirects keeps its cookie on its own site. It sees each visit that goes through it, as in Firefox for Android.
- The engine keeps only which sites bounced and when, on the device. It contacts nothing for it.
- `BounceTrackingTest` checks that Okapi only records, with the engine's purge timers at one second, and that the same test sees the cookie go once purging is on. It also checks that a redirect through `doubleclick.net`, on Peter Lowe's list, never reaches that server.

### Links to other apps

- A web address (`http` or `https`) always loads in the Tab.
- When the person taps a link to another site that an app opens, such as a video site's own app, the page loads in the Tab and the bar under it offers "Open" in that app, naming it when only one app opens it. A tapped link that reaches the site through redirects, such as a link shortener, or that loses a tracking parameter on the way, counts the same. An address the person typed doesn't. A browser never counts as such an app. Android lets an app open a site's links only once the app is verified or approved for that site. The bar stays while the Tab shows that site. In a Private Tab too, nothing leaves the Tab until "Open" is tapped.
- An `intent:` link whose data is a `file:` or `content:` address opens in no app, as in Chrome: the bar says that no app can open it.
- `tel:`, `mailto:`, `sms:`, `smsto:` and `geo:` links that the person taps go to the app that handles them at once.
- Any other scheme, `intent:` and `market:` links included, shows a bar under the page with an "Open" button. It names the app that would open the link when Android tells Okapi which one: Android hides most apps from other apps, so for many links the bar only says that the page wants to open another app. Nothing leaves the browser until "Open" is tapped. The bar goes when the page moves on.
- A link for another app that a page opens without a tap, such as a redirect to `tel:`, also waits for "Open", whatever its scheme. A web address opened without a tap still loads in the Tab.
- In a Private Tab, every link to another app waits for "Open".
- An `intent:` link may only open an app that accepts browsable links. Its component, selector, extras and flags are dropped. An `intent:` link for a web page that names no app loads in the Tab. Android hides most apps from other apps, so whether an app can open a link is known only once "Open" tries: if no app takes it and it names a web fallback address, the Tab loads that address, and otherwise the bar says that no app can open it.
- Only the link goes to the other app. The Profile, its cookies and the page's address do not.

### Link and image menu

Holding a link, an image, a video or an audio player opens a menu:

- On a link: Open in new Tab, Open in Private Tab, Open in Profile…, Copy link, Share link, Copy link text and Download link. Copy link text is offered only when the link has text, and Download link only for a web address, not a `data:` or `blob:` link.
- On an image: Open image in new Tab, Save image, Copy image, Share image. An image that is also a link gets both sets.
- On a video or an audio player that plays a web address: Open video in new Tab, Save video and Copy video address, or the same for audio. One that plays a `blob:` stream, as most streaming sites do, keeps the engine's own handling, since its address can't be opened or saved.
- Copy image and Share image fetch the image as the page would. An image that can't be fetched, such as one its site refuses to hand over, says so in a short message.
- "Open in new Tab" opens the address as a new Tab at the end of the Profile's Tab list and stays on the current Tab. A bar offers "Show" to go to it.
- In a Private Tab, "Open in new Tab" opens a Private Tab, "Open in Private Tab" is not offered, and "Open in Profile…" is hidden.
- "Save image", "Download link" and "Save video" work like a download from the page: they ask first, and they use the Tab's Profile.

### Share, Copy link and Print

- Share hands the page's address and title to Android's share sheet. Copy link puts the address on the clipboard. Both leave out its tracking parameters (see "Tracking parameters"). Nothing else from the page goes with them.
- Print lays the page out as a PDF, then opens Android's print dialog for it, which can also save the PDF. A page that can't be laid out says so in a short message.
- Save as PDF lays the page out the same way and saves it straight to the Downloads folder, named by the page's title, such as `Report.pdf`. It goes on the Profile's list of downloads, under the page's address, and a bar says once it is saved. From a Private Tab it is saved but not listed (see "Private Tabs"). Retry on a failed one opens the page again.
- A page's own Print button (`window.print()`) opens the same print dialog. A page that asks again while its dialog is open, or within 5 seconds of it closing, is ignored, so it can't hold the person in print dialogs.

### Find in page

- Find in page shows a field, a "N of M" count and up and down arrows, and highlights every match on the page.
- In the Bottom Bar layout the field takes the address bar's place: at the bottom, above the keyboard, or at the top when the address bar is there. In the Sidebar layout it shows as a bar across the top of the page, which moves the page down so no match hides under it.
- It closes with its own button, with Back, or when the page moves on.

### Desktop site

- "Desktop site" asks sites for their desktop version: the Tab sends the user agent of Firefox on a Linux desktop, and lays out a page that asks for the device's width as a desktop browser would.
- The Tab switches before a page of the site loads, including a link followed or a form sent to that site, and a new window of that site.
- The choice is remembered for each site, in each Profile, and shows in Site settings. It applies to every Tab of that Profile on that site.
- In a Private Tab the choice lasts until the Tab closes.
- Settings → "Desktop site everywhere", off by default, asks every site for its desktop version. A site set otherwise from the page menu keeps that choice. A choice the same as the setting isn't kept, so that site follows the setting when it changes. Turning it on or off loads the open pages again that it changes.

### JavaScript

- A site's scripts run until the Profile blocks them. Site settings list "JavaScript" for each site, "Allowed" until set, where it can be blocked, allowed again or reset. Backups carry the choice.
- A blocked site's pages load without running their scripts, as with "JavaScript" off in Chrome's site settings: the page shows its HTML and styles.
- The Tab switches before a page of the site loads, including a link followed, a redirect or a script on another site sending the Tab there, Back and Forward, and a new window of that site. A change in Site settings reloads each Tab of the Profile that shows the site.
- Every Tab of the Profile follows the choice: its Private Tabs, Custom Tabs and web app windows too. A Private Tab can't make a choice of its own. `SiteJavaScriptTest` checks a blocked site, another site, a script sending the Tab to the blocked site, Back to a page the back-forward cache can't keep, the reset, and a Private Tab.

### Text size

- Settings → "Use Android's font size" is on by default: pages' text follows the font size in Android's settings, and changes with it.
- Turned off, Settings → Text size scales the text of every page, from 50% to 200%. The default is 100%. A text size other than 100% chosen before "Use Android's font size" existed stays. It is one setting for all Profiles.
- Pinch zoom works on top of it, on every page, also one that asks not to be zoomed (`user-scalable=no`), as in Safari.

### Zoom

- Page menu → "Zoom" zooms the shown site: smaller and larger step through 50%, 67%, 75%, 80%, 90%, 100%, 110%, 125%, 150%, 175%, 200%, 250% and 300%, as in Chrome, and the percentage between them resets it to 100%. The menu stays open, so the page can be watched as it changes.
- It scales the whole page, text, pictures and layout, and the page reflows to its new width, as Firefox's zoom on a computer does. It works on top of Settings → Text size, and pinch zoom on top of both.
- The zoom is remembered for each site (scheme, host and port), in each Profile, with its Site settings, where a tap resets it. Every Tab of the Profile on that site takes it at once, without loading again. 100% keeps nothing. A backup carries it, and Clear browsing data clears it with the site permissions.
- In a Private Tab the choice lasts until the Tab closes. A Private Tab starts with its Profile's zooms.
- GeckoView 162 has no zoom call, and its `tabs.setZoom` for extensions is unsupported. Okapi's built-in extension sets the engine's own full zoom on the Tab's session as each page starts, since the engine keeps it from page to page; `ZoomTest` checks a site's zoom and that another site's page doesn't get it. Firefox for Android has no zoom for each site, only "Zoom on all websites", which lets pinch zoom work everywhere, as Okapi's does.

### Reader view

- When a web page looks like an article, as Mozilla's Readability (version 0.6.0, Apache 2.0, in Okapi's built-in extension) judges it once the page has loaded, the address field shows a book button, "Show in Reader view", in both layouts. In the Bottom Bar it takes the place of reload, which stays in the page menu and pull to refresh, so the site keeps its room. In the Rail, which has no address field, it shows once the Sidebar is expanded. Tapping it shows the article alone over the page: its site, title, byline, text and pictures, in the browser's theme colors, its text at the size Settings → Text size gives every page. The button, now "Close Reader view", or Back closes it, and the page beneath is as it was, never loaded again.
- The address field keeps the page's address and connection mark, since what shows is that page's article. A new page in the Tab, the page moving to another address, or its process ending closes Reader view.
- Find in page searches the article while Reader view shows.
- While Reader view shows, a button before its own, "Reader view options", opens a dialog with the font (with serifs, as at first, or without), the text size (70% to 200% in steps of 10%, on top of Settings → Text size) and the background: like the app, as at first, light, sepia or dark. Each choice shows in the article at once, from its top, and Settings keep it for every Profile; a backup carries it. `ReaderOptionsUiTest` and `ReaderPageTest` check this.
- The article comes from the page, so none of it is trusted. Three walls keep it in:
  1. The built-in extension reads the page in its own world, apart from the page's scripts, on a copy of the page that loads nothing, and keeps only plain text elements (paragraphs, headings, lists, quotes, tables, figures, code) with a few attributes. Scripts, styles, frames, forms, SVG, MathML, media and every event handler go; a link keeps only an `http` or `https` address or a `#` within the article, and a picture only a web address or an inline PNG, GIF, JPEG, WebP or AVIF.
  2. Okapi writes the page around it, the title, byline and site as text, and shows it in a session of its own with scripts off, as a `data:` page, whose origin is no site's. Its Content Security Policy allows only pictures, over `https` (also `http` when the page itself was) or inline, and its own style: no scripts, frames, forms, fonts or fetches.
  3. That session loads nothing but its page. A tapped link loads in the Tab, without its tracking parameters, like a link on the page; anything else, such as a refresh, is refused.
- `ReaderViewTest` shows Reader view an article that tries each of these, and checks that only its picture is asked for and the address stays the page's.
- In a Private Tab it works the same, in the Private Tabs' store, so its pictures stay in memory; nothing of it goes into the history or onto the disk.

### Translate pages

- The engine translates pages on the device, with Mozilla's language models ([ADR 0012](adr/0012-translate-pages-on-the-device.md)). The page's text never leaves it.
- When a page is in another language than the person's, which the engine finds from its `lang` and its text, a bar over the page says "This page is in French" with "Translate". The engine offers each site once while the app runs; page menu → "Translate page…" translates any page at any time.
- "Translate" translates at once when the models for the two languages are on the device. Otherwise, and always from the page menu, a dialog shows the languages to translate from and to, which start as the page's and the person's and can be changed, and the size of the models to download, "Translating downloads 23 MB of language models from Mozilla, once". Nothing downloads before the person taps Translate there, or ticks "Always translate" below.
- While the page is translated, a bar says "Translated from French to English" with "Show original", and the page menu's row reads "Show original". It loads the page again as it came. A translation that fails says "Couldn't translate this page".
- Settings → Pages → Translations lists every language the engine translates, with its models' size, and downloads or deletes them. "Delete all" deletes every model, also those a translation downloaded for one direction only. The models belong to the engine, so every Profile and Private Tabs use the same ones, and deleting a Profile leaves them.
- The dialog also has "Always translate <language>" for the page's language. With it ticked, the engine translates that language's pages as they load, in every Profile and in Private Tabs, and downloads its models the first time without asking again: ticking it is the person's yes. Settings → Translations lists these languages under "Always translated", each with a button that stops it. Settings keep the list, and a backup carries it. A Private Tab's dialog doesn't offer it, so nothing about a Private Tab's page is kept. `TranslateTest` ticks it for an Italian page, checks the page is translated as it loads, and that taking it off makes the engine offer the language again.
- There is no "Never translate this site". The engine keeps that as a permission of the site's, which GeckoView 162 can't name or remove (javap: `ContentPermission` maps the engine's `translations` permission to no type), so Clear browsing data couldn't take it back. The engine offers each site only once while the app runs, and the bar closes with one tap.
- In a Private Tab it works the same. Only the languages translated to are kept, the engine's last three, never a page or a site.
- On a device whose processor lacks WebAssembly SIMD, the engine can't translate, and the dialog and Settings say so.
- `TranslateTest` translates a Spanish page from the test's own server on the emulator, with models it downloads, checks the download's size before and none after, shows the original again and deletes the models. Its second test goes through the bar, the dialog with the size, the note and the page menu.

### Dark pages

- Settings → "Darken pages without a dark theme" is off by default. It applies only while the app's theme is dark.
- When it's on, pages are asked for their dark theme. A web page whose background is still light once it has loaded has no dark theme of its own, and Okapi darkens it: its colors are inverted, and its images and videos, background images from its style sheets included, are turned back so they keep theirs. A frame inside the page, such as a comment box or a form from another site, decides by its own background the same way: a light one is darkened, one with a dark theme of its own is left as it is, and a video player keeps its colors. A page that turns to a dark theme of its own after it has loaded, with a class or style on its `<html>` or `<body>`, is no longer darkened. Turning it on or off, or a change of the app's theme while it's on, reaches open pages at once, without loading them again.

### Pull to refresh

- Pulling down on a page that is scrolled to its very top reloads it. The engine tells, for each touch, whether the page takes it: a pull in a part of the page that scrolls by itself and can still scroll up, such as a chat's message list, scrolls that part, and a pull on a map or another part whose script takes the touch moves it. Neither reloads.
- Settings → "Pull to refresh" turns it off, for sites with their own pull gesture.

### Clear browsing data

- Settings → "Clear browsing data" clears data of the Active Profile only. It names the Profile.
- It offers checkboxes for: history, cookies and site data, cached files, site permissions with Desktop site and zoom choices, recently closed Tabs, and site icons. History and cached files are checked at first.
- It asks how far back, as clearing history does: "Last hour", "Today and yesterday" or "Everything", which is chosen at first. The time applies to history and recently closed Tabs only. The engine can't clear a Profile's cookies, cache, permissions or icons for a time, so those go from all time, and the dialog says so once one of them is checked with a shorter time.
- GeckoView's call that clears one Profile's store (`clearDataForSessionContext`) gives no word when it has finished, unlike the calls Firefox for Android and Brave clear data with, which report when they finish. The engine passes no callback to its own clearing service there (`GeckoViewStorageController.sys.mjs`), so Okapi can't wait for it, and a page loaded in the first moments after may still find something. A Profile that is deleted is forgotten only 10 seconds after the call, and a start before then clears it again, so a wipe that Android cut short is done again.
- With "cookies and site data" checked, the dialog warns that every Account signed in within the Profile will be signed out. It clears everything sites stored in the Profile's store: cookies, site storage, service workers, Cache Storage and its cached files, and the access to their cookies that embedded sign-ins were given.
- It doesn't clear the engine's list of sites that asked to be reached only over HTTPS (HSTS), which it keeps for each Profile on disk: GeckoView's call for one session context skips it, as it does in Firefox for Android. A site could read back a mark it set there, so the warning says the names stay until Okapi's storage is cleared in Android's settings. Deleting a Profile leaves them too, with the same sentence in its dialog; a deleted Profile's store is never reused, so no site can read them back. Observed on emulator-5560 on 2026-12-23: after a wipe, `SiteSecurityServiceState` still held the Profile's entries for `github.com` and its subdomains.
- "Cached files" clears the engine's cache of pages and images. Each Profile's cache is kept apart, so no Profile can read another's, but the engine can only clear it for every Profile at once. While it is checked, the dialog says so.
- "Site permissions" also turns "Block fingerprinters" back on for every site of the Profile. The engine keeps those exceptions apart from Okapi's Site settings, so Okapi ends each of the Profile's own; `FingerprintersTest` checks that another Profile keeps its.
- Site icons of the Profile's bookmarks and open Tabs are kept, as when history is cleared.
- Bookmarks, the reading list, downloaded files and Site Rules are never cleared here.

### Add to Home screen

- "Add to Home screen" asks the launcher to pin a shortcut to the page, with the page's title as its name and the site's icon (or its letter), marked at the lower left with the Profile's color and its emoji or initial. The launcher's own badge for the app takes the lower right. The launcher asks before it adds the shortcut.
- The shortcut opens the page in a new Tab in the Profile it was made in, which becomes the Active Profile. Site Rules don't apply to it.
- The shortcut carries only an id the app made. The address and the Profile stay in the app, so another app can't use a shortcut's form to open a page in a chosen Profile.
- Deleting the Profile disables its shortcuts. Tapping one then says "This Profile was deleted", and so does a shortcut the app no longer knows.
- The action is hidden in Private Tabs.
- A page whose manifest asks for a window of its own (`display` is `standalone`, `fullscreen` or `minimal-ui`) is installed as a web app instead: the page menu says "Install app" (see "Web apps"). The engine fetches a page's manifest from the page's own site once it has loaded.

### Web apps

- A **web app**'s Home Screen Shortcut opens it in a window and task of its own, the same task each time, apart from the browser window, in the Profile it was installed from. It opens at the manifest's start, named by its name (at most 64 characters), with its icon, the one closest to 192 pixels, fetched from the page as the page would, and its Profile's badge. A maskable icon is taken before a plain one and fills the launcher's shape; a plain one sits on a white square. Recents names it, in its theme color.
- The manifest comes from the site, so Okapi takes its start and scope only on the page's own origin, and a scope that doesn't hold the start becomes the start's folder. Its colors are made opaque, and an icon from another site isn't taken.
- On the app's own pages, those at or under its scope, the window shows only the app's name and a menu, in its theme color with black or white on it. Pages see `display-mode: standalone`. An app whose manifest asks for `display: fullscreen` gets the whole screen: Android's bars hide until a swipe from the edge shows them for a while, its own pages show no bar of Okapi's either, and pages see `display-mode: fullscreen`. A manifest's `orientation`, such as `landscape`, holds the window that way, also after a fullscreen video; `any` and `natural` follow the device. A page outside the scope, such as a sign-in on another site, shows the bar of a Custom Tab: close, the connection mark and the site. Close goes back to the app's start, or closes a window the page opened.
- The menu has Share, Find in page and "Open in Okapi", which opens the page on screen as a new Tab of the Profile and keeps the web app open.
- Everything a page can ask works as in a Custom Tab, and is refused where a Custom Tab refuses it (see "Custom Tabs"). Its pages go into the Profile's history.
- A locked Profile's web app shows only the Profile's name and "Unlock", and loads nothing before the unlock. Leaving it locks it again and unloads its pages; after the next unlock it loads the page it showed (see "Locks").
- The shortcut carries only its random id. A shortcut the app doesn't know, or one whose Profile was deleted, opens nothing and says "This Profile was deleted".

## Browsing features

- A page that has drawn stays on screen. Until a page's first frame, its place shows the window's surface color, never black. The engine draws into one surface per page view for as long as the view keeps its texture: GeckoView 162 took each frame of a TextureView for a new surface, so its compositor started over once a frame, and after a page stopped drawing the page could stay black for seconds. `PagePaintTest` checks both.
- History, bookmarks and downloads, each per Profile.
  - History keeps web pages the person goes to, not reloads, Back, Forward, or pages restored with a Tab. A redirect's stops on the way are left out, also for a Tab opened for an Incoming Link, a Home Screen Shortcut, Open in Profile or a Move: its visit is the page the link leads to, with that page's title. Each Profile keeps its latest 5,000 visits.
  - "Clear history" asks how far back, as Firefox for Android does: "Last hour", "Today and yesterday" (from yesterday's midnight) or "Everything", which is chosen at first. It clears the Profile's recently closed Tabs over the same time, and leaves its other Profiles alone.
  - A visit's remove button offers "Remove this visit" and "Remove every visit to this page", which removes the page's visits under any fragment (`#`) in one step.
  - History and bookmarks open in the page's place: beside the Sidebar, or full screen above the Bottom Bar layout.
  - The history lists every visit the Profile keeps, newest first, under a heading for each day: "Today", "Yesterday", then the date. Each visit shows its time. It reads 200 visits at a time as the person scrolls.
  - A search field at the top of the history shows only the visits whose address or title contains what is typed, ignoring case in every language Okapi ships, whatever the device's language: Turkish "I", "ı", "İ" and "i" are one letter, as are "Ü" and "ü" or "П" and "п". The address field's suggestions and the Tab search match the same way. Over 5,000 visits a search takes about 50 ms on the emulator. "Recently closed" is hidden while it has text.
  - Deleting a Profile removes its history, its bookmarks, its Folders, its reading list and its list of downloads at once. Downloaded files stay on the device.
  - A page can only offer a file: it downloads once the person agrees. The engine asks for it as the page would, with the Profile's cookies, and Okapi starts reading the file only once the person agrees; declining drops it. Okapi saves it to the device's Downloads folder and lists it at once, with its progress. A file that can't be saved at all says so in a bar. A Private Tab's download isn't listed, so a bar says once it is saved, or that it couldn't be.
  - A download goes on after the person leaves the app: a foreground service keeps the app running while files are written, for up to the six hours a day Android allows it, with a notification of the progress. At the first download Okapi asks Android whether it may post notifications; the download runs either way.
  - The progress notification has "Cancel" ("Cancel all" for several files), which stops and deletes what is being written, as removing it from the list does. The list then shows the file as removed.
  - When a file is whole, a notification says so, and tapping it opens the file. One that fails says so too, and says when the device's storage was full, which the list row says too ("Not enough storage"). A file that ends before the size the site gave is a failure, never a finished file: GeckoView already reports an HTTP/1.1 body cut short as an error (`RefetchedTest`), and Okapi checks the size as well. A body sent with `Content-Encoding` has no size to check, since its `Content-Length` counts the encoded bytes. Neither shows a file's name on the lock screen, and a file from a Private Tab or a locked Profile is never named in one: it reads "A file".
  - A download that fails, or that Android ends with the app, keeps what it got and stays listed as failed after a restart, with "Retry". Android removes such a file after a while if it is never retried, and it is listed as removed then. A Private Tab's download that fails is deleted at once, since nothing lists it to retry; one Android ends with the app is left unfinished, hidden from other apps, until Android removes it.
  - A running file from the web can be paused. A paused one keeps what it got and shows "Paused", and "Resume" is a retry. Pausing or cancelling closes the engine's stream at once, so a file whose connection stalled stops at once, not after GeckoView's 30-second read timeout (`RefetchedTest`).
  - A download that a broken connection stopped goes on by itself once Android names a network the default again, while Okapi's window shows and the file's Profile is the Active Profile, at most 3 times while the app runs, as Chrome resumes one. A paused one, one that failed for full storage, and one that failed before Okapi last started wait for the person.
  - A finished file's remove button offers "Remove from the list", which keeps the file, and "Delete the file", which deletes it from the device and takes it off the list. Okapi made the file, so Android asks no question. If the file can't be deleted, a dialog says that a file manager app can still delete it.
  - "Retry" fetches the file again in its Profile's own store, so the site gets the Profile's cookies. When the site gave the file an ETag or a date, the retry asks only for the rest (`Range` with `If-Range`) and goes on where the file stopped; a site that sends the whole file again replaces what was there. The row shows it running from the tap, and a second tap does nothing. A file a page made, or one the site doesn't send again (a form's file, an address that has expired), opens its address in a new Tab instead, where the site can offer it anew.
  - A file the page makes itself (a `blob:` or `data:` address) downloads the same way, with the name the page's link gives it (`download`).
  - A file keeps the name the site gives it, without folders, bidi controls (such as U+202E, which shows `invoice\u202Efdp.html` as a PDF), runs of spaces or a leading dot. When its extension says another kind of file than the site's content type, Okapi adds the type's extension, as Firefox does: `invoice.pdf` sent as HTML is saved and shown as `invoice.pdf.html`, since it opens as HTML. A generic type, such as `application/octet-stream`, leaves the name.
  - "Save image" fetches the image from the page, as the page would, once the person agrees. A bar says once it is saved.
- A PDF a site shows as a page opens in the engine's own PDF viewer, in the Tab. A PDF the site sends as a file to save is offered as a download, like any file.
- Protected video (DRM), as on streaming sites, plays without asking, through Android's own media DRM, in Private Tabs too. Firefox for Android asks once per site. Okapi doesn't, because a question on every streaming site is one people learn to tap through. The cost: the DRM provider's license server can tell the device apart, in every Profile and in Private Tabs, as the privacy policy says.
- Search: Google by default, and the engine can be changed in settings: Google, Bing, DuckDuckGo, Brave Search, Startpage, Ecosia, Qwant, or one of the person's own ([ADR 0010](adr/0010-more-search-engines-and-your-own.md), [ADR 0015](adr/0015-several-search-engines-with-keywords.md)). "Add a search engine…" takes any `https` search address with `%s` once, after the site, where the search goes (`https://kagi.com/search?q=%s`), a keyword, and optionally a suggestions address on the same site; the row names the engine by its site, with its keyword under it, and its edit button changes or deletes it. Deleting the chosen engine chooses Google. An engine of the person's own without a suggestions address is never asked for suggestions, so what is typed reaches it only on Go. A backup carries the choice and every engine of the person's own. Address-bar suggestions are on by default and can be turned off.
  - Every engine has a keyword: `@google`, `@bing`, `@ddg`, `@brave`, `@startpage`, `@ecosia` and `@qwant` for the built-in ones, and the person's own, one word without `@`, for theirs. No two engines share one. Typed first with a space after it, a keyword searches that engine once, and suggestions then come from that engine alone, for the rest of the text.
  - While a search without a keyword is typed, the list ends with "Search this time with" and a chip for every other engine; a tap searches it there, and the chosen engine stays.
  - Each suggestion, but an open Tab, has an arrow button at its end that puts its address, or its search, into the field to type on. A search named by its engine's keyword keeps the keyword. A long press on a page from the history, or the screen reader's action, removes every visit to it from the Profile's history.
  - While the person types, the address field offers up to 3 matching pages from the Active Profile's bookmarks and whole history, then searches the search engine suggests.
  - Pages are ordered first by how they match: a site that starts with the text (`git` for `github.com`, with or without `www.`), then a word of the site or the title (`google` in `mail.google.com`, `hacker ne` in "Hacker News"), then the text anywhere in the address or title. The scheme and `www.` alone match nothing, so `https` doesn't offer every page; typed with its scheme, the text is matched against the whole address. Among pages that match alike, the one visited more often and more lately comes first: the log of its visits, a bookmark counting as one more, halved for every 30 days since its last visit.
  - While the person types the start of a site that one of the offered pages is on, the field completes it to that site's name, the added part selected: `git` shows `github.com` with `hub.com` selected, and Go opens `github.com`. Typing the next letter of the completion keeps the rest of it; any other letter replaces it; backspace takes it away, and it doesn't come back until the person types on. Only text that can start a site's name (letters, digits, dots and hyphens) is completed, so text shaped like credentials, a search with a space and an address with a path stay as typed. A Private Tab completes nothing.
  - While the field holds nothing typed yet, and the clipboard holds text, the field offers "Paste and go", which opens what was copied as if it had been typed and sent with Go. In the Sidebar it sits above the Tab list, which stays in place. Okapi looks only at what kind of clip it is until the person taps, so Android's note that an app read the clipboard comes only then. A clip that the app copying it marks sensitive, such as a password, isn't offered. A Private Tab never offers it.
  - While the person types, a microphone in the field asks the device's own speech recognizer, the app Android names for it, and what it heard goes as if typed and sent with Go. Okapi hears nothing itself. Without a recognizer on the device the microphone isn't shown, and a Private Tab never shows it, since its words would go to another app.
  - Typed text goes to the search engine only when it would be searched for anyway and typing on can't turn it into credentials. An address, text shaped like credentials, or text with a colon before its first `/`, `?` or `#` (`admin:hunter2`, where an `@` may come next) is never sent. So a search with an early colon, such as `python: list comprehension`, gets only bookmark and history suggestions while it is typed, and Go still searches for it. The request carries no cookies. A Private Tab offers no suggestions at all.
- Safe Browsing: on by default and can be turned off. The change also reaches pages that are already open. Off, nothing goes to Google: pages aren't checked, and the engine no longer downloads Google's lists, which GeckoView's own switch leaves on. The engine still blocks requests from extensions Mozilla lists as harmful, a list that comes from Remote Settings. Downloaded files aren't checked, as in Firefox for Android: GeckoView keeps the engine's download check off, since it sends each file's hash to Google, and the setting's explanation says so. [security-observations.md](security-observations.md) records Google's own test pages stopped once the lists came.
- Theme: the device's, light or dark. It sets the browser's own bars and lists; pages keep following the device's setting, unless "Darken pages without a dark theme" is on (see "Dark pages").
- Settings open in the page's place, like history and bookmarks. Their sections, in order: Search engine, Safety (Safe Browsing, Only secure connections, Secure DNS, Push, Global Privacy Control, Hide cookie notices, Lock Private Tabs, Password manager), Theme (with Compact rows, Address bar at the top, Inactive Tabs, Close Tabs after 30 days, Language and Default browser), Pages (Android's font size, text size, dark pages, pull to refresh, Desktop site everywhere, Translations), Links from other apps, Extensions, then "Only in <Profile>" with the Active Profile's Site settings and Clear browsing data, then Sync, Backup and About.
- About shows Okapi's version and its engine's, and leads to the privacy policy and the source code, which open in a new Tab of the Active Profile, and to the open-source licenses: each library Okapi ships, with its license. The licenses of uBlock Origin and the Apache-licensed libraries show in the app; GeckoView's opens `about:license`, the engine's own page with its license and every notice it carries. The build fails when a library the app ships has no entry in that list.
- Okapi doesn't update itself. Once its engine is more than 28 days past its build date, which GeckoView's build ID carries, About says "The engine in this version was built on <date>. Newer versions with security fixes may be out." with "Get the newest version", which opens the latest release on GitHub in a new Tab of the Active Profile. A bar says the same at start, at most once every 7 days. Okapi asks no server for this: nothing leaves the device until the person taps. Mozilla has shipped a GeckoView build at most 19 days after the one before, so 28 days leaves a margin. Firefox and Brave for Android hear of a fix within days, because the Play Store updates them. Until Okapi is in a store ([#31](https://github.com/cylim/android-browser/issues/31)), a person who wants each fix at once follows the releases feed or adds the repository to Obtainium, as SECURITY.md says: Okapi itself contacts no server of ours, so it can't know of a release sooner than its engine's age tells it.
- Password managers work through the Android Autofill framework. Okapi does not store passwords itself. Settings has a "Password manager" row that names the Autofill service Android fills pages with, or says "None" and that sign-ins aren't saved. Tapping it opens Android's own list of password managers: "Passwords, passkeys and accounts" on Android 14 and later, and the Autofill service list before that. The row reads Android's choice again each time Okapi comes back. A Private Tab's page takes no part in Autofill: Android never hands its fields, or the site they are on, to the password manager, so it can't fill or save them there.
- Passkeys are not supported until the app is approved as a privileged browser ([ADR 0006](adr/0006-geckoview-as-engine.md)).

## Extensions

- People can add extensions that Mozilla has signed and that work in Firefox for Android ([ADR 0009](adr/0009-people-install-extensions.md)). The engine runs one set of extensions for the whole app, so an extension works in every Profile, and can read and change the pages of all of them as its permissions allow, until the person chooses its Profiles (see "Works in"). Okapi says where each one works wherever an extension is added or listed. An extension with the cookies permission reads the cookies of every Profile, sign-ins included, when it asks for all cookies, as most do; the add dialog says so. Its changes to cookies reach none of the Profiles, so a cookie cleaner deletes nothing there; its page in Settings says so. `ExtensionCookiesTest` checks both with the debug build's own extension.
- An update that an extension holds until the app's next start, as uBlock Origin does, says "Update ready. It applies the next time Okapi starts." on its row in the list of extensions, after the daily check too.
- Settings → "Extensions", or Page menu → "Manage extensions", lists them in the page's place, each with its icon, its version and a switch that turns it on or off. From the list:
  - "Find extensions" opens addons.mozilla.org's extensions for Android in a new Tab of the Active Profile. Its "Add to Firefox" button starts the install: Okapi hands the file to the engine instead of offering a download. An extension address the person types, or opens from another app, asks to install it the same way. An extension file that a page loads without the person's tap is dropped, also when a redirect sends it there and Okapi loads it again without a tracking parameter; `ExtensionInstallAskTest` checks each.
  - "Install from file" takes a signed `.xpi` file from Android's file picker. Okapi copies it to a file of its own for that install, which goes once the install ends, so a second file chosen meanwhile can't take the place of the first.
  - "Check for updates" asks every extension's update server, addons.mozilla.org for the ones from there, and says what happened: up to date, updated, ready at the next start (an extension may hold its update until then, as uBlock Origin does), or that it couldn't check.
- Before an extension is added, a dialog shows its icon and says where it comes from: "From addons.mozilla.org", or a warning that names the other site that offers it, or says that it is a file. It lists what it can do in plain words: every site or which sites, and permissions such as seeing the Tabs open in every Profile or reading browsing history. A site with a `*.` before it reads "example.com and its subdomains", and every site under a name that a registry hands out, such as `*.com` or `*.co.uk`, counts as every site. It also says what the extension says it sends its developer, and that it works in every Profile until the person chooses its Profiles in Extensions, or, with the cookies permission, that it can't be kept to some of them. "Run in Private Tabs" is off unless the person ticks it. An update that asks for more permissions, and an extension that asks for an optional one, ask first the same way.
- Tapping an extension opens its panel: its description and author, "On", "Run in Private Tabs", "Works in", "Extension settings" when it has a settings page, what it can do, and "Remove", which asks first and deletes its data.
- The page menu lists every extension that is on in the Active Profile and has a button for the shown page: its browser action, or a page action on the pages the extension shows it on. The item has the badge the extension gave that page, such as uBlock Origin's count of what it blocked, and is dimmed where the extension turned its button off for the page. Tapping one opens its popup for the shown page in a sheet, under the extension's name and where it works: "Works in every Profile", or "Works in" and the names of its Profiles.

### Works in

- "Works in" lists every Profile with a box each, all ticked at first: the extension works in every Profile, and in each new one. Unticking a Profile keeps the extension to the ticked ones, and a new Profile doesn't get it. The last ticked box can't be unticked, since an extension in no Profile is one that is off. Ticking every box again is every Profile, new ones too. uBlock Origin is in every Profile until the person unticks one.
- In a Profile it doesn't work in, the extension is off: it isn't in the page menu, its pages close, and its row in the list says "Not in" and the Profile's name. The person's own "On" switch stays as they set it. Private Tabs follow their Profile, and "Run in Private Tabs" still applies.
- GeckoView can't keep an extension out of one Profile, so Okapi turns it off and on as the Active Profile changes (ADR 0009). Before any page of a Profile loads, every extension that doesn't work there stops, and the page waits for the engine to say so. A page the person opens in a Tab while its saved page waits takes the saved page's place, and doesn't wait. When the person shows a Profile, the live Tabs of the Profiles that its limited extensions don't work in are unloaded first, and those extensions start once nothing of those Profiles is open: no live Tab, and no download still coming. A download that is tried again waits until its Profile is shown. A Custom Tab or web app window counts as its Profile shown while it is in front, and its pages count as live Tabs: while it is behind, they unload before an extension that doesn't work in its Profile starts, and they load again at the page it showed when it comes back. `WindowJoinsTest` checks that an extension limited to Personal sees nothing of Work's web app. `ExtensionProfilesTest` checks all of it with the debug build's own test extension, limited to Work: Personal's pages get none of its content scripts, and neither its requests, its Tabs nor a Personal download reach it.
- That has costs, which the panel states under the boxes: the extension stops while another Profile is shown and starts again when the person comes back, so a password manager may ask to be unlocked again; and showing one of its Profiles reloads the open pages of the others. Unloaded pages load again when shown, with their Back and Forward pages. On the emulator, showing Work with an extension limited to it takes about 0.4 s until the extension runs, of which 0.3 s is the wait after unloading. With nothing limited, a switch asks the engine nothing and waits for nothing.
- A page of the Profile on screen keeps the extension's limit after Okapi restarts, whatever state it ended in: the engine remembers what Okapi turned off, and the first page of a Profile turns off again what doesn't work there.
- An extension with the cookies permission can't be limited: when it asks for all cookies, the engine gives it the cookies of every Profile, live or not. Its panel says "It can read the cookies of every Profile, so it can't be kept to some of them. It works in every Profile." in place of the boxes, and the add dialog says so too. An update or an optional permission that would give a limited extension the cookies permission says that allowing it ends the limit. A backup can't limit one either: an import leaves out the limit of an installed extension with the cookies permission, as a backup made by hand might hold.
- A deleted Profile leaves the extensions limited to it; one left with no Profile works in none, and its panel says to tick one. Removing an extension forgets its Profiles.
- The limit doesn't cover what an extension kept while it ran in a Profile, which stays in its own storage, or what the person copies to Android's clipboard.
- An extension's settings page, and any page of its own that it opens, open in the page's place. Back shows the page before it, and Close closes them all. Their dialogs look like a page's. Their file fields open Android's file picker, and a file they make, such as an extension's own backup, is saved where the person chooses with Android's file picker. A web page that an extension opens, or that one of its pages links to, opens in a new Tab of the Active Profile. While a Private Tab is shown, or when the extension asks for a private one, it opens as a Private Tab and stays out of the history.
- Okapi checks for updates once a day, when the app starts or comes back to the front. A check that couldn't reach every extension's update server, such as one made offline, is tried again the next time the app comes to the front. An extension from addons.mozilla.org updates from there. One installed from a file may name its own update server in its manifest, and the check goes there.
- Okapi's backup holds no extensions or their settings. It holds the Profiles each extension works in, by the extension's id, so after "Replace" an extension added again works in the same Profiles. An extension limited here that the backup doesn't name works in no Profile after "Replace", as when its Profiles are deleted, and its panel says to tick one.

### uBlock Origin, installed by default

- On the first start, Okapi installs uBlock Origin from a signed copy in the APK, and lets it run in Private Tabs ([ADR 0008](adr/0008-ublock-origin-as-content-blocker.md)). It blocks what its filter lists name, such as ads, trackers and known malware sites. If the install fails, Okapi tries again at the next start, and pages load unblocked until then.
- On the first start it also turns on the regional list for the device's language, if it has one, and downloads it.
- After that it is an extension like any other: it can be turned off or removed, and a removed one isn't installed again. It updates from addons.mozilla.org.
- Its default lists are the ones uBlock Origin turns on for Android. All but AdGuard Mobile are inside it, so it blocks before it has downloaded anything. It downloads AdGuard Mobile soon after the first start.
- Its popup has the switch that turns blocking off for the page's site, the blocked count, and the element picker and zapper. Its settings page has its settings, filter lists, own filters, trusted sites, and its own "Back up to file" and "Restore from file".
- It can't tell which Profile a request comes from. Its trusted sites, filters and settings apply in every Profile it works in, which is every Profile until the person chooses some.
- It downloads list updates by itself, from each list's own servers (see the privacy policy). It checks every hour while the app runs, and fetches a list again once the list's own expiry has passed.
- After any start but the first, it holds a page's requests until its lists are ready. In the first seconds after the app's first install, while it installs and reads its lists, a page can load unblocked.
- The engine's own tracking protection blocks only fingerprinters and cryptominers (see "Fingerprinters and cryptominers"). Everything else a page loads is for uBlock Origin's lists to decide.
- So where uBlock Origin is off, removed, or not on in a Profile, pages there load their ads and trackers. Its page in Settings → Extensions says so under its switch, and so does the dialog that removes it. Okapi doesn't turn on the engine's own social and tracking content lists instead: GeckoView 162 has none of Firefox's SmartBlock stand-ins, so those lists would break the sign-in buttons and embedded logins that other sites use, and the engine's settings are one for every Profile. Each site's cookies stay apart in every case (see "Cookies").
- Settings → "Hide cookie notices", shown while uBlock Origin is on, opens uBlock Origin's page for its "EasyList – Cookie Notices" list. Its Subscribe button turns the list on, and uBlock Origin then hides cookie notices and consent walls on every site, in every Profile and in Private Tabs. Hiding a notice answers nothing for the person. The list is off until then: uBlock Origin takes no settings from Okapi, and GeckoView 162 has no cookie banner handling of its own ([ADR 0008](adr/0008-ublock-origin-as-content-blocker.md)).
- So that a person need not find that row, the Start Page asks once, while uBlock Origin is on: "Hide cookie notices?", with "Keep them" and "Hide them" side by side, as buttons of the same kind and size. "Hide them" opens the same page as the row. Either answer ends the offer for good; it is no setting, so no backup brings it back. A Private Tab's Start Page never asks. `StartPageUiTest` checks the two answers' sizes and that the offer goes once answered.
- No other extension is installed by default. ADR 0008 says which ones were considered and why.

## Backup

- Settings → "Export backup" saves every live Profile's name and look, bookmarks and Folders, reading list, history, open Tabs (address, title, scroll position, which is selected, which are Pinned Tabs and which Folder each is in), in the order of the Profile list and the Tab list, Site Rules and Site settings, with the app settings, the person's changes to the default list of Link Wrappers, the Profiles each extension works in, which Profiles take push, and each Profile's stable id for sync, to one file. The person picks the place with Android's file picker; Okapi sends the file nowhere itself.
- "Include history" is on at first. Turned off, the backup holds no history, so a backup that would be too large with it still fits. A backup larger than 16 MB isn't saved, and the message says to leave history out.
- A backup holds at most 100 Profiles, and each Profile at most 2,000 Tabs, 10,000 bookmarks, 1,000 Folders, 1,000 Site Rules, 10,000 Site settings and 10,000 pages on the reading list, with at most 1,000 changes to the Link Wrappers. Okapi saves no backup beyond these, and refuses a file beyond them as too large.
- Never in a backup: cookies, site storage and other web data, so no sign-in; push subscriptions and their keys, and the push distributor; Private Tabs; downloaded files and the list of downloads; recently closed Tabs; Home Screen Shortcuts; site icons; the reading list's copies of pages; extensions and their settings, such as uBlock Origin's filters and trusted sites.
- A backup is encrypted by default, with a password typed twice, of at least 8 characters: AES-256-GCM with a key derived by PBKDF2-HMAC-SHA256 (600,000 iterations). The dialog says that a forgotten password can't be recovered. Turning the password off saves plain JSON, and the dialog warns that anyone with the file can read it.
- Settings → "Import backup" opens a file with Android's file picker. An encrypted one asks for its password and says when it's wrong. The dialog then names the backup's Profiles and counts its bookmarks, visits and open Tabs, and offers two ways to import it, Merge first:
  - The sites the backup allows the camera, the microphone or location are named under "Also allow these sites", which is unticked. Unticked, either way of importing leaves those permissions out, so the sites ask again. A site's blocks, JavaScript blocks among them, its Desktop site and pop-ups choices and its zoom always come in.
  - **Merge** adds what is missing. Nothing here is changed or removed: a Profile keeps every visit it has, and only the newest incoming visits that fit under its limit are added. A backup Profile joins the Profile here with the same name, ignoring case; the others are added. A bookmark or Folder the Profile already has (same address, or same name), a visit at the same time, a Tab with the same address, a Site Rule's pattern, a site's setting or a page on the reading list stays as it is here; an added Tab becomes the Pinned Tab only of a bookmark the import added. The backup's own Link Wrappers for sites that have none here are added; the ones here stay as they are. The added Profiles and Tabs go after the ones here, in the backup's order. The Active Profile, the selected Tabs, the app settings and the Profiles each extension works in stay.
  - **Replace** deletes every Profile here, as deleting a Profile does, and adds the backup's Profiles with its settings, its changes to the Link Wrappers (none, when it has the default list) and the Profiles each extension works in; the backup's Active Profile becomes the Active Profile. The dialog warns that every Account will be signed out, and lists each app setting the backup sets otherwise, such as "Safe Browsing: Off", each installed extension it limits with the Profiles it works in then, such as "uBlock Origin: Works in Shopping", and the Link Wrappers when they change. The list is red when Safe Browsing goes off or uBlock Origin leaves a Profile. What no backup carries stays as it is here: the Push Distributor, the locks, Inactive Tabs and "Close Tabs after 30 days".
- The Profiles and what they hold are imported in one database transaction: all of it or none of it. Replace's app settings and the Link Wrappers are written right after. The file format is in [ADR 0007](adr/0007-backup-file-format.md). What Okapi wouldn't store itself is left out, such as an address that isn't a web address or an unknown Site setting. A Profile or Folder whose name is blank, or too long to shorten, gets the word for it in the app's language, such as "Profil" in German. A file from a later version of Okapi, or one that isn't a backup, is refused with a message. So is an encrypted file that asks for more than 2,000,000 PBKDF2 iterations, which would keep the phone busy for minutes. Okapi reads only a file's header before it knows the file is a backup, so a large file that isn't one can't fill the memory.

## Sync

Sync keeps a person's devices the same without a service of ours ([ADR 0014](adr/0014-sync-through-a-folder-the-person-picks.md), proposed). Each device writes one encrypted file to a folder the person picks, and reads the files the other devices write there. An app the person already uses carries the folder between devices, such as a cloud drive's app or Syncthing. Okapi contacts no server for it.

- Settings → Sync is off at first. Turning it on asks for this device's name, a passphrase typed twice, of at least 8 characters, and "Include history", off at first, then opens Android's folder picker. Every device needs the same passphrase. The dialog says that a forgotten one can't be recovered. When the folder already holds other devices' files and the passphrase opens none of them, sync stays off and the dialog says to type the one the other devices use.
- The passphrase is kept on the device, encrypted with an AES key in Android's keystore that never leaves it. If Android loses the key, as a new screen lock can make it, the dialog asks for the passphrase again. A backup never holds the passphrase, the folder or the device's name.
- What syncs, for each Profile without a lock: its name and look, its bookmarks and Folders, its reading list, its history when "Include history" is on, and its open Tabs, which the other devices show and don't open. Each Profile has a stable id, the same on every device; a backup carries it.
- What stays on each device: Private Tabs, which never reach the database, web data and sign-ins, Site settings, Site Rules, downloads, recently closed Tabs, Home Screen Shortcuts, site icons, push, extensions and the app settings. Whether a Folder is collapsed and which Tab is selected stay too.
- A Profile with its lock on takes no part: its device neither writes it to its file nor changes it from the other files. Turned off, the lock lets it catch up at the next sync.
- Okapi syncs when the app opens, when the person leaves it, after a change in the dialog, and on "Sync now". Android gives an app no word when a file in a picked folder changes.
- The History panel lists "Tabs on <device>" above "Recently closed", for the Active Profile, newest device first, while nothing is searched for. Choosing one opens it in the shown Tab.
- Each change to a thing wins over older ones, a delete included: a bookmark, a Folder, a page on the reading list, a visit, a Profile's name and look. A device's own change counts as later than every change it has read, even when its clock is behind. So clearing history on one device clears it on the others while history syncs. A delete is kept in the file as a hash of the thing's address, never the address, for 90 days, and longer while another device's file still holds the thing from before the delete, so a device away for months hears of it. A device remembers the newest delete it has let go of, and takes nothing older than that from a file, so an old copy of a file that a carrier app puts back brings nothing back.
- Two devices that never synced before and each have a Profile of the same name, ignoring case, join the two. Two Profiles of one name on one device stay two. At a device's first sync, what it holds that another device's file also holds takes the other device's version, so joining a folder adds what is missing and changes nothing on the other devices.
- A Profile deleted on one device stays on the others, since deleting it signs its Accounts out. The device that deleted it stops syncing it.
- A file that is half written, damaged, from a later version or under another passphrase is skipped and deletes nothing; the dialog counts such files. A file that asks for more key work than Okapi writes, 600,000 PBKDF2 rounds, is skipped the same way. One sync opens at most 16 other devices' files and reads at most 64 MB of them: first those of the devices it has merged, then the newest. So files that someone else who can write to the folder puts there cost a sync at most 16 keys, and can't keep a known device out. `SyncTest` checks this with 48 newer strange files. A removed folder, or one Okapi may no longer use, stops sync without changing anything, and the dialog says to choose the folder again.
- "Turn off sync" removes this device's file from the folder, so the other devices stop showing its Tabs, and forgets the folder and the passphrase. Nothing on any device is deleted. To change the passphrase, the person turns sync off on every device, then on again with the new one.
- Import backup can open a device's sync file, as it is an encrypted backup ([ADR 0007](adr/0007-backup-file-format.md)).

## Data protection

- `android:allowBackup="false"`, and `dataExtractionRules` exclude everything from cloud backup and device-to-device transfer. Session cookies must never leave the device, and a backup the person exports holds none (see "Backup"). `ManifestTest` checks both in the installed app.
- The engine keeps no form history. It would keep what people type into a page's forms for 180 days, every Profile's in one file that deleting a Profile or clearing its data can't reach, and Okapi never offers those entries. Okapi turns it off (`Engine.PREFS`) and deletes the file at every start, so entries kept before are gone too.
- A normal Tab's Back and Forward pages are kept on disk with only their addresses and titles, never form input or what a page stored (see "Tabs").
- The Tab Overview's pictures of pages are kept in memory only (see "Bottom Bar").
- The app has no telemetry and no crash-reporting SDK.
- The engine sends no telemetry and no crash reports: Okapi sets up neither in GeckoView.
- Logs never contain addresses, page titles or cookies in release builds. GeckoView's console output and debug logging are off, and release builds strip debug and verbose log calls, GeckoView's included.
- Okapi's own connections, search suggestions only, refuse `http://` except to the device itself, and keep nothing in the engine's cache. Pages don't go through them: the engine loads the `http://` pages people ask for, after trying `https` (see "Secure connections").
- A site's cookies reach the disk within seconds of being set, so a sign-in survives Android ending the app.
- Cookies follow Total Cookie Protection: a site embedded in another gets its own cookie jar there, so it can't follow the person across sites. Sign-ins still work:
  - A sign-in window a page opens and a sign-in page a site sends the person through and back get their cookies from the engine, as in Firefox.
  - An embedded site that asks for its cookies on the page (`document.requestStorageAccess()`, after a tap in it) gets a dialog: "Let <embedded site> use its cookies on <site>?", with "Allow" and "Block". The engine keeps "Allow" for that pair of sites in the Tab's store, the Profile's or its Private Tabs', and Clear browsing data takes it back. "Block", or dismissing the dialog, refuses this time only. Like a site's other asks, it shows only for the Tab on screen, one at a time (see "Page dialogs").
- WebRTC never gives a page the device's own addresses: a page sees each as a random name ending in `.local` (the engine's default).
- A page can't reach devices on the person's network or on this device, such as a router, a printer or a server on the phone. The engine asks first, and Okapi always refuses without asking the person: a page on the web that wants them is very rarely the person's own, and Firefox's prompt is one more question a page can raise under a finger. A site on the local network itself, opened by its address, still loads.
- Another site that a page loads something from gets only the page's origin as referrer, never its path or query (the engine's default, `strict-origin-when-cross-origin`).
- The engine uses Encrypted Client Hello when a site offers it, so the network doesn't see which site of a shared server a page is from. Recorded on 2026-12-23 with GeckoView 162 on the emulator: https://tls-ech.dev said "You are using ECH". `docs/engine-releases.md` has the check for each engine update.
- `NetworkProtectionsTest` checks the first three, so an engine update that changes them fails.
- The app asks Android for the camera, microphone and location permissions to pass them on to a site the person allowed (see "Site permissions and Site settings"). It uses only the camera itself, for the QR code scanner while its screen is open (see "Scan a QR code"), and keeps no picture.

### What the engine contacts by itself

With no page open, a fresh install contacts only these hosts in its first 10 minutes. The engine's own DNS log on emulator-5560 on 2026-12-23 shows them, and its log of each request sent, on 2026-12-24, names the same hosts in its `Host` headers, with no `Cookie` header ([#34](https://github.com/cylim/android-browser/issues/34)); the privacy policy names each one.

- `firefox.settings.services.mozilla.com`, `firefox-settings-attachments.cdn.mozilla.net` and `content-signature-2.cdn.mozilla.net`: Mozilla's Remote Settings, at the first start and then once a day. They carry revoked certificates (CRLite, OneCRL), intermediate certificates, blocked extensions, graphics driver blocks and the lists of tracker addresses the engine reads to label requests. Mozilla signs them; the requests carry no cookies and nothing about pages.
- `safebrowsing.googleapis.com`: Safe Browsing's lists, while Safe Browsing is on. Off, Okapi also turns off the engine's downloads of them (`Engine.GOOGLE_LIST_UPDATES`). `SafeBrowsingListsTest` runs the engine for 90 seconds after a page loads with Safe Browsing off and sees no update of Google's lists, then sees one come once it is on; without `GOOGLE_LIST_UPDATES` they come while it is off.
- uBlock Origin's filter-list servers (see "uBlock Origin, installed by default").

[security-observations.md](security-observations.md) records the engine's lookups over 4 minutes with Safe Browsing off and on, with the list updates made due at once, its lookups with its daily timers made due at once and the network changed, which reached only these hosts, and what Android's backup takes from Okapi: nothing.

Only once the person asks for a translation, or taps Download in Settings → Translations, the engine downloads that language's models and its translator from `firefox-settings-attachments.cdn.mozilla.net` (see "Translate pages").

Remote Settings stays on: it keeps revoked and intermediate certificates, the list of blocked extensions, Mozilla's list of harmful extensions and the tracker lists current, and every one of them comes from the same host, so turning one off would remove no contact. `ManifestTest#theEngineKeepsItsSecurityLists` fails when one is turned off.

Okapi turns off two things the engine would also contact (`Engine.PREFS`, checked by `ManifestTest`):

- The network checks: a plain-http fetch from `firefox-portal-detection.com` and DNS lookups of `example.org`, `cloudflare-dns.com` and `ipv4only.arpa`, at each start and network change. They tell the engine whether IPv4, IPv6 and DNS over HTTPS can work. Android already checks the network for every app, and Secure DNS works without them (`SecureDnsTest` runs with them off). The lookup of `cloudflare-dns.com` is only a DNS question to the device's resolver; no DNS over HTTPS is sent.
- The store listing of each extension from `services.addons.mozilla.org`, which Okapi never shows. Extensions still update from addons.mozilla.org once a day (see "Extensions").

## Out of scope for v1

Our own password manager, and passkeys.

Two features other browsers have are left out on purpose:

- **A news or content feed on the Start Page** ([#46](https://github.com/cylim/android-browser/issues/46)). A feed that Okapi picks needs a server that chooses content and learns who reads what, which [ADR 0002](adr/0002-no-proprietary-dependencies-or-telemetry.md) rules out. Feeds the person adds, such as RSS, would avoid that server, but each new Tab would then contact the feeds' hosts. Today the Start Page makes no network requests, so opening a Tab tells no one anything. Fetching them in the background instead needs a schedule, a per-Profile store and a fetcher of its own, the work of a feed reader, which several good apps already do. A site's feed or page can be a Pinned Tab, and its articles can go on the reading list.

- **Clear browsing data when the app closes.** Android tells an app neither reliably nor in time that it is being closed: swiping it out of the recent apps, and Android ending it for memory, give the app no moment to finish wiping a Profile's store, so a Profile's cookies could outlive a "quit" without the person knowing. Keeping the app running until the wipe ends would need a foreground service and a notification each time. Private Tabs are the reliable form of this: their store is in memory, and goes with the app whenever and however it ends (see "Private Tabs"). Clear browsing data clears a Profile at any time.
