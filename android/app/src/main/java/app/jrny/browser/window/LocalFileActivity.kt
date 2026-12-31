package app.jrny.browser.window

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jrny.browser.JrnyApplication
import app.jrny.browser.R
import app.jrny.browser.readAtMost
import app.jrny.browser.profile.Profile
import app.jrny.browser.ui.SystemBarsFollowTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * A PDF or an HTML file another app opens in Okapi, such as a file tapped in a file manager
 * (SPEC, "Files from other apps"). It opens over that app, as a Custom Tab does, in a private store
 * of the window's own, so it meets no Profile's cookies or storage and keeps nothing: no history,
 * no Tab, nothing in a Backup, and no screenshot. An HTML file loads nothing from the web and runs
 * no script ([LocalFile]). A web link the person taps in it opens as a Private Tab.
 */
class LocalFileActivity : PageWindowActivity() {
    /** The file's name, as the other app gives it. */
    private var name by mutableStateOf("")

    private var file: String? = null

    override val private: Boolean get() = true

    override val localFile: String? get() = file

    /** It lives in the other app's task, whose card Okapi can't change once the person leaves. */
    override fun hiddenFromRecents(profile: Profile?) = true

    override suspend fun choose(): Pair<Profile, String>? {
        // Okapi's own files never: another app could otherwise have it show what it keeps for a page.
        val uri = intent?.data?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT && !ours(it) } ?: return null
        val (shownName, page) = withContext(Dispatchers.IO) { nameOf(uri) to read(uri) }
        name = shownName
        if (page == null) {
            Toast.makeText(this, R.string.file_cant_open, Toast.LENGTH_LONG).show()
            return null
        }
        file = page
        val repositories = (application as JrnyApplication).repositories
        // The store is the window's own; the Profile names it, and its lock covers the window.
        val profile = repositories.profiles.activeProfile.filterNotNull().first()
        return profile to page
    }

    /** What the engine loads for the file at [uri]: the address of a PDF, an HTML file as a page; null for anything else, or a file that can't be read. */
    private fun read(uri: Uri): String? = try {
        val resolver = contentResolver
        when (LocalFile.isPdf(intent.type ?: resolver.getType(uri))) {
            true -> uri.toString()
            false -> resolver.openInputStream(uri)?.use { input ->
                val bytes = input.readAtMost(LocalFile.MAX_HTML_BYTES + 1)
                if (bytes.size > LocalFile.MAX_HTML_BYTES) null else LocalFile.htmlPage(bytes)
            }
            null -> null
        }
    } catch (_: Exception) {
        // The other app's file may be gone, or its provider may refuse or fail.
        null
    }

    private fun ours(uri: Uri): Boolean {
        val authority = uri.authority?.substringAfterLast('@') ?: return true
        return packageManager.resolveContentProvider(authority, 0)?.packageName == packageName
    }

    /** The file's name, as its app gives it, or nothing. */
    private fun nameOf(uri: Uri): String = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
            if (row.moveToFirst()) row.getString(0) else null
        }?.take(200).orEmpty()
    } catch (_: Exception) {
        ""
    }

    @Composable
    override fun Bar(window: PageWindowState) {
        val background = MaterialTheme.colorScheme.surfaceContainer
        SystemBarsFollowTheme(dark = background.luminance() < 0.5f)
        var menu by remember { mutableStateOf(false) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(background)
                .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)))
                .heightIn(min = 56.dp)
                .padding(horizontal = 4.dp)
                .testTag("window-bar"),
        ) {
            IconButton(onClick = ::finish, modifier = Modifier.testTag("window-close")) {
                Icon(Icons.Filled.Close, stringResource(R.string.close))
            }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("window-title"))
                Text(
                    stringResource(R.string.file_window_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    modifier = Modifier.testTag("file-note"),
                )
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag("window-menu")) {
                    Icon(Icons.Filled.MoreVert, stringResource(R.string.more_actions))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.find_in_page)) },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        onClick = {
                            menu = false
                            window.tab.findInPage.open()
                        },
                        modifier = Modifier.testTag("window-find"),
                    )
                }
            }
        }
    }
}
