# Memory for live Tabs

How much memory Okapi's processes take with 1 to 5 live Tabs, measured for the live-Tab limit ([SPEC](../SPEC.md#tabs), [#45](https://github.com/cylim/android-browser/issues/45)). Taken on 2026-12-24 with GeckoView 162.

## How

`LiveTabMemoryTest` (`android/app/src/androidTest/java/app/jrny/browser/measure/`) opens Tabs one by one, each with a different English Wikipedia article (Okapi, Giraffe, Zebra, Mozilla, Android), with the limit set to 5. Once a page has loaded it waits 8 seconds and adds up the PSS and RSS of every `app.jrny.browser` process in `dumpsys meminfo`. It runs only when asked:

```sh
adb -s <serial> shell am instrument -w -e measureMemory true \
    -e class app.jrny.browser.measure.LiveTabMemoryTest \
    app.jrny.browser.test/androidx.test.runner.AndroidJUnitRunner
```

## Results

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

## What these numbers are not

- Not a real phone. The emulator is x86_64 with a desktop GPU behind it, and an arm64 phone's engine, graphics drivers and memory accounting differ. Measuring on real arm64 phones with 4, 6 and 8 GB is still open in #45.
- Not heavy pages. A Wikipedia article is light: a news site with ads, a web app or a video takes far more.
- Not drawn. The test makes Tabs live without a window, so no Tab has a drawing surface. In the app the shown Tab has one.
- Not the download size, which #45 also asks about.

## The limit

Okapi sets the limit from the memory Android reports (`ActivityManager.MemoryInfo.totalMem`), which is a little under what a phone is sold with: 2 Tabs below 2.2 GB or on a device Android marks as low on memory, 3 below 3.2 GB, 4 below 4.8 GB, and 5 above. With about 800 MB for 5 light Tabs here, 5 on a 3 GB phone would leave too little for Android and other apps. Android's memory warnings unload Tabs too (SPEC, "Tabs"). The thresholds should be checked against real phones once #45's measurements exist.
