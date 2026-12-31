# Okapi privacy policy

Effective date: 29 December 2026

<!--
This is the canonical text. website/public/privacy.html publishes the same policy. Change both
together, and change the effective date in both.

TODO(owner): Before you enter this policy's address in Play Console:
- Add the developer name exactly as Google Play shows it, in "Who makes Okapi".
- Delete each TODO(owner) once it is done. Before you enter the address in Play Console, this must print nothing:
  grep -n "TODO(owner)" docs/playstore/privacy-policy.md website/public/privacy.html
-->

This policy covers Okapi by JRNY, the Android app with the application ID `app.jrny.browser`. It says what the app keeps on your device, what it sends off your device and who receives it, and how you delete it.

In short: Okapi has no server, no accounts, no ads and no analytics. Okapi keeps your history, bookmarks, cookies and site data on your device. An extension you add can read the pages its permissions allow and send what it reads to its developer. What leaves your device goes to the sites you open, to your search engine while you type in the address field, to Google's Safe Browsing service through the app's web engine, to Mozilla's servers for the engine's security lists, to the servers of the filter lists that block ads and trackers, to addons.mozilla.org when you add extensions, to each extension's update server when Okapi checks for updates: addons.mozilla.org, or a server that an extension installed from a file names, and, only if you turn on push, to the push server of the distributor app you choose, which learns which sites notify you but not what they say.

## Who makes Okapi

Okapi is free software under the MIT License. It carries uBlock Origin, unchanged, which is free software under the GPL-3.0 license, and installs it on the first start. Okapi is built in public at <https://github.com/cylim/android-browser>. In this policy, "we" means the people who maintain it.

> TODO(owner): developer name, exactly as Google Play shows it.

We run no server for the app, and the app sends nothing to us.

## What stays on your device

Okapi keeps your data in its private storage on your device, where other apps can't read it. Android's cloud backup and device-to-device transfer leave all of it out, so none of it is copied to a backup or to a new device.

Each Profile keeps its own:

- cookies, site storage, cache, site permissions and service workers
- Site settings: what it remembers about each site, such as the permissions you gave or refused, its zoom, and "Never translate" for a site you chose it for. A Private Tab adds none.
- Tabs: each normal Tab's address, title and scroll position, and the address and title of up to 50 of its Back and Forward pages, so that Tabs come back after Android closes the app. What you typed into a page and what a page stored are never kept with them. Clearing the Profile's history removes them.
- history: every visit of the last 90 days, at least the latest 5,000 visits of any age, and at most 50,000
- bookmarks, which are its Pinned Tabs, and its Folders. A bookmark you remove stays, with its name and Folder, only for the seconds its Undo is offered, and goes at the latest when the app next starts.
- reading list, with Reader view's copy of each page that looked like an article when you added it from a normal Tab: its text and the addresses of its pictures, for the 100 pages added last. It goes when the page leaves the list.
- pages you saved with "Save page" from a normal Tab: the page as it was shown, with its style and pictures written in, but without its scripts or what you typed into it, for the 25 pages saved last in each Profile. It goes when the page leaves the list, with its Profile, or with Clear browsing data's "Pages saved on the reading list". Backups and Sync never carry it.
- its last 10 closed Tabs, with only their address and title, or more for the seconds after many close at once, so that Undo can bring them all back
- with push on, the push subscriptions of its sites, with the keys that decrypt them
- list of downloads
- photos and videos you take with "Take photo" or "Record video" for a page's file field, and a copy of each file you choose for one, kept in the app's cache until the app next starts, so the page can read them. This is the same in a Private Tab.
- site icons: the icon of each site the Profile has shown, as the site sent it while its page loaded
- name, color and avatar

With two browser windows open, Android keeps each window's state while the app is in the background, so the windows come back after Android ends the app. That state holds the id of the Profile the window shows and, while an Undo is offered, the row numbers of what it would bring back. It holds no address, title or page.

The Tab Overview's grid shows a small picture of each Tab's page. Okapi keeps these pictures in memory only, never on disk, keeps none for a locked Profile, and drops each one with its Tab.

