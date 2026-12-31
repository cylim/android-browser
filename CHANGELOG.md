# Changelog

All notable changes to Okapi, a browser by JRNY, are listed here, grouped by version and then by pull request. Terms such as Profile, Tab and Move mean what [GLOSSARY.md](GLOSSARY.md) says they mean.

## 0.1.0 - not released yet

There is no release yet. Version 0.1.0 is what the app builds as today. It ships once Milestone 6 is done: a signed APK built by GitHub Actions and published on [GitHub Releases](https://github.com/cylim/android-browser/releases), and a check that the build meets F-Droid's requirements.

Everything below is new in 0.1.0, in the order it landed.

### Engine and build, 2026-12-23

- GeckoView 162 and uBlock Origin 1.78.2. A daily check opens an issue while Okapi ships an older one, and Dependabot now sees GeckoView.
- The APK is about 100 MB to download, down from 208 MB: its native libraries are compressed.
- Okapi no longer asks the device's font provider for an emoji font at start.
- Gradle checks every dependency against its SHA-256 hash. CI builds the release APK and checks that no debug log call is left in it.
- Compose is back at the version it was held at. A newer one left the page without room after the keyboard closed.

### Browsing in one Profile (Milestone 1, #1), 2026-11-16

- Load a page, go back and forward, reload, and stop loading.
- The address field loads an address or searches for the text. An address, or text shaped like credentials, is never sent to the search engine.
- Two layouts that follow the window's width: the Sidebar at 840dp and wider, which collapses to the Rail, and the Bottom Bar below that. They switch live when the window resizes.
- Sign-in popups open in the Tab's Profile, under a bar that shows the popup's own address.
- A Tab survives a crash of the page's renderer instead of closing the app.

### Profiles (Milestone 2, #2), 2026-11-16

- Create, switch, rename, recolor and delete Profiles. Each Profile keeps its own cookies, site storage, cache, site permissions and service workers.
- Deleting a Profile asks first and warns that every Account signed in within it will be signed out. The Profile disappears at once, and its web data is wiped at the next cold start. The last Profile can't be deleted.
- In the Sidebar, the Profile switcher sits at the bottom, and swiping across the Tab list switches Profiles. In the Bottom Bar, the Profile's avatar opens the Profile sheet.
- The Sidebar and the Bottom Bar take the Active Profile's color.

### Tabs (Milestone 3, #3), 2026-11-16

- Several Tabs per Profile. After Android kills the app, each Tab comes back with its address, title and scroll position.
- At most 5 Tabs are live at once, across all Profiles. The others reload when you open them.
- The Sidebar lists the Active Profile's Tabs. In the Bottom Bar, the Tab count opens the Tab Overview, and swiping along the bar switches Tabs.

### Move, Open in Profile and Incoming Links (Milestone 4, #4), 2026-11-16

- Move takes a Tab to another Profile. Only its address goes along, and the page reloads there. The Profile picker says what is lost before you choose.
- Open in Profile opens the Tab's address in another Profile and keeps the original Tab.
- A page menu ("More") in the Sidebar, the Rail and the Bottom Bar holds Move, Open in Profile and a new Tab.
- Okapi can be the default browser. An Incoming Link opens as a new Tab in the Active Profile, with a one-tap "Move to Profile…". Only `http` and `https` links are accepted.
- The menu offers "Set as default browser" while Okapi isn't.

### History and bookmarks (Milestone 5, #5), 2026-11-17

- Each Profile keeps its own history and bookmarks.
- History keeps the pages you go to, not reloads, Back, Forward or restored Tabs, and leaves out a redirect's stops on the way. A Profile keeps its latest 5,000 visits.
- Bookmarks and History open in the page's place: beside the Sidebar, or full screen on a phone. History can be cleared after a confirmation.

### Downloads (Milestone 5, #6), 2026-11-17

- A page can only offer a file. It downloads once you agree, in a dialog that names the file, the site and the size.
- Android's download service fetches the file with the Profile's cookies and saves it to the device's Downloads folder.
- Each Profile has its own list of downloads. A finished file opens, and a running one can be cancelled.
- A download that redirects to another site doesn't take the first site's cookies with it.

### Private Tabs (Milestone 5, #7), 2026-11-17

- Each Profile can open Private Tabs. They share one temporary web data store, apart from the Profile's own, and never write to history.
- When the last Private Tab of a Profile closes, its cookies and site storage are cleared. Private Tabs end when the app's window closes and are never restored.
- While a Private Tab shows, screenshots and the recent-apps preview are blocked. In the Tab list it carries a lock.
- A Private Tab can't be Moved or opened in another Profile, and never takes an Incoming Link.

### Settings (Milestone 5, #8), 2026-11-17

- Search engine: Google, Bing, DuckDuckGo or Brave Search.
- Suggestions while you type: pages from the Active Profile's bookmarks and history first, then the search engine's suggestions. Suggestion requests carry no cookies, and a Private Tab offers none.
- Safe Browsing can be turned off, and the change reaches pages that are already open.
- Theme: the device's, light or dark.

### Fixed (#9), 2026-11-17

- On a tablet in landscape, the on-screen keyboard no longer covers the New Profile dialog's buttons.
- With the keyboard up, the Sidebar's suggestions and Tab list end above it and scroll.

### Site Rules (#10), 2026-11-17

- A Site Rule sends Incoming Links for a site, optionally with a path, to the Profile you chose. `*` stands for anything.
- Site Rules live under Settings → Site Rules, where "Check a link" says which Profile a link would open in.
- After you Move an Incoming Link to another Profile, the page offers a rule with one tap ("Always").

### Pinned Tabs and Folders (#11), 2026-11-17

- A Profile's bookmarks are its Pinned Tabs, listed under "Pinned" above its other Tabs, in the Sidebar and the Tab Overview.
- A Pinned Tab is open while a Tab shows it and dimmed otherwise. Closing it keeps the bookmark.
- Folders group Pinned Tabs, one level deep. A Folder can be collapsed, renamed and deleted, and deleting it keeps its bookmarks.

### Styling (#12), 2026-11-17

- Each Profile picks one of 12 colors and a color strength: soft, medium or strong. While it is active, the Sidebar, the Bottom Bar and the Tab Overview are tinted with it, and switching Profiles glides from one color to the next.
- A Profile's avatar shows one of 8 icons or any one emoji.
- "Compact rows" in Settings makes every row of the Tab list one line.

### Site icons (#13), 2026-11-17

- Every row of the Tab list starts with its site's own icon, or the first letter of the site's name until the Profile has shown a page of that site.
- Icons are kept per Profile on the device. A Private Tab's icons are never kept, and clearing a Profile's history removes the icons it no longer needs.

### Drag to reorder Pinned Tabs (#14), 2026-11-17

- Hold a Pinned Tab or a Folder and drag it to a new place. Let a Pinned Tab go on a Folder to put it in, or drag it past its Folder's ends to take it out.
- Held without dragging, a row opens its menu, where "Move up" and "Move down" do the same.

### Start Page (#15), 2026-11-18

- A new Tab opens on a Start Page built into the app, with the Profile's Pinned Tabs and recent pages. In a new Private Tab, it says what Private Tabs keep apart and what they erase.

### The name Okapi (#15), 2026-11-18

- The browser is now called Okapi, after Pangolin was considered first and dropped. JRNY stays the maker's name. The launcher shows "Okapi", and the Google Play title will be "Okapi Browser by JRNY", always paired with JRNY in store text. The application ID stays `app.jrny.browser`, so an installed copy updates in place and keeps its Profiles. [ADR 0005](docs/adr/0005-product-name-okapi.md) says why.

### Fixed: suggestions and passwords typed before the `@` (#15), 2026-11-18

- While you type, text with a colon before its first `/`, `?` or `#`, such as `admin:hunter2`, is no longer sent to the search engine for suggestions, because an `@` typed next would make it credentials. Before, a pause before the `@` could send the password.
- A search with an early colon, such as `python: list comprehension`, now gets only bookmark and history suggestions while you type. Go still searches for it.

### Web capabilities (#18), 2026-11-18

- A site can ask for the camera, the microphone or your location. Okapi names the site and offers "Allow once", "Always allow" or "Block". Each Profile keeps its own answers, so allowing a site in one Profile doesn't allow it in another. A Private Tab only offers "Allow" and "Block", and forgets them.
- Android is asked for its own permission only when a site you allowed needs it and Okapi doesn't have it yet, never before. If Android refuses, Okapi says so and opens Android's settings for it.
- Settings → Site settings lists the Active Profile's sites with what each may use, where you can allow, block or reset each one, or reset them all. "Site settings" in the connection sheet opens it with the shown site first and all its settings, so you can block a site's JavaScript before it has any setting.
- File fields work: Android's file picker opens with the kinds of file the page accepts, and a field that takes photos or videos also offers "Take photo" or "Record video".
- A video's fullscreen button fills the screen, hides the system bars and turns the screen to match the video. Back leaves fullscreen.
- A site that asks for a username and password before its page (HTTP sign-in) gets a dialog that a password manager can fill. Okapi keeps nothing typed there.

### Links and files (#19), 2026-11-18

- A tapped phone, mail, message or map link opens its app. Any other link for an app, such as `intent:` or `market:`, shows a bar under the page with "Open", and nothing leaves the browser before you tap it. In a Private Tab every such link waits for "Open". Only the link goes to the app.
- Files a page makes itself (`blob:` and `data:` addresses), such as an exported CSV or PDF, are saved to the Downloads folder and listed with the Profile's downloads.
- Hold a link or an image for its menu: Open in new Tab, Open in Private Tab, Open in Profile…, Copy link and Share link; for an image, Open image in new Tab, Save image, Copy image and Share image. A Private Tab opens links only in Private Tabs.
- The page menu starts with a row of icons (Forward on narrow phones, Bookmark, Share, Reload), then Page (Copy link, Print), Profile (Move, Open in Profile) and Browser sections.
- Print opens Android's print dialog, which can also save the page as a PDF.

### Page tools (#20), 2026-11-18

- Find in page, from the page menu: it counts the matches and moves between them. On a phone it takes the address bar's place; on a tablet it runs across the top of the page.
- Desktop site, a switch in the page menu, asks a site for its desktop version and lays the page out at desktop width. Each Profile remembers it for the site, and it shows in Site settings. A Private Tab keeps it until it closes.
- Settings → Pages: text size for every page (50% to 200%), "Darken pages without a dark theme" while Okapi's theme is dark, and pull to refresh, which is on by default.

### Tabs and data (#21), 2026-11-18

- Closing a Tab offers "Undo" for a few seconds, which puts it back where it was. The last ten closed Tabs of each Profile are listed under "Recently closed" at the top of the history. Private Tabs and Pinned Tabs are never listed.
- Settings → Clear browsing data clears the Active Profile's history, cookies and site data, cached files, site permissions and Desktop site choices, recently closed Tabs or site icons, from all time. Checking cookies warns that the Profile's Accounts will be signed out.
- Add to Home screen pins the page to the launcher with the site's icon and the Profile's badge. It opens in that Profile, whichever Profile is active, and stops working when the Profile is deleted.

### GeckoView engine (#25), 2026-11-25

- Pages render in GeckoView, Mozilla's Gecko engine, inside the app, instead of Android System WebView ([ADR 0006](docs/adr/0006-geckoview-as-engine.md)). Each Profile is a GeckoView session context with the same name as before. Sites see Firefox for Android, and no request carries the app's package name any more.
- Deleting a Profile wipes its web data at once, as well as at the next cold start. Private Tabs keep their storage in memory, apart from site databases, which the engine keeps on disk encrypted until no Private Tab is open.
- Page dialogs: alerts, questions, typed answers, list fields, date, time and color fields, "Leave this page?", and a page's own Share button.
- Okapi's own error pages, with "Try again": no connection, no such site, a connection that isn't secure, a site that refused, and a dangerous site, which isn't opened.
- Downloads come from the engine with the page's Profile, and are written to the Downloads folder by Okapi, with their progress on the list.
- Dark pages no longer reload open pages, and darken a page only when it has no dark theme of its own.
- Cookies follow Total Cookie Protection, so embedded sites can't follow you from site to site.
- Protected video (DRM) plays, and a video without sound may play by itself.
- The APK is much larger: about 95 MB to download. Okapi now ships each GeckoView security release itself.

### Backup (#27), 2026-11-26

- Settings → Export backup saves every Profile's bookmarks and Folders, history, open Tabs, Site Rules and Site settings, with the settings, to a file you choose. It is encrypted with a password unless you turn that off. Cookies and sign-ins are never in it.
- Settings → Import backup brings a backup back. Merge adds only what is missing; Replace deletes the Profiles here and puts the backup's in their place.

### Link Wrappers (#29), 2026-11-26

- An Incoming Link through a Link Wrapper, such as Outlook's Safe Links or Google's `/url` redirect, is judged by the Site Rules by the address it carries. Okapi reads that address from the link and fetches nothing. When no rule covers it, a rule for the wrapper's own site still decides.
- The default list covers Outlook Safe Links, Google, Facebook, Messenger, Instagram, YouTube, Slack and LinkedIn. Settings → Site Rules → Link wrappers lists them, one per site, and they can be added, changed or deleted. "Use default list" undoes every change. Okapi keeps only the changes, so new default wrappers still arrive.
- A wrapper's site can't use `*` for part of the site's own name, such as `*.com`.
- "Check a link" names the address a wrapped link carries. "Always" after a Move offers that address's site, not the wrapper's.
- A backup holds the changes to the Link Wrappers. Merge adds the wrappers for sites that have none; Replace takes the backup's changes.

### Extensions and content blocking (#30), 2026-11-27

- Add extensions from addons.mozilla.org: Settings → Extensions → Find extensions, then "Add to Firefox". Install from file takes a signed `.xpi`. Before anything is added, Okapi lists what it can do and says it works in every Profile.
- Settings → Extensions, or Page menu → Manage extensions, lists them with a switch each. An extension's panel has Run in Private Tabs, its settings, what it can do, and Remove.
- The page menu lists every extension with a popup and opens the popup for the page.
- Okapi checks addons.mozilla.org for extension updates once a day, and when you tap Check for updates.
- uBlock Origin is installed on the first start and blocks ads, trackers and known malware sites, in every Profile and in Private Tabs. You can turn it off or remove it like any extension. It updates its lists from each list's own servers, which the privacy policy names.
- The APK is about 7 MB larger.

### Library, downloads, backup, settings and extensions, 2026-12-23

- Importing a backup names the sites it allows the camera, the microphone or location, and leaves those permissions out unless you tick "Also allow these sites". Replace lists the settings it changes, such as Safe Browsing.
- A backup can leave history out, so a large one still fits. Okapi refuses a backup with more than 100 Profiles, or an encrypted one that asks for more than 2,000,000 key iterations.
- Adding an extension says where it comes from, and warns when that isn't addons.mozilla.org. An extension that asks for every site under `.com` is listed as reading every site.
- History lists every visit a Profile keeps, not only the latest 500, under Today, Yesterday and each date, and has a search field.
- A download goes on after you leave the app, with a notification of its progress and one when it ends, which opens the file. A Private Tab's file is never named in them.
- A failed download stays failed after a restart and has Retry, which goes on where it stopped when the site allows it. The row runs again from the tap, and a second tap can't write the file twice. A Private Tab's download that fails is deleted, since nothing lists it.
- The Bookmarks panel has a search field, and each bookmark can be renamed or moved to a Folder from it.
- Settings → About shows the version and the engine's, the privacy policy, the source code and the open-source licenses. Settings are grouped by what they are for, and the Active Profile's own ones sit under its name.
- Okapi no longer opens the database on the main thread at start, so an update that migrates it can't delay the first frame.
- Page menu → Save as PDF saves the page to Downloads in one tap, on the Profile's list of downloads.
- A check for extension updates that fails offline is tried again when the app comes back to the front, not a day later.
- Tabs can be put in any order: hold one and drag it, or use "Move up" and "Move down" in its menu. Profiles move up and down from their row's menu. Undo puts a closed Tab back in its place, and a backup keeps both orders.
- Tabs you haven't looked at for 14 days gather under "Inactive" at the end of the Tab list, with "Close all". Settings → "Inactive Tabs" turns it off.
- "Lock this Profile" in the Profile editor, and "Lock Private Tabs when you leave" in Settings, cover a Profile or its Private Tabs once you leave the app, until your fingerprint, face or screen lock opens them. Nothing of a locked Profile shows meanwhile, in the app, the recent apps or a download's notification, and deleting it or exporting a backup asks first.
- A finished download's notification opens Okapi, behind its lock, instead of the file when the file belongs to a locked Profile or to Private Tabs that lock.
- The engine no longer checks the network at start, which looked up `cloudflare-dns.com` and fetched a page from `firefox-portal-detection.com`, and no longer fetches each extension's store listing. The privacy policy names every host a fresh start contacts (#34).
- The store kit, the README and the privacy policy describe GeckoView and Okapi's own downloads. CI fails if they name the old engine or Android's download service again.
- A download's name can't hide what kind of file it is: Okapi drops right-to-left override characters and runs of spaces from it, and adds the extension of the file's real type when the site's name claims another, so an HTML page sent as `invoice.pdf` is `invoice.pdf.html`.
- The engine no longer keeps what you type into forms. It kept every Profile's entries in one file for 180 days, out of reach of deleting a Profile; Okapi deletes that file at start.
- Opening a large file that isn't a backup says so instead of running out of memory.
- Safe Browsing off now stops the engine's downloads of Google's lists too, which went on before. Mozilla's block of harmful extensions stays on.
- Adding an extension says that it can read and change the pages of every Profile, not only see them, and one with the cookies permission says it reads every Profile's cookies. Its page says it can't delete them.
- Once its engine is old, Okapi says that newer versions with security fixes may be out, in Settings → About and in a bar at start once a week, with "Get the newest version". It asks no server. The website and SECURITY.md say how to hear of each new version.
- An extension update that waits for the next start, as uBlock Origin's do, says so on the extension's row.
- The website no longer says that nothing in one Profile is visible from another, since extensions work in all of them. Each of its protective sentences names the test that proves it, and the site's build fails when that test is gone.
- Clearing a Profile's cookies, and deleting a Profile, say that the engine still keeps the names of sites that asked for HTTPS only, until Okapi's storage is cleared in Android's settings. GeckoView can't clear them for one Profile.

### Browser chrome, 2026-12-23

- The address field shows whether the page's connection is secure: a lock, an info mark for `http` images in an `https` page, and a crossed-out lock for a plain `http` page. Tapping it shows the site, the connection, the certificate and the way to the site's settings.
- A Private Tab is marked with a crossed-out eye instead of a lock, so its mark never looks like a secure connection on an `http` page.
- The address field shows the page's site until you tap it, with the part that says who owns the site always in full, so a long look-alike name can't hide it.
- In a Private Tab, the keyboard is asked not to learn what you type in the address field, Find in page and the page's dialogs.
- Closing a Tab in the Tab Overview offers Undo there too. Undo and the other bars over the page are read out by a screen reader, and stay longer when Android's "Time to take action" asks for it.
- Changing Android's text size, bold text or language no longer reloads every open page.
- The selected Tab is ringed in the Profile's color, not only tinted. Orange and Cyan are a little darker, so text in them is readable. The Tab count stays in its square at large font sizes, compact rows' buttons are wider, the Profile editor's choices are 48dp and named in words, and the Desktop site switch says whether it is on.
- The Tab Overview opens at the selected Tab, a Tab's row swipes away to close it, and its menu has Close all Tabs, which asks first. The Sidebar scrolls to a Tab selected out of view, such as a new one. Swipes between Tabs and Profiles follow a right-to-left language's direction.
- Keyboard shortcuts work with a hardware keyboard, also while the page has the focus: Ctrl+T, Ctrl+Shift+N, Ctrl+W, Ctrl+Shift+T, Ctrl+Tab, Ctrl+Shift+Tab, Ctrl+L, Ctrl+R and Ctrl+F. Meta+/ lists them.
- A site whose only icon is an SVG now shows it in the Tab list. Loading another page of a site no longer writes its icon again or redraws the list.
- A Start Page with hundreds of Pinned Tabs opens as quickly as one with a few: it draws only the rows on screen.
- A Pinned Tab or Folder dragged to the top or bottom of the Tab list scrolls the list, so it can go anywhere in one drag.
- Unpinning a Pinned Tab offers Undo, which puts it back in its place and Folder.
- The address field's page suggestions come from the whole history, and the site you type the start of comes first, then the pages you visit most and most lately. Typing `https` no longer matches every page.
- The address field offers your open Tabs first, as "Switch to Tab", so a page already open isn't opened twice. With 8 Tabs or more, the Tab list and the Tab Overview have a field to search them.
- Typing the start of a site you have been to completes it in the address field, so Go opens it. Backspace takes the completion away. Private Tabs complete nothing.
- Settings → Search engine adds Startpage, Ecosia and Qwant, and "Your own…" for any `https` search address with `%s`, such as Kagi's. Your own engine gets searches only, never what you type before Go. A backup carries it.
- With text on the clipboard, the empty address field offers "Paste and go". Okapi reads the clipboard only when you tap it, never offers a copied password, and never offers it in a Private Tab.
- Holding Okapi's icon offers New Tab and New Private Tab, and a search widget for the Home screen opens a New Tab. Both open with the address field ready to type in.
- A microphone in the address field searches by voice through the device's own speech recognizer, where there is one. Private Tabs don't show it.
- Okapi is in the share sheet and in the menu of selected text ("Search in Okapi"), and takes other apps' web searches. A shared address opens as an Incoming Link, through the Site Rules; other text is searched for.
- Panels and the Tab Overview follow Android's predictive back gesture: they shrink as you swipe back, and stay if you give the swipe up.
- With a mouse, the Tab list's rows show a hand pointer, the right button opens a row's menu and the middle button closes its Tab.
- A link or text dragged from another app onto the address field opens or is searched for, and a link dropped on the page opens in its Tab.
- Behind a lock's screen, keyboard shortcuts do nothing, so Ctrl+W, Ctrl+Tab and Ctrl+R can't close, switch or load a locked Profile's Tabs. A New Tab from the launcher or the search widget no longer loads the page of the locked Tab it was opened from.
- The address field has a QR code scanner. It asks for the camera when it opens, reads codes on the device, and shows what a code says before anything opens. Over a Private Tab its screen can't be captured, and the camera closes when the screen goes.
### Page engine, 2026-12-23

- A page that shows dialog after dialog can't trap the person: from the third in a row, and from the first after its Tab comes back, the dialog offers "Don't let this site show more dialogs".
- A page that goes full screen is named over it for a few seconds, with how to leave, so it can't pass a copy of the browser off as Okapi.
- A link that opens a new window, and a page's `window.open`, open a new Tab right after the page's Tab, in the same Profile, in place of the popup over the page. It has its own address, menu, progress and history. A sign-in window that closes itself, or Back past its first page, shows the page that opened it again.
- When Android ends the engine's page process to free memory, a Tab loads its page again by itself once it is shown, with its Back and Forward pages, instead of saying "This page stopped working." A reload after a crash keeps them too.
- A Tab unloaded for the live limit keeps its Back and Forward pages while the app runs. They stay in memory only.
- A link from another app that redirects, such as a newsletter's click tracking, leaves the article in the history, with its title, not the tracking address.
- A page's own Print button opens Android's print dialog. A page that asks to print again right after is ignored.
- Pull to refresh no longer reloads the page when the pull scrolls a part of the page, such as a chat's messages, or moves a map.
- Copy image and Share image say so when the image can't be loaded, instead of doing nothing.
- "Go back" on a dangerous site's page shows the Start Page when the Tab has no page before, as when a link from another app opened it.
- Every `http` page is tried over `https` first, and opens over `http` only when the site has no secure connection. An address typed without a scheme still reaches a site that only has `http`.
- Settings → "Only secure connections", off by default, keeps `http` pages from opening. Their error page offers "Continue over http" for that site, in that Profile, until the app is closed.
- A site embedded in a page that asks for its cookies there now asks you first, with "Allow" and "Block". Sign-in windows and sign-in redirects still work without asking.
- Pages are told not to sell or share your data (Global Privacy Control), with a switch in Settings, on by default. Private Tabs always tell them.
- A tapped link or a redirect loads without the click ids sites use to follow you, such as `fbclid` and `gclid`. Copy link and Share leave them out too.
- Settings → "Secure DNS", off by default, looks up sites through Cloudflare, Quad9, NextDNS or a resolver you name, over https. "Only use secure DNS" never falls back to the network's resolver.
- A page that plays sound or video gets Android's media notification and lock screen controls, and keeps playing with the screen off or in another app. A Private Tab's page is never named there.
- A fullscreen video floats in picture-in-picture when you leave the app while it plays.
- Pages' text follows Android's font size, with "Use Android's font size" in Settings, on by default. Pinch zoom works on every page, also one that asks not to be zoomed.
- Site settings has "Sound autoplay" for each site: a site you allow plays its video and sound by itself.
- A tapped link to a site whose app you have, such as a video site's, offers "Open" in that app under the page. The page still loads in the Tab.
- Darkened pages keep the colors of pictures set as backgrounds by their style sheets, and a page that turns dark by itself after it loads is no longer darkened twice.
- Fixed: a page could raise a permission ask, a download offer or another question under a finger about to tap, and the tap answered yes. The yes of a question a page raises now waits half a second after it shows.
- Fixed: a page could put another site's address in the address field, in its dialogs and in the full screen note, with a load that never brings a page, such as a 204 response or a stopped load, or in a window it opened and wrote into. A load the page starts now shows its address only once its page arrives.
- Fixed: a fullscreen video could fall back to the page at once. The address field took the focus the page gave up, and its keyboard shrank the page, which ends fullscreen. The fullscreen video now keeps the focus.

### Page privacy and safety, 2026-12-23

- A locked Profile's page is never named in the media notification or on the lock screen, and a floating video opened again from picture-in-picture shows the lock's screen first.
- Settings → "Hide cookie notices" opens uBlock Origin's cookie notice list, where one tap on Subscribe hides cookie notices on every site.
- Fixed: a web page an extension opened while a Private Tab was shown, such as uBlock Origin's report form with the page's address, opened as a normal Tab and went into the history. It is now a Private Tab.
- Fixed: tapping Open for an `intent:` link to a file ended the app. Such a link now opens in no app.
- The engine blocks known fingerprinters and cryptominers in every Profile, as Firefox does. Page menu → "Block fingerprinters" turns that off for a site that breaks.
- Tests now hold the engine to what Okapi relies on: WebRTC hides the device's addresses, pages can't reach your own network, and other sites get only a page's origin as referrer.
- A Private Tab's photos and file copies for file fields are deleted when its last Private Tab closes, and Android's print notification names a Private Tab's page only "Okapi page".

### Security of the locks, 2026-12-24

- Fixed: an extension with access to Tabs, such as uBlock Origin, could list the addresses and titles of a locked Profile's live Tabs, and of locked Private Tabs, from another Profile. A closed lock now unloads the Tabs it covers. The Tab on screen keeps its page until the person switches away, so an unlock finds it as it was.
- Fixed: typing the address of an extension file (`.xpi`), or opening one from another app, didn't ask to install it. The engine reports such a load with no tap, and a new Tab's own empty page arrived after it; both made Okapi treat the file as one the page sent by itself. A file a page loads by itself is still dropped.
- Fixed: at a large text size on a phone turned on its side, a site's ask for the camera, microphone or location, and an embedded site's ask to use its cookies, cut off their text. The question and its explanation now scroll, and the answers stay whole below them.

### Extensions per Profile, 2026-12-24

- Settings → Extensions → an extension → "Works in" keeps it to the Profiles you tick ([#43](https://github.com/cylim/android-browser/issues/43)). It stops while another Profile is shown, and starts again in its own once the other Profiles' live Tabs have unloaded and their downloads have finished. Limited to Work, a test extension saw no page, request, Tab or download of Personal.
- An extension with the cookies permission can't be limited, because the engine gives it every Profile's cookies. Its panel and the add dialog say so.
- Backups hold the Profiles each extension works in.

### Security proofs, 2026-12-24

- Tests now hold the engine to keeping each Profile's connections and HTTP sign-ins apart, and [docs/security-observations.md](docs/security-observations.md) records that HSTS is kept for each Profile, that Android's backup takes nothing from Okapi, and that with Safe Browsing off the engine doesn't contact Google's list server.
- Fixed: Okapi's request for a page's icon on another origin carried the cookies of the page's host. It now carries none, and only the page's origin as referrer.
- Fixed: Retry on a download from a site that took more than 2 seconds to answer found no file and said it couldn't be had. The engine's first empty page in the retry's hidden session ended the wait early. It may also be why a test of the retry's cookies failed now and then.
- The privacy policy now says that search suggestions use your device's DNS even with Secure DNS on, as the Secure DNS dialog does, and no longer says that Okapi doesn't use DNS over HTTPS.

### Review of the security work, 2026-12-24

- Fixed: a page could raise the ask to install an extension by itself, by sending the person to an extension file through a redirect with a tracking parameter such as `fbclid`. Okapi loads such an address again without the parameter, and that load counted as the person's. It now counts as theirs only after a tap or their own load.

### Reading and Tabs, 2026-12-24

- Reader view: a book button in the address field shows an article alone, in the browser's colors and text size, with Mozilla's Readability. The article's HTML is cleaned and shown with scripts off, so a page can't run anything in it, and the address stays the page's. It works in Private Tabs too ([#40](https://github.com/cylim/android-browser/issues/40)).
- Reading list: page menu → "Add to reading list" saves a page to read later without pinning it, and "Reading list" shows each Profile's unread and read pages. Backups carry it.
- Zoom for each site: page menu → "Zoom" makes a site's pages smaller or larger, from 50% to 300%, and each Profile remembers it with the site's Site settings and in backups.
- Tabs in Folders: a Folder also holds open Tabs. Hold a Tab, then "Move to Folder…", or drag it onto a Folder. The Folder's menu → "Close its Tabs" closes them all and keeps the Folder. Backups carry it.

### Translations and notifications, 2026-12-24

- Translate pages on the device: a bar offers to translate a page in another language, and page menu → "Translate page…" chooses the languages. The page's text never leaves the device. The engine downloads a language's models from Mozilla only after you tap Translate, which shows their size first, and Settings → Translations downloads or deletes them ([#39](https://github.com/cylim/android-browser/issues/39), [ADR 0012](docs/adr/0012-translate-pages-on-the-device.md)).
- Web notifications: a site you allow, once per Profile with its Site settings, shows Android notifications while one of its pages is open. Each names the site and the Profile, a tap shows the site's Tab, a locked Profile's name nothing, and Private Tabs get none. Push without Google is proposed in [ADR 0013](docs/adr/0013-web-notifications-and-push-without-google.md) ([#35](https://github.com/cylim/android-browser/issues/35)).

### Custom Tabs and web apps, 2026-12-24

- Custom Tabs: a link another app opens as an in-app tab now shows over that app, in the Profile a Site Rule names, with the app's color and items, Share, Find in page and "Open in Okapi". The app learns nothing about your Profiles, sign-ins or locks, and can't preload pages ([#37](https://github.com/cylim/android-browser/issues/37)).
- Web apps: page menu → "Install app" on a site whose manifest asks for its own window pins it to the Home screen. It opens in a window and task of its own, in its Profile, with the app's name, icon and color and no address bar on its own pages. A page outside the app shows its site and a way back, and a locked Profile's web app asks for the unlock first.

### Fixed after review, 2026-12-24

- A collapsed Folder still lists the Tab on screen under it, so the shown Tab never disappears from the Tab list.
- On a phone, Reader view's button takes reload's place in the address field, so the site's name no longer wraps onto two lines. Reload stays in the page menu.

### After merging the security and content work, 2026-12-24

- Fixed: an extension kept to some Profiles saw the pages of a Custom Tab or web app window of another Profile, and a closed lock left a locked Profile's window live behind its cover, where an extension could list its page. The window's pages now unload once it is behind, before such an extension starts, and whenever its Profile's lock closes. They load again at the page it showed when it comes back, after the unlock for a locked Profile.

- Fixed: the page area could turn black for several seconds after a page had drawn, as on Wikipedia with the translate offer showing. The offer had nothing to do with it. The engine (GeckoView 162) took every frame the page drew for a new drawing surface and started over, about 130 times on a page that animated for 2 seconds; when the page stopped drawing, the last start could leave it black until something changed. Okapi now keeps the engine on one surface (6 or 7 starts per load), and a page that hasn't drawn yet shows the app's surface color.

- Fixed: a Folder that held only open Tabs was listed under "Pinned". It is now listed at the top of the Tabs, under their label, in the Sidebar and in the Tab Overview.

- Fixed: at 200% text the address field wrapped the site onto several lines. It stays on one line: the part before the site's owner goes first, then the owner's text gets smaller, down to 12dp.
- Print and Save as PDF have different icons in the page menu: Save as PDF shows a PDF page.

- Fixed: a backup made by hand could limit an extension with the cookies permission to some Profiles. An import now leaves that limit out, as the extension's panel does.

### Android 12 and memory, 2026-12-24

- Okapi runs on Android 12 (API 31) and later, no longer only on Android 15 and later ([#44](https://github.com/cylim/android-browser/issues/44)). On Android 12 a locked Profile is kept out of the recent apps by making its window secure, which also blocks screenshots while it shows, and notifications need no permission. CI runs the device tests on an Android 12 phone too.
- How many Tabs stay loaded now depends on the phone's memory: 2 to 5 instead of always 5. When Android warns that memory runs short, Okapi unloads the Tabs you aren't looking at, except one playing sound, and they come back with their Back pages when you open them ([#45](https://github.com/cylim/android-browser/issues/45)).
- On a tablet, "Paste and go" now sits above the Sidebar's Tab list. Before, a new Tab with something on the clipboard hid the Tab list behind that one row.

### Push, 2026-12-24

- Push without Google: a site you allow can notify you while its pages are closed, through a UnifiedPush distributor app you install, such as ntfy. Settings → Push is off until you choose the distributor and the Profiles whose sites may push. Okapi contacts no push server itself, and each message is encrypted to keys that never leave the device, so the distributor's server learns which sites notify you, and when, but not what they say ([#35](https://github.com/cylim/android-browser/issues/35), [ADR 0013](docs/adr/0013-web-notifications-and-push-without-google.md)).
- A message from another app, one sent twice, changed on the way, larger than 4 KB, beyond 20 a minute for a site, or for a Profile with a lock, a deleted one or one that no longer takes push, shows nothing. Private Tabs never subscribe. Backups carry which Profiles take push, never the subscriptions.
- Sites' notifications show the site's icon and up to two of its buttons, the page or service worker hears which button was tapped, and swiping a notification away tells it it was closed.

### Sync, 2026-12-24

- Sync without a service of ours. Settings → Sync writes an encrypted file for this device to a folder you pick, and reads the files your other devices write there. An app you already use, such as a cloud drive or Syncthing, carries the folder. Bookmarks, Folders, the reading list, Profiles' names and looks, and history if you choose, sync. The History panel shows the Tabs open on your other devices ([#38](https://github.com/cylim/android-browser/issues/38), [ADR 0014](docs/adr/0014-sync-through-a-folder-the-person-picks.md)).
- The newest change to each thing wins, deletes included, and a change made after reading another device's wins even with a clock behind. Profiles of the same name on two devices that never met become one. A half-written file, or one under another passphrase, is skipped and deletes nothing. A Profile with a lock and Private Tabs never sync. The passphrase is kept under a key in Android's keystore.
- Backups carry each Profile's stable id, so a backup restored on another device syncs with the same Profiles.
- Decided: the Start Page shows no news or content feed, not even feeds you add, so a new Tab still contacts no one ([#46](https://github.com/cylim/android-browser/issues/46)).

### Push and sync on Android 12, 2026-12-24

- Fixed: on Android 12 and 13, push could not start. Okapi named itself to the distributor only in a way Android 14 added. It now also sends the protocol's `pi` extra, which every version has.
- Fixed: on Android 12, every push message would have failed in the check that the sender's key is a point on the curve, which used a Java call that Android 13 added. Sync and site icons no longer use a stream call that Android 13 added either.

### Languages, 2026-12-24

- Okapi is in 18 languages: English, Spanish, Portuguese (Brazil), French, German, Italian, Dutch, Polish, Turkish, Indonesian, Vietnamese, Japanese, Korean, Chinese (Simplified and Traditional), Hindi, Arabic and Russian. Claude wrote the translations from the English. No native speaker has checked them yet, and CONTRIBUTING.md says how to correct one.
- Each language uses the same word for Profile, Tab, Private Tab, Pinned Tab, Folder and Site Rule everywhere, from the table in docs/translations.md.
- Settings has a Language row on Android 13 and later. It opens Android's language screen for Okapi, so Okapi can use a language other than the device's.
- Lists join the way the language joins them, such as "A、B、C" in Japanese, and counts use each language's plural forms. Times since the last sync are written by the device's locale.
- In Arabic the whole app is right to left, with Back and Forward mirrored. The address field stays left to right. Okapi's own error pages are right to left too.
- Long words at a large font size break between syllables, such as "Desktop-" and "Website" on two lines.
- A unit test checks that every language has every string, the same placeholders, the plural forms it needs and the app's name, and that the launcher shortcuts' names fit. Lint fails on a missing or extra translation.

### Final check of the merged app, 2026-12-24

- Fixed: Private Tabs signed themselves out when every one of them was unloaded: past the live-Tab limit on a phone with less than 4.8 GB of memory, after a memory warning, and when a closed lock unloaded them while a normal Tab showed. The engine empties the private stores once no private session is open. Okapi now keeps one session open for each store that still has Private Tabs. It loads no page, so an extension that lists Tabs sees an empty Tab, and it closes with the last Private Tab.
- Fixed: the address field's hint was cut off on a phone in every language, such as "Search or t…". While you type, Back and Forward now leave the Bottom Bar, and the hint is shorter: "Search or address" in English.
- The privacy policy, the website, the store listing and the Data safety answers now say what the merged app does: Android 12, Custom Tabs, sync, push, the reading list and extensions kept to some Profiles.

### Independent security review, 2026-12-24

- Fixed: a device that was away from sync for more than 90 days, or an old copy of a device's file that the carrier app put back, brought back bookmarks, Folders, reading list pages and visits deleted on the other devices. A tombstone now stays while any device's file still holds the thing from before the delete, and a thing older than every tombstone a device has let go of stays deleted.
- Search suggestions now go through the engine's network stack, as in Firefox for Android. With Secure DNS on, the chosen resolver looks up the search engine too, and with "Only use secure DNS" the network's resolver is never asked. They keep nothing in the engine's cache and follow no redirect.
- The Push dialog says that a locked Profile gets no push: a message for it is dropped, not kept for later.
- Fixed: a site's notification shown before its Profile's lock was turned on kept naming the site and what it said. It now changes to "A site in a locked Profile has a notification" once the lock is on.

### Whole device suite, 2026-12-24

- Fixed: Gboard could keep Ctrl+Shift+Tab for itself, so the previous Tab didn't open. Okapi now takes its keyboard shortcuts before the keyboard app sees them.

### Rescore, backups, sync and protections, 2026-12-24

- Fixed: a backup imported with Replace made an extension you had kept to some Profiles work in every Profile when the backup didn't name it. It now works in none until you tick one. The Replace dialog now lists each installed extension the backup limits, with the Profiles it works in then, and the Link Wrappers when they change. It turns red when uBlock Origin would leave a Profile.
- Fixed: Replace turned Push off, because it cleared the Distributor app chosen on this device.
- Sync opens at most 16 other devices' files and 64 MB in one sync, the devices it has merged first, and skips a file that asks for more key work than Okapi writes. A folder that someone else fills with files can't keep the phone busy at each start.
- Fixed: clearing a Profile's site permissions left "Block fingerprinters" off for the sites where you had turned it off. It now turns it back on there.
- The Safe Browsing setting now says that downloaded files aren't checked, as in Firefox for Android. Google's own test pages were seen stopped once the engine had Google's lists, and a test now holds the engine's Certificate Transparency enforcement, on by default since GeckoView 145.
- The website publishes `.well-known/security.txt`, which says where to report a security problem.
- Bounce tracking protection only records bounce trackers, as in Firefox for Android. Deleting their cookies signed people out of a sign-in provider they reach only by redirect. uBlock Origin still stops a redirect through a tracker on its lists before it reaches it.

### Rescore, history, downloads, bookmarks and search, 2026-12-25

- Fixed: the history search and the address field's suggestions missed pages whose title had a Turkish "İ" or "ı" in another case than typed. Case now never matters in any shipped language.
- Clear history, and Clear browsing data, ask how far back: the last hour, today and yesterday, or everything. Recently closed Tabs go over the same time.
- A visit's remove button can also remove every visit to that page at once.
- Downloads can be paused and resumed, and one that a broken connection stopped goes on by itself once the device is online again. The download notification has Cancel.
- A finished download's file can be deleted from the Downloads list.
- A download that fails because the device's storage is full says so.
- A bookmark's address can be changed, from the Bookmarks panel or its Pinned Tab's menu, and a Folder can be renamed or deleted from the Bookmarks panel.
- Fixed: cancelling a download whose connection had stalled left it running for up to 30 seconds. A file that ends before the size the site gave now always counts as failed.
- Several search engines of your own, each with a keyword and an optional suggestions address on its own site. A keyword and a space before a search, such as `@bing cats`, search that engine once, and while you type a search the other engines are a tap away.
- Each suggestion has a button that puts it into the address field to type on, and a long press removes a page from the history.

### Rescore, cookie notices, reading and settings, 2026-12-25

- The Start Page asks once whether to hide cookie notices, with both answers side by side.
- A page added to the reading list keeps Reader view's copy, which shows when the page can't load, as on a plane.
- Reader view has options, in the page menu: a font with or without serifs, a text size and a light, sepia or dark background.
- "Always translate" a language: its pages are translated as they load.
- A device test times the suggestions and the window's start with a full history, and fails when a history query reads the whole table.
- uBlock Origin's page in Settings, and the dialog that removes it, say that pages load their ads and trackers where it is off.
- A Profile or Folder whose name in a backup is blank comes back named in the app's language, not in English.
- The page menu shows each extension's badge for the page, such as uBlock Origin's count, and lists an extension whose button is a page action on the pages it shows it on.
- Settings has a "Default browser" row.
- Fixed: choosing a second extension file while the first one's install still asked could put the second in the first one's place.
- CI keeps a report of the lines the unit tests reach.
- Fixed: a page opened in a Tab just after switching Profile could be replaced by the page the Tab had before.
- "Close Tabs after 30 days" in Settings closes the Tabs you haven't looked at for a month and puts them on "Recently closed".

### Site controls, 2026-12-24

- A Tab whose page uses the camera or microphone shows a mark in the Tab list and an ongoing notification that names the site and Profile, or only "In a Private Tab" or "In a locked Profile". Its "Stop" ends the recording, and the site asks again before it records.
- A pop-up a page opens without a tap is still blocked, but a bar now says so, with "Show" and "Always allow" for the site in the Profile. Site settings list the choice, and backups carry it. A page gets one bar, which its later pop-ups can't bring back or move under your finger.
- The error page of a device on your own network with a certificate Okapi doesn't trust, such as a router or NAS, has "Details". They say what is wrong, and "Continue" opens the device in that Profile until Okapi ends. The device's page takes the error page's place, so Back doesn't lead to the error page. The address field then marks it with a red crossed-out lock, and says "Not secure" where the whole host fits beside it. Public sites and sites with HSTS still have no way past.
- The connection sheet has "Clear cookies and site data" for the shown site. It asks first, then clears the site in that Profile only, and other Profiles keep theirs.
- Site settings can turn JavaScript off for a site in a Profile. Its pages then load without their scripts, in the Profile's Tabs, Private Tabs and Custom Tabs, and backups carry the choice.
- Holding a link offers "Download link" and "Copy link text". Holding a video or an audio player offers to open it in a new Tab, save it, or copy its address.
- Fixed: password managers couldn't fill or save sign-ins in pages. Android asked them about a page's field without describing the page, because the app's own interface hid it. Okapi now describes the shown page's fields, so a password manager fills them and offers to save what was sent.
- A Private Tab's fields no longer go to the password manager at all.
- Settings has a "Password manager" row that names the one Android uses, or says there is none and opens Android's list to choose one.
- Custom Tab and web app windows count toward the number of live pages, and a window behind the browser unloads its page when memory runs short, then loads it again when you come back. On Android 14 and later, which no longer warns an app in front, the engine's page process ending now counts as that warning.
- Fixed: a tapped link that reached an app's site through a redirect, or lost a tracking parameter such as `fbclid`, didn't offer the app.
- Settings has "Desktop site everywhere", which asks every site for its desktop version, except a site set otherwise from the page menu.
- A file handed to a page's file field, and its copy, is removed once a later page has loaded or the Tab closes, not only at the next start. A copy that fails, as on a full device, now says so.
- Fixed: with "Darken pages" on, a light frame inside a darkened page, such as a comment box, stayed bright white. Each frame now darkens by its own colors.
- An alert, question or text prompt from a frame of another site, such as an ad, names that site instead of the page's.
- The HTTP sign-in dialog says when the last try was wrong, when the password is sent without encryption, and when another site asks from a frame inside the page.
- Fixed: an error page was light in the dark theme unless "Darken pages" was on. It now takes the app's theme.
- Fixed: with a panel's list scrolled under its header, TalkBack took the lower part of the close button for the list. The device tests now run Google's Accessibility Test Framework over the main screens, at normal and 200% text, in both layouts.
- A fullscreen video in a Custom Tab or a web app floats in picture-in-picture when you leave, as in a Tab. Opening a locked Profile's floating window again asks for the unlock.
- Fixed: after you let a device's certificate through in one Profile, a page of another Profile or a Private Tab could still load images and scripts from that device. Those requests are now cancelled before they are sent.
- A web app that asks for the whole screen gets it, without Android's bars or Okapi's, and one that asks for an orientation, such as a landscape game, opens turned that way. A web app's maskable icon fills the launcher's shape.
- Fixed: with TalkBack on, closing a page right after a tap on it could freeze the app. A closing page is now taken out of TalkBack's reach before the engine closes it.

### Tabs, second pass, 2026-12-24

- Back and Forward work after Android ends the app. Each normal Tab keeps the address and title of up to 50 of its Back and Forward pages, never form input or what a page stored. Clearing the Profile's history removes them, and a Private Tab keeps none.
- One "Undo" brings back every Tab that the Inactive Tabs' "Close all" or a Folder's "Close its Tabs" closed. Before, it brought back only the last one, and past the 10 that Recently closed keeps, the others were lost.
- Fixed: swiping along the Bottom Bar and Ctrl+Tab went by the order the Tabs were saved in, not the Tab list's, so a Pinned Tab listed at the top came after the last Tab, and a swipe could land on a hidden Inactive Tab. They now follow the list and skip the Tabs it hides.
- Fixed: a Folder's Tab dragged onto a Tab that joined the Folder after the first touch left the Folder. A drag now judges where it lands by the list as it is.
- Fixed: a deleted Profile could keep site icons on the device: one its page still on screen reported after the delete, or all of them when Android ended the app in between. Such an icon is no longer kept, and each start removes the icons of any Profile that isn't live.
- The color strength chips wrap a long name at a large font size instead of cutting it.
- Orange, Amber, Green, Teal and Red are a little darker, so text and buttons in them reach 4.5:1 on a dialog's surface too, whatever the wallpaper makes it. `ProfileColorContrastTest` now samples the surfaces of every hue, light and dark, and the Tab list is checked with 500 Tabs.

### Tab Overview, Bottom Bar and shortcuts, 2026-12-25

- The Tab Overview can show its Tabs as a grid of cards with a picture of each page, as Chrome and Firefox do. It keeps the one you picked last. The pictures stay in memory only, a locked Profile gets none, and a Private Tab's shows only while a Private Tab is showing.
- The Bottom Bar slides away while you scroll a page down and comes back when you scroll up. A page's fixed footer stays above it. A page can't keep it hidden: the next touch the page takes for itself, a tap along the bottom edge or the next page brings it back.
- On a phone the address bar can sit at the top instead: Settings, Theme, "Address bar at the top". It stays in place while you scroll.
- Chrome's keyboard shortcuts: Alt+Left and Alt+Right, Ctrl+1 to Ctrl+9, Ctrl+D, Ctrl+P, Ctrl+H, Ctrl+J, Ctrl+Shift+O, zoom with Ctrl+=, Ctrl+- and Ctrl+0, F5, Esc to stop loading and Alt+D. A mouse's Forward button goes forward.

### Merged lanes and their reviews, 2026-12-25

- Fixed: a page that opened a window could send it to the error page's "Details", or "Continue over http", without the person's tap. Only a tap on the error page opens them now.
- Fixed: when Android ended the app while a page used the camera or microphone, its notification stayed, with the site and Profile in it. It now goes when the app starts again.
- Fixed: leaving the app, or a Tab unloading, within seconds of clearing the history could write the cleared Back pages to disk again, and an unloaded Tab could bring them back.
- Fixed: after many Tabs closed at once, a close in another Profile, or Android ending the app while "Undo" showed, kept more than 10 of them on "Recently closed" until the next close in their Profile.
- Turning on "Close Tabs after 30 days" asks first when it would close Tabs at once, and says how many. Its text now says that "Recently closed" keeps only each Profile's latest 10.
- Fixed: a reading list page with a long copy in Japanese, Chinese or another language of three bytes a character could crash Okapi when it showed the copy offline. Such a copy is no longer kept.
- Fixed: with an engine of your own chosen from before keywords, a search that began with its site's name, such as `kagi pricing`, lost that word. The chosen engine's own keyword now counts as a word of the search.
- Fixed: after one Profile let a device's certificate through, "Details" on that device's error page in another Profile, or in a Private Tab, sent the device a request. The details now show the certificate let through, and send nothing.
- Fixed: on a tablet, when more Tabs were open than stay loaded, Okapi could unload a Tab shown a moment ago, even a window a page opened, and keep one not shown for longer. The Sidebar's list of Tabs changed which counted as most recently shown. Now only showing a Tab does.

### Android 10 and the last scores, 2026-12-25

- Okapi runs on Android 10 (API 29) and later, as Chrome does, no longer only on Android 12 and later ([#44](https://github.com/cylim/android-browser/issues/44)). On Android 10 and 11 its colors are its own, cream and brown, since Android has no palette for apps there. A locked Profile's window is secure there, as on Android 12, and a link for another app goes to that app by name or to Android's chooser without the browsers.
- Matching history for the address field no longer takes over a second on Android 10 at 5,000 visits: Okapi looks up a page's title only for the pages it offers.
- "Send to device" in the page menu sends the page to another device that syncs. It travels in this device's encrypted sync file and opens there as a Tab of the same Profile at that device's next sync. Not from a Private Tab or a Profile with a lock.
- Allowing a site notifications in a Profile push doesn't reach shows a note that they come only while one of its pages is open, with "Turn on push", which opens the Push dialog.
- On Android 13 and later, allowing a site the camera or microphone also asks Android whether Okapi may post notifications, so the recording notification with Stop can show. It asks once, not on every later grant.
- Fixed: a lock turned on while a web app or Custom Tab of the Profile was open never reached that window, so in split screen it kept showing its pages. The window now follows the Profile's lock, and closes when the Profile is deleted. A web app behind the browser closes with its task, so its old picture leaves Recents. A Custom Tab behind keeps the calling app's old picture in Recents until you open that app.
- A site's service worker can open a page when you tap its notification (`clients.openWindow()`). It opens as a new Tab of the notification's Profile, never another's, and without your tap nothing opens. In a Profile with a lock it waits behind the lock.
- Fixed: on an Android 10 device without a fingerprint, face or iris sensor, Unlock did nothing, so a locked Profile stayed locked. It now asks for the screen lock's PIN, pattern or password.
- Fixed: a Tab sent from another device opened again 28 days later when that device's file still listed it. A sent Tab older than 14 days never opens.
- Fixed: "Close Tabs after 30 days" and Inactive Tabs counted from when a Tab was first shown, so a Tab kept on screen for weeks could close days after you left it. They now count from when it left the screen.
- Okapi's error pages take your Profile's color for their button and link, and the app's own background, light or dark.
- Clearing one site's cookies and data from the site sheet also reloads the Profile's other open Tabs on that site, so none of them stays signed in.
- Fixed: on a first join to a sync folder flooded with files, Okapi said "wrong passphrase" even for the right one. It now says the folder holds more files than it opens at once.
- Fixed: when the built-in extension stopped, it kept the certificate exceptions of Private Tabs. They now end with it.
- Fixed: Back to a site whose JavaScript is off, from the back-forward cache, left scripts on for the Tab, so a reload there ran them. The Tab now switches when the page shows.
- Fixed: on Android 10 and 11 the status bar came back after a menu or dialog closed, over Settings for one. It hides again.

### Proofs, accessibility and limits, 2026-12-25

- Unlock on Android 10 with only a PIN, pattern or password now has a test that types into Android's own PIN screen: the right PIN opens the Profile or its web app, and a wrong one or Back leaves it locked.
- A download that fills the device's storage has a test that really fills it: the row says "Not enough storage" and the notification says the storage is full.
- The app starts a little sooner: the files a page left in the cache at the last start are removed off the main thread. CI times every cold start against a budget, and fails a release APK that grows more than 5%.
- The handle on top of the Profile sheet, the site sheet and an extension's popup is 48dp wide, so it is as easy to tap as every other control. The accessibility checks now walk every screen with content in it, on the phone and the tablet, at 200% text, in dark theme and in Arabic.

### Ways out of a Private Tab or a locked Profile, 2026-12-25

- Fixed: a page's `intent:` link for a web page that named Okapi, or another browser, went out to Android and came back as an Incoming Link: out of a Private Tab, or into the Profile a Site Rule names. It now loads in the same Tab.
- Share and a page's own Share button leave Okapi out of Android's share sheet, and a Private Tab's menu of selected text has no "Search in Okapi". Both would have opened the text in a normal Tab.
- Settings → Site Rules no longer shows the rules of a Profile whose lock is closed. One line says how many there are, with Unlock. "Check a link" names only the Profile such a link opens in, and a new rule for one of their sites waits for the unlock.
- The add dialog for an extension names every permission Firefox warns about, `declarativeNetRequestFeedback` ("Read browsing history") and `userScripts` among them. A test reads the engine's own list and fails on a permission Okapi has no words for.
- Clearing cookies and site data loads the Profile's open pages again, so a page left running can't put back the sign-in or the id it held.
- Clear browsing data can clear the list of downloads. The files stay on the device.
- "Clear when Okapi closes", in the Profile editor and off at first, closes a Profile's Tabs and clears its history, cookies and site data, recently closed Tabs and list of downloads each time Okapi closes: with "Close Okapi" in the page menu, or a swipe out of the recent apps. If Android ends Okapi first, or the device restarts, the next start clears it before any page of it loads. Bookmarks, the reading list and Site settings stay. Such a Profile takes no part in Sync.
- On Android 13 and later, a Custom Tab stays out of the calling app's picture in Recents, so a lock turned on later, or a clear, leaves no page there.

### News of new versions, fingerprinting, sync with the app closed, 2026-12-25

- Settings → About → "Check for new versions", off at first, asks GitHub once a day while you use Okapi whether a newer version is out, with no cookies and nothing about you. About and a bar at start then name it, and say whether it has a newer engine with security fixes. Okapi never downloads it ([ADR 0016](docs/adr/0016-check-for-new-versions-on-request.md)).
- Without the check, Okapi says its engine is old after 22 days instead of four weeks: Mozilla has built a newer engine within 21 days every time since 2022.
- Okapi now names the engine's fingerprinting protection for ordinary Profiles, so an engine update can't drop it unseen: a canvas a page reads back differs by site and by Profile, a page sees no system bars, and touch points are rounded. A test checks that two Profiles read a canvas differently. Private Tabs keep the stronger protection.
- While sync is on, Okapi also syncs about every 6 hours with the app closed, through Android's job scheduler. A Profile with a lock or with "Clear when Okapi closes" still takes no part.

### Media, sign-ins and slow pages, 2026-12-25

- Unplugging headphones, or a Bluetooth headset going away, pauses the page that plays, so its sound doesn't move to the speaker.
- The media notification has Pause and Play on Android 10 to 12 too, and a tap on it shows the playing Tab in its Profile, behind the Profile's lock when it has one, not whatever Tab is on screen.
- Fixed: a page started playing during a call even when Android refused it the sound. It now waits.
- The HTTP sign-in dialog names its site to your password manager, so it offers the login saved for that site and saves a new one under it. In a Private Tab the dialog takes no part in Autofill.
- A site that asks for a certificate that identifies you opens Android's own chooser of the certificates on the device. Okapi keeps the choice for that Profile and host until the app ends.
- A page whose script runs so long that the page stops responding asks whether to wait or stop it. Before, the engine stopped it without a word.

### Autoplay, mouse links, push and saved pages, 2026-12-26

- Settings → Pages → Autoplay has Firefox for Android's four choices: allow audio and video, block them on mobile data only, block audio only (the default) and block both. A site's own Sound autoplay choice comes first.
- With no distributor app installed, Settings → Push says to install ntfy, which uses the ntfy.sh server, or Sunup, which uses Mozilla's push server, and opens the page of each in a Tab.
- A middle click or a Ctrl+click on a page's link opens it in a new Tab behind, in the same Profile, and from a Private Tab in a Private Tab. Before, the engine did nothing with either.
- "Save page" in the page menu keeps the page as it is shown, styles and pictures included, on the reading list, and shows it when the page can't load, in a copy that runs no scripts and loads nothing. Private Tabs can't save one, and Clear browsing data can remove them.

### Tab Overview grid, Select Tabs, Folder colors and Undo for a Move, 2026-12-25

- Select Tabs: pick several Tabs in the Tab Overview's list or grid, or in the Sidebar, from the overview's menu or a Tab's menu, then close them with one Undo, pin them, put them in a Folder or move them to another Profile. A screen reader hears each picked row as a checkbox, and Enter ticks it.
- A card in the Tab Overview's grid swipes away to close, opens the same menu as a row when held, and moves by dragging or with "Move left" and "Move right", which follow the screen in a right-to-left language.
- A Folder can have one of the Profile colors. Its icon, and the rows and grid cards of its Tabs and Pinned Tabs, show it. Backups and sync carry it.
- After a Move, a bar offers Undo. It closes the moved Tab and opens the original again where it was, in the Profile it was in. The original goes on that Profile's Recently closed list as the Move happens.
- On the Start Page, holding a tile offers Rename, Edit address, Move to Folder and Unpin, and holding a recent page removes it from the history.
- Fixed: moving a Tab up or down, or dragging it, put the Tabs the list hid, such as Inactive Tabs, and a Tab that opened meanwhile, at the top of the list. Every Tab not moved now keeps its place.
- A screen reader hears a Profile's colors, icons and emoji each as one group of choices, with each one's place in it.

### Custom Tabs, cookie notices and the Downloads list, 2026-12-26

- An app can open an ephemeral Custom Tab, as for a sign-in that must not stay. It gets a store of its own in memory, apart from the Profile and from every Private Tab, which no page uses again once it closes. As a Private Tab, it writes no history and can't be captured, and its menu offers "Open in Private Tab".
- An app can open a Custom Tab at a height it chooses, as a sheet over itself, at least half the window high. Okapi's handle over the site's name makes it full height and back, and dragging the sheet down closes it.
- The offer to hide cookie notices also shows once as a bar over a web page, after the third page in a run, for whoever never sees a Start Page.
- Fixed: when Android rebuilt the window while the app ran, the "Undo" for a closed Tab went before its time. It now comes back.
- With one Profile, the page menu's greyed "Move to Profile" and "Open in Profile" say they need a second Profile.
- Fixed: History kept heading yesterday's visits "Today" when it stayed open past midnight.
- Fixed: a page whose title or site name has a word that starts with what you type could be left out of the address field's suggestions among more often visited pages that only contain it.
- Fixed: right after a Profile switch, the Tab list could show the other Profile's Pinned Tabs for a moment.
- Fixed: an open Downloads list kept saying "Failed" while a download went on by itself once the device was online again. It now shows the download's progress.

### Review findings after the merge of four lanes, 2026-12-26

- Fixed: "Undo" after a Move deleted the moved pages when Clear browsing data had taken the originals off Recently closed in the meantime. The moved Tabs now stay, and clearing ends the offer.
- Fixed: once "Clear when Okapi closes" was turned off, the next sync deleted that Profile's cleared visits on every other device. They now come back from the other devices, and none is deleted.
- Fixed: with "Check for new versions" on, the daily answer of no newer version hid the notice that the engine is old. The notice now comes at 22 days either way.
- Fixed: a site's request for a client certificate that came while another question was open, or in a Tab that unloaded, got no certificate until Okapi restarted. It now waits for the person, and its Tab stays loaded.
- Fixed: a saved page kept what was typed into a field when the site wrote it into the field's markup, and style text with `</style` in it could end its element. Neither happens now.
- Fixed: an ephemeral Custom Tab lost its sign-in when Android unloaded its page for memory, wasn't covered by "Lock Private Tabs when you leave", and on Android 10 to 12 could be captured again after its Profile's lock was turned off.
- The texts no longer say a Private Tab's cookies are discarded when the Profile's last Private Tab closes: no page can reach them, and the engine drops them once no private page is open in the app.

### Second pass after the merge, 2026-12-26

- The certificate dialog no longer says the address field shows "Not secure", which a phone's field has no room for: it says a red crossed-out lock marks the site, and a screen reader now reads that lock as "Not secure".
- The connection sheet keeps "Clear cookies and site data" above Android's navigation bar, and a short note says when the data is gone.
- The Sync dialog names this device and the folder once sync is on. In "Send to device" the device names are in the text color, not grey.
- The Unlock button over a locked web app or Custom Tab window is in the Profile's color, not the app's. "Delete Profile" lines up with the editor's other text. The compact rows' explanation no longer names a size in dp.
- New proofs: each of these protections was taken out and its test failed: the locks of web app and Custom Tab windows, the relabel of a locked Profile's notifications, the extension gate's wait for a download, a Private Tab's link menu, the stop of a slow script in a Tab not on screen, and the reload of a Profile's Custom Tab and web app windows after its cookies are cleared. "Clear when Okapi closes" is now checked around a real process kill.
- A test now shows that a new Private Tab never sees the cookies the engine keeps in memory from the Profile's last one.

### Fourth walk and its review, 2026-12-26

- Fixed: when a site asked for a certificate that identifies you and you chose none, the page never loaded. It now loads without one, and every other site the page waits on gets the same answer, so you are asked once. Clearing a Profile's data, or ending its Private Tabs, makes the site ask again. Opening the connection sheet answers no site's ask.
- Fixed: a Custom Tab with its Profile's lock on unloaded its page while you picked a file, took a picture or chose a certificate, so the answer had nowhere to go. The page now waits behind the lock.
- Fixed: turning a Profile's lock on while its page played left the page's name in the media notification. It now says "A page is playing" at once.
- Fixed: a Custom Tab whose page was unloaded stayed open when Okapi closed and cleared its Profile.
- Fixed: a page saved to read offline kept the text of a mail being written in it, and the raw text of old `xmp` and `noembed` elements.
- Fixed: a link opened from another app into an empty Tab left the address field empty and focused, with no site and no connection mark.
- Fixed: after you turned "Clear when Okapi closes" off, a visit not cleared yet could come back on your other devices after one of them deleted it.
- Fixed: dragging a Tab in the grid, then closing or opening another Tab before letting go, put the Tabs back in their old order.
- Bookmarking a page from the page menu says the Tab is pinned, with Undo. Saving a page says where it went, with a button to the reading list, or why it wasn't saved.
- About says when Okapi last checked for a new version and found none.
- The Select Tabs bar names each action under its icon, and says why "Move to Profile" is greyed out with one Profile.
- The Tab Overview keeps its color behind the status bar, and a Custom Tab made full height gets status bar icons that show on its bar.
- Notes at the bottom put their button under the message at large text sizes. Labels are no longer hyphenated.

### Phone test suite after the fourth walk, 2026-12-26

- Fixed: a Tab opened at a link could put the keyboard up over its page. While the page waited to start, as it does for the Profile's extensions, the address field took it for an empty Tab and took the focus.

### Tablet test suite after the fourth walk, 2026-12-26

- Fixed: text typed in the Tab search stayed in the field after switching to another Profile, and filtered that Profile's Tabs.

### Android 12 test suite after the fourth walk, 2026-12-26

- Fixed: a video could leave fullscreen by itself a moment after it filled the screen, when the page had the focus, as it does after a tap. The page view the video left gave up the focus while it still held the page, and the engine ends fullscreen when its page loses the focus.

### Android 10 test suite after the fourth walk, 2026-12-26

- Fixed: with text on the clipboard, a new empty Tab hid the "Undo" for a closed Tab. "Paste and go" took the place of the note at the bottom until the offer ran out. The note now sits above "Paste and go".
- Fixed: on Android 10 a password manager wasn't told which site the HTTP sign-in dialog was for, so it couldn't offer the login saved for it. Android 10 drops a web domain given without its scheme.

### Fifth walk: bars, marks and screen readers, 2026-12-26

- Fixed: the offer "Always open ... links in ..." could take the place of a Move's "Undo" while the person reached for it, and a tap meant for "Undo" could land on "Always". A bar with "Undo" now keeps its place until its time is up, which counts from when it first shows; other bars wait, and a bar that takes another's place takes no tap for half a second.
- Fixed: at large text a bar with a long action broke its message inside a word, as "Open / ed in". The action goes under the message whenever the two don't fit, measured in each language.
- New: a crossed-out speaker in the address field when Autoplay kept a page quiet. A tap opens the site's settings, where its "Sound autoplay" is.
- New: a link for an app that isn't installed offers "Find the app" in the app store on the device, when the link names the app.
- New: YouTube's and Spotify's `si`, Instagram's `igsh` and X's `s` and `t` share ids come off their sites' links, as Brave and Firefox take them off.
- Fixed: at normal text size a dialog hyphenated a Profile's name ("Per-sonal"). Words are hyphenated only from 130% text on.
- Fixed: the notification and Private Tab permission asks put "Allow" and "Block" one above the other with a gap; they sit side by side where they fit.
- Fixed: the HTTP sign-in dialog's password field showed its placeholder in a monospace face.
- The Folder color dialog names the chosen color. A Tab showing the saved copy of a page that didn't load gets that page's title and picture.
- Screen readers: "Pinned", "Tabs" and "Inactive Tabs" in the Tab list are headings, and a grid card reads its title, site and place, such as "3 of 12".

### Everyday use in the fifth walk, 2026-12-26

- Fixed: history, bookmarks, open Tabs and the inline completion waited for the search engine's suggestions, up to 3 seconds on a slow network, so Go could search for "git" instead of opening github.com. They show at once, and the engine's searches join at the far end when they come. Over a Bottom Bar at the bottom the list now starts at the bar, as in Firefox, and "Search this time with" sits next to the field, so no row moves under the finger.
- Fixed: the page menu's filled star and Ctrl+D removed a bookmark with no word and no "Undo", losing its name and Folder. The bar "Unpinned ..." offers "Undo", which brings it back with its name, Folder and place.
- Fixed: "Retry" on a download with no connection opened its address in a new Tab, and so could the download going on by itself after a network change, with no tap. A site that can't be reached opens nothing now, the row says "Connection lost", and the file goes on once the device is online. Only a tap opens a Tab, for a site that sends a page instead of the file.
- New: the list of downloads is grouped by day, as the history is.
- New: "Pause" on the notification of a file being downloaded, and "Retry" on the notification of one that failed, for files from the web.
- Fixed: a link opened in a new Tab, or a window a page opened, from a Tab in a Folder landed outside the Folder. It joins its opener's Folder.
- New: hold a page in the history, the bookmarks, the reading list or another device's Tabs, or right click it, for "Open in new Tab", "Open in Private Tab", "Copy link" and "Share". A screen reader offers them as the row's actions.
- Fixed: "Undo" after moving or closing a Profile's only Tab left a stray empty Tab beside the one it brought back. The empty Tab goes.
- Fixed: "Undo" after moving several Tabs, a Pinned Tab among them, left the Pinned Tab's copy in the other Profile. It closes, and the Pinned Tab stays under its bookmark.
- Fixed: a site that timed out on a working connection said to check that the device is online. It says the site took too long to answer.
- Fixed: the find bar stayed with its old count after the page's process ended.
- Fixed: a screen reader heard nothing as Find in page counted matches. It hears "Match 2 of 5" or "No matches".
- Fixed: a file chooser that could hand the page only some of the picked files said nothing. It says how many of how many the page got.
- Fixed: dark pages showed pictures as negatives past the first 500 on a page, and when a page gave an element a picture by a class.
- Fixed: Default browser and Language sat under Theme in Settings. They lead the screen under General, and Inactive Tabs and Close Tabs after 30 days have a Tabs section.
- Fixed: a collapsed Sidebar opened again the next day. It stays as the person left it.
- Fixed: a Folder's open Tabs couldn't be put in another order. They move up and down from their menu, and by drag.
- Fixed: a new Profile's name and look were lost when Android rebuilt the window in the background.

### Listening, video and small extras, 2026-12-26

- New: Listen, in the page menu, reads an article aloud from Reader view, paragraph by paragraph, marking and scrolling to the one being said. It has a bar with the paragraph before and after, Play and Pause, and a speed from 0.75× to 2×, and plays through the media notification, the lock screen and a headset like a page's sound. It reads only with a voice on the device that needs no internet, and says so when the language has none. Private Tabs and Profiles with a lock don't offer it, since the text goes to the device's speech app.
- Checked: a page that pauses its sound when it is hidden, as YouTube's mobile site does, plays on when you leave Okapi, because the engine doesn't tell a playing page it is hidden. A device test now keeps it so.
- New: QR code, in the page menu, shows the page's address as a QR code for another device's camera, drawn on the device. A Private Tab offers it too, and its dialog can't be captured.

### Security and privacy, the fifth guard, 2026-12-26

- Fixed: a page that asked for a passkey ended the whole app. GeckoView 162 needs Google's FIDO library for any Web Authentication request, even on its way to Android's Credential Manager, and Okapi leaves that library out. Web Authentication is off until GeckoView changes (ADR 0017), so sites offer their other sign-ins.
- New: on a tablet with the Sidebar collapsed, the Rail shows the connection mark, which names the site to TalkBack and in a tooltip, and is red on a page that isn't secure. While you type into a page, a line across its top names its site.
- New: the connection sheet shows a certificate's SHA-256 fingerprint, with a button that copies it, and the names it covers. GeckoView gives only the site's own certificate, not its chain.
- New: a public site's refused certificate shows its details and the engine's error code, with no way to continue, as in Firefox. Only a device on your own network can still be let through.
- New: Settings, Safety, "Trust certificates installed on this device", off at first, for a network that inspects secure traffic. A page that such a certificate vouches for says so in the connection sheet, with the certificate's name.
- Fixed: clearing a Profile's cookies stops its open pages first, waits for the engine to finish the wipe, then loads them again. Before, a page could write a cookie back while the wipe ran.
- Fixed: an ended private session's cookies stayed in the engine's memory while another Profile had a Private Tab open. They go when the session ends.
- Fixed: a closed page's text field kept its whole window in memory.
- A Private Tab's start page says that your password manager doesn't fill or save passwords there.

### Sync, updates, push and sign-ins, the sixth guard, 2026-12-27

- Fixed: a carrier app's conflict copy of a device's file showed as another device, and counted as a file that didn't open. Copies are merged as their device, and each device removes the copies of its own file.
- Fixed: a phone whose Okapi data was cleared kept its old file in the folder for good, offered itself in Send to device and listed its own Tabs. The new install now knows its old file, takes the Tabs sent to it and removes it.
- New: the Sync dialog says what a carrier app is and which was tried, which device's file came in last and when, and lists the other devices with when each last synced and a Remove button. Send to device shows when each device last synced.
- Fixed: a Tab sent from another device showed its host until selected. It shows the sent title.
- New: the Start Page offers "Check for new versions" once, after the cookie notice offer, never in a Private Tab. A person who never sees a Start Page gets the offer as a bar over a page after 3 pages.
- New: from the note that a site can notify only while its page is open, "Get ntfy" opens its page, and once you are back with a distributor installed the Push dialog opens with it chosen. Before, that button did nothing.
- New: when a page's sign-in is sent and Android has no password manager, a bar says once that nothing saves it, with Android's list of password managers. Never in a Private Tab, and it keeps no site.

### Two browser windows, 2026-12-27

- New: a second browser window beside the first, each with a Profile of its own. Hold a Profile in the Profile sheet and choose "Open in new window", or press Ctrl+N. On a phone the item shows once Okapi is in split screen, or in full screen from Android 17, and the window opens beside it; on a tablet the two open side by side. It needs room for 3 live Tabs or more, so a device with little memory doesn't offer it (ADR 0018).
- The other window's Profile says "In the other window" in the Profile sheet, and choosing it brings that window to the front. A Profile shows in one window only.
- Both windows share the live-Tab limit, the locks and the Private Tabs' stores. The locks close once neither window is on screen, and stay open while you move between them. A link from another app opens in the window that shows its Profile, or in the window used last. "Clear when Okapi closes" and the end of Private Tabs wait for the last window.
- An extension kept to some Profiles runs only while no page of another Profile is live in either window. Its row says when it is paused for the other window.
- After Android ends the app, the recent apps bring both windows back with their Profiles.

### Two windows and the fifth walk, fixes, 2026-12-27

- A window floating in picture-in-picture no longer keeps the other window's locks open after you leave Okapi.
- Another app can no longer choose which Profile its link opens in by naming one in its request.
- A link handed to the other window's Profile is now a visit in its History, and its "Move to Profile" offer shows where the Tab is. A Custom Tab opens in the Profile of the window used last.
- Retry on a failed download's notification shows the file's Profile and fetches it. After Android ended the app, it opens Downloads. A retry refused for its certificate opens the Tab that says why, not "Connection lost".
- A page opened from a History or Bookmarks row no longer joins the shown Tab's Folder.
- Listen clears its paragraph mark when it stops. The Play Store privacy policy now describes Listen.
- Find in page says "No matches", the page menu opens at its top, and the "Downloading" note goes by itself.
- Sync reads each known device's own file before copies under its name, so copies can't push a device out of a sync.

### The fifth walk, last fixes, 2026-12-27

- With the Sidebar collapsed, the site's name and its connection stay across the top of the page, so a look-alike site can't hide behind the Rail.
- A paused download keeps a notification that says so, with Resume. Its row says how much it holds. Two files of one name are saved, listed and named in notifications as "name.ext" and "name (1).ext".
- A page opened in a Tab behind the shown one is now a visit in History once its Tab first shows it, and a page visited again that way moves to the top.
- A page waiting for the site's first byte shows a bar running across the page's edge at once.
- Removing a bookmark with the star or in Bookmarks says "Removed bookmark", and "Unpin" still says "Unpinned". A greyed-out Listen says it needs a page with an article. The suggestion list ends on a whole row.
- The certificate details say the site signed its certificate itself, not the device. Compact rows and Address bar at the top moved from Theme to Tabs in Settings.
- On a phone with Android 17, "Open in new window" shows in full screen too, and Android opens split screen for it.
- A dark window in split screen no longer shows a light strip behind the status bar.

### Round five, reader's findings and more, 2026-12-27

- A video floating in picture-in-picture no longer keeps the other window's locks open after the screen turns off and on.
- Retry on a download that HTTPS-Only refuses opens the Tab whose page offers to continue over http, instead of saying the connection was lost.
- History can pick several visits at once, with touch, the keyboard or TalkBack, and remove them after one question. "Select all" takes every visit a search finds.
- The "Undo" after a Move comes back when Android rebuilds the window, from row ids alone.
- Translate page offers "Never translate <site>", kept per Profile in Site settings. Listen reads the text of a list item or a quote that holds a paragraph too.
- Each device test class that opens the browser window closes the Tabs it opened, so the next class finds what this one found. New tests press Pause, Resume and Retry on real download notifications, open a Custom Tab with two windows open, and wipe a Profile while the built-in extension never answers.
- ADR 0017 checks the engine's Web Authentication preferences and the paths it first missed, Okapi's own client among them. None reaches passkeys without Google's classes or a patched engine, so they stay off, and a page learns that in its first script.

### Android 12 suite run, 2026-12-27

- On Android 12 and before, a closed second window no longer stays in memory. Okapi asks the application, not the window, for the network service, which Android keeps in a static field with the context that first asked.

### Round six, protections and memory, 2026-12-27

- Each page process now runs as an Android isolated process, started from a zygote of Okapi's own. A page that breaks the engine's renderer can no longer read the app's files, where the engine keeps every Profile's cookies, or use the app's camera, microphone and location permissions. Okapi also names site isolation for every site, GeckoView 162's own default, so an engine update can't drop it. `ProcessIsolationTest` shows on the device that no two Profiles, no Private Tab store and no two sites share a page process (ADR 0019).
- While a file downloads, the Downloads list asks Android each second only about the running downloads, not about every file in the list.
- `LowMemoryTest` measures what happens when memory runs short with the live-Tab limit reached, on 2, 3 and 4 GB emulators: the memory killer ends the page that takes the memory, Okapi's main process and its sign-ins stay, and each Tab loads again when shown ([live-tab-memory.md](docs/research/live-tab-memory.md)).
- A link from another app opens without its tracking parameters, such as `fbclid` or Instagram's `igsh`: an Incoming Link, shared text, a Custom Tab, a Web app, a Home Screen Shortcut and a Tab sent from another device. A link through a Link Wrapper stays as it came.
- A page over plain http with a password field says "Not secure" before its site, and "Not secure for passwords" while you type in that field.
- At the first start after the install, a page waits until uBlock Origin holds its requests, 5 seconds at most, with its progress bar running, so the first page a link opens is blocked too.
- Clearing cookies and site data stops a service worker its page left running, which went on writing its cookie back through the site's answers. A second clear while one runs holds the pages until both have finished.
- An ended Private Tab store's pages and files go from the engine's memory cache too, which the engine's own cleaner left there.
- Clearing cookies and site data, of a Profile or of one site, and deleting a Profile, also forget the sites that asked that Profile to be reached only over HTTPS. A tracker could keep an id there. The warning no longer says they stay.
- `android/device-authority-test.sh` runs the tests that need a certificate authority installed on the device, with one made for that run and removed after, on an emulator image that allows root.

### Everyday use, round 6, 2026-12-27

- Find in page sets "highlight every match" again once the first search has answered, since the engine drops the setting while the page's finder has never searched.
- An extension's panel has a switch for each optional permission and site it declared, to give it or take it back. Taking back the cookies permission brings back "Works in".
- Ctrl+N opens a second window only where the Profile menu offers one. Elsewhere it says why, such as that on this phone the window would cover the first.
- The "Undo" after an unpin comes back when Android rebuilds the window. The removed bookmark waits in a table of its own until the offer ends.
- The Profile delete dialog names what goes and can't come back: bookmarks and Folders, history, reading list, list of downloads, Site Rules and Site settings.
- An error page takes the app's new theme at once, without asking the site again.
- A test opens 500 Tabs in the Sidebar's list: it composes only the rows on screen, reaches the last, and a drag still moves a row.
- On Android 12, a link that opens a new Tab just as an empty Tab's address field asks for the keyboard no longer leaves the keyboard over the page.
  The Tab puts away only a keyboard that came for Okapi's own fields while none of them takes typing, so a page's field and the find bar keep theirs.
- A page asked for as an unloaded Tab comes back waits until its kept page has arrived, then replaces it. On Android 12 the engine sometimes dropped a load sent before, and the Tab showed the kept page instead.
- With two windows open, a Tab's menu in the Tab list and the Tab Overview offers "Move to the other window". It is a Move to that window's Profile, so the page loads again there.
- Settings has a search field at the top. It keeps the rows whose title, explanation or value holds every word typed.
- A visit's remove menu offers "Remove every visit to this site", which asks once and removes the Profile's visits to the site and its subdomains.
- While the shown page names its site's own search engine (OpenSearch), the search engine list offers to add it. Only a tap fetches the description, and the person checks it in the usual dialog.
- Selected text offers "Copy link to highlight", a link that scrolls to the text and marks it.
- The page menu offers "Share as image", the whole page as one picture, refused for a page of more than 10 million pixels and never in a Private Tab. History, Downloads and Settings now sit at the top of the page menu.
- A running download says how much of how much it has, such as "12 MB of 30 MB". A file larger than the room left in storage isn't started, and a failed file keeps its reason, such as "Not enough storage", after a restart.
- A page's folder field says that Okapi can hand it files, not folders, instead of doing nothing.
- A middle click or Ctrl+click on a link inside a frame opens it in a new Tab behind, as one in the page does.
- Google's result links from its 18 largest country sites are read as Link Wrappers too.

### Round six, readers and walk, 2026-12-27

- In a Private Tab, "Clear cookies and site data" also forgets the HSTS marks of the host cleared and its site, as its own page and as a page of the site. Nothing lists a private store's marks, so other hosts that asked on the site's pages stay until the last Private Tab closes. `HttpsOnlySitesTest` fails without the reset.
- The canonical privacy policy says what the website's says: Settings fetches a site's OpenSearch description only on a tap, and a removed bookmark stays on disk while its Undo is offered.
- A router, printer or NAS opened by its address loads on Android 17. Android there lets an app reach the local network only with its local network permission, and without it the connection got no answer for 30 seconds. Okapi now asks Android the first time the person opens such an address or taps a link to one, and loads the page again once allowed. Refused, the error page says that Android keeps Okapi off the network and where to allow it. Pages still can't reach these devices. `LocalNetworkTest` checks which addresses count; the ask and both outcomes were observed on the Android 17 phone emulator.
- On a page over http with a password field, the site stays whole in the address field while the person types the password. The warning is cut short to the room the site leaves, and where even that is too narrow, as on a phone, the red crossed lock is the warning and says "Not secure for passwords" out loud. `AddressSiteUiTest` checks both layouts.
- Settings search finds the search engines by name or keyword, and "Same as the device" under Theme. "No setting matches" is read out by TalkBack.
- "Add the search of <site>" goes once an engine of yours searches on any host of that site, not only on the page's own host.
- Share as image shows the picture in Android's share sheet before it goes.
- A paused or stopped download says how much of how much it has, in its row and in its notification, also after the app's process ended.
- Giving cookies to an extension limited to some Profiles ends its limit, and `ExtensionOptionalPermissionsTest` now checks it.
- The Translate dialog's check rows no longer cut the first letter of a line, and its two language pickers keep 8dp apart at large text. The one-time offer bars keep 16dp on both sides of their text.
- History's question before removing picked visits is the dialog's title, as the site's question is, and the site's question names no subdomains for an IP address.
- "Move to the other window" asks "Move to <Profile>?" with the Move's warning and a Move button, instead of a Profile picker with one choice.

### Android 12 suite run, round six, 2026-12-28

- A notification's sound no longer pauses a page's sound or video. Android 12 can't lower the engine's sound under it and leaves that to the app, and the page now plays on, as in Firefox for Android.

### Store papers, round six, 2026-12-28

- The Data safety notes, the App content answers and the store listing name the local network permission that Android 17 asks for when you open a router or a printer by its address.

### Protections, forms and notices, round seven, 2026-12-28

- A frame an extension puts into a page, such as uBlock Origin's element picker or a password manager's menu, loads, when the extension lets pages load it. A page that frames an extension's address itself is still refused.
- A site notification's icon is fetched in the engine's private store, without keeping a copy or following a redirect, and never from a device on your own network unless that device sent the notification.
- A site you reached over https before in a Profile no longer opens quietly over http when its https doesn't answer: the error page says someone on the network may be blocking it, with "Continue over http". An http page's connection sheet says the site had no secure connection.
- Settings → Pages → Site permissions refuses notifications, location, the camera or the microphone to every site you haven't answered, without asking. A site's own choice comes first, and backups carry it.
- A dangerous site's page has "Details", which says what Safe Browsing reports the site for, and "Visit anyway" there opens it this once. The next visit is stopped again.
- A page that sends you on by itself, from a timer or a script, loses tracking parameters too, as a tapped link does.
- A backup's Replace shows in red each setting that weakens a protection, such as a Secure DNS resolver it names or trusting the device's certificates, and only those.
- Adding an extension outside Mozilla's Recommended program says that Mozilla doesn't review its updates.
- uBlock Origin's popup says that a site you trust there is trusted in every Profile it works in.
- A site asks before it plays protected video (DRM), as in Firefox, and Site settings keep the answer.
- A redirect loop, a proxy that doesn't answer, a damaged page and a secure connection that couldn't be set up each get their own error page. A redirect loop's page offers "Clear cookies and site data".
- When extension update checks fail, Okapi tries again after an hour, then 6 hours, then once a day, and says so once after 3 days.
- A photo or video taken for a page whose file field closed meanwhile, as when Android ended Okapi, is deleted at once, and Okapi says so.
- Okapi hides cookie notices itself, from 21 common consent tools such as OneTrust, Cookiebot and Didomi, and lets a page they held still scroll again. It answers nothing, so a site gets no consent from you. It is on for a new install. An install from before is asked once and not changed, and a site's Site settings can show its notice again. Settings → "Hide cookie notices" no longer opens uBlock Origin's list.
- A password manager can fill a checkout's name, address, phone number, card and one-time code fields, in a Tab and a Custom Tab. The engine hands Android only forms with a password field, so Okapi describes the others itself, from their autocomplete attributes, and never hands over what is typed in them. Fields the person can't see are left out.
- Settings → Safety → "Password manager in Private Tabs", off by default, lets the password manager fill a Private Tab's sign-ins. It learns their sites, never what is typed there, and is never offered to save it.
- A Private Tab's site sign-in dialog no longer says a password manager can fill it.
- A sign-in field that offers a passkey gets a bar under the page: Okapi can't use passkeys yet, and the person can sign in with a password, another way the site offers, or another browser. The page can't tell the bar showed.
- The explanation of "Only secure connections" says that, while it is off, a site that doesn't answer over https opens over http, marked Not secure.

### Everyday use, round seven, 2026-12-28

- History keeps every visit of the last 90 days, as Chrome does, and at least the latest 5,000 of any age, where it kept only the latest 5,000. 50,000 visits at most bound its space. The address field's suggestions read one row for each page, so a letter still takes about 16 ms at 50,000 visits on the emulator, and a visit about 2 ms.
- Among pages that match alike, the suggestions keep a page visited lately ahead of one visited more often long ago, before ranking them, not only after.
- The open history reads its visits again at most twice a second while pages load beside it.
- Links to pages in the Profile's history show in the visited color. Another Profile never sees them, and a Private Tab neither shows nor tells them. While another Profile or a Private Tab has a page open, a visit shows in pages loaded after it.
- Close all Tabs closes them in one step and offers Undo, which brings every page back. Close Tabs after 30 days closes each Profile's old Tabs in one step too.
- A Tab's menu names the Profile of the other window: "Move to Work in the other window". The Profile sheet says "In a window that isn't on screen" for the other window's Profile while that window is away.
- The offer to add a site's search uses the name its page gives it: "Add Wiki, the search of wiki.example".
- The Sidebar widens with Android's text size, up to 403dp at 200%, and the page keeps at least 552dp beside it.
- On a phone, typing a password on a page that isn't secure shows "Not secure for passwords" on a line above the bar, and the field keeps the site's name.
- Tapping a finished download's notification opens the file, or, when no app opens its type, opens Downloads and says so, where the tap did nothing before.
- A paused or failed download's notification has Cancel, which deletes what the file got and takes it off the list.
- Add to Home screen and Install app ask for the name first, filled in with the page's title.
- The search widget has a voice search button, where the device has a speech recognizer, and a New Private Tab button.
- Two windows can show one Profile, as Chrome's can, so a person with one Profile gets a second window too: the Profile sheet offers "Open in new window" for the Profile on screen, and Ctrl+N opens it. The new window starts with an empty Tab, the other keeps every Tab it had, and each window lists, shows and closes only its own Tabs, Undo and Close all Tabs included. "Move to the other window" takes a Tab there with its page and Back pages, and closing a window gives its Tabs to the other. A Tab is never live in both windows (ADR 0018).
- Settings → General → Languages for websites chooses the languages sites are asked for, in order. The device's stay the default, and the setting says that an unusual list makes you easier to tell apart.
- Deleting a Profile ends its pages at once, the one on screen too, before its web data goes, and closes its Custom Tab and web app windows. Before, its page on screen stayed open until another Tab showed.
- Links in Custom Tabs and web app windows show in the visited color from their Profile's history, as in its Tabs.
- A Sync file that would be larger than 16 MB with every visit takes the newest visits that fit and leaves the oldest on the device, where Sync stopped and asked to turn history off. Settings → Sync says how many it left out.
- The address bar at the top slides up while you scroll down and comes back as you scroll up, as the Bottom Bar does, and a page can't keep it hidden.
- A page's folder field opens Android's folder picker on Android 11 and later, and asks before the site gets every file in the folder. Nothing is copied. A folder from another app than the device's storage says why it can't go.

### Fixes after round seven's review, 2026-12-28

- A site you reached over https before, opened by an http address, keeps its own error page when you are offline, its name isn't found, Safe Browsing reports it or it redirects in a loop. Only a secure connection that couldn't be made says that someone on the network may be blocking it.
- That https address loses its tracking parameters when a tap, a redirect or the page itself sent you there, and a page's own load to it can't raise an extension's install question.
- With both windows on one Profile, a Tab closed in one window no longer takes away Tabs that the other window's Undo of Close all Tabs brings back.
- A password manager no longer fills a field cut away by a clip path, smaller than 8 by 8 pixels, or past the edge of a box that hides what overflows it, such as a page that can't scroll sideways.
- The download note names the file as it was saved, such as "report (1).pdf", and once the file is done says so with Open.
- The "Closed N Tabs" bar stays 10 seconds, where it stayed 6.
- A backup's Replace shows the settings it changes right under the choice and scrolls to them, so they show at 200% text size too, and its Replace button is red.
- Adding a site's own search takes its keyword from the engine's name, such as "walk" for "Walk Search".
- The Start Page's first note no longer says how to add a Profile once there is a second one.
- After "Visit anyway", the address field says "Dangerous site" in red before the site, cut short in a narrow sidebar rather than replaced by "Not secure", and the connection sheet says what Safe Browsing reported it for, until another page shows.
- Site permissions can refuse protected content (DRM) to every site too, and each row says "Sites ask first" or, in red, "Refused without asking".
- Import's "Also allow these sites" names every permission a backup can allow, notifications and protected content (DRM) included.
- A folder upload's question says how many files go, as Chrome's does.
- "Add language" in Languages for websites has a search field, which finds a language by its own name, its name in the app's language or its code.
- Turning on "Trust certificates installed on this device" asks first and says what it lets an installed authority do.
- Select Tabs has "Select all", so the tablet's Sidebar closes every Tab with one Undo in three taps.
- The passkey bar takes three lines at most until tapped, so at 200% text it no longer covers the field.
- On Android 10, a password manager that fills a checkout form is told the form's site, as on later versions.

### Install new versions, round eight, 2026-12-28

- Settings → About → "Install new versions", in the version from GitHub and off until you turn it on, downloads each new version on Wi-Fi, or on any network when you tap "Download", and says "Okapi 0.2.0 is ready to install." Android asks you before it installs it, and your Profiles, Tabs and sign-ins stay ([ADR 0020](docs/adr/0020-install-new-versions-from-github.md)).
- Before Android's own screens, Okapi says that Android asks next to let it install apps, and that it installs only its own newer versions signed with the same key.
- Okapi checks each file before it offers it: the same app, the same signer or a key that one rotated to, a higher version, your Android version and no debug build, and the SHA-256 GitHub gives. It checks that the bytes Android installs are the ones it checked, and deletes the file once it is installed or refused.
- A dropped connection, a full disk, a wrong file, a "no" in Android's dialog and Android's own refusal each say so in About. A refused or cancelled version isn't downloaded again by itself, and after a dropped connection Okapi waits a day before it tries again by itself.
- The one-time offer "Hear of new versions?" has a third answer, "Check and install".
- A copy that F-Droid, Obtainium or another store installed says that the store updates it. The Google Play build, made with `-PplayStore`, has no installer and no `REQUEST_INSTALL_PACKAGES`, and CI checks both builds.

### Protections, forms and pages, round eight, 2026-12-28

- Back from an error page, such as Dangerous site, to a page the engine kept ends the error as soon as that page's address comes back, whatever order the engine reports it in, so the page keeps its title, Reader view, Save page and Copy link to highlight, and a theme change loads no error page over it.
- The buttons on an error page are 48dp tall, with 16dp between them, so a tap on Details no longer lands on Go back.
- Okapi takes about 45 more ids off links, such as Google Shopping's `srsltid`, HubSpot's `__hstc` and Yandex's `ysclid`: every name Brave and Firefox strip on each load, as of 28 December 2026. Campaign tags stay.
- A password manager now fills a checkout or address form that has no `autocomplete` words, named by Firefox's own rules for each field. A lone field such as a newsletter's email is left alone.
- A card form in a payment provider's frame, such as Stripe's, is handed to the password manager as the frame's site and filled there.
- A page can no longer find Okapi by the attribute it put on darkened images or on a cookie notice it took away: each page gets a name of its own.
- An extension that asks for every site now says it can also reach the sites' WebSocket connections, which it could already.
- A site's notification icon comes on a connection of its own, so it can't be linked to another site's.
- A page that failed because the device was offline loads again once the device is online.
- Dangerous site's page is in the app's error colors, with a warning sign.
- The connection sheet lists the site's permissions and changes them there, and one Back closes it.
- A frame of another site that tries to move the whole page without a tap, as a frame-buster does, is held back with a bar that says where it would go, and "Open".
- "Hide cookie notices" now also hides the notices that about 17,600 sites wrote themselves, by the EasyList Cookie List's rules for each site, carried inside the app. Nothing is downloaded for them.

### Bookmark files, 2026-12-28

- Settings → Export bookmarks saves the Active Profile's bookmarks and Folders, in their order and with their dates, as the HTML file Chrome, Firefox, Edge, Safari and Brave import.
- Settings → Import bookmarks reads that file from another browser into the Active Profile. A dialog counts what comes in and what is left out before anything changes; the import is one step, adds nothing twice and offers Undo. A Folder inside another one comes in as one Folder named by its path, such as "Work / Clients".
- The file is read as a stream with bounds on its size, depth, count and names. Nothing in it runs and no icon is fetched, and only `http` and `https` addresses come in.
- Both wait for the Profile's lock to open.

### Everyday use, round eight, 2026-12-28

- A PDF or an HTML file opened from a file manager or another app opens in Okapi, over that app, apart from every Profile and kept nowhere. An HTML file loads nothing from the web and runs no script, and a link tapped in it opens as a Private Tab.
- The Sidebar has a menu beside its "Tabs" label with "Select Tabs" and "Close all Tabs", as the Tab Overview has.
- Selecting Tabs ends when another Profile shows, so that Profile's list starts with nothing picked.
- The Profile sheet has an "Open in new window" row under "New Profile", so a second window doesn't hide behind a hold. When both windows show one Profile, its row says the other window has it too, and its menu brings that window to the front.
- The Settings search finds "Site permissions" by a permission's name, such as "camera".
- History and bookmark rows start with their site's icon, as Tab rows do.

### Fixes after round eight's review, 2026-12-28

- Right after Okapi updates itself, it no longer downloads the version it now is and calls that file a bad one: a remembered release that isn't newer than the running version counts as none.
- A downloaded file has to say it is the version its release names, so an older Okapi uploaded under a newer tag is refused.
- Allowing Okapi to install apps in Android's settings keeps the downloaded file, so the next Install goes straight to Android's question.
- Install on the bar at start says what Android asks next, as About's does, when Android doesn't let Okapi install apps yet.
- About's update rows show under a Settings search only with About.
- Undo after a bookmark import asks to unlock the Profile once its lock has closed.
- A bookmark file's Folders under the bookmarks bar get all 32 levels, Folders past 1,000 are counted as left out and their bookmarks go to the top level, an address is measured after its spaces are escaped, and the dialog says the addresses left out aren't ones Okapi keeps. A file that adds nothing has only OK.
- Exported bookmarks nest a Folder named by a path, "Work / Clients", inside "Work" again.
- Error page buttons have 16dp between them when they wrap.
- An HTML file from another app can't make the engine look up a link's site before a tap. SPEC and the privacy texts say that an extension allowed in Private Tabs runs in that window too.

### Security round nine, 2026-12-29

- At the first start, a page waits for uBlock Origin however long its install takes. After 5 seconds a bar says so and offers "Load without blocking". The APK stores uBlock Origin and the engine's own files uncompressed, so the install is done sooner.

- Import backup names each Site Rule it adds with the Profile that opens those links, in red when the import adds that Profile, and the sites it adds Link Wrappers for or lets open pop-ups or play sound by themselves.

- A site that asks to keep its data on the device gets a prompt, as in Firefox, kept per Profile in Site settings as "Persistent storage". It used to be refused without a word. A Private Tab is refused, and Settings → Site permissions can refuse it to every site.

- "Always allow" for the camera, the microphone or location is kept only once Android allows Okapi too, so a site Android refused asks again next time instead of failing at once.
- A test sends a payment provider's frame to another site while Android's fill list is up and checks that the card never reaches it.

- The offer to check for new versions says what "Don't check" costs: Okapi then tells of security fixes only once its engine is over 3 weeks old.

- A form that posts to an address with a click id goes as sent, with its data. A link restarted without its click ids keeps its referrer on the same site, unless the page asks for none. "Paste and go" takes the click ids off a pasted link. Links to `googleadservices.com` keep theirs, as in Firefox. A test checks Okapi's list against dated copies of Brave's and Firefox's lists, and a script downloads them again.

- The build checks the PGP signature of every signed dependency, GeckoView included, against publisher keys kept in the repository, and the SHA-256 of the rest. It used to check hashes only.

- An extension's add dialog and its "Works in" panel say that it keeps one set of settings and data for all the Profiles it works in.

- A capture of an extension update check found one request, to `versioncheck-bg.addons.mozilla.org`, with no cookie. The privacy policy and SPEC now name that host and what the request says.

- A second quick tap on "Install" no longer opens a second installer session. A test sends the updater's download redirects that only look like GitHub's and checks that none is followed.

### Pages round nine, 2026-12-29

- A game, a picture or a page made fullscreen keeps the screen's orientation. Only a video turns it, and a frame that fills the screen shows in landscape. A fullscreen page can lock the orientation with `screen.orientation.lock()` until fullscreen ends.
- The HTTP sign-in dialog names the site's realm in every language the engine writes its message in, French « » and Polish „ ” quotes included.
- A date field's min and max grey out the days outside them, a week field opens at its own week, and a time outside a time field's limits can't be confirmed.
- A site that sends a damaged compressed page says so. An address that isn't valid and a file that isn't there each get their own error page.
- Holding an email or phone link offers "Copy email address" or "Copy phone number", which copy it without `mailto:` or `tel:`.
- The bar for a link to another app names Zoom, Teams, Slack, WhatsApp, Telegram, Signal or Spotify when one of them would open it.
- A dark web app whose root element, not its `<body>`, paints the background is no longer inverted to light by "Darken pages".
- Each site can have its own "Darken pages without a dark theme" in its Site settings.
- Holding Back or Forward lists the Tab's earlier or later pages, and a screen reader reaches the list through "More actions".
- Site Rules see through Proofpoint URL Defense links, v1, v2 and v3, and Barracuda's Link Protection links, so a work mail's protected link opens in the Profile its Rule names.

### Folders within Folders, 2026-12-29

- A Folder can hold Folders, up to 8 deep, in the Sidebar, the Tab Overview, the Bookmarks panel and on the Start Page. Each level is set in 16 dp, and TalkBack says a row's level. A Folder's menu moves it into another Folder or makes a new one inside it, and a Folder dragged onto a Folder's row goes in, carrying what it holds. Deleting a Folder leaves what it held in the Folder it was in. No order of moves, deletes, Undo and sync puts a Folder inside itself (ADR 0021).
- Bookmark files from other browsers keep their Folders within Folders, and the export writes the real tree. A Folder named by a path, such as "Work / Clients", is no longer made.
- Backups and sync carry each Folder's place, matching Folders between devices by their path of names. A backup or sync file with a Folder inside a Folder is version 2: an Okapi from before this refuses the backup and skips the sync file. Files without nesting stay version 1, and every older file still reads.

### Everyday use, round nine, 2026-12-29

- Ranking the address field's suggestions runs beside the main thread, with each bookmark's text folded once, not on every letter. `TypingAndStartTest` now fills a Profile with 10,000 bookmarks.
- When two or more pages of one site match what is typed, the site's own start is offered above them.
- The Bookmarks panel finds a bookmark by its Folder's name, and by an accent however it is written. Its rows are built once per change, not on every redraw.
- The history reads 200 visits at a time from where the list ends. A visit made while it is open reads only the newest page again.
- Accent text and buttons on a Profile's tinted lists and cards, such as "Done" in the Tab Overview, read at 4.5:1 at every strength. Cyan and Amber at strong were 3.9:1 in light.
- The Profile editor draws a line where its choices go on past its edge, so the emoji row and the switches below are seen to be there.
- Large text hyphenates only in German, Dutch, Polish, Russian and Turkish. English at 200% broke "an-other".
- Move and Open in Profile are only for web pages: a blank window a page opened moved without an "Undo".
- The start after an update Okapi installed says once which version it now is.
- A download the connection broke goes on by itself with Okapi in the background too. From Android 14 a user-initiated data transfer job holds downloads, without Android's six-hour daily limit.
- Settings, Tabs, has a "Home page", off at first. While it is set, "Home page" heads the page menu and loads it in the shown Tab. New Tabs still open the Start Page.
- An app's next link loads in the Tab its last link opened, while that Tab is still on the site, unless the app asks for a new Tab.
- An address typed for a site that a Site Rule sends to another Profile says so, with "Move to Profile…". Nothing moves by itself.
- A backup too large with all its history keeps the newest visits that fit and says how many it left out, as Sync does. Before, it wasn't saved.
- SPEC and the store text say that Okapi runs on 64-bit ARM, and the Custom Tabs service's warm-up is documented: binding starts the engine.
- Export bookmarks and Import bookmarks sit under "Only in <Profile>" in Settings, since a bookmark file holds one Profile's bookmarks, not under Backup.

### Fixes after round nine's review, 2026-12-29

- A page goes fullscreen again when you tap its button. Since Okapi moved a fullscreen page into a view of its own, the view it left told the engine that the page had lost the focus, and the engine refused every fullscreen request. The focus now moves with the page, and the page never hears of a blur.
- A Proofpoint link that a browser reads as another site, with a `\` or a user before its host, is no longer read through, so it can't pick a Profile by the address it carries.
- "Load without blocking" lets the page's redirects go too, so one tap loads a site that redirects, such as example.com to www.example.com.
- A site row in the address field's suggestions keeps its port: two pages of localhost:8080 offer http://localhost:8080/.
- A backup too large to save no longer tells you to leave out history: it is too large without it.
- From Android 14, nothing holds Okapi while a download waits for the network, as SPEC now says: the file goes on by itself only if Android kept the app running.

### Fixes from the tablet run, 2026-12-29

- The history panel no longer drops a page it has just read when you scroll fast. A check of the older pages that started before that page came compared it with visits it had not read, took the page away, and the list stopped growing.

### Fixes from the Android 12 run, 2026-12-29

- The address field keeps the site it completed after a paste. The keyboard then marks the pasted word, and when that came just after the completion, it was made on the text before it and took the completion away.

### Fixes from the Android 10 run, 2026-12-29

- The error page of a site that keeps to HTTPS only (HSTS) and shows a certificate the engine refuses has "Details" again. Once the engine knew the site from HSTS, it gave that error a code of its own, and the page had no "Details" to say what was wrong.

### Pages and privacy, round ten, 2026-12-29

- A page that stopped working names its site and offers Close Tab besides Reload. In a Custom Tab or a page's own window, Close closes that window.
- After you clear the history, a page opened next no longer shows a link in the visited color because another page of the site, in the background, behind Back or in the other window, still showed it. The Profile's open pages end and load again, as they do when you clear cookies.
- A Replace marks in red a backup that makes a search engine of its own the default, turns Global Privacy Control off, search suggestions or new versions on, or stops refusing a permission without asking. One table says for every setting whether its change weakens a protection, and a test fails for a setting it leaves out. A Replace also lists "Install new versions".
- An app's next link loads in the Tab its last link opened again: Okapi passed other apps' links on without the name the app gives itself, so each opened a new Tab.
- The privacy policy says that the engine carries Mozilla's key for Google Safe Browsing, and CI fails a release build whose engine has none.
- A new Profile says under its name that Profiles keep cookies, site data and history apart, but that a site you open in two of them can still see they are on one device and one network.
- A site whose name is written in Hebrew or Arabic shows its labels in their order in the address field, `דוגמה.co.il` rather than `co.il.` and then the label.
- Site settings lists the sites that keep cookies or site data in the Profile, and clears one there without opening it.
- A site that asks to keep its data asks it in a one-line title, with what keeping means under it.
- With "Darken pages without a dark theme" on, a page that shows dark through a full-height wrapper over a white body is no longer turned light: Okapi reads the background drawn at the middle of the view first.
- Backing out of Android's "Update this app?" leaves the "ready to install" bar there, and "Okapi was updated" goes by itself after a few seconds.
- A phone, mail, map or chat link that no app on the device opens says so at once, without first offering Open.
- At large text the shortened part of a host ends at the site's name, without a gap after its dot.
- Holding Back or Forward lists each page's site under its title.
- A capture on the wire of a fresh install's first 10 minutes, from the emulator's own packet dump, found only the hosts the privacy policy names. `.github/scripts/pcap-hosts.py` lists a capture's destinations.
- Settings → Password manager says that it fills addresses and cards but can't save them, as Okapi doesn't hand it what is typed there.

### Address field, Folders and Bookmarks, round 10

- A name such as `node.js` or `notes.txt` is searched for, as in Firefox, since no registry hands out its last part. A real domain (`readme.md` is Moldova's), a name on your network (`printer.local`, `router.lan`, `nas.home.arpa`) and anything with a path, a port or a scheme still loads. The suggestions offer such a name as a site too, and once you have visited it, Go opens it.
- Deleting a Folder offers Undo, which puts it back in its place with its name, color and what it held, also after Android rebuilt the window.
- The history, Bookmarks and Tab searches and the address field's suggestions find every word typed, in any order: `okapi github` finds the page titled Okapi on github.com.
- Deleting a Site Rule offers Undo, which puts the rule back in its place.
- An Undo bar shows over an open panel too, so a Folder or bookmark deleted in the Bookmarks panel can be put back from there.
- The Settings search keeps each section's heading above the rows it finds there, and a section's name finds its rows: "Safety" lists every row of Safety.
- On Android 10 to 12, a list of alternatives such as a Link Wrapper's parameters uses the language's own comma.
- The Bookmarks panel can pick several bookmarks, from a row's held menu, to move them to a Folder or delete them with one Undo.
- The Profile editor lists the icons and emoji right under the name, so a phone shows the emoji without scrolling.
- The Tabs you picked and an open Inactive section stay as they were after Android rebuilt the window. Move to Folder shows the Folder a Tab is in, dimmed, instead of leaving a gap.

### Downloads, sync and windows, round 10

- A file a dropped connection stopped goes on by itself once the network is back, also when Android ended Okapi meanwhile (Android 14 and later) and when the window shows another Profile. It waits until no extension kept out of its Profile runs, and a locked Profile's file still waits for Retry.
- Sync can bring Site settings and Site Rules, each when you include it in Settings, Sync. A Site Rule or a site allowed more that another device brings waits in Sync until you add it, and a block another device removes stays. Profiles with a lock stay out, and an older Okapi neither takes nor deletes them.
- An app that opens a Custom Tab through its session hears when a load starts, finishes or fails and when the Custom Tab shows or hides, as Chrome tells it, never the address.

### Review fixes, round 10

- A file has one fetch at a time: a Retry tapped while the file goes on in the background, or after it finished, no longer writes the rest twice.
- Sync keeps this device's Site Rule for a site while a rule another device moved to another Profile waits for you, offers no rule a Profile with a lock holds here, and stamps a change you make after an offer later than it. Turning "Include Site settings" or "Include Site Rules" on again takes your other devices' values instead of overwriting them.
- The sites with data in Site settings belong to the Profile shown, also after you switch Profile with the panel open.
- A Site Rule's Undo, after Android rebuilt the window, lasts only the time it had left.
- A name Go searches for, such as `notes.txt`, offers the other search engines too.
- The bar that says nothing saves a sign-in ends when you leave the page it shows over.
- The Profile editor and the other whole-window dialogs keep the status bar hidden, so the window under them no longer moves down.
- A search of a pasted paragraph uses its first 32 words, so it no longer fails on Android 10.
- The greyed Listen row says "Only for articles", on one line at 200% text.

### Device suite fixes, round 10

- An app's Custom Tab session hears every load's start and end, also of a page that loads before the window is first drawn or that the person closes at once. A locked Profile's Custom Tab tells that it shows, and nothing more, before the unlock.

### Device suite fixes, Android 12

- A Tab no longer shows an error page for an earlier load that failed after the next page started, which replaced that page. It happened when a restored Tab reloaded a site that was down and another page loaded at once.

### Device suite fixes, Android 10

- The status bar test reads what Android shows on Android 10, where a dialog with the focus hides the bar by its own flag and the window's flag is cleared. The app was right: the Profile editor keeps the status bar hidden there too.

### Final checks, round 10

- The privacy policy says what an app learns from a Custom Tab it opens: only that a load started, finished or failed and that the Custom Tab showed or hid.
- The privacy policy says that a download a dropped connection stopped keeps its address on the device, in a file that names no Profile and no page, for up to an hour.
- The privacy policy and SPEC say that a window's saved state holds, beside the Profile id, the row numbers an offered Undo needs, and still no address, title or page.
- SPEC and the privacy policy say that an app can guess from a missing load that its Custom Tab waits, as for a locked Profile.
- The test of two clears in a row starts both at once. With a pause between them a first clear that had ended loaded the page twice, as it should, and the test failed on the phone.

### Final checks, round 11: clearing and live Tabs

- Clearing history no longer takes what was typed into the open pages: each page loads again with its form fields filled and scrolled where it was, without its Back and Forward pages and without the visited color. Passwords don't come back. The question before the clear says what the pages lose, in History and in Clear browsing data.
- After a clear of cookies and site data, a page loads again from the site, not from the cache, which could show what it showed signed in.
- A Tab that plays sound or records with the camera or microphone stays live when other Tabs open, not only through a memory warning.
- A typed `file:`, `content:`, `moz-extension:` or `about:` address no longer goes to the search engine, as a search or for suggestions. Go opens nothing and says that Okapi opens only web pages.
- Settings says under Safe Browsing when Google's lists haven't updated for over 3 days. ADR 0002 and SECURITY.md record the open question of Mozilla's key.
- The Play listing and both privacy texts say that an extension you add is the exception to Profiles keeping apart, and that one with the cookies permission reads every Profile's cookies.
- CI builds the device test APKs once and runs each device's tests in 6 shards of about 220 tests, each with a 40-minute limit, where one run of the whole suite had 45 minutes. The cold start is timed in a job of its own.
- A Custom Tab whose page process ends during a load tells its app that the load failed, also when Android ended the process for memory.
- A Site Rule with a path reads a letter or digit written as a `%` code as itself, so `example.com/%77ork` opens where a rule for `example.com/work` sends it.

### Bookmark files, dialogs and lists, round 11

- Importing a bookmark file offers to put everything in a new Folder, on at first when more than 20 bookmarks come. The Folder arrives collapsed, with a name the Profile's top level doesn't have yet, so the Tab list stays about Tabs. Undo takes the Folder away again.
- The Profile sheet and the name typed into a new or renamed Folder or bookmark outlive a window that Android rebuilds, except for a locked Profile or a Private Tab.
- In a Private Tab the greyed Move and Open in Profile say why. The Tab Overview's and the Sidebar's menu offer "Close Private Tabs". A collapsed Folder keeps the Pinned Tab on screen listed under it. The Start Page reads each Folder's name as a heading.
- A host without an icon of its own shows its registrable domain's, never a sibling host's or another Profile's.
- The Downloads list has a search field.
- Ctrl and the mouse wheel zoom the page.
- SPEC says, and a test checks, that a device in the Portuguese of Portugal gets Okapi's Portuguese, and that a page dialog or a sign-in from a Tab behind another waits for that Tab.

### Merging round 11

- While its page is held for a clear, a Tab keeps the state its old page described last. The empty page that stands in for it no longer replaces that state, so the page comes back with its typed text and scroll every time, not only most times.

### Review of round 11, 2026-12-30

- Clearing a Profile's history from one browser window also empties the Back and Forward pages of its Tabs in the other window, and drops the ones still on their way to disk.
- A page made fullscreen turns the phone only for a video that covers at least half of it. A small clip in the page no longer turns it to landscape.
- On the Start Page, a Folder that is closed in the Tab list shows one row of tiles and "Show all", which opens it. A large import no longer pushes "Recent" out of reach.
- An address such as `file:/sdcard/a.pdf`, with one slash, is neither loaded nor searched for. The note about such an address shows in full in a bar over the page, not in a toast that Android cut short. A bar with nothing to do, such as "No app on this device can open this link.", goes by itself.
- An import into a new Folder names the Folder when it is done. A Profile that already keeps 1,000 Folders isn't offered a new one.
- The list Tab Overview also takes a picture of the shown page, so turning the grid on there shows it.
- Titles in Tab, history and bookmark lists take the direction of their own first letter.

### Last round, 2026-12-30

- When uBlock Origin can't be installed at the first start, a bar over the page says that pages load their ads and trackers until Okapi tries again at the next start. It shows once in that run.
- A typed, pasted or shared `data:` or `javascript:` address, such as `data:text/html;base64,...`, is neither loaded nor sent to the search engine, and the note about addresses that aren't web pages shows. `data: what is it` is still a search.
- uBlock Origin turns on the regional filter list for the engine's language: the one chosen for Okapi in Android's settings, or else the device's, also one Okapi shows in English. With Okapi set to German it turned on EasyList Germany, and set to Bulgarian the Bulgarian list. SPEC and the privacy policy now say so.
- A shared `data:` or `javascript:` text with links in it opens none of them and isn't searched for. A script written with a space after `javascript:`, such as `javascript: (function(){...})()`, and a `data:` address with a space after a `;` aren't searched for either.
- The bar that says uBlock Origin couldn't be installed goes once uBlock Origin runs, added from addons.mozilla.org or turned on in the same run.
- Okapi's own updates install on every build of Android 10. Some of them gave Okapi no signature for a downloaded file, and it refused each update there.

### The first runs on GitHub, 2026-12-31

- Fixed: on Android 10 and 12, the first Ctrl+Tab, Alt+Left, Alt+Right, Ctrl+Page Up or Ctrl+Page Down after a touch could do nothing. Android used the key up to give a view the focus. Okapi's window now always has a view with the focus.
- Fixed: an answer that came after "Clear browsing data", or after clearing one site, could set its cookie again. A request can outlive its page, and Okapi now drops the answer to one sent before the clear.
- Fixed: a site's service worker could go on after "Clear cookies and site data" and set the site's cookie again. On a busy device, one could also do so just after "Clear browsing data". Both now wait until the workers have ended.
- A page asked for while its Profile or its site is being cleared comes once the clear has ended.
- Fixed: on a busy device, a window a page opened could load twice, and the Tab shown was not the one its opener could write to or close, as a sign-in window needs. A window a notification's service worker opened could stay empty.
- Suggestions hold up typing less with thousands of bookmarks. Okapi went through every ranked bookmark on the main thread for each letter, which took it about 80 ms with 10,000 bookmarks on a slow device, and now takes it about 5 ms.
- Fixed: a page asked for just as the page before it failed to load could be lost. Okapi asks for it again.
- Fixed: a page you hadn't touched yet could refuse fullscreen at the first tap. The tap itself gave the page the focus, and a busy page could handle the tap before that. The page on screen now has the focus from the start, unless something else there has it, such as the address field.
- Fixed: closing Reader view, or a crashed page, could put the cursor in the address field and bring up the keyboard.
- Okapi's own fields and switches, such as the address field, no longer go through Android Autofill, and their text menu no longer offers it. Android asked your password manager about the address field each time you tapped it, in a Private Tab too, though it handed over no text. When you agreed to save a sign-in, your password manager also got the page's whole address, and now gets the site and the sign-in alone.
- Fixed: on Android 10, a slow password manager could miss a page's form after you typed an address.
- Fixed: an address sent within about half a second of another could be lost, and the first page stayed. Okapi now asks for the second again. Its address also stays in the address field while it loads.
- Fixed: when two extensions asked for more permissions at once, the second was refused without a word. It now asks once you have answered the first.
- When the device has no room for a file, the message says "Not enough storage".
- A backup password or sync passphrase that is easy to guess gets a warning.
- Fixed: while a page loaded or an update downloaded, the progress bar took part of the buttons next to it away from screen readers.

### Known limits

- No passkeys or security keys: GeckoView 162 needs a Google library for them (ADR 0017). Password managers fill passwords through Android Autofill.
- A download that Android ends with the app while it is written stops until you tap Retry. On Android 10 to 13 so does one that waited for the network.
- A Move loses unsaved form input and pages reached by submitting a form.
- Sign-in with two Accounts at once is untested on GeckoView: Google, Microsoft, GitHub and Apple still need checking with real Accounts.
- Site icons, dark pages and "Save image" need the engine's built-in Okapi extension, which runs in web pages only.
- Extensions work in every Profile until you choose some, and one with the cookies permission can't be limited. A limited extension restarts each time you show one of its Profiles, and showing one reloads the other Profiles' open pages. An extension keeps one set of settings and data for all the Profiles it works in, so uBlock Origin's trusted sites and settings apply in every Profile it works in.
- Sync needs an app that carries a folder between your devices, and runs when you open or leave Okapi and every few hours. Which Profiles each extension works in stays on each device.
- Translations are written by Claude and not yet checked by native speakers. On Android 10 to 12 there is no Language row: Okapi follows the device's language.
- Okapi has two browser windows at most. A Tab moves to the other window from its menu, not by dragging. Moved to another Profile's window, it loads again there.
- Not in v1: a built-in password manager.
- [ROADMAP.md](docs/ROADMAP.md) lists what comes next, with a GitHub issue for each gap from Chrome and Firefox.
