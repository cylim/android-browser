package app.jrny.browser.tab

/**
 * The shown page's password field, as the page's top frame tells Okapi: none, one on the page, or
 * one the person types in. On a page that isn't secure the address field warns of it, more
 * plainly while the person types there (SPEC, "Connection security").
 */
enum class PasswordField {
    None,
    Present,
    Typing,
    ;

    companion object {
        /** The state page.js names, or null for anything else. */
        fun of(name: String): PasswordField? = when (name) {
            "none" -> None
            "present" -> Present
            "typing" -> Typing
            else -> null
        }
    }
}