One Profile can't see another Profile's data. An extension you add is the exception: it can see the pages its permissions allow in every Profile it works in, and one with the cookies permission can read the cookies of every Profile.

For all Profiles together, the app keeps your settings, such as the search engine, Search suggestions, Safe Browsing and the theme, your Site Rules and your changes to the list of link wrappers. Extensions you add keep their own settings and data, for all Profiles together, and the app keeps the Profiles you chose for each one. uBlock Origin keeps its settings, its filter lists, your own filters, its trusted sites and its counts of what it blocked. The engine keeps the language models you downloaded for translating pages.

Okapi sends none of this to us or to anyone else. Extensions you add are the exception: see "Extensions" below.

### Backup files you make

Settings → Export backup saves a copy of every Profile's name and look, bookmarks and Folders, reading list, history, open Tabs and Site settings, with your settings, Site Rules, changes to the list of link wrappers, the Profiles each extension works in and which Profiles take push, to a file in a place you choose. Cookies, site storage, sign-ins, push subscriptions and their keys, Private Tabs, the reading list's copies of pages and downloaded files are never in it. When all the history would make the file larger than 16 MB, only the newest visits go in it, and the export says how many were left out. The file is encrypted with a password you set (AES-256-GCM, with a key derived from the password by PBKDF2), unless you turn that off; then anyone who has the file can read it. Okapi sends the file nowhere itself. If you save it to a cloud drive, that drive's provider holds it, under their own terms. Import backup reads a file you choose, only when you ask. Export bookmarks saves the Active Profile's bookmarks and Folders, and nothing else, as an HTML file other browsers can import. That file has no password: anyone who has it can read those bookmarks. Import bookmarks reads an HTML file of bookmarks you choose, only when you ask, into the Active Profile. Okapi reads its text only: nothing in it runs, and no page or icon it names is fetched. A PDF or an HTML file another app opens in Okapi, such as a file manager, is read only to show it, in a window of its own apart from every Profile. Okapi keeps nothing of it, and an HTML file loads nothing from the web and looks up no site's name. An extension you allow in Private Tabs runs in that window too, as in a Private Tab, and one that may read Tabs' addresses can read the file, since its address holds it.

### Sync files

Settings → Sync is off until you turn it on. Then Okapi writes an encrypted file for this device to a folder you pick, and reads the files your other devices write there: each Profile's name and look, bookmarks, Folders, reading list and open Tabs, its history, Site settings and Site Rules if you choose each of them, and the address and title of each page you send to another device with "Send to device" until that device opens it. The file also holds a mark of the phone it was written on: a SHA-256 hash of the id Android gives Okapi there, which stays when Okapi's data is cleared, so a new install on the same phone knows its own old file and removes it. The hash names nothing, and only your devices can read it in the encrypted file. A Profile with a lock, Private Tabs, cookies, site storage and sign-ins are never in it. A Site Rule, or a site allowed a permission, pop-ups, sound that plays by itself or its scripts, that comes from another device waits in Sync until you add it. The file is encrypted with a passphrase you set (AES-256-GCM, with a key derived from the passphrase by PBKDF2), which Okapi keeps on the device under a key in Android's keystore. When the history would make the file larger than 16 MB, only the newest visits go in it, and Sync says how many stayed on this device only. Okapi contacts no server for sync. The app that carries the folder between your devices, such as a cloud drive's app or Syncthing, is one you chose, and holds the encrypted files under its own terms. It can see their names, sizes and when they change, but not what they hold. "Turn off sync" removes this device's file from the folder.

## What leaves your device, and who receives it

### Sites you open

