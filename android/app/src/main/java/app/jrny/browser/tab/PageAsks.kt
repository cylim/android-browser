package app.jrny.browser.tab

import android.content.Context
import android.net.Uri
import android.widget.Toast
import app.jrny.browser.R
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.SiteOrigin
import app.jrny.browser.site.SiteSetting
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate.PromptResponse

/**
 * A site asks for the camera, the microphone or the device's location (SPEC, "Site permissions
 * and Site settings"). It is answered exactly once: [grant] or [deny]. Answering a request that
 * the page has already withdrawn does nothing.
 *
 * [decided] is true when the person's choice is already known (a remembered or once-only
 * grant), so only Android's own permission is left to check before [grant].
 */
class PermissionAsk(
    val origin: SiteOrigin,
    val wanted: Set<SiteSetting>,
    private val onGrant: () -> Unit,
    private val onDeny: () -> Unit,
    val decided: Boolean = false,
) {
    /** True until the ask is answered or withdrawn. */
    var open: Boolean = true
        private set

    fun grant() = answer(onGrant)

    fun deny() = answer(onDeny)

    /** The page withdrew the ask: it gets no answer. */
    fun withdraw() {
        open = false
    }

    /** The same ask, with the person's choice already known. One the page withdrew stays withdrawn. */
    fun asDecided(): PermissionAsk {
        if (!open) return this
        return PermissionAsk(origin, wanted, onGrant, onDeny, decided = true).also { open = false }
    }

    private fun answer(action: () -> Unit) {
        if (!open) return
        open = false
        action()
    }
}

/**
 * A site embedded in the page at [site], [embedded], asks to use its own cookies there
 * (`document.requestStorageAccess()`), as an embedded sign-in does (SPEC, "Data protection"). The
 * engine keeps an allowed answer for the page's site, in the Tab's store; a blocked one only
 * refuses this time. Answered exactly once.
 */
class StorageAccessAsk internal constructor(val site: String, val embedded: String, private val reply: GeckoResult<Int>) {
    private var answered = false

    fun answer(allow: Boolean) {
        if (answered) return
        answered = true
        reply.complete(if (allow) PermissionDelegate.ContentPermission.VALUE_ALLOW else PermissionDelegate.ContentPermission.VALUE_DENY)
    }
}

/**
 * Answers one of GeckoView's prompts exactly once: with what [answer] makes of the prompt, or
 * dismissed. A prompt the page already took back gets nothing.
 */
internal class PromptAnswer<P : PromptDelegate.BasePrompt>(val prompt: P, private val onAnswered: () -> Unit = {}) {
    val result = GeckoResult<PromptResponse>()
    private var answered = false

    fun confirm(answer: (P) -> PromptResponse) {
        if (answered || prompt.isComplete) return
        answered = true
        onAnswered()
        result.complete(answer(prompt))
    }

    /** As [confirm], with [answer] made off the main thread, for one that reads the device. */
    suspend fun confirmOffMain(answer: (P) -> PromptResponse) {
        if (answered || prompt.isComplete) return
        answered = true
        onAnswered()
        result.complete(withContext(Dispatchers.IO) { answer(prompt) })
    }

    fun dismiss() {
        if (answered || prompt.isComplete) return
        answered = true
        onAnswered()
        result.complete(prompt.dismiss())
    }
}

/**
 * A page's file field wants files (SPEC, "File upload"). [answer] hands the chosen files to the
 * page, or none when the person cancelled; the page waits until it is called, and can't ask again
 * before.
 */
