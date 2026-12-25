package app.jrny.browser.window

import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.jrny.browser.R

/**
 * A Custom Tab at the height its app asked for (SPEC, "Custom Tabs"): a sheet along the bottom
 * edge, with the app above it still on screen and usable. Okapi's own handle tops the sheet, over
 * the bar with the site and its connection mark, so the sheet can't pass for the app's own screen.
 * It is never less than half the window's height. Dragging the handle up, or tapping it, shows
 * the page full height; dragging down from full height goes back, and from the sheet closes it.
 * In a window wider than tall, in split screen, or for an app without a session of its own, it
 * opens full height, as a Custom Tab does.
 */
class PartialCustomTabActivity : CustomTabActivity() {
    /** The height the app asked for, in pixels. */
    private var asked = 0

    /** Whether the person made the sheet full height. */
    private var full by mutableStateOf(false)

    /** The sheet's height now, in pixels, or null while the window is full height. */
    private var sheet by mutableStateOf<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        asked = CustomTabRequest.of(intent, CustomTabRequest.isDark(resources.configuration))?.initialHeightPx ?: 0
        super.onCreate(savedInstanceState)
        fitWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        fitWindow()
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        fitWindow()
    }

    /** The sheet's height in pixels, or null while it is full height. Visible to tests. */
    internal fun sheetHeight(): Int? {
        if (full || asked <= 0 || isInMultiWindowMode || isInPictureInPictureMode) return null
        val (width, height) = if (Build.VERSION.SDK_INT >= 30) {
            windowManager.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            resources.displayMetrics.let { it.widthPixels to it.heightPixels }
        }
        if (width > height) return null
        return asked.coerceAtLeast(height / 2).takeIf { it < height }
    }

    private fun fitWindow() {
        val sheet = sheetHeight()
        this.sheet = sheet
        window.setGravity(Gravity.BOTTOM)
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, sheet ?: WindowManager.LayoutParams.MATCH_PARENT)
        // Above the sheet, the app behind takes the touches.
        if (sheet != null) window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) else window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
    }

    private fun makeFull(value: Boolean) {
        full = value
        fitWindow()
    }

    @Composable
    override fun Bar(window: PageWindowState) {
        val asSheet = sheet != null
        val threshold = with(LocalDensity.current) { 48.dp.toPx() }
        var dragged by remember { mutableFloatStateOf(0f) }
        val label = stringResource(if (asSheet) R.string.custom_tab_full_height else R.string.custom_tab_back_to_sheet)
        val strip = MaterialTheme.colorScheme.surfaceContainer
        // Made full height, the status bar sits over the handle's strip: its icons take the
        // strip's contrast, dark on a light strip and light on a dark one.
        if (full) {
            val lightStrip = strip.luminance() > 0.5f
            val activityWindow = this.window
            androidx.compose.runtime.SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(activityWindow, activityWindow.decorView).isAppearanceLightStatusBars = lightStrip
            }
        }
        // The status bar's room, at full height, goes above the handle, so the bar under it doesn't keep it twice.
        Column(Modifier.background(strip).windowInsetsPadding(WindowInsets.statusBars)) {
            // Only while the window is a sheet, or one the person made full height.
            if (asSheet || full) Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("sheet-handle")
                    .semantics { contentDescription = label }
                    .clickable(onClickLabel = label, role = Role.Button) { makeFull(asSheet) }
                    .draggable(
                        rememberDraggableState { dragged += it },
                        Orientation.Vertical,
                        onDragStopped = {
                            when {
                                dragged < -threshold && asSheet -> makeFull(true)
                                dragged > threshold && !asSheet -> makeFull(false)
                                dragged > threshold -> finish()
                            }
                            dragged = 0f
                        },
                    ),
            ) {
                Box(Modifier.size(width = 32.dp, height = 4.dp).background(MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(2.dp)))
            }
            super.Bar(window)
        }
    }
}
