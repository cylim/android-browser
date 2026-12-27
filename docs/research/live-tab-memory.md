# Memory for live Tabs

How much memory Okapi's processes take with 1 to 5 live Tabs, and what Android's memory killer ends when memory runs short, measured for the live-Tab limit ([SPEC](../SPEC.md#tabs), [#45](https://github.com/cylim/android-browser/issues/45)). The first study was taken on 2026-12-24 and the second on 2026-12-27, both with GeckoView 162.

## Light pages

### How

`LiveTabMemoryTest` (`android/app/src/androidTest/java/app/jrny/browser/measure/`) opens Tabs one by one, each with a different English Wikipedia article (Okapi, Giraffe, Zebra, Mozilla, Android), with the limit set to 5. Once a page has loaded it waits 8 seconds and adds up the PSS and RSS of every `app.jrny.browser` process in `dumpsys meminfo`. It runs only when asked:

```sh
adb -s <serial> shell am instrument -w -e measureMemory true \
    -e class app.jrny.browser.measure.LiveTabMemoryTest \
    app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner
```

### Results

Emulator `JRNY_Pixel_7_API_37`: Android 17, x86_64, 4 GB of memory (`MemTotal` 4,006,176 kB). Three runs, in MB:

| Live Tabs | PSS, run 1 | PSS, run 2 | PSS, run 3 | RSS, run 3 |
|---|---|---|---|---|
| 0 (engine started) | 228 | 252 | 254 | 548 |
| 1 | 607 | 538 | 601 | 1,471 |
| 2 | 726 | 620 | 730 | 1,757 |
| 3 | 674 | 610 | 673 | 1,703 |
| 4 | 759 | 622 | 784 | 1,814 |
| 5 | 774 | 694 | 782 | 1,811 |

The engine ran 2 page processes in every case, however many Tabs were live: Tabs share them. So the first page costs about 350 MB, mostly the page process starting, and each further Wikipedia article about 20 to 60 MB. Counts 2 and 3 differ by less than the runs differ from each other.

## When memory runs short

### How

`LowMemoryTest` (same folder) opens as many Tabs as the device's limit allows. Each Tab loads a page that keeps 128 MB of data in script and draws a canvas of 2048 by 2048 pixels. The pages are on three sites in turn (the device's network address, `127.0.0.1` and `localhost`), so each has page processes of its own. Then a Private Tab opens a page that takes 16 MB more each quarter second, up to 4 GB, as a runaway web app does. The test logs the PSS of every `app.jrny.browser` process from `dumpsys meminfo` at each step, the time from `load()` to the page's `load` event, each page process that ends, and whether each Tab comes back when shown again. `logcat` gives what `lowmemorykiller` ended and the `oom_score_adj` it saw. The test runs only when asked:

```sh
adb -s <serial> shell am instrument -w -e measureMemory true \
    -e class app.jrny.browser.measure.LowMemoryTest \
    app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner
```

The 2 GB devices are the `okapi-score-api31` (Android 12) and `okapi-score-api29` (Android 10) emulators started with `-memory 2048`. Android reports 1,967 MB and 1,992 MB. The 3 GB device is `JRNY_Pixel_7_API_37` (Android 17) with 2,972 MB, and the 4 GB one is the same emulator with 3,912 MB. All are x86_64.

Most runs below filled that data with a repeated number. Android's compressed swap shrinks such pages, so those runs ask less of the memory killer than real pages do, and that is why nothing ended at 4 GB. The test now fills the data with random bytes, and the rows marked "random" come from it.

### What it costs to load the Tabs

PSS in MB once the limit is reached, with the engine's settings before ADR 0019 (each site isolated, page processes as the app), with the strategy at `0` (as Firefox for Android ships), with `isolatedProcessEnabled`, and with `appZygoteProcessEnabled` (what Okapi ships now). "Each page process" is the PSS of one page process with one heavy page in it.

| Device | Live Tabs | Setting | All processes | Each page process | Loads, ms |
|---|---|---|---|---|---|
| Android 17, 4 GB | 4 | before | 1,337 | 206 | 727, 564, 406, 102 |
| Android 17, 4 GB | 4 | strategy 0 | 1,171 | 344 (2 pages) | 610, 151, 104, 104 |
| Android 17, 4 GB | 4 | isolated | 1,214 | 207 | 1,555, 357, 353, 102 |
| Android 17, 4 GB | 4 | zygote | 1,181 | 192, zygote 15 | 736, 303, 253, 155 |
| Android 17, 3 GB | 3 | before | 1,253 | 204 | 507, 408, 303 |
| Android 17, 3 GB | 3 | zygote | 1,201 | 187, zygote 14 | 456, 255, 252 |
| Android 12, 2 GB | 2 | before | 876 | 185 to 223 | 507, 771 |
| Android 12, 2 GB | 2 | strategy 0 | 866 | 212 | 812, 103 |
| Android 12, 2 GB | 2 | isolated | 871 | 211 | 961, 305 |
| Android 12, 2 GB | 2 | zygote | 840 | 195, zygote 17 | 1,371, 408 |
| Android 12, 2 GB | 2 | zygote, random | 805 | 172 to 182, zygote 5 | 1,064, 1,011 |
| Android 10, 2 GB | 2 | before | 966 | 195 to 226 | 1,326, 710 |
| Android 10, 2 GB | 2 | zygote | 972 | 193, zygote 11 | 4,149, 769 |

The app's main process, which runs the test too, took 250 to 550 MB, and it varies more between runs than the settings differ. With 4 live Tabs on 3 sites, two Tabs share a site's process, which is why one page process holds 2 pages there. With the strategy at `0`, the third site's Tab shares a process too and loads in about 100 ms, as the process is there already. The first page from the zygote on Android 10 took 4.1 seconds, as the zygote starts with it.

### What the memory killer ends

In every run on 2 GB and 3 GB, and with every setting:

- `lowmemorykiller` ended the growing page's process, which had `oom_score_adj` 0, as the shown page has. Before it, it ended other apps' processes and Gecko's crash helper process. The engine's spare page process, which it keeps ready for the next page, ended too.
- Okapi's main process lived on. So did the Tabs' sign-ins and the Private Tab store, which live in it.
- The process of the hidden Tab that was still live ended within a second after the growing page's, and the memory killer's log doesn't list it. Okapi unloads that Tab itself: an ended page process counts as a warning that memory runs low (SPEC, "Tabs"), and the hidden live Tabs unload down to half the limit.
- Each Tab, shown again, loaded its page again in a new process, in 160 to 1,040 ms.

With the repeated number, the growing page reached 1,344 to 1,808 MB on 2 GB before it ended, and 3,152 MB on 3 GB. On 4 GB it reached the 4 GB cap and nothing ended. With random bytes on 2 GB it ended at 944 MB.

### The app in the background

Observed by hand on 2026-12-27 on `okapi-score-api31` with 2 GB (Android 12), with the release settings of ADR 0019 in a debug build:

1. Okapi opened two Tabs on one site, each with a page of 128 MB of random bytes, from a server on the host. The site's one page process took 318 MB of PSS, the main process 337 MB, and 258 MB stayed available.
2. Home. Android put Okapi at `oom_score_adj` 700, the app used last, and Okapi unloaded its hidden live Tabs, as SPEC "Tabs" says for an app in the background.
3. Chrome opened a page that takes 16 MB more each quarter second. Within 16 seconds `lowmemorykiller` ended Okapi's GPU process, its crash helper and then its main process, after the cached apps.
4. Okapi, opened again, showed all 3 Tabs and loaded the shown one again, at the same address.

So on 2 GB, an app that takes memory in front can end Okapi in the background, as it can end any app there. The normal Tabs come back with their addresses and Back pages. Private Tabs live only in the main process, so they would be gone, by design (SPEC, "Private Tabs").

## What these numbers are not

- Not a real phone. The emulator is x86_64 with a desktop GPU behind it, and an arm64 phone's engine, graphics drivers and memory accounting differ. Measuring on real arm64 phones with 4, 6 and 8 GB is still open in #45.
- Not heavy pages. A Wikipedia article is light: a news site with ads, a web app or a video takes far more.
- Not drawn. The tests make Tabs live without a window, so no Tab has a drawing surface. In the app the shown Tab has one.
- Not the memory killer of a real phone. Each emulator has compressed swap and the image's own `lmkd` settings, which a phone maker may change.
- Not the download size, which #45 also asks about.

## The limit

Okapi sets the limit from the memory Android reports (`ActivityManager.MemoryInfo.totalMem`), which is a little under what a phone is sold with: 2 Tabs below 2.2 GB or on a device Android marks as low on memory, 3 below 3.2 GB, 4 below 4.8 GB, and 5 above. With about 800 MB for 5 light Tabs here, 5 on a 3 GB phone would leave too little for Android and other apps. Android's memory warnings unload Tabs too (SPEC, "Tabs").

The runs on 2 GB and 3 GB keep these thresholds. With 2 heavy Tabs on 2 GB, 240 to 500 MB stayed available, and a third heavy page of about 200 MB would leave Android almost nothing before any other app runs. With 3 heavy Tabs on 3 GB, 650 to 750 MB stayed available. In each run the memory killer ended the page that took the memory, never Okapi's main process, and each Tab came back when shown. So a lower limit would only unload more Tabs, and a higher one would leave too little. The thresholds should still be checked against real phones once #45's measurements exist.

The emulator's `-prop ro.config.low_ram=true` didn't reach Android: `isLowRamDevice` stayed false. Okapi gives such a device the same limit of 2 as any device below 2.2 GB, which `LiveTabLimitTest` checks.