Okapi shows pages with GeckoView, Mozilla's web engine, which is part of the app. When you open a page, the engine requests it from that site's server, as any browser does. The site receives your IP address, the address you asked for, the Profile's cookies for that site and the browser details the engine sends, which name Firefox for Android and the languages you read: the device's, or those you choose in Settings. Unless you turn it off in Settings, the engine also tells every site that you don't want your data sold or shared (Global Privacy Control); Private Tabs always tell them. A site embedded in another site gets its own cookies there, so it can't use its cookies to follow you from site to site. The exceptions are sign-ins. A sign-in window a site opens, or a sign-in page it sends you through and back, gets its cookies, as in Firefox. An embedded site that asks for its cookies, as an embedded sign-in button may, gets them only if you choose Allow when Okapi asks, and can then recognise you on the site that embeds it. Clearing the Profile's cookies and site data takes that access back. None of this stops other ways of recognising a device, such as fingerprinting.

A site can store cookies and other data in the Profile you opened it in. What a site does with your data is up to that site and its own privacy policy.

If you use a password manager through Android Autofill, that app sees the forms it fills, the site they are on and what you type in them, under its own privacy policy. That includes the dialog of a site that asks for a username and password before it sends its page. For a form without a password field, such as a checkout, Okapi itself hands it the fields that say they hold a name, an address, a phone number, a card or a one-time code, or that Firefox's rules name so, with what each is for and where it is on the page, never what you type in them, so it can fill them but not save them. A card field in a payment provider's frame is handed as that frame's site. Okapi doesn't hand it the forms or that dialog of a Private Tab, so it can't fill or save them there, unless you turn on Settings → "Password manager in Private Tabs". Then it can fill a Private Tab's sign-in forms and learns their sites, but is never handed what you type there and never offered to save it. That dialog of a Private Tab stays out either way. Okapi doesn't store passwords.

A site can ask for a certificate that identifies you, as an employer's sign-in may. Android's own chooser shows the certificates installed on your device, and the site gets the one you pick, or none. Okapi keeps only which one you picked, or that you picked none, for that site and Profile, in memory, until the app ends or you clear the Profile's data.

### Your search engine

Your search engine is Google, unless you choose Bing, DuckDuckGo, Brave Search, Startpage, Ecosia or Qwant in Settings, or add search engines of your own by their addresses. A keyword typed before a search, or a tap on another engine under the suggestions, sends that one search to that engine instead. When the page you are on names its site's own search engine, Settings offers to add it; the app fetches that site's description of it, as the page would, only when you tap to add it, and never from a Private Tab. The search engine receives your text in two ways:

- **When you search.** The search opens as a page in the Tab, like any other site you open.
- **Search suggestions.** While you type in the address field, the app sends what you have typed to the search engine, a moment (150 milliseconds) after you stop typing, and shows the searches it suggests. The request goes over HTTPS and carries no cookies, so the search engine can't link it to an Account or a Profile. Its user agent names a browser, but not your device. The search engine still sees your IP address. With a keyword typed first, such as `@bing cats`, the rest of the text goes for suggestions to that engine instead, as you type, under the same rules below.

The app doesn't send text to the search engine for suggestions:

- when Search suggestions is off in Settings
- from a Private Tab
- when the engine is one of your own and you gave it no suggestions address: it receives only your searches. A suggestions address must be on the same site as the engine's search address
- when the text starts with `http://` or `https://`, or reads as a web address
- when the text is shaped like credentials, such as `name:secret@example.com`
- when the text has a colon before its first `/`, `?` or `#`, such as `admin:hunter2`, because an `@` typed next would make it credentials

So a search such as `python: list comprehension` gets no suggestions from the search engine. Pressing Go still searches for it.

With Search suggestions off, the address field still suggests pages from the Profile's bookmarks and history, from the device.

### Google Safe Browsing

The engine downloads Google Safe Browsing's lists of dangerous sites and checks the addresses of pages against them on your device, and warns you before a page known to be dangerous opens. When an address matches an entry, the engine sends Google a short part of a hash of the address to confirm it, not the address itself. Google runs the service; the engine uses Mozilla's access to it. Safe Browsing is on by default. To turn it off, turn off Safe Browsing in Settings. The change also applies to pages that are already open. Off, the engine no longer checks pages with Google or downloads Google's lists. Mozilla's list of harmful extensions, which comes from Mozilla's servers, stays on.

Files you download aren't checked against Safe Browsing, as in Firefox for Android: that check would send each file's hash to Google.

### Secure DNS

