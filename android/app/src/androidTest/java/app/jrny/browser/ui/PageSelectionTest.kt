package app.jrny.browser.ui

import android.content.ComponentName
import android.content.Intent
import android.view.View
import android.widget.PopupMenu
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A Private Tab's menu of selected text offers no "Search in Okapi", which would open a normal Tab. */
@RunWith(AndroidJUnit4::class)
class PageSelectionTest {

    @Test
    fun okapisOwnItemIsHiddenAndOtherAppsItemsStay() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // What the engine asks Android for: the apps that take selected text.
        val takers = context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain"), 0)
            .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
        assertTrue("Okapi takes selected text", takers.any { it.packageName == context.packageName })
        val other = ComponentName("com.example.translate", "com.example.translate.Translate")
        instrumentation.runOnMainSync {
            val menu = PopupMenu(context, View(context)).menu
            (takers + other).forEach { menu.add(0, 0, 0, it.className).intent = Intent(Intent.ACTION_PROCESS_TEXT).setComponent(it) }
            assertTrue(PageSelection.hideOwnItems(menu, context.packageName))
            val shown = (0 until menu.size()).map(menu::getItem).filter { it.isVisible }.map { it.intent!!.component!! }
            assertFalse(shown.any { it.packageName == context.packageName })
            assertEquals(takers.filter { it.packageName != context.packageName } + other, shown)
            assertFalse(PageSelection.hideOwnItems(menu, context.packageName))
        }
    }
}
