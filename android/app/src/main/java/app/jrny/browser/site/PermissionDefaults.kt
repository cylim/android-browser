package app.jrny.browser.site

/**
 * Whether a site's ask for [wanted] is refused without asking (SPEC, "Site permissions and Site
 * settings"): Settings block one of them for every site, and the site has no answer of its own
 * for it, [kept] in the Profile's Site settings or [allowedOnce] on this visit. A site's own
 * choice comes first.
 */
fun refusedByDefault(wanted: Set<SiteSetting>, blocked: Set<SiteSetting>, kept: Map<SiteSetting, Boolean?>, allowedOnce: (SiteSetting) -> Boolean): Boolean =
    wanted.any { it in blocked && kept[it] == null && !allowedOnce(it) }

/** What becomes of a site's ask for a permission: refused, allowed without a question, or asked. */
enum class AskAnswer { Refuse, Allow, Ask }

/**
 * The one decision for a site's ask, in a Tab and in a Custom Tab or web app window alike (SPEC,
 * "Site permissions and Site settings"). [kept] is the Profile's Site settings for [wanted], empty
 * in a Private Tab or a private window. A kept "Block" or Settings' refusal for every site refuses
 * it; a kept "Allow" or one on this visit for all of [wanted] allows it, unless the person is to be
 * asked again ([askAgain], after "Stop" ended a recording); anything else asks.
 */
fun answerOf(wanted: Set<SiteSetting>, blocked: Set<SiteSetting>, kept: Map<SiteSetting, Boolean?>, askAgain: Boolean, allowedOnce: (SiteSetting) -> Boolean): AskAnswer = when {
    kept.values.any { it == false } || refusedByDefault(wanted, blocked, kept, allowedOnce) -> AskAnswer.Refuse
    !askAgain && wanted.all { allowedOnce(it) || kept[it] == true } -> AskAnswer.Allow
    else -> AskAnswer.Ask
}
