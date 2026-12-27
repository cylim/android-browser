package app.jrny.browser.window

import androidx.annotation.StringRes
import app.jrny.browser.R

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

/**
 * Why Okapi doesn't open a second browser window, from the Profile menu or with Ctrl+N, or null
 * when it does (SPEC, "Two browser windows"). With the other window open there is always a way:
 * it comes to the front.
 */
enum class NoSecondWindow(@StringRes val reason: Int) {
    /** Each window shows a Profile the other doesn't. */
    OneProfile(R.string.no_window_one_profile),

    /** Each window couldn't keep its shown Tab live and one more. */
    FewLiveTabs(R.string.no_window_memory),

    /** Android would open it over this one, hiding it. */
    NoRoom(R.string.no_window_room);

    companion object {
        fun of(profiles: Int, liveTabLimit: Int, room: Boolean, otherOpen: Boolean): NoSecondWindow? = when {
            profiles < 2 -> OneProfile
            liveTabLimit < 3 -> FewLiveTabs
            !room && !otherOpen -> NoRoom
            else -> null
        }
    }
}
