package app.jrny.browser.tab

/**
 * Local copies of what the common cookie consent tools put into a page: the notice's outer
 * elements, with the ids and classes each tool gives them, as read from sites that use them. No
 * tool's script is loaded, and nothing is fetched from anywhere: each page holds its notice as the
 * tool leaves it once shown. Each notice's button "Accept" sets a cookie, so a test can tell that
 * nothing pressed it. A tool that holds the page still while its notice shows does so here too.
 */
object ConsentPages {
    /** The tool's name and its notice's markup. [locks] says the tool keeps the page from scrolling. */
    class Tool(val name: String, val markup: String, val locks: Boolean = false)

    private const val ACCEPT = "<button onclick=\"document.cookie='consent=yes'\">Accept</button>"

    val TOOLS = listOf(
        Tool("OneTrust", "<div id=\"onetrust-consent-sdk\"><div class=\"onetrust-pc-dark-filter ot-fade-in\"></div><div id=\"onetrust-banner-sdk\" class=\"otFlat\" role=\"region\"><p id=\"onetrust-policy-text\">We use cookies</p>$ACCEPT</div></div>"),
        Tool("Cookiebot", "<div id=\"CybotCookiebotDialogBodyUnderlay\"></div><div id=\"CybotCookiebotDialog\" class=\"CybotCookiebotDialogActive\" role=\"dialog\"><h2>This website uses cookies</h2>$ACCEPT</div>"),
        Tool("Didomi", "<div id=\"didomi-host\"><div class=\"didomi-popup-backdrop\"><div class=\"didomi-popup-container\"><p>We care about your privacy</p>$ACCEPT</div></div></div>", locks = true),
        Tool("Quantcast Choice", "<div id=\"qc-cmp2-container\" class=\"qc-cmp2-container\"><div id=\"qc-cmp2-ui\" role=\"dialog\"><p>We value your privacy</p>$ACCEPT</div></div>", locks = true),
        Tool("TrustArc", "<div id=\"consent_blackbar\"><div id=\"truste-consent-track\"><p>This site uses cookies</p>$ACCEPT</div></div><div class=\"truste_overlay\"></div><div class=\"truste_box_overlay\"></div>"),
        Tool("Usercentrics", "<div id=\"usercentrics-root\" data-testid=\"uc-app-container\"><div><p>Privacy settings</p>$ACCEPT</div></div>"),
        Tool("Sourcepoint", "<div id=\"sp_message_container_1012345\" class=\"sp-message-open\"><iframe title=\"SP Consent Message\" srcdoc=\"&lt;p&gt;cookies&lt;/p&gt;\"></iframe>$ACCEPT</div>", locks = true),
        Tool("Google's consent tool", "<div class=\"fc-consent-root\"><div class=\"fc-dialog-container\"><p>This site asks for consent to use your data</p>$ACCEPT</div></div>", locks = true),
        Tool("consentmanager", "<div id=\"cmpbox\" class=\"cmpbox cmpstyleroot\"><p>We need your consent</p>$ACCEPT</div><div id=\"cmpbox2\" class=\"cmpboxBG\"></div>"),
        Tool("iubenda", "<div id=\"iubenda-cs-banner\" class=\"iubenda-cs-default\"><p>Notice</p>$ACCEPT</div>"),
        Tool("Complianz", "<div id=\"cmplz-cookiebanner-container\"><div class=\"cmplz-cookiebanner cmplz-show\"><p>Manage consent</p>$ACCEPT</div></div>"),
        Tool("CookieYes", "<div class=\"cky-overlay\"></div><div class=\"cky-consent-container cky-box-bottom-left\"><p>We value your privacy</p>$ACCEPT</div>"),
        Tool("Borlabs Cookie", "<div id=\"BorlabsCookieBox\"><div class=\"_brlbs-bar-wrap\"><p>Privacy preference</p>$ACCEPT</div></div>"),
        Tool("Osano", "<div class=\"osano-cm-window\"><div class=\"osano-cm-dialog\"><p>This website stores data such as cookies</p>$ACCEPT</div></div>"),
        Tool("Cookie Script", "<div id=\"cookiescript_injected_wrapper\"><div id=\"cookiescript_injected\"><p>This website uses cookies</p>$ACCEPT</div></div>"),
        Tool("Axeptio", "<div id=\"axeptio_overlay\" class=\"axeptio_mount\"><p>Cookies</p>$ACCEPT</div>"),
        Tool("Termly", "<div id=\"termly-code-snippet-support\"><div data-tid=\"banner\"><p>We use essential cookies</p>$ACCEPT</div></div>"),
        Tool("Civic Cookie Control", "<div id=\"ccc\"><div id=\"ccc-notify\"><p>This site uses cookies</p>$ACCEPT</div></div>"),
        Tool("tarteaucitron", "<div id=\"tarteaucitronRoot\"><div id=\"tarteaucitronAlertBig\"><p>This site uses cookies</p>$ACCEPT</div></div>"),
        Tool("CookieLawInfo", "<div id=\"cookie-law-info-bar\"><span>This website uses cookies</span>$ACCEPT</div><div class=\"cli-modal-backdrop cli-fade cli-settings-overlay\"></div>"),
        Tool("GDPR Cookie Compliance", "<aside id=\"moove_gdpr_cookie_info_bar\" class=\"moove-gdpr-info-bar-hidden\"><p>We are using cookies</p>$ACCEPT</aside>"),
    )

    /** A site's page with [tool]'s notice in it, tall enough to scroll, and held still when the tool does that. */
    fun page(tool: Tool): String {
        val lock = if (tool.locks) "<style>html, body { overflow: hidden; }</style>" else ""
        return "<meta name=\"viewport\" content=\"width=device-width\"><title>${tool.name}</title>$lock" +
            "<div id=\"article\" style=\"height: 4000px\">An article</div>${tool.markup}"
    }

    /** A notice the site wrote itself, which no consent tool's names find. */
    const val OWN_NOTICE = "<title>own</title><div id=\"our-cookie-banner\">We use cookies $ACCEPT</div>"
}
