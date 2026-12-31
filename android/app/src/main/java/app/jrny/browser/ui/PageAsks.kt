package app.jrny.browser.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.security.KeyChain
import android.webkit.MimeTypeMap
import android.widget.EditText
import androidx.annotation.VisibleForTesting
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.key
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.jrny.browser.R
import app.jrny.browser.address.WebAddress
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import app.jrny.browser.tab.ClientCertificateAsk
import app.jrny.browser.tab.FileChooserAsk
import app.jrny.browser.tab.FileTypes
import app.jrny.browser.tab.FullscreenContent
import app.jrny.browser.tab.FullscreenOrientation
import app.jrny.browser.tab.FullscreenVideo
import app.jrny.browser.tab.HttpAuthAsk
import app.jrny.browser.tab.PermissionAsk
import app.jrny.browser.tab.SlowScriptAsk
import app.jrny.browser.tab.StorageAccessAsk
import app.jrny.browser.tab.Tab
import app.jrny.browser.tab.UploadFiles
import kotlinx.coroutines.delay
import java.io.File

/**
 * Answers what [tab]'s page asks for: the camera, the microphone or location, files for a file
 * field, a sign-in, and fullscreen for a video. [profileName] is the Tab's Profile, and [private]
 * says the Tab is a Private Tab, which remembers nothing. [onRemember] keeps an answer in the
 * Profile's Site settings.
 */
@Composable
fun PageAsks(
    tab: Tab,
    profileName: String,
    private: Boolean,
    onRemember: (SiteOrigin, Set<SiteSetting>, Boolean) -> Unit,
    /** The person allowed the site at this origin notifications. */
    onNotificationsAllowed: (SiteOrigin) -> Unit = {},
) {
    PermissionAskHost(tab, profileName, private, onRemember, onNotificationsAllowed)
    LocalNetworkAskHost(tab)
    tab.storageAccess?.let { ask ->
        StorageAccessDialog(ask, onAnswer = { allow ->
            ask.answer(allow)
            tab.closeStorageAccess()
        })
    }
    FileChooserHost(tab)
    tab.httpAuth?.let { ask ->
        HttpAuthDialog(
            ask,
            onSignIn = { username, password ->
                ask.signIn(username, password)
                tab.closeHttpAuth()
            },
            onCancel = {
                ask.cancel()
                tab.closeHttpAuth()
            },
        )
    }
    tab.certificateAsk?.let { CertificateDialog(it, onContinue = tab::acceptCertificate, onDismiss = tab::closeCertificateAsk) }
    tab.dangerAsk?.let { DangerDialog(it, onVisit = tab::visitDangerousOnce, onDismiss = tab::closeDangerAsk) }
    if (tab.clearDataAsk) ClearSiteDataDialog(tab, private)
    tab.slowScript?.let { ask ->
        SlowScriptDialog(ask, onWait = {
            ask.keepWaiting()
            tab.closeSlowScript()
        }, onStop = {
            ask.stop()
            tab.closeSlowScript()
        })
    }
    tab.clientCertificate?.takeUnless { tab.otherAsk }?.let { ClientCertificateChooser(tab, it) }
}

/**
 * Asks Android whether Okapi may reach the devices on the person's network, once the person opened
 * one ([app.jrny.browser.tab.LocalNetwork]), and loads the page again when Android allows it. A
 * refusal leaves the error page, which says where to allow it.
 */
@Composable
private fun LocalNetworkAskHost(tab: Tab) {
    val androidAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        tab.localNetworkAsk = false
        if (granted) tab.reload()
    }
    LaunchedEffect(tab, tab.localNetworkAsk) {
        if (tab.localNetworkAsk) androidAsk.launch(app.jrny.browser.tab.LocalNetwork.PERMISSION)
    }
}

/**
 * Asks the person about a site's ask, then Android for its own permission when the app doesn't
 * have it yet (SPEC, "Site permissions and Site settings"). Android is asked only once the person
 * allowed the site, never before. If Android refuses, the site is refused too, and a dialog says
 * where to allow it. "Always allow" is kept only once Android has allowed it too, so a site
 * Android refused asks again on its next visit, rather than Android refusing it at once each time.
 */
