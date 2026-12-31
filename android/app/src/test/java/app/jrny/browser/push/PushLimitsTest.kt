package app.jrny.browser.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushLimitsTest {
    private var now = 0L
    private val limits = PushLimits({ now }, perSubscription = 3, total = 5)

    @Test
    fun aSubscriptionGetsItsShareInAMinute() {
        repeat(3) { assertTrue(limits.take("a")) }
        assertFalse(limits.take("a"))
        // Another subscription has its own share.
        assertTrue(limits.take("b"))
        // A minute later the first has room again.
        now += 60_000
        assertTrue(limits.take("a"))
    }

    @Test
    fun allSubscriptionsTogetherHaveALimit() {
        val taken = (1..20).count { limits.take("s$it") }
        assertEquals(5, taken)
        now += 60_001
        assertTrue(limits.take("s1"))
    }
}