Secure DNS is off by default, and then the engine looks up the sites you open through your network's own resolver, as any app does. If you choose a resolver in Settings → Secure DNS (Cloudflare, Quad9, NextDNS or an address you type), the engine sends it the name of every site you look up, from every Profile and from Private Tabs, over HTTPS, along with your IP address. The resolver you choose runs that service under its own privacy policy. With "Only use secure DNS" off, your network's resolver still answers when the chosen one can't. It looks up the search engine's name for search suggestions too, and never sees what you type.

### Filter lists for ad and tracker blocking

Okapi blocks ads and trackers with uBlock Origin, an extension that Okapi installs on the first start. You can turn it off or remove it in Settings → Extensions. uBlock Origin decides what to block on your device, from its filter lists. It checks every hour while the app runs whether a list needs updating, and downloads a list again once the list's own expiry has passed, usually after a few hours to a few days.

It downloads the lists it uses by default from the lists' own servers: `ublockorigin.github.io`, `ublockorigin.pages.dev`, `cdn.jsdelivr.net` and `raw.githubusercontent.com` for uBlock Origin's own lists, EasyList and EasyPrivacy; `filters.adtidy.org` for AdGuard Mobile; `pgl.yoyo.org` for Peter Lowe's list; `malware-filter.gitlab.io` and `curbengh.github.io` for the Online Malicious URL Blocklist; and `publicsuffix.org` for the Public Suffix List. A list you turn on in its dashboard comes from that list's own server. If the engine's language, which is the language you chose for Okapi in Android's settings or else your device's, matches one of uBlock Origin's 38 regional lists, uBlock Origin turns that list on too on its first start, also when Okapi itself shows English because it has no text in that language, and downloads it from that list's own server: `easylist.to`, `easylist-downloads.adblockplus.org`, `filters.adtidy.org`, `cdn.statically.io`, `cdn.jsdelivr.net`, `raw.githubusercontent.com`, `hole.cert.pl`, `stanev.org`, `ubo-et.lepik.io` or `www.void.gr`. These servers receive your IP address, the address of the list and the browser details the engine sends. They receive no cookies of any Profile and nothing about the pages you open.

Okapi hides the notices of common cookie consent tools, and those the EasyList Cookie List names for a site, on the device, with rules inside the app. It downloads nothing for this, and answers no notice for you, so a site gets no consent from you. Settings → "Hide cookie notices" turns it off, and a site's Site settings turn it off for that site.

uBlock Origin is on by default. To let one site load everything, turn uBlock Origin off for that site in its popup: page menu → uBlock Origin. Its settings, your own filters and its trusted sites stay on your device and apply in every Profile.

### Extensions

When you add an extension from addons.mozilla.org, the engine downloads it from Mozilla's servers, as your browser downloads any file, and checks Mozilla's signature on it. Once a day, and when you tap Check for updates, Okapi asks each extension's update server whether it has a newer version. For an extension from addons.mozilla.org, that server is Mozilla's, `versioncheck-bg.addons.mozilla.org`. An extension installed from a file can name its own update server. The engine sends that server the extension's id and version and whether it is on, with the engine's version, that it runs on Android, the device's processor type and your language. The request carries no cookie and nothing about the pages you open.

Extensions you add are made by their developers, not by us. An extension can see and change the pages its permissions allow, in every Profile unless you choose its Profiles in Settings → Extensions, and can send data to its developer under the developer's own policy. While another Profile is shown, Okapi turns a limited extension off and unloads that Profile's pages before it turns the extension on again. An extension with the cookies permission can read the cookies of every Profile, so it can't be limited. Before you add one, Okapi lists what it can do and what it says it sends its developer. To stop an extension, turn it off or remove it in Settings → Extensions. Removing it deletes the data it kept on your device.

### Site notifications

Sites you allow can show notifications while one of their pages is open. Okapi shows them as Android notifications, which name the site and the Profile and stay on your device; on the lock screen each says only that a site sent one. A Profile with its lock on gets notifications that name nothing, and Private Tabs get none. A notification's icon is fetched from the site, or from the https address the site gives, without cookies. To stop a site, block it in Settings → Site settings.

