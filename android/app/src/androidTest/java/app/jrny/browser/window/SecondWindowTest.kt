package app.jrny.browser.window

import app.jrny.browser.tab.firstWindow

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.jrny.browser.BrowserState
import app.jrny.browser.JrnyApplication
import app.jrny.browser.MainActivity
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestServer
import app.jrny.browser.profile.Lock
import app.jrny.browser.profile.Profile
import app.jrny.browser.profile.ProfileColor
import app.jrny.browser.profile.ProfileIcon
import app.jrny.browser.rules.SitePattern
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import app.jrny.browser.R
import app.jrny.browser.Shortcut
import app.jrny.browser.ShortcutRequests
import app.jrny.browser.run
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import android.os.Build
import org.junit.Assume.assumeTrue

/**
 * The real activities: a second browser window beside the first, each with a Profile of its own
 * (SPEC, "Two browser windows"). On a tablet, or a phone already in split screen.
 */
@RunWith(AndroidJUnit4::class)
class SecondWindowTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val repositories = (context.applicationContext as JrnyApplication).services.repositories
    private lateinit var personal: Profile
    private lateinit var work: Profile
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun start() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        await("the first window's Profile") { first().browser?.activeProfile?.value != null }
        personal = onMain { first().browser!!.activeProfile.value!! }
        work = runBlocking { repositories.profiles.create("Work", ProfileColor.Teal, ProfileIcon.Build).also { repositories.profiles.activate(personal.id) } }
        await("the first window keeps its Profile") { first().browser?.activeProfile?.value?.id == personal.id }
    }

    @After
    fun close() {
        onMain { second()?.finishAndRemoveTask() }
        await("the second window closed") { second() == null }
        runBlocking {
            repositories.siteRules.rules.first().filter { it.profileId == work.id }.forEach { repositories.siteRules.delete(it) }
            repositories.profiles.delete(work.id)
            repositories.profiles.activate(personal.id)
        }
        scenario.close()
    }

    /** On the main thread: the activity of [type] that is resumed, if one is. */
    private fun <A : Activity> resumed(type: Class<A>): A? =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance(type).firstOrNull()

    private fun first(): MainActivity = resumed(MainActivity::class.java)?.takeIf { it !is SecondWindowActivity }
        ?: ActivityLifecycleMonitorRegistry.getInstance().let { monitor ->
            listOf(Stage.STARTED, Stage.PAUSED, Stage.STOPPED).flatMap(monitor::getActivitiesInStage).filterIsInstance<MainActivity>().first { it !is SecondWindowActivity }
        }

    private fun second(): SecondWindowActivity? =
        ActivityLifecycleMonitorRegistry.getInstance().let { monitor ->
            listOf(Stage.RESUMED, Stage.STARTED, Stage.PAUSED, Stage.STOPPED).flatMap(monitor::getActivitiesInStage).filterIsInstance<SecondWindowActivity>().firstOrNull()
        }

    /** On the main thread. */
    /** On the main thread: where [activity]'s window is on the screen. */
    private fun bounds(activity: Activity): Rect = activity.window.decorView.let { view ->
        val at = IntArray(2).also(view::getLocationOnScreen)
        Rect(at[0], at[1], at[0] + view.width, at[1] + view.height)
    }

    private fun secondBrowser(): BrowserState = second()!!.browser!!

    /** Opens the second window with Work, as the Profile switcher's "Open in new window" does. */
    private fun openWork() {
        onMain { first().browser!!.openInNewWindow(work) }
        await("the second window") { second()?.browser?.activeProfile?.value?.id == work.id }
    }

    @Test
    fun theSecondWindowOpensBesideTheFirstWithItsOwnProfile() {
        // Where Android would open it over the first, full screen, the browser doesn't offer it (roomForSecondWindow).
        assumeTrue("no room beside a full-screen window on this device", onMain { roomForSecondWindow(first().resources.configuration.screenWidthDp, first().isInMultiWindowMode, Build.VERSION.SDK_INT) })
        openWork()
        await("beside the first") { first().isInMultiWindowMode && second()!!.isInMultiWindowMode }
        val (a, b) = onMain { bounds(first()) to bounds(second()!!) }
        assertTrue("$a and $b overlap", !Rect.intersects(a, b))
        assertEquals(personal.id, onMain { first().browser!!.activeProfile.value?.id })
        assertEquals(work.id, onMain { secondBrowser().activeProfile.value?.id })
    }

    @Test
    fun ctrlNOpensTheSecondWindowWithAnotherProfile() {
        // Ctrl+N follows the Profile menu's rule: where Android would open the window over this one, it doesn't.
        assumeTrue("no room beside a full-screen window on this device", onMain { roomForSecondWindow(first().resources.configuration.screenWidthDp, first().isInMultiWindowMode, Build.VERSION.SDK_INT) })
        // Ctrl+N opens a Profile the window knows of besides its own.
        await("Work known") { first().browser?.profiles?.value?.any { it.id == work.id } == true }
        onMain {
            val ctrl = android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON
            first().dispatchKeyEvent(android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_N, 0, ctrl))
            first().dispatchKeyEvent(android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_N, 0, ctrl))
        }
        await("the second window") { second()?.browser?.activeProfile?.value != null }
        assertTrue(onMain { secondBrowser().activeProfile.value!!.id != personal.id })
        assertEquals(personal.id, onMain { first().browser!!.activeProfile.value?.id })
    }

    @Test
    fun ctrlNWithoutRoomOpensNoWindowOverTheFirstAndSaysWhy() {
        await("Work known") { first().browser?.profiles?.value?.any { it.id == work.id } == true }
        val said = mutableListOf<Int>()
        onMain { first().browser!!.run(Shortcut.NewWindow, ShortcutRequests(roomForSecondWindow = { false }, say = { said += it })) }
        assertEquals(listOf(R.string.no_window_room), said)
        Thread.sleep(1_000)
        assertNull("a window opened over the first", onMain { second() })

        // With the other window open, Ctrl+N brings it to the front, room or not.
        openWork()
        said.clear()
        onMain { first().browser!!.run(Shortcut.NewWindow, ShortcutRequests(roomForSecondWindow = { false }, say = { said += it })) }
        assertEquals(emptyList<Int>(), said)
    }

    @Test
    fun moveToTheOtherWindowMovesTheTabToItsProfileWhereItLoadsAgain() = TestServer(mapOf("/moving" to "<title>moving</title>")).use { server ->
        openWork()
        val link = server.url("/moving")
        runBlocking { repositories.tabs.openUrl(firstWindow(personal.id), link) }
        await("the page in the first window") { first().browser?.active?.value?.selected?.url == link }
        val moving = onMain { first().browser!!.active.value!!.selected }
        // "Move to the other window" is a Move to the Profile that window shows.
        onMain { first().browser!!.moveTabs(listOf(moving), work) }
        // A Move: the Tab is gone from Personal, and Work's window shows its address in a new Tab.
        await("in Work's window") { secondBrowser().active.value?.selected?.url == link }
        assertTrue(runBlocking { repositories.tabs.tabs(firstWindow(personal.id)).first().none { it.id == moving.id } })
        assertTrue(runBlocking { repositories.tabs.tabs(firstWindow(work.id)).first().any { it.url == link && it.id != moving.id } })
        assertEquals(personal.id, onMain { first().browser!!.activeProfile.value?.id })
    }

    @Test
    fun aClosedSecondWindowLeavesNothingOfItselfInMemory() {
        openWork()
        // The second window opened last, so it is the one a process-wide hook would keep.
        val closed = onMain { java.lang.ref.WeakReference(second()!!).also { it.get()!!.finishAndRemoveTask() } }
        await("the closed window is gone from memory", 20_000) {
            Runtime.getRuntime().gc()
            closed.get() == null
        }
    }

    @Test
    fun anotherAppCannotChooseTheProfileALinkOpensIn() = TestServer(mapOf("/forged" to "<title>forged</title>")).use { server ->
        val link = server.url("/forged")
        // No window is open, so the link's intent creates one.
        scenario.close()
        await("no window") { ActivityLifecycleMonitorRegistry.getInstance().let { m -> listOf(Stage.RESUMED, Stage.STARTED, Stage.PAUSED, Stage.STOPPED).flatMap(m::getActivitiesInStage).none { it is MainActivity } } }
        val forged = Intent(Intent.ACTION_VIEW, Uri.parse(link)).setClass(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_PROFILE, work.id.value)
        scenario = ActivityScenario.launch(forged)
        await("the link opened") { first().browser?.active?.value?.selected?.url == link }
        assertEquals(personal.id, onMain { first().browser!!.profile })
        assertTrue(runBlocking { repositories.tabs.tabs(firstWindow(work.id)).first().none { it.url == link } })
    }

    @Test
    fun aSiteRuleLinkForWorkLandsInWorksWindow() = TestServer(mapOf("/work-link" to "<title>work link</title>")).use { server ->
        openWork()
        val link = server.url("/work-link")
        runBlocking { repositories.siteRules.save(null, SitePattern.forSiteOf(link)!!, work.id) }
        // The link reaches the first window, the one another app's link starts.
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("in Work's window") { secondBrowser().active.value?.selected?.url == link }
        assertEquals(personal.id, onMain { first().browser!!.activeProfile.value?.id })
        assertTrue(onMain { first().browser!!.active.value!!.tabs.none { it.url == link } })
    }

    @Test
    fun homeClosesTheLocksOfBothWindowsAndMovingBetweenThemKeepsThemOpen() {
        runBlocking { repositories.profiles.update(work.copy(locked = true)) }
        openWork()
        onMain { secondBrowser().unlock(setOf(Lock.Profile(work.id))) }
        // To the first window and back.
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("the first window focused") { first().hasWindowFocus() }
        context.startActivity(Intent(context, SecondWindowActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("the second window focused") { second()!!.hasWindowFocus() }
        assertTrue("moving between the windows closed the lock", onMain { secondBrowser().covering(secondBrowser().active.value!!).isEmpty() })

        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").close()
        await("the lock closed") { secondBrowser().covering(secondBrowser().active.value!!) == setOf<Lock>(Lock.Profile(work.id)) }
    }
}
