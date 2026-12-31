package app.jrny.browser.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import app.jrny.browser.address.WebAddress
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jrny.browser.LocalShortcutRequests
import app.jrny.browser.R
import app.jrny.browser.settings.Searches
import app.jrny.browser.scan.ScanActivity
import app.jrny.browser.scan.canScan
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.IconButton
import app.jrny.browser.tab.Tab
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import app.jrny.browser.address.AddressInput

/**
 * What the person is typing in the address field, or null while they aren't editing. BrowserScreen
 * keeps it above the layouts, so it survives a resize across 840dp, even into the Rail, which has
 * no address field.
 */
class AddressDraft {
    var value: TextFieldValue? by mutableStateOf(null)
}

/**
 * The address and search field. It shows a web page's site ([SiteName]), and once tapped the whole
 * address, all of it selected. Go loads what was typed: an address or a search.
 *
 * BrowserScreen moves one instance of this field between the layouts (movableContentOf), and
 * passes the current [layout], so the field takes focus back after a move.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddressField(
    tab: Tab,
    draft: AddressDraft,
    modifier: Modifier,
    shape: Shape,
    layout: BrowserLayout,
    private: Boolean = false,
    /** The search engines: the chosen one, and the others by their keywords. */
    searches: Searches = Searches(),
    /** The Tab was opened at an address, so it isn't empty even before its page starts. */
    linked: Boolean = false,
    /** Opens the Profile's Site settings at the page's site, or null where there is no such way (a Private Tab). */
    onSiteSettings: (() -> Unit)? = null,
    /** Whether the Profile has visited a site such as `http://node.js`, which Go then opens instead of searching for. */
    visitedSite: suspend (String) -> Boolean = { false },
    /** Tells over the page that typed text was an address that isn't a web page's, which opened nothing. */
    onNotWebAddress: () -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    // Null while not editing: the field then follows the page's address.
    var editing by draft::value
    // The tap that focuses the field also moves the cursor to where it landed, right after
    // focus selects everything. Keep the whole address selected through that first change,
    // so typing replaces it.
    var keepSelectAll by remember { mutableStateOf(false) }
    // Ends the edit a moment after focus leaves (see onFocusChanged below).
    val pendingBlur = remember { arrayOfNulls<Job>(1) }

    val context = LocalContext.current

    fun submitted(address: String) {
        tab.load(address)
        editing = null
        // Hand focus to the page, as browsers do. Only clearing it isn't enough: when the
        // landscape fullscreen keyboard closes, Android gives focus back to the field.
        focusManager.clearFocus(force = true)
        focusPage(tab)
    }

    fun submit(text: String = editing?.text.orEmpty()) {
        val address = searches.toAddress(text) ?: run {
            // "file:///…" or "about:support": nothing opens, and the person is told why.
            if (AddressInput.isOtherAddress(text)) onNotWebAddress()
            return
        }
        // "node.js" searches, unless the Profile has been to that site (SPEC, "Browsing features").
        val site = AddressInput.searchedSite(text)?.takeIf { searches.keyworded(text) == null }
        if (site != null) {
            scope.launch { submitted(if (visitedSite(site)) site else address) }
        } else {
            submitted(address)
        }
    }

    val voiceAvailable = remember { VoiceSearch.available(context) }
    val askVoice = VoiceSearch.rememberAsk(onSpoken = { submit(it) })
    // A QR code's text, once the person chose to open it on the scanner's screen (SPEC, "Scan a QR code").
    val canScanCodes = remember { canScan(context) }
    val scan = rememberLauncherForActivityResult(ScanActivity.Contract) { text -> text?.let { submit(it) } }
    val showsConnection = editing == null && connectionOf(tab.url, tab.security) != null
    val site = if (editing == null) WebAddress.hostOf(tab.url).ifEmpty { null } else null
    TextField(
        value = editing ?: TextFieldValue(shownAddress(tab)),
        onValueChange = { value ->
            // Not editing: ignore. The landscape fullscreen keyboard sends a last, empty value
            // after Go, once the edit has ended, which would blank the address.
            val previous = editing ?: return@TextField
            editing = if (keepSelectAll && value.text == previous.text) {
                value.copy(selection = TextRange(0, value.text.length))
            } else {
                InlineCompletion.keep(previous, value)
            }
            keepSelectAll = false
        },
        // One line, cut short if it must be: in a phone's narrow field the hint would wrap and
        // make the whole bar taller.
        placeholder = { Text(stringResource(R.string.address_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        // A Private Tab's mark, then, while not typing, the page's connection (SPEC, "Connection security").
        leadingIcon = if (private || showsConnection) {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (private) {
                        Icon(
                            JrnyIcons.Private,
                            stringResource(R.string.private_tab),
                            modifier = Modifier.padding(start = 12.dp, end = if (showsConnection) 0.dp else 12.dp).testTag("private-mark"),
                        )
                    }
                    if (showsConnection) SiteSecurityButton(tab.url, tab.security, private, onSiteSettings, dangerous = tab.visitedDanger, onClearSiteData = {
                        // The page loads again either way; this says the data went.
                        tab.clearSiteData { cleared -> if (cleared) android.widget.Toast.makeText(context, R.string.site_data_cleared, android.widget.Toast.LENGTH_SHORT).show() }
                    }, passwordField = tab.passwordField)
                    // Autoplay kept the page quiet: the way to the site's own choice, as Firefox marks it.
                    if (showsConnection && tab.autoplayBlocked && onSiteSettings != null) AutoplayBlockedMark(onSiteSettings)
                }
            }
        } else {
            null
        },
        // While not typing, a web page's site in the address's place, its owner never cut
        // (SPEC, "Bottom Bar"). The address itself stays the field's text, for a screen reader,
        // and takes no room.
        // A site whose untrusted certificate the person let through says so before its name (SPEC, "Error pages"),
        // as does a page that isn't secure and has a password field (SPEC, "Connection security").
        prefix = site?.let {
            {
                // In the Bottom Bar, a password being typed has its warning on a line of its own, so the field keeps the site's name.
                val password = passwordWarningOf(connectionOf(tab.url, tab.security), tab.passwordField)
                    ?.takeUnless { layout == BrowserLayout.BottomBar && passwordLineFor(tab) }
                // A site Safe Browsing reported, opened past it with "Visit anyway", says so first.
                val dangerous = tab.visitedDanger != null
                SiteWithWarning(
                    it,
                    notSecure = dangerous || tab.security?.exception == true || password != null,
                    label = if (dangerous) R.string.error_dangerous_title else password ?: R.string.not_secure,
                    // A password field's warning is cut short rather than left out.
                    insist = dangerous || password != null,
                    // "Dangerous site" is cut short, never swapped for the milder "Not secure".
                    orNotSecure = !dangerous,
                )
            }
        },
        // In the Bottom Bar, reload sits inside the field, which leaves room for the Tab count.
        // The Sidebar has it above, with back and forward. Hidden while typing.
        // While typing, the QR code scanner where there is a camera, and voice search where the
        // device has a recognizer; not in a Private Tab, whose words would go to another app.
        // Reader view's button, while the page has an article (SPEC, "Reader view"). In the
        // Bottom Bar it takes reload's place, which the page menu and pull to refresh still offer,
        // so the site keeps its room.
        trailingIcon = if (editing == null && (layout == BrowserLayout.BottomBar || tab.readerable || tab.reader != null)) {
            {
                Row {
                    ReaderButton(tab)
                    if (layout == BrowserLayout.BottomBar && !tab.readerable && tab.reader == null) ReloadOrStopButton(tab)
                }
            }
        } else if (editing != null && (canScanCodes || (!private && voiceAvailable))) {
            {
                Row {
                    if (canScanCodes) {
                        IconButton(onClick = { scan.launch(private) }, modifier = Modifier.testTag("scan-qr")) {
                            Icon(JrnyIcons.QrCode, stringResource(R.string.scan_qr_code))
                        }
                    }
                    if (!private && voiceAvailable) VoiceSearch.Button(onClick = askVoice)
                }
            }
        } else {
            null
        },
        singleLine = true,
        shape = shape,
        colors = TextFieldDefaults.colors(
            unfocusedTextColor = if (site != null) Color.Transparent else Color.Unspecified,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Go,
            autoCorrectEnabled = false,
        ),
        keyboardActions = KeyboardActions(onGo = { submit() }),
        modifier = modifier
            // Text or a link dropped on the field goes as if typed and sent with Go (SPEC, "Drag and drop").
            .textDropTarget { submit(it) }
            .focusRequester(focusRequester)
            .onFocusChanged { state ->
                if (state.isFocused) {
                    pendingBlur[0]?.cancel()
                    pendingBlur[0] = null
                    if (editing == null) {
                        // Read the Tab's address now, not one captured at the last composition:
                        // a load may have just started.
                        val address = shownAddress(tab)
                        editing = TextFieldValue(address, TextRange(0, address.length))
                        keepSelectAll = true
                    }
                } else if (editing != null && pendingBlur[0] == null) {
                    // Moving to the other layout detaches the field for a moment, which also
                    // ends focus. Wait two frames: a move takes focus back (LaunchedEffect below)
                    // and keeps the edit, and leaving the composition (the Rail) cancels this
                    // with the scope, so the draft waits. Any other loss of focus ends the edit.
                    pendingBlur[0] = scope.launch {
                        withFrameNanos {}
                        withFrameNanos {}
                        editing = null
                        pendingBlur[0] = null
                    }
                }
            }
            .leftOutOfAutofill()
            .testTag("address"),
    )

    // Ctrl+L: the field takes the focus, which selects the whole address (SPEC, "Keyboard shortcuts").
    // Only a request made while this field is shown: a field that comes later, for another Tab,
    // doesn't take one made before.
    val requests = LocalShortcutRequests.current.address
    val handled = remember { mutableIntStateOf(requests.intValue) }
    LaunchedEffect(requests.intValue) {
        if (requests.intValue > handled.intValue) {
            handled.intValue = requests.intValue
            focusRequester.requestFocus()
        }
    }

    // A new, empty Tab opens with the keyboard up, ready for an address. After a move to the
    // other layout, an unfinished edit takes focus back.
    LaunchedEffect(layout) {
        if (tab.url == null && !linked || editing != null) focusRequester.requestFocus()
    }
    // A Tab shown with a page takes away a keyboard that the field of the Tab before asked for:
    // that field left the screen, and on Android 12 the keyboard can come a moment after. Only a
    // keyboard that came for the app's own fields, none of which takes typing now, goes: one a
    // field of the page asked for, or the find bar's, stays.
    val view = LocalView.current
    val keyboardShows = WindowInsets.isImeVisible
    LaunchedEffect(keyboardShows) {
        if (!keyboardShows || tab.url == null && !linked || editing != null) return@LaunchedEffect
        val keyboard = view.context.getSystemService(InputMethodManager::class.java)
        if (keyboard?.isActive(view) != true || view.findFocus()?.onCheckIsTextEditor() == true) return@LaunchedEffect
        val window = view.context.findActivity()?.window ?: return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.ime())
    }

    // A page that comes into the empty Tab while the field waits, empty, for an address, as when
    // a link starts Okapi, ends that edit: the field shows the page's site and its connection.
    // The Start Page of an empty Tab is no page here.
    val url = shownAddress(tab).ifEmpty { null }
    var hadPage by remember(tab) { mutableStateOf(url != null) }
    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect
        if (!hadPage && editing?.text?.isEmpty() == true) {
            editing = null
            focusManager.clearFocus(force = true)
        }
        hadPage = true
    }
}

