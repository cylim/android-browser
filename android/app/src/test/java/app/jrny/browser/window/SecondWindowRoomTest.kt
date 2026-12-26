package app.jrny.browser.window

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the Profile menu offers a second window (SPEC, "Two browser windows"). */
class SecondWindowRoomTest {
    @Test
    fun aWideWindowOrSplitScreenAlwaysHasRoom() {
        assertTrue(roomForSecondWindow(600, inSplitScreen = false, sdk = 29))
        assertTrue(roomForSecondWindow(411, inSplitScreen = true, sdk = 29))
    }

    @Test
    fun aPhoneInFullScreenHasRoomOnlyWhereAndroidStartsSplitScreenItself() {
        assertTrue(roomForSecondWindow(411, inSplitScreen = false, sdk = 37))
        // Android 12 opened it full screen over the first window (SecondWindowTest on okapi-score-api31).
        assertFalse(roomForSecondWindow(411, inSplitScreen = false, sdk = 31))
        assertFalse(roomForSecondWindow(411, inSplitScreen = false, sdk = 29))
    }
}