@Composable
private fun PermissionAskHost(
    tab: Tab,
    profileName: String,
    private: Boolean,
    onRemember: (SiteOrigin, Set<SiteSetting>, Boolean) -> Unit,
    onNotificationsAllowed: (SiteOrigin) -> Unit,
) {
    val context = LocalContext.current
    // The ask waiting for Android's answer, with the Tab it came from: the person may show
    // another Tab while Android asks, and the answer still belongs to this one.
    var waiting by remember { mutableStateOf<Pair<Tab, PermissionAsk>?>(null) }
    // The ask whose "Always allow" is kept once Android allows it.
    var keepOnGrant by remember { mutableStateOf<PermissionAsk?>(null) }
    // What Android refused, for the dialog that says so.
    var refused by remember { mutableStateOf<Set<SiteSetting>?>(null) }
    val androidAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val (owner, ask) = waiting ?: return@rememberLauncherForActivityResult
        waiting = null
        val keep = keepOnGrant === ask
        keepOnGrant = null
        if (androidAllows(context, ask.wanted)) {
            if (keep) onRemember(ask.origin, ask.wanted, true)
            ask.grant()
        } else {
            ask.deny()
            refused = ask.wanted
        }
        // A newer ask may have taken the place meanwhile: it stays.
        if (owner.permissionAsk === ask) owner.closePermissionAsk()
    }
    // A page that records gets an ongoing notification with Stop (SPEC, "Camera and microphone"),
    // which Android 13 and later shows only with this permission. Android is asked for it once.
    val notificationAsk = rememberNotificationAsk()
    val settings = remember(context) { (context.applicationContext as app.jrny.browser.JrnyApplication).services.settings }
    val proceed: (PermissionAsk) -> Unit = { ask ->
        val records = SiteSetting.Camera in ask.wanted || SiteSetting.Microphone in ask.wanted
        if (androidAllows(context, ask.wanted)) {
            if (keepOnGrant === ask) {
                keepOnGrant = null
                onRemember(ask.origin, ask.wanted, true)
            }
            ask.grant()
            tab.closePermissionAsk()
            if (records && !settings.recordingNoticeAsked) {
                settings.recordingNoticeAsked = true
                notificationAsk()
            }
        } else {
            waiting = tab to ask
            val notice = records && !settings.recordingNoticeAsked
            if (notice) settings.recordingNoticeAsked = true
            androidAsk.launch(androidPermissions(ask.wanted, notice).distinct().toTypedArray())
        }
    }
    val ask = tab.permissionAsk
    LaunchedEffect(ask) {
        if (ask != null && ask.decided) proceed(ask)
    }
    if (ask != null && !ask.decided && waiting?.second != ask) {
        PermissionDialog(
            ask,
            profileName,
            private,
            onAllowOnce = {
                tab.allowOnce(ask.origin, ask.wanted)
                proceed(ask)
            },
            onAlwaysAllow = {
                keepOnGrant = ask
                proceed(ask)
                if (SiteSetting.Notifications in ask.wanted) onNotificationsAllowed(ask.origin)
            },
            onBlock = {
                if (!private) onRemember(ask.origin, ask.wanted, false)
                ask.deny()
                tab.closePermissionAsk()
            },
            onDismiss = {
                ask.deny()
                tab.closePermissionAsk()
            },
        )
    }
    refused?.let { what ->
        AndroidRefusedDialog(what, onDismiss = { refused = null })
    }
}

/**
 * The site and what it asks for, with "Allow once", "Always allow" and "Block". A Private Tab
 * remembers nothing, so it offers "Allow" and "Block". Dismissing it refuses the site this time.
 */