class FileChooserAsk internal constructor(
    private val context: Context,
    private val reply: PromptAnswer<PromptDelegate.FilePrompt>,
    /** A Private Tab's store, whose files go when it ends; null for any other page. */
    private val store: WebProfile? = null,
    /** Where a folder is handed over once the person agrees. */
    private val scope: kotlinx.coroutines.CoroutineScope? = null,
    /** Asks the person before a folder goes to the page. */
    private val askFolder: (PagePrompt.FolderUpload) -> Unit = { it.dismiss() },
) {
    private val field: PromptDelegate.FilePrompt = reply.prompt

    /** The kinds of file the page accepts: MIME types and `.ext` suffixes, as the page wrote them. */
    val acceptTypes: List<String> = field.mimeTypes.orEmpty().flatMap { it.split(',') }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    /** True when the page takes several files. */
    val multiple: Boolean = field.type == PromptDelegate.FilePrompt.Type.MULTIPLE

    /** True when the page takes a folder, with what is in it ([FolderUpload]). */
    val folder: Boolean = field.type == PromptDelegate.FilePrompt.Type.FOLDER

    /** Tells the page the person chose nothing. */
    fun cancel() = reply.dismiss()

    /**
     * Hands the page [files], and gives back the files on disk it handed. Each goes as a file
     * GeckoView can read ([UploadFiles]); copying one shared by another app takes as long as
     * reading it. None of them readable counts as none chosen, and a message says so: a copy fails
     * when the device runs out of space. Some of them unreadable, the page gets the rest, and a
     * message says how many of how many it got.
     */
    suspend fun answer(files: List<Uri>): List<File> {
        if (folder) return answerFolder(files.first())
        val wanted = if (multiple) files else files.take(1)
        val chosen = withContext(Dispatchers.IO) { wanted.mapNotNull { UploadFiles.readable(context, it, store) } }
        if (chosen.isEmpty()) {
            Toast.makeText(context, R.string.file_not_handed, Toast.LENGTH_LONG).show()
            reply.dismiss()
            return emptyList()
        }
        // A page handed fewer files than were picked would send a form short of them unseen.
        if (chosen.size < wanted.size) Toast.makeText(context, context.getString(R.string.files_partly_handed, chosen.size, wanted.size), Toast.LENGTH_LONG).show()
        reply.confirm { if (multiple) it.confirm(context, chosen.toTypedArray()) else it.confirm(context, chosen.first()) }
        return chosen.mapNotNull { it.path?.let(::File) }
    }

    /**
     * Asks the person whether the page may have every file in the folder [tree], as Chrome and
     * Firefox ask, and hands it over if so. A folder too large goes nowhere. Nothing is copied,
     * so no file is left to delete.
     */
    private suspend fun answerFolder(tree: Uri): List<File> {
        when (val fit = withContext(Dispatchers.IO) { FolderUpload.fit(context, tree) }) {
            is FolderUpload.Fit.Fits -> askFolder(
                PagePrompt.FolderUpload(reply, fit.name, fit.files) { scope?.launch { reply.confirmOffMain { it.confirm(context, tree) } } ?: reply.dismiss() },
            )
            FolderUpload.Fit.TooMany -> {
                Toast.makeText(context, context.getString(R.string.folder_too_large, FolderUpload.MAX_FILES), Toast.LENGTH_LONG).show()
                reply.dismiss()
            }
            FolderUpload.Fit.Elsewhere -> {
                Toast.makeText(context, R.string.folder_not_on_device, Toast.LENGTH_LONG).show()
                reply.dismiss()
            }
            FolderUpload.Fit.Unreadable -> {
                Toast.makeText(context, R.string.file_not_handed, Toast.LENGTH_LONG).show()
                reply.dismiss()
            }
        }
        return emptyList()
    }
}

/**
 * A site asks for a username and password before it sends the page (SPEC, "HTTP sign-in").
 * Nothing typed is kept. [retry] says the last try was wrong, [page] names the page's own site
 * when [host] asks from inside it, [unencrypted] says the password goes out readable, and
 * [passwordOnly] asks for a password alone.
 */
class HttpAuthAsk internal constructor(
    val host: String,
    /**
     * The site that asks, with its scheme, such as `https://example.com`, as Autofill is told it.
     * Android 10 takes a web domain without a scheme for none at all.
     */
    val origin: String,
    val realm: String,
    private val prompt: PromptAnswer<PromptDelegate.AuthPrompt>,
    val retry: Boolean = false,
    val page: String? = null,
    val unencrypted: Boolean = false,
    val passwordOnly: Boolean = false,
    /** A Private Tab asks: its fields take no part in Autofill. */
    val private: Boolean = false,
) {
    fun signIn(username: String, password: String) = prompt.confirm { if (passwordOnly) it.confirm(password) else it.confirm(username, password) }

    fun cancel() = prompt.dismiss()
}

/**
 * The page asked to be printed (`window.print()`), laid out as a [pdf] for Android's print
 * dialog. The engine waits until [finish] says whether it was printed.
 */
class PagePrint internal constructor(val pdf: java.io.InputStream) {
    internal val result = GeckoResult<Boolean>()
    private var finished = false

    fun finish(printed: Boolean) {
        if (finished) return
        finished = true
        if (!printed) runCatching { pdf.close() }
        result.complete(printed)
    }
}

/**
 * The page at [url], the one on screen when it asked, shows its video, or another element,
 * fullscreen (SPEC, "Fullscreen video").
 */
class FullscreenVideo(val url: String?, private val onEnd: () -> Unit) {
    private var ended = false

    /** Asks the page to leave fullscreen. */
    fun end() {
        if (ended) return
        ended = true
        onEnd()
    }
}

/**
 * Something a page's script asks the person, as a dialog: an alert, a question, text to type, a
 * choice from a list (a `<select>`), a date, time or color for a form field, or whether to leave
 * the page. Answered exactly once; dismissing is the page's "Cancel".
 */
sealed class PagePrompt {
    internal abstract val answer: PromptAnswer<*>

    /**
     * The site that asks, for display. Empty when it has no web address.
     */
    var site: String = ""
        internal set

    /**
     * True when the dialog offers to stop the site's dialogs: they came one right after another,
     * or the page came back with its Tab and may be what trapped the person before.
     */
    var offersStop: Boolean = false
        internal set