/**
 * [host] as [SiteName] shows it, after [label] ("Not secure" unless said) in the error color when
 * [notSecure]. The label shows only when the whole host fits beside it, or else "Not secure" when
 * that fits: the site's name comes first, and the crossed lock before the field still marks the
 * page (SPEC, "Error pages"). With [insist], as while the person types a password on a page that
 * isn't secure, the label is cut short to the room the whole host leaves, rather than left out, so
 * the person sees both the warning and the site the password would go to. Without [orNotSecure],
 * [label] never gives way to "Not secure", as for a site Safe Browsing reported.
 */
@Composable
internal fun SiteWithWarning(host: String, notSecure: Boolean, label: Int = R.string.not_secure, insist: Boolean = false, orNotSecure: Boolean = true) {
    if (!notSecure) return SiteName(host)
    val labels = listOfNotNull(stringResource(label), stringResource(R.string.not_secure).takeIf { orNotSecure }).distinct()
    val style = LocalTextStyle.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val gap = 8.dp
    BoxWithConstraints {
        val width = { text: String -> measurer.measure(text, style, maxLines = 1, softWrap = false).size.width }
        val room = constraints.maxWidth - with(density) { gap.roundToPx() } - width(host)
        // Insisting, "Not secure" cut short still says it, while 40dp or more are left.
        val shown = labels.firstOrNull { width(it) <= room } ?: labels.last().takeIf { insist && room >= with(density) { 40.dp.roundToPx() } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            shown?.let { text ->
                Text(
                    text,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = with(density) { room.coerceAtLeast(0).toDp() } + gap).padding(end = gap).testTag("not-secure-label"),
                )
            }
            SiteName(host)
        }
    }
}

