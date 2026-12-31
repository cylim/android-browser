package app.jrny.browser.address

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class AddressInputTest {

    private fun address(input: String) = AddressInput.toAddress(input, searchTemplate = "https://search.test/?q=%s")

    private fun search(query: String) = "https://search.test/?q=$query"

    @Test
    fun `blank input loads nothing`() {
        assertNull(address(""))
        assertNull(address("   "))
    }

    @Test
    fun `web addresses keep their scheme`() {
        assertEquals("https://example.com/a?b=c#d", address("https://example.com/a?b=c#d"))
        assertEquals("http://example.com", address("http://example.com"))
        assertEquals("HTTPS://Example.com", address("HTTPS://Example.com"))
    }

    @Test
    fun `an explicit web address is never sent to the search engine`() {
        assertEquals("https://user:secret@example.com/", address("https://user:secret@example.com/"))
        // Intranet hosts: a single label, or an underscore.
        assertEquals("https://user:pw@intranet/", address("https://user:pw@intranet/"))
        assertEquals("http://nas/?token=x", address("http://nas/?token=x"))
        assertEquals("https://build_server.corp/", address("https://build_server.corp/"))
        assertEquals("https://example.com/a b", address("https://example.com/a b"))
    }

    @Test
    fun `an explicit web address without a host loads nothing instead of searching`() {
        assertNull(address("https://"))
        assertNull(address("https:///path"))
        assertNull(address("http://exa mple.com"))
        assertNull(address("https://example.com:abc/"))
    }

    @Test
    fun `addresses without a scheme get http, which the engine tries over https first`() {
        assertEquals("http://example.com", address("example.com"))
        assertEquals("http://www.example.co.uk/path?q=1", address("www.example.co.uk/path?q=1"))
        assertEquals("http://example.com:8443/x", address("example.com:8443/x"))
        assertEquals("http://xn--bcher-kva.example", address("xn--bcher-kva.example"))
        assertEquals("http://bücher.de", address("bücher.de"))
    }

    @Test
    fun `credentials typed without a scheme load, never search`() {
        assertEquals("https://user:pw@intranet", address("user:pw@intranet"))
        assertEquals("https://user:pw@example.com/x", address("user:pw@example.com/x"))
    }

    @Test
    fun `a bare email address is searched for, not loaded`() {
        assertEquals(search("me%40example.com"), address("me@example.com"))
    }

    @Test
    fun `scheme-like credentials load nothing and are never searched for`() {
        // Each could be a mail link or a user name with a password: never send it to the search engine.
        assertNull(address("mailto:me@example.com"))
        assertNull(address("mailto:secret@example.com"))
        assertNull(address("MAILTO:me@example.com"))
        assertNull(address("sms:a:b@example.com"))
    }

    @Test
    fun `other names before a colon and an at sign are credentials and load`() {
        assertEquals("https://ftp:me@example.com", address("ftp:me@example.com"))
        // Spaces after the host are part of the path, which loads.
        assertEquals("https://user:secret@example.com/a b", address("user:secret@example.com/a b"))
    }

    @Test
    fun `other schemes with credentials load nothing and are never searched for`() {
        assertNull(address("ftp://user:secret@example.com"))
        assertNull(address("FTP://user:secret@example.com/file"))
        assertNull(address("intent://user:pw@example.com#Intent;end"))
        // Without credentials neither.
        assertNull(address("ftp://example.com"))
    }

    @Test
    fun `credentials with a space before the path load nothing and are never searched for`() {
        assertNull(address("user:two words@example.com"))
        assertNull(address("user:two words@example.com/path"))
        assertNull(address("mailto:a b@example.com"))
    }

    @Test
    fun `other schemes without credentials are searched for`() {
        assertEquals(search("tel%3A%2B15551234"), address("tel:+15551234"))
        assertEquals(search("geo%3A1.5%2C2.5"), address("geo:1.5,2.5"))
    }

    @Test
    fun `single-label hosts load when a port or slash makes them an address`() {
        assertEquals("http://nas:8080", address("nas:8080"))
        assertEquals("http://nas/", address("nas/"))
        assertEquals("http://router/admin", address("router/admin"))
        assertEquals(search("news"), address("news"))
    }

    @Test
    fun `surrounding whitespace is ignored`() {
        assertEquals("http://example.com", address("  example.com \n"))
    }

    @Test
    fun `localhost and IP addresses are addresses`() {
        assertEquals("http://localhost:8080", address("localhost:8080"))
        assertEquals("http://192.168.1.1/admin", address("192.168.1.1/admin"))
        assertEquals("http://[::1]:8080/", address("[::1]:8080/"))
    }

    @Test
    fun `text that is not an address is searched for`() {
        assertEquals(search("weather"), address("weather"))
        assertEquals(search("how+do+profiles+work"), address("how do profiles work"))
        assertEquals(search("example.com+login"), address("example.com login"))
        assertEquals(search("999.1.1.1"), address("999.1.1.1"))
        assertEquals(search("1.5"), address("1.5"))
        assertEquals(search("a%26b%3Dc"), address("a&b=c"))
    }

    @Test
    fun `addresses that are not a web page's are neither loaded nor searched for`() {
        for (typed in listOf(
            "file:///sdcard/Download/tax-return.pdf", "content://media/external/file/12", "moz-extension://3f1c-uuid/options.html",
            "intent://example.com", "ftp://example.com", "about:support", "about:crashcontent", "ABOUT:config", "about:blank", "about:license#mpl",
            "file:/sdcard/Download/medical-report.pdf", "FILE:/storage/emulated/0/a.txt", "content:/media/external/file/12",
        )) {
            assertNull(typed, address(typed))
            assertFalse(typed, AddressInput.isSearch(typed))
            assertTrue(typed, AddressInput.isOtherAddress(typed))
        }
        // Text with a colon that names no such address is a search, as before.
        assertEquals(search("about%3A+okapis"), address("about: okapis"))
        assertFalse(AddressInput.isOtherAddress("https://example.com"))
        assertFalse(AddressInput.isOtherAddress("weather"))
    }

    /** The rule for `data:` and `javascript:` (SPEC, "Address field"): a page or script in full is never searched for. */
    @Test
    fun `a data or javascript address is neither loaded nor searched for, a sentence that starts with the word is`() {
        val notSearched = listOf(
            "data:,Hello", "data:text/html,<h1>Secret note</h1>", "data:text/html;base64,PGgxPlNlY3JldCBub3RlPC9oMT4=",
            "DATA:text/plain;charset=utf-8,two words", "  data:image/png;base64,iVBORw0KGgo=  ",
            "javascript:alert(1)", "JavaScript:void(0)", "javascript:(function(){document.title='x'})()", "javascript:is it code?",
            "data:text/plain; charset=utf-8,private note", "javascript: (function(){document.title='x'})()", "javascript:  !function(){}()",
        )
        for (typed in notSearched) {
            assertNull(typed, address(typed))
            assertFalse(typed, AddressInput.isSearch(typed))
            assertTrue(typed, AddressInput.isOtherAddress(typed))
        }
        val searched = mapOf(
            "data: what is it" to "data%3A+what+is+it",
            "data:" to "data%3A",
            "data:image/png" to "data%3Aimage%2Fpng",
            "data :,x" to "data+%3A%2Cx",
            "javascript: what is it" to "javascript%3A+what+is+it",
            "javascript:" to "javascript%3A",
            "data: text, more" to "data%3A+text%2C+more",
            "metadata:,x" to "metadata%3A%2Cx",
        )
        for ((typed, query) in searched) {
            assertEquals(typed, search(query), address(typed))
            assertFalse(typed, AddressInput.isOtherAddress(typed))
        }
    }

    @Test
    fun `a malformed host or port without a scheme is searched for`() {
        assertEquals(search("example.com%3Aabc"), address("example.com:abc"))
        assertEquals(search("-example.com"), address("-example.com"))
    }

    @Test
    fun `the default search engine is Google`() {
        assertEquals("https://www.google.com/search?q=jrny", AddressInput.toAddress("jrny"))
    }

    @Test
    fun onlyTextThatWouldBeSearchedForMayGoToTheSearchEngineWhileTyping() {
        assertTrue(AddressInput.isSearch("android tablets"))
        assertTrue(AddressInput.isSearch("jrny"))
        assertTrue(AddressInput.isSearch("me@example.com"))
        // An address stays on the device, with or without its scheme.
        assertFalse(AddressInput.isSearch("https://bank.example/account?token=abc"))
        assertFalse(AddressInput.isSearch("example.com/path"))
        assertFalse(AddressInput.isSearch("192.168.1.1"))
        // So does anything shaped like credentials, and empty text.
        assertFalse(AddressInput.isSearch("user:secret@example.com"))
        assertFalse(AddressInput.isSearch("user:two words@example.com"))
        assertFalse(AddressInput.isSearch("ftp://user:secret@example.com"))
        assertFalse(AddressInput.isSearch("   "))
    }

    @Test
    fun aPasswordIsNotSentWhileItIsTypedBeforeTheAt() {
        // Suggestions are asked for at every pause in typing, so each prefix of
        // "admin:hunter2@nas.local" is checked on its own. Before the "@" arrives, the text
        // isn't shaped like credentials yet, but the part after the colon may be a password.
        for (typed in listOf("admin:", "admin:h", "admin:hunter2", "user:two words", "ftp://user:secret")) {
            assertFalse(typed, AddressInput.isSearch(typed))
        }
        // The name alone, before the colon, isn't a secret.
        assertTrue(AddressInput.isSearch("admin"))
    }

    @Test
    fun aColonAfterThePathStartCanStillBeSearchedFor() {
        // An "@" after a "/", "?" or "#" can't make credentials, so a colon there is harmless.
        assertTrue(AddressInput.isSearch("what is a/b: ratio"))
        assertTrue(AddressInput.isSearch("why #1: reasons"))
    }

    @Test
    fun anyColonBeforeThePathKeepsTheTextOnTheDevice() {
        // Typed text with a colon could still become "name:secret@host", even with spaces
        // around it (such text is never searched for once the "@" is there either). These lose
        // the search engine's suggestions; bookmarks and history are still offered, and Go
        // still searches for them.
        assertFalse(AddressInput.isSearch("python: list comprehension"))
        assertFalse(AddressInput.isSearch("10:30 in london"))
        assertEquals(search("10%3A30+in+london"), address("10:30 in london"))
    }

    /**
     * What a name without a scheme does, by its last part, beside what Firefox and Chrome do with
     * it. Firefox: URIFixup.sys.mjs in GeckoView 162 searches for a host whose suffix is neither
     * on the Public Suffix List nor in browser.fixup.domainsuffixwhitelist (test, example,
     * invalid, localhost, internal, local), and loads one with a path, a port or a scheme.
     * Chrome: from what Chromium's AutocompleteInput is known to do, not run here, an unknown
     * registry is a query unless a path, a port, a scheme or the history says otherwise; "?"
     * marks a name whose handling in Chrome was not checked.
     */
    @Test
    fun aNameLoadsOnlyWhenItsTopLevelDomainIsKnown() {
        val load = "load"
        val find = "search"
        // typed, Okapi, Firefox, Chrome
        val cases = listOf(
            listOf("node.js", find, find, find),
            listOf("notes.txt", find, find, find),
            listOf("three.js", find, find, find),
            listOf("index.html", find, find, find),
            listOf("main.go", find, find, find),
            // .md is Moldova's, .py Paraguay's, .sh Saint Helena's, .zip Google's: real sites.
            listOf("readme.md", load, load, load),
            listOf("test.py", load, load, load),
            listOf("app.zip", load, load, load),
            listOf("web.dev", load, load, load),
            listOf("bücher.de", load, load, load),
            listOf("xn--e1afmkfd.xn--p1ai", load, load, load),
            listOf("пример.рф", load, load, load),
            listOf("foo.github.io", load, load, load),
            listOf("fritz.box", load, load, load),
            // Names that no registry hands out but machines answer to.
            listOf("printer.local", load, load, "?"),
            listOf("app.test", load, load, "?"),
            listOf("site.example", load, load, "?"),
            listOf("db.internal", load, load, "?"),
            listOf("nas.home.arpa", load, load, load),
            listOf("x.onion", load, load, load),
            // Home routers' and company networks' names, which Firefox searches for.
            listOf("router.lan", load, find, "?"),
            listOf("nas.home", load, find, "?"),
            listOf("wiki.corp", load, find, "?"),
            listOf("pc.localdomain", load, find, "?"),
            // A path, a port, a scheme or a dot at the end makes any name an address.
            listOf("node.js/", load, load, load),
            listOf("notes.txt:8080", load, load, load),
            listOf("http://node.js", load, load, load),
            listOf("node.js.", load, load, "?"),
        )
        for ((typed, okapi) in cases) {
            val got = if (address(typed)!!.startsWith(search(""))) find else load
            assertEquals(typed, okapi, got)
        }
    }

    @Test
    fun aNameThatIsSearchedForCanStillBeOpenedAsASite() {
        assertEquals("http://node.js", AddressInput.searchedSite("node.js"))
        assertEquals("http://Notes.TXT", AddressInput.searchedSite(" Notes.TXT "))
        // Only a bare name that Go searches for: not a known site, a word, a path or an email.
        for (typed in listOf("example.com", "router.lan", "node.js/", "node.js.", "weather", "two words.js", "me@node.js", "http://node.js", "1.5")) {
            assertNull(typed, AddressInput.searchedSite(typed))
        }
        // While it is typed, it may name a machine on the person's network: it stays on the device.
        assertFalse(AddressInput.isSearch("wiki.acme"))
        assertEquals(search("wiki.acme"), address("wiki.acme"))
    }
}
