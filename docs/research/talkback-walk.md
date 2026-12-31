# TalkBack walk, 2026-12-26

A walk through Okapi with TalkBack 17.0 on the phone emulator (JRNY_Pixel_7_API_37, Android 17), from a build of commit 811eedac with the fixes below. TalkBack's "Display speech output" setting was on, and each line in quotes is what its speech bubble showed after the step.

## How the walk was driven

Touches sent with `adb shell input` or the device tool reach the app, but TalkBack's touch explorer never sees them as gestures, so a swipe moves no focus. Touches sent through the emulator console (`adb emu event mouse`) come from the emulator's own touch screen, and TalkBack takes them as a finger's swipes, taps and double taps. A walk on the emulator needs the console.

## The walk

1. Open Okapi after a data clear. The focus starts on the Profile's name. Swiping right reads: "Personal. Heading. In list. 2 items", the Start Page hint card as one paragraph, "Personal. Button. Out of list", "Editing. Edit box. Search or address", "Scan a QR code. Button", "Voice search. Button", "Show 1 Tab. Button. 1", "More. Button". The order follows the screen, top to bottom, then the Bottom Bar from its start.
2. Type an address. A double tap on the field gives it the keyboard; typing `example.com` and Enter loads the page. TalkBack says "Browse mode on", then "Webview". Swiping right reads the page's paragraphs in order.
3. Open a Tab. On "Show 1 Tab", a double tap opens the Tab list with the focus on the selected Tab: "selected. Example Domain. example.com. Tab", then "Close Example Domain. Button", "Open a new Tab. Button", "1 Tab", "Show Tabs as a grid. Check box", "Done. Button". "Open a new Tab" opens the Tab with the focus in the address field.
4. Switch Tabs. With two Tabs the list opens on the first Tab. A double tap on the other Tab says its title, "Example Domain", then the page.
5. Menu. "More" opens the page menu: TalkBack says "Pop-Up Window", and the focus starts on "Forward. Button. disabled", then "Bookmark this page", "Share", "Reload", "Page. Heading", the Page rows, "Off. Desktop site. Switch", "Zoom out", "100%", "Zoom in", "Translate page…".
6. Bookmark. "Bookmark this page" closes the menu and the focus goes back to "More". Before the fix the bar "Bookmarked, and the Tab is pinned" with "Undo" showed but TalkBack never said it: it spoke "More. Button" and the polite live region was lost. With the fix it says "Bookmarked, and the Tab is pinned". "Save page" says "Saved on the reading list, as it is shown, to read offline".
7. Close. In the Tab list, "Close Example Domain" closes the Tab and TalkBack says "Closed Example Domain. Undo. Button. Dismiss. Button". A closed Pinned Tab reads "Closed. Example Domain. Tab".

## Fixed

- A bar that shows as the page menu closes is now announced (step 6). The bar is a pane titled by its message, as well as a polite live region.
- The Tab count was read twice, "Show 1 Tab. Button. 1". The digit is hidden from screen readers, and TalkBack says "Show all 2 Tabs. Button".

## Left as they are

- Every menu says "Pop-Up Window" as it opens. That is the window title Compose gives every popup, and a pane title on the menu doesn't change it.
- The page itself is "Webview" before its paragraphs. GeckoView 162 gives its view that name.
- A long press is offered as "Double-tap and hold to More actions", TalkBack's words around the label "More actions".
- In the Tab list, the "1 Tab" count is read after the Tabs and the new Tab button, where it sits on screen.