/**
 * A web page's [host] as the field shows it while not typing, always on one line. Its registrable
 * domain (who owns the site, from the Public Suffix List) shows in full; only the part before it
 * is cut, from the start, so `accounts.google.com.signin-verify.com` shows `…signin-verify.com`.
 * A host is written left to right, whatever the layout's direction and whatever script its
 * labels are in: a Hebrew or Arabic label keeps its place, so `דוגמה.co.il` never reads as
 * `co.il.` and then the label. The screen reader reads the address itself, so this is hidden from it.
 */
@Composable
internal fun SiteName(host: String, prefixColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val (beforeSite, site) = WebAddress.splitAtRegistrableDomain(host)
    CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Ltr,
        LocalTextStyle provides LocalTextStyle.current.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
    ) {
        Row(Modifier.fillMaxWidth().semantics { hideFromAccessibility() }.testTag("address-site")) {
            if (beforeSite.isNotEmpty()) {
                Text(
                    labelsInOrder(beforeSite),
                    color = prefixColor,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                    // Cut, the text is narrower than its room: the spare room goes before the
                    // ellipsis, never between the dot and the owner.
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    modifier = Modifier.weight(1f, fill = false).testTag("address-site-prefix"),
                )
            }
            SiteOwner(labelsInOrder(site))
        }
    }
}