Push is off by default. It lets a site you allow notify you while its pages are closed. To use it, you install a UnifiedPush distributor app, such as ntfy, whose default server is ntfy.sh, or Sunup, which uses Mozilla's push server, and choose it in Settings → Push, with the Profiles whose sites may push. Okapi contacts no push server itself. When a site subscribes, Okapi asks the distributor app for an address, and gives that address to the site with keys that Okapi makes and keeps on your device. The site's server sends each notification to that address, encrypted with those keys. The distributor app and the push server it uses learn which sites send you notifications and when, and your IP address, but not what the notifications say. They run under their own privacy policies. Okapi decrypts each one on your device. The keys never leave your device and are never in a backup. A Profile with its lock on and Private Tabs get no push. Turning push off, blocking a site, clearing a Profile's cookies or deleting a Profile ends its subscriptions at the distributor.

### Page translation

Okapi translates pages on your device, with the engine's own translator and Mozilla's language models. The page's text never leaves your device. A language's models download only when you ask for a translation, after Okapi has shown their size, when you tap Download in Settings → Translations, or the first time a page in a language you chose to always translate loads. The engine downloads them, and the translator itself, from Mozilla's `firefox-settings-attachments.cdn.mozilla.net`, which it also uses for its security lists. Mozilla signs them, and the engine checks the signature. That server receives your IP address and the files asked for, so it can tell which languages you translate. It receives no cookies of any Profile and nothing about the pages you open.

The models stay on your device for all Profiles together, until you delete them in Settings → Translations. The engine also keeps the last three languages you translated to and the languages you chose to always translate, never a page or a site. A site you ticked "Never translate" for is kept in that Profile's Site settings, which a backup carries; a Private Tab doesn't offer it. To find a page's language, the engine reads the list of languages it can translate from Mozilla's Remote Settings, described under "The engine's own updates", which carries nothing about the page.

### Listen

Listen, in the page menu, reads an article aloud. Okapi hands the article's title and text to your device's text-to-speech app, the one Android uses for speech, such as Google's speech services, which reads it under its own privacy policy. Okapi asks it only for a voice that is on your device and needs no internet, so the text isn't sent to a server for speech; when the language has no such voice, Okapi says so and reads nothing. The page's address and cookies don't go with the text. A Private Tab and a Profile with its lock on don't offer Listen, so their pages never reach that app.

### Check for new versions

Settings → About → "Check for new versions" is off until you turn it on. Then, once a day at most and only while you use Okapi, the app asks GitHub, which hosts Okapi's releases, for the latest one, at `api.github.com`. The request goes over HTTPS through the engine, carries no cookies, and names only "Okapi" as its user agent and English as its language, the same for everyone. It says nothing about you, your Profiles or your pages. GitHub receives your IP address and the time, under its own privacy statement. Okapi keeps only the newest version's number, whether it has a newer engine, and the size and SHA-256 that GitHub gives for its APK, and shows the version in About. The check downloads and installs nothing by itself. Off, Okapi asks no server about new versions.

### Install new versions

In the version of Okapi from GitHub, Settings → About → "Install new versions" is off until you turn it on. Then Okapi downloads each newer version that the check names from GitHub: by itself only on Wi-Fi or another unmetered network, and on any network when you tap "Download". The request goes to `github.com`, which sends the file from `release-assets.githubusercontent.com` or `objects.githubusercontent.com`. It goes over HTTPS through the engine, carries no cookies, and names only "Okapi" as its user agent and English as its language, as the check does. It tells GitHub nothing new but which file is downloaded. GitHub receives your IP address and the time, under its own privacy statement. The file waits in Okapi's own storage until you tap "Install", and Android asks you before it installs it. Once it is installed, refused or found wrong, Okapi deletes it. The Google Play version of Okapi doesn't have this setting: Google Play updates it. A copy that F-Droid, Obtainium or another store installed is left to that store.

### The engine's own updates

