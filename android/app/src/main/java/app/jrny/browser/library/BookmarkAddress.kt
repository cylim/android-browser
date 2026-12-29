package app.jrny.browser.library

import app.jrny.browser.address.AddressInput
import app.jrny.browser.address.WebAddress

/** What became of a new address for a bookmark ([BookmarkRepository.setAddress]). */
enum class AddressChange { Done, NotAnAddress, AlreadyBookmarked }

/** A web address typed for a bookmark (SPEC, "Pinned Tabs"). */
object BookmarkAddress {

    /**
     * The web address [typed] names, as the address field would load it, or null for text it
     * would search for, an address of another scheme, or one that carries a password.
     */
    fun parse(typed: String): String? {
        // A name the address field would search for, such as "wiki.acme", is still meant as an address here.
        val url = AddressInput.toAddress(typed, "$NOT_AN_ADDRESS%s")?.let { if (it.startsWith(NOT_AN_ADDRESS)) AddressInput.searchedSite(typed) ?: it else it } ?: return null
        if (url.startsWith(NOT_AN_ADDRESS) || !WebAddress.isWebAddress(url)) return null
        if (WebAddress.hasCredentials(url.substringAfter("://"))) return null
        return url
    }

    private const val NOT_AN_ADDRESS = "okapi-search:"
}