@Composable
private fun PermissionDialog(
    ask: PermissionAsk,
    profileName: String,
    private: Boolean,
    onAllowOnce: () -> Unit,
    onAlwaysAllow: () -> Unit,
    onBlock: () -> Unit,
    onDismiss: () -> Unit,
) {
    val site = ask.origin.host
    // A site's notifications come later, from its open pages, and its data stays kept: an answer
    // for once means nothing there.
    val notifications = SiteSetting.Notifications in ask.wanted
    val lasting = notifications || SiteSetting.PersistentStorage in ask.wanted
    val title = when {
        notifications -> R.string.permission_ask_notifications
        SiteSetting.ProtectedContent in ask.wanted -> R.string.permission_ask_protected_content
        SiteSetting.PersistentStorage in ask.wanted -> R.string.permission_ask_persistent_storage
        SiteSetting.Location in ask.wanted -> R.string.permission_ask_location
        ask.wanted.containsAll(listOf(SiteSetting.Camera, SiteSetting.Microphone)) -> R.string.permission_ask_camera_microphone
        SiteSetting.Camera in ask.wanted -> R.string.permission_ask_camera
        else -> R.string.permission_ask_microphone
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("permission-dialog"),
        text = {
            val where = when {
                notifications -> stringResource(R.string.permission_ask_notifications_profile, profileName)
                private -> stringResource(R.string.permission_ask_private)
                else -> stringResource(R.string.permission_ask_profile, profileName)
            }
            // The keep-data question is one line; what keeping means is said under it.
            val keeps = if (title == R.string.permission_ask_persistent_storage) stringResource(R.string.permission_ask_persistent_storage_body) + " " else ""
            ScrollingAsk(stringResource(title, site), keeps + where)
        },
        // Two answers sit side by side where they fit, as any dialog's do. Three don't, so they
        // stand one above the other, the safe one last.
        confirmButton = {
            when {
                lasting -> ArmedButton(ask, onClick = onAlwaysAllow, modifier = Modifier.testTag("permission-always")) { Text(stringResource(R.string.allow)) }
                private -> ArmedButton(ask, onClick = onAllowOnce, modifier = Modifier.testTag("permission-allow-once")) { Text(stringResource(R.string.allow)) }
                else -> Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    ArmedButton(ask, onClick = onAllowOnce, modifier = Modifier.testTag("permission-allow-once")) { Text(stringResource(R.string.allow_once)) }
                    ArmedButton(ask, onClick = onAlwaysAllow, modifier = Modifier.testTag("permission-always")) { Text(stringResource(R.string.always_allow)) }
                    TextButton(onClick = onBlock, modifier = Modifier.testTag("permission-block")) { Text(stringResource(R.string.block)) }
                }
            }
        },
        dismissButton = if (lasting || private) {
            { TextButton(onClick = onBlock, modifier = Modifier.testTag("permission-block")) { Text(stringResource(R.string.block)) } }
        } else {
            null
        },
    )
}

/**
 * A site embedded in the page asks to use its cookies there, as an embedded sign-in does (SPEC,
 * "Data protection"). Dismissing it blocks, this time.
 */
@Composable
private fun StorageAccessDialog(ask: StorageAccessAsk, onAnswer: (allow: Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        modifier = Modifier.testTag("storage-access-dialog"),
        text = { ScrollingAsk(stringResource(R.string.storage_access_title, ask.embedded, ask.site), stringResource(R.string.storage_access_body, ask.embedded, ask.site)) },
        confirmButton = {
            ArmedButton(ask, onClick = { onAnswer(true) }, modifier = Modifier.testTag("storage-access-allow")) { Text(stringResource(R.string.allow)) }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(false) }, modifier = Modifier.testTag("storage-access-block")) { Text(stringResource(R.string.block)) }
        },
    )
}

/**
 * An ask's [title] and [body] in the dialog's text slot, which scrolls: at a large font size on a
 * short window, the title alone can fill the dialog, and the answers below it must stay whole.
 */
@Composable
private fun ScrollingAsk(title: String, body: String) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(bottom = 16.dp))
        Text(body)
    }
}

