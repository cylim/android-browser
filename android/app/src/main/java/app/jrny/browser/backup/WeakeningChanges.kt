package app.jrny.browser.backup

import app.jrny.browser.settings.CustomSearch
import app.jrny.browser.settings.DnsProvider
import app.jrny.browser.settings.Settings

/**
 * Which change of each app setting weakens a protection, so that a Replace marks it in red
 * (SPEC, "Backups"). Every property of [Settings] has a rule here, the harmless ones too:
 * `WeakeningChangesTest` fails for a setting that has none, so a new setting has to say which
 * kind it is. A rule gets the setting as it is here and as the backup would make it.
 */
object WeakeningChanges {
    private val NEVER: (Settings, Settings) -> Boolean = { _, _ -> false }

    val rules: Map<String, (here: Settings, incoming: Settings) -> Boolean> = mapOf(
        // Every search then goes to a host the backup names.
        "searchEngine" to { here, incoming -> incoming.searchEngine is CustomSearch && incoming.searchEngine != here.searchEngine },
        // An engine of the person's own may be asked for suggestions as they type.
        "customSearches" to { here, incoming -> incoming.customSearches.any { it.suggestTemplate != null && it !in here.customSearches } },
        // What is typed in the address field then goes to the search engine.
        "suggestions" to { here, incoming -> !here.suggestions && incoming.suggestions },
        "safeBrowsing" to { here, incoming -> here.safeBrowsing && !incoming.safeBrowsing },
        "theme" to NEVER,
        "compactTabs" to NEVER,
        "textFollowsDevice" to NEVER,
        "textZoom" to NEVER,
        "darkenPages" to NEVER,
        "pullToRefresh" to NEVER,
        "desktopEverywhere" to NEVER,
        "autoplay" to NEVER,
        // A permission no longer refused without asking.
        "blockedPermissions" to { here, incoming -> !incoming.blockedPermissions.containsAll(here.blockedPermissions) },
        "lockPrivateTabs" to { here, incoming -> here.lockPrivateTabs && !incoming.lockPrivateTabs },
        "inactiveTabs" to NEVER,
        "closeOldTabs" to NEVER,
        "tabGrid" to NEVER,
        "addressBarTop" to NEVER,
        "sidebarCollapsed" to NEVER,
        "httpsOnly" to { here, incoming -> here.httpsOnly && !incoming.httpsOnly },
        "globalPrivacyControl" to { here, incoming -> here.globalPrivacyControl && !incoming.globalPrivacyControl },
        "hideCookieNotices" to NEVER,
        "privatePasswordFill" to { here, incoming -> !here.privatePasswordFill && incoming.privatePasswordFill },
        "trustDeviceCertificates" to { here, incoming -> !here.trustDeviceCertificates && incoming.trustDeviceCertificates },
        // Off, or lookups sent to a resolver the backup names.
        "secureDns" to { here, incoming ->
            incoming.secureDns != here.secureDns &&
                (incoming.secureDns.provider == DnsProvider.Custom || (incoming.secureDns.provider == DnsProvider.Off && here.secureDns.provider != DnsProvider.Off))
        },
        // Sites' pushes would then come through another app.
        "pushDistributor" to { here, incoming -> incoming.pushDistributor != null && incoming.pushDistributor != here.pushDistributor },
        "alwaysTranslate" to NEVER,
        "websiteLanguages" to NEVER,
        "reader" to NEVER,
        // Okapi would then ask GitHub each day, or install what it finds there.
        "checkForUpdates" to { here, incoming -> !here.checkForUpdates && incoming.checkForUpdates },
        "installUpdates" to { here, incoming -> !here.installUpdates && incoming.installUpdates },
        "listenRate" to NEVER,
        "homepage" to NEVER,
    )

    /** The names of the settings whose change from [here] to [incoming] weakens a protection. */
    fun of(here: Settings, incoming: Settings): Set<String> =
        rules.filterValues { weakens -> weakens(here, incoming) }.keys
}
