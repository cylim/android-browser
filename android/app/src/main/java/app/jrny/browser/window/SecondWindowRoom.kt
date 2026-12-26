package app.jrny.browser.window

/**
 * Whether Android puts a second browser window beside this one, so the Profile menu offers it
 * (SPEC, "Two browser windows"): a window 600dp wide or more, one already in split screen, or a
 * phone whose Android starts split screen itself for a window asked to open beside
 * (`FLAG_ACTIVITY_LAUNCH_ADJACENT`). Android 17 does on a phone in full screen; Android 12 opens the
 * window full screen over the first instead, which hides the first. The versions between weren't
 * checked, so they get it only by width or split screen.
 */
fun roomForSecondWindow(widthDp: Int, inSplitScreen: Boolean, sdk: Int): Boolean =
    widthDp >= 600 || inSplitScreen || sdk >= SPLITS_FROM_FULL_SCREEN

/** The first Android version seen to start split screen for a window opened beside a full-screen one. */
const val SPLITS_FROM_FULL_SCREEN = 37