/** Android refused the app [what]. Says so, with a way to the app's page in Android's settings. */
@Composable
private fun AndroidRefusedDialog(what: Set<SiteSetting>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val title = when {
        SiteSetting.Location in what -> R.string.android_refused_location
        SiteSetting.Notifications in what -> R.string.android_refused_notifications
        what.containsAll(listOf(SiteSetting.Camera, SiteSetting.Microphone)) -> R.string.android_refused_camera_microphone
        SiteSetting.Camera in what -> R.string.android_refused_camera
        else -> R.string.android_refused_microphone
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("android-refused-dialog"),
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(R.string.android_refused_body)) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                val appPage = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                try {
                    context.startActivity(appPage)
                } catch (_: ActivityNotFoundException) {
                }
            }) { Text(stringResource(R.string.open_android_settings)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/**
 * The Android permissions a site's ask needs. Location asks for both: Android's dialog lets the
 * person choose approximate. With [notice], a camera or microphone ask also asks for the
 * recording notification's permission.
 */
private fun androidPermissions(settings: Set<SiteSetting>, notice: Boolean): List<String> = settings.flatMap {
    when (it) {
        // The recording notification needs notifications. The site gets the device without them.
        SiteSetting.Camera -> listOf(Manifest.permission.CAMERA) + recordingNotice(notice)
        SiteSetting.Microphone -> listOf(Manifest.permission.RECORD_AUDIO) + recordingNotice(notice)
        SiteSetting.Location -> listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        // Before Android 13 there is nothing to ask: notifications are on until the person turns them off.
        SiteSetting.Notifications -> if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
        SiteSetting.ProtectedContent, SiteSetting.PersistentStorage, SiteSetting.DesktopSite, SiteSetting.Autoplay, SiteSetting.Popups, SiteSetting.JavaScript, SiteSetting.Translate, SiteSetting.CookieNotices, SiteSetting.DarkPages -> emptyList()
    }
}

private fun recordingNotice(notice: Boolean): List<String> = if (notice && Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()

/**
 * Whether Android lets the app pass a site's ask on. Device tests replace it, since a test can't
 * take a runtime permission back without Android ending the app.
 */
@VisibleForTesting
internal var androidAllows: (Context, Set<SiteSetting>) -> Boolean = ::hasAndroidPermission

/** True when the app may pass [settings] on: approximate location is enough for location. */
private fun hasAndroidPermission(context: Context, settings: Set<SiteSetting>): Boolean {
    fun has(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    return settings.all {
        when (it) {
            SiteSetting.Camera -> has(Manifest.permission.CAMERA)
            SiteSetting.Microphone -> has(Manifest.permission.RECORD_AUDIO)
            SiteSetting.Location -> has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION)
            SiteSetting.Notifications ->
                if (Build.VERSION.SDK_INT >= 33) has(Manifest.permission.POST_NOTIFICATIONS) else NotificationManagerCompat.from(context).areNotificationsEnabled()
            SiteSetting.ProtectedContent, SiteSetting.PersistentStorage, SiteSetting.DesktopSite, SiteSetting.Autoplay, SiteSetting.Popups, SiteSetting.JavaScript, SiteSetting.Translate, SiteSetting.CookieNotices, SiteSetting.DarkPages -> true
        }
    }
}

/** What the camera app is asked to make for a file field. */
private enum class Capture { Photo, Video }

/**
 * Lets the person choose files for the page's file field (SPEC, "File upload"): Android's file
 * picker, and when the field takes images or video, the camera app too. Whatever happens, the
 * page gets an answer, or it could never ask again.
 */
@Composable
private fun FileChooserHost(tab: Tab) {
    val context = LocalContext.current
    val ask = tab.fileChooser
    // The ask the picker or the camera is open for, with the Tab it came from, so the choice
    // isn't offered again meanwhile, and the files go to that Tab even if another one is shown
    // by the time they come back.
    var started by remember { mutableStateOf<Pair<Tab, FileChooserAsk>?>(null) }
    // The camera app's file outlives the activity, so a result that comes back to a new one, as
    // after Android ended Okapi meanwhile, still finds the file to delete.
    var capturePath by rememberSaveable { mutableStateOf<String?>(null) }
    // Only to the file field that asked: one the page has given up on gets nothing.
    val answer: (List<Uri>?) -> Unit = { files ->
        val (owner, asked) = started ?: (null to null)
        if (owner != null && owner.fileChooser === asked) owner.answerFileChooser(files)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        answer(if (result.resultCode == Activity.RESULT_OK) pickedFiles(result.data) else null)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val made = capturePath?.let(::File)
        capturePath = null
        val (owner, asked) = started ?: (null to null)
        if (made != null && (owner == null || owner.fileChooser !== asked)) {
            // No file field waits for it any more: the page gave up, or Android ended Okapi while
            // the camera app was open and the page's question went with it. The file goes at once.
            made.delete()
            if (result.resultCode == Activity.RESULT_OK) android.widget.Toast.makeText(context, R.string.capture_lost, android.widget.Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        // Handed to the page as the file it is: GeckoView can't read the address the camera app wrote to.
        answer(if (result.resultCode == Activity.RESULT_OK && made != null && made.length() > 0) listOf(Uri.fromFile(made)) else null)
    }
    val startCamera: (Capture) -> Unit = { kind ->
        val file = captureFile(context, kind)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        capturePath = file.path
        val intent = Intent(if (kind == Capture.Photo) MediaStore.ACTION_IMAGE_CAPTURE else MediaStore.ACTION_VIDEO_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            camera.launch(intent)
        } catch (_: ActivityNotFoundException) {
            capturePath = null
            answer(null)
        }
    }
    // The app holds the camera permission for sites, so Android lets the camera app take a photo
    // for it only once that permission is granted.
    var cameraWanted by remember { mutableStateOf<Capture?>(null) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val kind = cameraWanted
        cameraWanted = null
        if (granted && kind != null) startCamera(kind) else answer(null)
    }
    val choose: (Capture?) -> Unit = choose@{ kind ->
        val current = ask ?: return@choose
        started = tab to current
        when {
            kind == null -> try {
                picker.launch(pickerIntent(current))
            } catch (_: ActivityNotFoundException) {
                answer(null)
            }
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED -> startCamera(kind)
            else -> {
                cameraWanted = kind
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
        }
    }
    if (ask == null || started?.second == ask) return
    val types = remember(ask) { fileTypes(ask) }
    if (ask.folder || (!types.takesImages && !types.takesVideos)) {
        LaunchedEffect(ask) { choose(null) }
        return
    }
    FileSourceDialog(
        multiple = ask.multiple,
        photo = types.takesImages,
        video = types.takesVideos,
        onChoose = choose,
        onDismiss = { tab.answerFileChooser(null) },
    )
}

/** Where the person's files come from: the file picker, or the camera app for a photo or a video. */
@Composable
private fun FileSourceDialog(multiple: Boolean, photo: Boolean, video: Boolean, onChoose: (Capture?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("file-source-dialog"),
        title = { Text(stringResource(R.string.file_source_title)) },
        text = {
            Column {
                SourceRow(JrnyIcons.AttachFile, stringResource(if (multiple) R.string.choose_files else R.string.choose_file), "file-source-files") { onChoose(null) }
                if (photo) SourceRow(JrnyIcons.PhotoCamera, stringResource(R.string.take_photo), "file-source-photo") { onChoose(Capture.Photo) }
                if (video) SourceRow(JrnyIcons.Videocam, stringResource(R.string.record_video), "file-source-video") { onChoose(Capture.Video) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SourceRow(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp)
            .testTag(tag),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
    }
}

private fun fileTypes(ask: FileChooserAsk) =
    FileTypes(ask.acceptTypes) { suffix -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(suffix) }

/** Android's file picker, showing the kinds of file the page accepts. */
private fun pickerIntent(ask: FileChooserAsk): Intent {
    // A folder field: Android's folder picker, which lets Okapi read the folder until the app ends.
    if (ask.folder) return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
    val types = fileTypes(ask).mimeTypes
    return Intent(Intent.ACTION_GET_CONTENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType(types.singleOrNull() ?: "*/*")
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, ask.multiple)
        .apply { if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray()) }
}

/** The files the picker returned: several in its clip, or one as its data. */
private fun pickedFiles(data: Intent?): List<Uri>? {
    data ?: return null
    val clip = data.clipData
    if (clip != null && clip.itemCount > 0) return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
    return data.data?.let(::listOf)
}

/**
 * A new file in the app's cache for the camera app to write into. These files are removed the
 * next time the app starts ([clearPageFiles]); the page may read its file any time before.
 */
private fun captureFile(context: Context, kind: Capture): File {
    val folder = File(context.cacheDir, UploadFiles.CAPTURE_FOLDER).apply { mkdirs() }
    val name = if (kind == Capture.Photo) "photo-${System.currentTimeMillis()}.jpg" else "video-${System.currentTimeMillis()}.mp4"
    return File(folder, name)
}

/**
 * Asks for the username and password a site wants before it sends the page (SPEC, "HTTP
 * sign-in"). The fields name the site to Autofill, so a password manager can fill them with the
 * login it keeps for that site ([SiteField]), except in a Private Tab. What the site says about
 * itself (its realm) is shown in quotes, as the site's words, not the browser's.
 */
@Composable
private fun HttpAuthDialog(ask: HttpAuthAsk, onSignIn: (String, String) -> Unit, onCancel: () -> Unit) {
    // The username's and the password's views, made once for each ask.
    val fields = remember(ask) { arrayOfNulls<EditText>(2) }
    val signIn = { onSignIn(fields[0]?.text?.toString().orEmpty(), fields[1]?.text?.toString().orEmpty()) }
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("http-auth-dialog"),
        title = { Text(stringResource(R.string.http_auth_title, ask.host)) },
        text = {
            Column {
                if (ask.retry) {
                    Text(
                        stringResource(R.string.http_auth_failed),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp).testTag("http-auth-failed"),
                    )
                }
                if (ask.page != null) {
                    Text(stringResource(R.string.http_auth_other_site, ask.host, ask.page), modifier = Modifier.padding(bottom = 8.dp).testTag("http-auth-other-site"))
                }
                if (ask.unencrypted) {
                    Text(
                        stringResource(R.string.http_auth_unencrypted),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp).testTag("http-auth-unencrypted"),
                    )
                }
                if (ask.realm.isNotBlank()) {
                    Text(stringResource(R.string.http_auth_realm, ask.realm.take(MAX_REALM_LENGTH)), modifier = Modifier.padding(bottom = 8.dp))
                }
                // A new ask, such as after a wrong password, starts with empty fields.
                key(ask) {
                    if (!ask.passwordOnly) {
                        SiteField(ask.origin, password = false, ask.private, stringResource(R.string.username), "http-auth-username", onCreated = { fields[0] = it })
                    }
                    SiteField(
                        ask.origin,
                        password = true,
                        ask.private,
                        stringResource(R.string.password),
                        "http-auth-password",
                        onCreated = { fields[1] = it },
                        onGo = signIn,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Text(
                    // A Private Tab's sign-in dialog takes no part in Android Autofill.
                    stringResource(if (ask.private) R.string.http_auth_not_kept_private else R.string.http_auth_not_kept),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            ArmedButton(ask, onClick = signIn, modifier = Modifier.testTag("http-auth-sign-in")) { Text(stringResource(R.string.sign_in)) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * A script of the page has run so long that the page stopped responding: the person waits or
 * stops it (SPEC, "Page dialogs"). Dismissing the dialog stops it, as Back would in Firefox.
 */
@Composable
private fun SlowScriptDialog(ask: SlowScriptAsk, onWait: () -> Unit, onStop: () -> Unit) {
    AlertDialog(
        onDismissRequest = onStop,
        modifier = Modifier.testTag("slow-script-dialog"),
        title = {
            Text(if (ask.site.isEmpty()) stringResource(R.string.slow_script_page) else stringResource(R.string.slow_script_site, ask.site))
        },
        text = { Text(stringResource(R.string.slow_script_text)) },
        confirmButton = { TextButton(onClick = onStop, modifier = Modifier.testTag("slow-script-stop")) { Text(stringResource(R.string.slow_script_stop)) } },
        dismissButton = { TextButton(onClick = onWait, modifier = Modifier.testTag("slow-script-wait")) { Text(stringResource(R.string.slow_script_wait)) } },
    )
}

/**
 * Opens Android's own chooser of the certificates installed on the device, for a site that asks
 * for one (SPEC, "Client certificates"), once the Tab shows. The chooser names the site, except a
 * Private Tab's: nothing about a Private Tab goes to another app.
 */
@Composable
private fun ClientCertificateChooser(tab: Tab, ask: ClientCertificateAsk) {
    val activity = LocalActivity.current
    LaunchedEffect(ask) {
        if (ask.opened) return@LaunchedEffect
        ask.opened = true
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val answer = { alias: String? ->
            ask.choose(alias)
            if (tab.clientCertificate === ask) tab.closeClientCertificate()
        }
        val opened = activity != null && runCatching {
            KeyChain.choosePrivateKeyAlias(activity, { alias -> main.post { answer(alias) } }, null, ask.issuers, ask.host.takeUnless { ask.private }, -1, null)
        }.isSuccess
        if (!opened) answer(null)
    }
}

/** A realm is the site's own text. A long one is cut, so it can't push the fields off the dialog. */
private const val MAX_REALM_LENGTH = 120

/**
 * The Tab's fullscreen video over the whole window (SPEC, "Fullscreen video"): the page's own
 * session moves here from the layout, and the page shows its video across it. The screen turns
 * to match the video ([FullscreenContent.orientation]); a game, a picture or a page keeps the
 * orientation it has. A page's own `screen.orientation.lock()` wins over that, until fullscreen
 * ends ([FullscreenOrientation]). Back ends fullscreen, and the orientation goes back to normal.
 * Leaving the app while the video plays floats it in picture-in-picture ([floatsWhilePlaying]).
 */
@Composable
fun FullscreenVideoHost(tab: Tab) {
    val video = tab.fullscreen ?: return
    val activity = LocalActivity.current
    var size by remember(video) { mutableStateOf<Pair<Int, Int>?>(null) }
    // The orientation the page locked, as Android's; null while it holds none.
    var pageLock by remember(video) { mutableStateOf<Int?>(null) }
    var measured by remember(video) { mutableStateOf<Int?>(null) }
    val floating = floatsWhilePlaying(tab, size)
    BackHandler { tab.exitFullscreen() }
    LaunchedEffect(video) {
        // The video may still be loading its size when the page goes fullscreen.
        repeat(MEASURE_ATTEMPTS) {
            delay(MEASURE_INTERVAL_MS)
            val found = tab.measureFullscreen()
            if (found != null) {
                size = (found as? FullscreenContent.Video)?.size
                measured = found.orientation
                return@LaunchedEffect
            }
        }
    }
    // Afterwards the window turns as before, as a web app's manifest asks.
    val before = remember(video) { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    DisposableEffect(video) {
        val lock: (Int?) -> Unit = { pageLock = it }
        FullscreenOrientation.enter(lock)
        onDispose {
            FullscreenOrientation.leave(lock)
            activity?.requestedOrientation = before
        }
    }
    LaunchedEffect(video, pageLock, measured) {
        activity?.requestedOrientation = pageLock ?: measured ?: before
    }
    Box(Modifier.fillMaxSize()) {
        key(tab.session) {
            SessionHost(tab.session, Modifier.fillMaxSize().background(Color.Black).testTag("fullscreen-video"))
            // The page view the layout gave up had the focus, which would otherwise go to the
            // address field: its keyboard would shrink the page, and the engine leave fullscreen.
            LaunchedEffect(Unit) { focusPage(tab) }
        }
        if (!floating) FullscreenNotice(video)
    }
}

/**
 * Says for a few seconds which site fills the screen and how to leave, over the top of it. A
 * page can go fullscreen with any element, and draw a copy of the browser and another site's
 * address in it. The site is its registrable domain, the part a page can't fake.
 */
@Composable
private fun BoxScope.FullscreenNotice(video: FullscreenVideo) {
    var visible by remember(video) { mutableStateOf(true) }
    LaunchedEffect(video) {
        delay(NOTICE_MS)
        visible = false
    }
    if (!visible) return
    val site = WebAddress.splitAtRegistrableDomain(WebAddress.hostOf(video.url)).second
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("fullscreen-notice"),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                if (site.isEmpty()) stringResource(R.string.fullscreen_page) else stringResource(R.string.fullscreen_site, site),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(stringResource(R.string.fullscreen_leave), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** How long [FullscreenNotice] shows. */
private const val NOTICE_MS = 4_000L

private const val MEASURE_ATTEMPTS = 4
private const val MEASURE_INTERVAL_MS = 250L

/**
 * "Clear cookies and site data" from the page of a site that redirects in a loop: the same
 * question as the connection sheet's, then the same clearing, which loads the page again.
 */
@Composable
private fun ClearSiteDataDialog(tab: Tab, private: Boolean) {
    val context = LocalContext.current
    val site = remember(tab.url) { WebAddress.splitAtRegistrableDomain(WebAddress.hostOf(tab.url.orEmpty())).second }
    AlertDialog(
        onDismissRequest = tab::closeClearDataAsk,
        modifier = Modifier.testTag("error-clear-site-data"),
        title = { Text(stringResource(R.string.clear_site_data_title, site)) },
        text = { Text(stringResource(if (private) R.string.clear_site_data_body_private else R.string.clear_site_data_body, site)) },
        confirmButton = {
            TextButton(onClick = {
                tab.closeClearDataAsk()
                tab.clearSiteData { cleared -> if (cleared) android.widget.Toast.makeText(context, R.string.site_data_cleared, android.widget.Toast.LENGTH_SHORT).show() }
            }, modifier = Modifier.testTag("error-clear-site-data-confirm")) {
                Text(stringResource(R.string.clear), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = tab::closeClearDataAsk) { Text(stringResource(R.string.cancel)) } },
        // Over a Private Tab the dialog's window can't be captured either.
        properties = androidx.compose.ui.window.DialogProperties(
            securePolicy = if (private) androidx.compose.ui.window.SecureFlagPolicy.SecureOn else androidx.compose.ui.window.SecureFlagPolicy.Inherit,
        ),
    )
}