    internal var onStop: () -> Unit = {}

    /** Dismisses the site's later dialogs at once, until the Tab shows another site. Call it before answering. */
    fun stopDialogs() = onStop()

    fun dismiss() = answer.dismiss()

    /** `alert()`: a message and OK. */
    class Alert internal constructor(override val answer: PromptAnswer<PromptDelegate.AlertPrompt>) : PagePrompt() {
        val message: String = answer.prompt.message.orEmpty()

        fun ok() = answer.dismiss()
    }

    /** `confirm()`: a question with OK and Cancel. */
    class Confirm internal constructor(override val answer: PromptAnswer<PromptDelegate.ButtonPrompt>) : PagePrompt() {
        val message: String = answer.prompt.message.orEmpty()

        fun answer(ok: Boolean) = answer.confirm {
            it.confirm(if (ok) PromptDelegate.ButtonPrompt.Type.POSITIVE else PromptDelegate.ButtonPrompt.Type.NEGATIVE)
        }
    }

    /** `prompt()`: a question with a line of text to type. */
    class Text internal constructor(override val answer: PromptAnswer<PromptDelegate.TextPrompt>) : PagePrompt() {
        val message: String = answer.prompt.message.orEmpty()
        val defaultValue: String = answer.prompt.defaultValue.orEmpty()

        fun answer(text: String) = answer.confirm { it.confirm(text) }
    }

    /** The page wants to keep the person from leaving it, maybe with unsaved changes. */
    class LeavePage internal constructor(override val answer: PromptAnswer<PromptDelegate.BeforeUnloadPrompt>) : PagePrompt() {
        fun answer(leave: Boolean) = answer.confirm { it.confirm(if (leave) AllowOrDeny.ALLOW else AllowOrDeny.DENY) }
    }

    /** Reloading the page would send a form again. */
    /** Whether the page may have every file in the folder the person picked, [folder], as Chrome and Firefox ask. */
    class FolderUpload internal constructor(
        override val answer: PromptAnswer<PromptDelegate.FilePrompt>,
        val folder: String,
        /** How many files the page gets, from the folder and the folders inside it. */
        val files: Int,
        private val upload: () -> Unit,
    ) : PagePrompt() {
        fun answer(upload: Boolean) = if (upload) upload() else answer.dismiss()
    }

    class Resend internal constructor(override val answer: PromptAnswer<PromptDelegate.RepostConfirmPrompt>) : PagePrompt() {
        fun answer(resend: Boolean) = answer.confirm { it.confirm(if (resend) AllowOrDeny.ALLOW else AllowOrDeny.DENY) }
    }

    /** A choice from a list, such as a `<select>`: one item ([multiple] false) or several. */
    class Choice internal constructor(override val answer: PromptAnswer<PromptDelegate.ChoicePrompt>) : PagePrompt() {
        /** One entry of the list. A group has [items] and can't be chosen itself. */
        data class Item(val id: String, val label: String, val selected: Boolean, val disabled: Boolean, val items: List<Item>, val separator: Boolean)

        val multiple: Boolean = answer.prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE
        val items: List<Item> = answer.prompt.choices.orEmpty().map(::item)

        fun choose(ids: List<String>) = answer.confirm { prompt ->
            if (multiple) prompt.confirm(ids.toTypedArray()) else prompt.confirm(ids.first())
        }

        private companion object {
            fun item(choice: PromptDelegate.ChoicePrompt.Choice): Item =
                Item(choice.id, choice.label.orEmpty(), choice.selected, choice.disabled, choice.items.orEmpty().map(::item), choice.separator)
        }
    }

    /** A date, time, month or week for a form field, as the field writes it (`2026-11-19`, `13:45`). */
    class DateTime internal constructor(override val answer: PromptAnswer<PromptDelegate.DateTimePrompt>) : PagePrompt() {
        enum class Kind { Date, Month, Week, Time, DateTimeLocal }

        val kind: Kind = when (answer.prompt.type) {
            PromptDelegate.DateTimePrompt.Type.MONTH -> Kind.Month
            PromptDelegate.DateTimePrompt.Type.WEEK -> Kind.Week
            PromptDelegate.DateTimePrompt.Type.TIME -> Kind.Time
            PromptDelegate.DateTimePrompt.Type.DATETIME_LOCAL -> Kind.DateTimeLocal
            else -> Kind.Date
        }
        val value: String = answer.prompt.defaultValue.orEmpty()
        val min: String = answer.prompt.minValue.orEmpty()
        val max: String = answer.prompt.maxValue.orEmpty()

        fun answer(value: String) = answer.confirm { it.confirm(value) }
    }

    /** A color for a form field, as `#rrggbb`. */
    class Color internal constructor(override val answer: PromptAnswer<PromptDelegate.ColorPrompt>) : PagePrompt() {
        val value: String = answer.prompt.defaultValue.orEmpty()

        fun answer(color: String) = answer.confirm { it.confirm(color) }
    }
}