/**
 * [host] with a left-to-right mark after each dot when a label of it is written right to left,
 * so two such labels in a row, as `דוגמה.קום`, keep their order and don't read as one run.
 * Any other host is as it is.
 */
internal fun labelsInOrder(host: String): String {
    val rtl = host.any {
        val direction = Character.getDirectionality(it)
        direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT || direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
    }
    return if (rtl) host.replace(".", ".\u200E") else host
}

/**
 * The site's registrable domain, on one line: its text made smaller if it must (large text, a
 * narrow field), down to [SITE_OWNER_MIN] whatever the font scale. An owner that is longer even
 * then is cut from its start, so its end, with the public suffix, still shows.
 */
@Composable
private fun SiteOwner(site: String) {
    val style = LocalTextStyle.current
    val measurer = rememberTextMeasurer()
    val least = with(LocalDensity.current) { SITE_OWNER_MIN.toSp() }.let { if (it.value < style.fontSize.value) it else style.fontSize }
    BoxWithConstraints {
        val fits = measurer.measure(site, style.copy(fontSize = least), maxLines = 1, softWrap = false).size.width <= constraints.maxWidth
        Text(
            site,
            maxLines = 1,
            softWrap = false,
            overflow = if (fits) TextOverflow.Clip else TextOverflow.StartEllipsis,
            autoSize = if (fits) TextAutoSize.StepBased(minFontSize = least, maxFontSize = style.fontSize) else null,
            fontSize = if (fits) TextUnit.Unspecified else least,
            modifier = Modifier.testTag("address-site-owner"),
        )
    }
}

/** The least size of the site's owner in the address field, in dp so that large text can still fit. */
private val SITE_OWNER_MIN = 12.dp

/**
 * The address the field shows: none while the Tab has no web page and shows the Start Page. A
 * new window's Tab never shows the Start Page, so its empty page, which its opener may write
 * into, shows as `about:blank` (SPEC, "New windows").
 */
private fun shownAddress(tab: Tab): String = tab.url?.takeUnless { StartPage.shows(it) && !tab.isWindow }.orEmpty()
