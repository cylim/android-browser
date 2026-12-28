package app.jrny.browser

import android.os.ParcelFileDescriptor
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.ViewRootForTest
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * What a device test that waited for Compose in vain reports: whether the screen is on, which
 * windows Android shows and which has the focus, what the keyboard does, every window of the
 * app's process with each Compose root in it and whether it waits for a layout, each Recomposer's
 * pending work, the main thread's queue, and whether the main thread still gets frames.
 */
object IdleReport {
    fun now(): String {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun sh(c: String) = ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(c)).use { it.readBytes().decodeToString() }
        val d = StringBuilder("Compose never became idle.\n")
        d.append(sh("dumpsys power").lines().filter { "akefulness" in it || "Display Power" in it || "mScreenOn" in it || "mHoldingDisplay" in it || "screen_off" in it || "mStayOn" in it }.joinToString("\n")).append("\n--win\n")
        d.append(sh("dumpsys window windows").lines().filter { "Window #" in it || "mCurrentFocus" in it || "mFocusedApp" in it || "mHasSurface" in it || "isOnScreen" in it || "mDrawState" in it || "mViewVisibility" in it }.joinToString("\n")).append("\n--ime\n")
        d.append(sh("dumpsys input_method").lines().filter { "mInputShown" in it || "mCurFocusedWindow" in it || "mWindowVisible" in it || "mShowRequested" in it || "mCurClient" in it || "mServedView" in it }.joinToString("\n")).append("\n--sf\n")
        d.append(sh("dumpsys SurfaceFlinger --list")).append("\n--sfvsync\n")
        d.append(sh("dumpsys SurfaceFlinger").lines().filter { "VSYNC" in it || "vsync" in it || "power mode" in it || "Display " in it }.take(30).joinToString("\n"))
        d.append("\n--activities\n").append(sh("dumpsys activity activities").lines().filter { "Resumed" in it || "* ActivityRecord" in it || "Hist #" in it }.joinToString("\n"))
        d.append("\n--roots\n")
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            runCatching {
                val wmg = Class.forName("android.view.WindowManagerGlobal")
                val g = wmg.getMethod("getInstance").invoke(null)
                val views = (wmg.getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<*>).filterIsInstance<View>()
                val params = (wmg.getDeclaredField("mParams").apply { isAccessible = true }.get(g) as List<*>)
                views.forEachIndexed { i, root ->
                    val lp = params.getOrNull(i) as? WindowManager.LayoutParams
                    d.append("root ${root.javaClass.simpleName} '${lp?.title}' attached=${root.isAttachedToWindow} vis=${root.visibility} wvis=${root.windowVisibility} ${root.width}x${root.height} layoutReq=${root.isLayoutRequested}\n")
                    fun walk(v: View, depth: Int) {
                        if (v is ViewRootForTest) {
                            d.append("  compose ${v.javaClass.simpleName} ${v.width}x${v.height} attached=${v.isAttachedToWindow} shown=${v.isShown} wvis=${v.windowVisibility} pending=${v.hasPendingMeasureOrLayout} resumed=${v.isLifecycleInResumedState} layoutReq=${v.isLayoutRequested}\n")
                        }
                        if (v is ViewGroup) for (c in 0 until v.childCount) walk(v.getChildAt(c), depth + 1)
                    }
                    walk(root, 0)
                }
            }.onFailure { d.append("roots failed: $it\n") }
            // The Compose rule's own registry of roots, as its idling check reads it: a root made
            // and not yet attached, or one waiting for a layout, keeps it busy.
            runCatching {
                val callback = ViewRootForTest.onViewCreatedCallback ?: return@runCatching d.append("no registry\n")
                val registry = generateSequence<Class<*>>(callback.javaClass) { it.superclass }.flatMap { it.declaredFields.asSequence() }
                    .map { field -> field.isAccessible = true; field.get(callback) }
                    .firstOrNull { it?.javaClass?.name?.endsWith("ComposeRootRegistry") == true } ?: return@runCatching d.append("registry not found in ${callback.javaClass}\n")
                val busyAttaching = Class.forName("androidx.compose.ui.test.ComposeIdlingResource_androidKt").declaredMethods.firstOrNull { it.name.contains("isBusyAttaching") }?.apply { isAccessible = true }
                listOf("getCreatedComposeRoots", "getRegisteredComposeRoots").forEach { name ->
                    val roots = registry.javaClass.methods.first { it.name.startsWith(name) }.invoke(registry) as Set<*>
                    d.append("$name: ${roots.size}\n")
                    roots.filterIsInstance<ViewRootForTest>().forEach { root ->
                        val v = root.view
                        d.append("  ${v.javaClass.simpleName}@${Integer.toHexString(System.identityHashCode(v))} in ${v.context.javaClass.name} attached=${v.isAttachedToWindow} pending=${root.hasPendingMeasureOrLayout} busyAttaching=${runCatching { busyAttaching?.invoke(null, root) }.getOrElse { it }} parent=${v.parent?.javaClass?.name} root=${v.rootView?.javaClass?.name}\n")
                    }
                }
            }.onFailure { d.append("registry failed: $it\n") }
            runCatching {
                Recomposer.runningRecomposers.value.forEach { r -> d.append("recomposer pending=${r.hasPendingWork} changes=${r.changeCount}\n") }
                d.append("snapshot pending=${androidx.compose.runtime.snapshots.Snapshot.current.hasPendingChanges()}\n")
            }.onFailure { d.append("recomposers failed: $it\n") }
        }
        // What waits on the main thread: Espresso waits for it to have nothing due.
        d.append("--main queue\n")
        android.os.Looper.getMainLooper().dump({ line -> d.append(line).append('\n') }, "  ")
        val frame = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { Choreographer.getInstance().postFrameCallback { frame.countDown() } }
        d.append("frame came: ${frame.await(2, TimeUnit.SECONDS)}\n")
        return d.toString()
    }
}
