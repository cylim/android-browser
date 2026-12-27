package app.jrny.browser.site

/**
 * Whether a site's ask for [wanted] is refused without asking (SPEC, "Site permissions and Site
 * settings"): Settings block one of them for every site, and the site has no answer of its own
 * for it, [kept] in the Profile's Site settings or [allowedOnce] on this visit. A site's own
 * choice comes first.
 */
fun refusedByDefault(wanted: Set<SiteSetting>, blocked: Set<SiteSetting>, kept: Map<SiteSetting, Boolean?>, allowedOnce: (SiteSetting) -> Boolean): Boolean =
    wanted.any { it in blocked && kept[it] == null && !allowedOnce(it) }