GeckoView keeps its security data current by itself. At the first start and then once a day, it downloads Mozilla's Remote Settings from `firefox.settings.services.mozilla.com`, `firefox-settings-attachments.cdn.mozilla.net` and `content-signature-2.cdn.mozilla.net`: lists of revoked and intermediate certificates, of blocked extensions and graphics drivers, and of tracker addresses that the engine reads to label requests. Mozilla signs each list, and the engine checks the signature. These servers receive your IP address, the engine's version and which lists it already has. They receive no cookies of any Profile and nothing about the pages you open.

We recorded every host a fresh install contacts with no page open, over its first 10 minutes, from the engine's log of each lookup and of each request it sends. None of those requests carried a cookie. Besides Mozilla's Remote Settings, they are Safe Browsing's server and uBlock Origin's filter-list servers, described above. Okapi turns off the engine's network checks, which would fetch a page from `firefox-portal-detection.com` and look up `example.org`, `cloudflare-dns.com` and `ipv4only.arpa` at each start. Unless you turn on Secure DNS, your device's own DNS resolver answers every lookup. It also turns off the engine's fetch of each extension's store listing from `services.addons.mozilla.org`.

Okapi sets up no telemetry and no crash reporting in the engine, so the engine sends Mozilla no usage statistics or crash reports.

### Downloads

A page can only offer a file. Nothing is saved until you agree. The engine asks the site for the file as the page would, with the Profile's cookies for that site, and the site receives what is listed under "Sites you open". Once you agree, Okapi saves the file to your device's Downloads folder. Okapi writes the file in its own process, and shows its progress in a notification while it is written, with another when it ends. These notifications stay on your device; a file from a Private Tab or a locked Profile is never named in them, and none names a file on the lock screen. Retry fetches a failed file again from the same site, with the Profile's cookies, asking only for the part that is missing when the site allows it. A file a dropped connection stopped is fetched again the same way once the network is back, from Android 14 also after Android closed Okapi, unless its Profile has a lock. Until then Okapi keeps the file's address in a file of its own on the device, for up to an hour. That file names no Profile and no page. Downloads is a shared folder, so other apps that can read your files can read the files you download. When you open a finished file, Android gives it to the app that you choose.

### Protected video (DRM)

Some streaming sites protect their videos against copying (DRM). The engine plays them through Android's own DRM system (Widevine on most devices), once you allow the site: Okapi asks the first time a site wants it, and keeps your answer in the site's settings. Ticking "Protected content (DRM)" in Settings → Pages → "Site permissions" refuses it to every site you haven't answered, without asking. To play such a video, your device's DRM system asks the site's licence server for a key. The request carries information about your device's DRM system, which the site and its DRM provider can use to tell devices apart. The first time a video needs it, Android may also ask Google to set up the DRM system on your device. Pages without protected video send none of this.

## Private Tabs

Each Profile can open Private Tabs. Private Tabs:

- share a temporary store of cookies and site data, separate from the Profile's own
- never write to history and never take links from other apps
- aren't saved, and don't come back after the app closes
- block screenshots and the recent-apps preview while one is showing
- never send text to the search engine for suggestions
- don't keep site icons
- show no page pictures elsewhere: the Tab Overview's grid pictures a Private Tab's page only while a Private Tab is showing, keeps the picture in memory only, and drops it when the Tab closes

Their cookies and site storage are kept in memory. Once the last Private Tab of the Profile closes, no page can reach them again, and Okapi has the engine delete their cookies from memory right then. Site databases (IndexedDB) are the one exception: the engine writes them to disk encrypted, with a key it holds only in memory, and deletes them once no Private Tab is open. If Android ends the app first, the key goes with it, so what is left can't be read. A file you download in a Private Tab is saved to your Downloads folder, but isn't added to the Profile's list of downloads.

Private Tabs don't hide you from the sites you open, from your network or from Safe Browsing. Sites still receive what is listed under "Sites you open".

## How to delete your data

We hold no data about you, so there is nothing for us to give you or delete. Your data is on your device, and you delete it there:

- **Clear history.** In a Profile's history, Clear history removes every visit, and the icons of sites the Profile has no bookmark or open Tab of. Sign-ins, cookies and open Tabs stay. You can also delete one visit, or pick several and delete them together.
- **Delete a Profile.** Its history, bookmarks, Folders, reading list with its saved pages, recently closed Tabs, list of downloads, site icons, push subscriptions and the Site Rules that name it are deleted at once, and its Tabs close. Its cookies, site storage and cache are wiped at once, and again the next time the app starts fresh, in case a page still open wrote something meanwhile. Until then, Settings shows how many Profiles are waiting to be removed. The last Profile can't be deleted.
- **Uninstall the app.** Android deletes all of the app's data. Clearing the app's storage in Android's settings does the same and keeps the app.
- **Downloaded files** stay in your Downloads folder in every case. Delete them with a file manager.

## How your data is protected

- The app has no server, so we have no copy of your data to lose.
- Each Profile has its own web data store. A Move to another Profile carries only the page's address.
- An app that opens a page in a Custom Tab of Okapi learns, as Chrome would tell it, only that a load started, finished or failed and that the Custom Tab showed or hid. It learns no address, title or Profile. Of a locked Profile it learns only that its Custom Tab shows, so it can guess from the missing load that the page waits, as for a slow network.
- Each site of each Profile loads in page processes of its own, which Android keeps apart from the app's files and permissions. A page that breaks the engine's renderer reaches only its own site's data in its own Profile.
- App data stays in the app's private storage, and Android's cloud backups and device transfers leave it out.
- A backup file you export is encrypted with your password unless you choose otherwise.
- Search suggestion requests use HTTPS and carry no cookies.
- A download is fetched by the engine as a page is, so each site on the way, redirects included, receives only its own cookies.
- A Profile or Private Tabs you lock open only after Android's own fingerprint, face or screen-lock prompt. Android checks it; Okapi never sees your fingerprint, face or PIN.
- Release builds don't write addresses, page titles or cookies to the device log.
- Okapi adds no API keys or other secrets. The engine, as Mozilla builds it, carries Mozilla's own key for Google Safe Browsing, which is how it uses Mozilla's access to that service. The check of each release build fails when that key is missing.

## What Okapi doesn't do

- There is no JRNY account. You don't sign in to the app itself.
- It shows no ads of its own.
- It has no analytics and no crash reporting, and sets up neither in its engine.
- It contains no Google Play Services or Firebase libraries.
- It sends none of your data to us, and we don't sell data.
- It asks Android for internet access, and for notifications to show a download's progress, the controls of a page playing sound or video, which Tab uses the camera or microphone, and the notifications of sites you allow. It asks for the camera, the microphone or your location only when a site you allowed wants them, and passes them to that site alone. It also asks for the camera when you choose "Take photo" or "Record video" for a page's file field, because Android lets it start the camera app only then. It also asks for the camera when you open the QR code scanner in the address field, which reads the camera's picture on the device while that screen is open and keeps no picture. On Android 17 and later it also asks for access to devices on your local network, such as a router or a printer, the first time you open one by its address; pages still can't reach them. Okapi never keeps them, and doesn't ask for your contacts. Voice search in the address field doesn't use the microphone itself: it opens your device's own speech recognizer app, which listens under its own privacy policy and gives Okapi back only the words, which then go to your search engine as a search.

## Children

Okapi is a general-purpose web browser. It opens any site and has no content filter or parental controls, so it isn't designed for children. It sends us nothing about anyone, children included.

## Changes to this policy

When a release of Okapi changes what leaves your device, we update this policy in that release and change its effective date. Every change to this policy is in the history of this file on GitHub: <https://github.com/cylim/android-browser/commits/main/docs/playstore/privacy-policy.md>.

## Contact

To ask about this policy or about privacy in Okapi, open an issue at <https://github.com/cylim/android-browser/issues>. Issues are public, so don't put personal information in one.

To report a privacy problem privately, for example data that leaves your device when this policy says it doesn't, follow the [security policy](https://github.com/cylim/android-browser/blob/main/SECURITY.md): on the repository's Security tab, select **Report a vulnerability**.
