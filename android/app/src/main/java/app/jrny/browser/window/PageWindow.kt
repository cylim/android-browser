package app.jrny.browser.window

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.ui.DownloadDialog
import app.jrny.browser.ui.FindBar
import app.jrny.browser.ui.ContentBlockerFailedPrompt
import app.jrny.browser.ui.ContentBlockerWaitPrompt
import app.jrny.browser.ui.PasskeyNoticePrompt
import app.jrny.browser.ui.FullscreenVideoHost
import app.jrny.browser.ui.HandoffPrompt
import app.jrny.browser.ui.LinkMenu
import app.jrny.browser.ui.LinksUi
import app.jrny.browser.ui.LoadProgress
import app.jrny.browser.ui.PageAsks
import app.jrny.browser.ui.PagePrompts
import app.jrny.browser.ui.PageView

/**
 * A Custom Tab's or a web app's window (SPEC, "Custom Tabs", "Web apps"): [bar] over the page
 * on screen, and everything its page can ask, as a Tab's: permissions, files, a sign-in, page
 * dialogs, downloads, fullscreen video, the link and image menu, and links for other apps.
 * Leaving while a fullscreen video plays floats it in picture-in-picture, as the browser's window does.
 */
@Composable
fun PageWindow(window: PageWindowState, bar: @Composable () -> Unit) {
    val tab = window.tab
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Back closes Reader view and Find in page, then goes back in the page's history, then closes
    // a window the page opened, then the whole window.
    BackHandler(enabled = true) {
        when {
            tab.findInPage.state != null -> tab.findInPage.close()
            tab.reader != null || tab.canGoBack -> tab.goBack()
            else -> window.closeWindow(tab)
        }
    }
    Column(Modifier.fillMaxSize()) {
        bar()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            PageView(tab, Modifier.fillMaxSize(), onClose = { window.closeWindow(tab) }, closeLabel = R.string.close) {
                LoadProgress(tab, Modifier.align(Alignment.TopCenter))
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().imePadding().padding(8.dp),
                ) {
                    tab.handoff?.let { link ->
                        HandoffPrompt(
                            link = link,
                            appName = androidx.compose.runtime.remember(link) { link.appName(context) },
                            canOpen = link.openable,
                            onOpen = {
                                val fallback = link.fallback
                                when {
                                    link.open(context) -> tab.dismissHandoff()
                                    fallback != null -> {
                                        tab.dismissHandoff()
                                        tab.load(fallback)
                                    }
                                    else -> tab.offerHandoff(link.unopenable(context))
                                }
                            },
                            onFindApp = {
                                link.openStore(context)
                                tab.dismissHandoff()
                            },
                            onDismiss = tab::dismissHandoff,
                        )
                    }
                    ContentBlockerWaitPrompt(tab)
                    ContentBlockerFailedPrompt()
                    tab.passkeyNotice?.let { PasskeyNoticePrompt(it, onDismiss = tab::dismissPasskeyNotice) }
                    if (tab.findInPage.state != null) FindBar(tab, RoundedCornerShape(24.dp))
                }
            }
        }
    }
    FullscreenVideoHost(tab)
    PageAsks(tab, window.profile.name, private = window.private, onRemember = window::rememberPermission)
    PagePrompts(tab)
    tab.download?.let { request ->
        DownloadDialog(
            request,
            onDownload = {
                window.saveDownload(tab, request)
                tab.dismissDownload(kept = true)
            },
            onDismiss = tab::dismissDownload,
        )
    }
    tab.pressed?.let { item ->
        LinkMenu(
            item,
            private = window.private,
            canUseOtherProfile = false,
            // A link opens as a full Tab of the Profile, in the browser window: a Private Tab from a private window.
            links = LinksUi(
                openInNewTab = { OpenInOkapi.open(context, window.profile.id, it, window.private) },
                openInPrivateTab = null,
                fetchImage = { url -> app.jrny.browser.download.FetchedImage.fromPage(tab, url) },
            ),
            onSaveFile = { tab.offerFile(it) },
            onPickProfile = {},
            onDismiss = tab::dismissPressed,
            scope = scope,
        )
    }
}

/**
 * Covers the window while its Profile is locked (SPEC, "Locks"): only the Profile's name and
 * "Unlock". The page isn't loaded, or drawn, until the person unlocks.
 */
@Composable
fun WindowLockedScreen(profileName: String, onUnlock: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize().testTag("locked-screen")) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            modifier = Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(48.dp))
            Text(stringResource(R.string.profile_locked, profileName), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Button(onClick = onUnlock, modifier = Modifier.heightIn(min = 48.dp).testTag("unlock")) { Text(stringResource(R.string.unlock)) }
        }
    }
}
