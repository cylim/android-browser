package app.jrny.browser.tab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.jrny.browser.TestPages.await
import app.jrny.browser.TestPages.onMain
import app.jrny.browser.TestPages.runInPage
import app.jrny.browser.TestServer
import app.jrny.browser.profile.ProfileId
import app.jrny.browser.profile.WebProfile
import app.jrny.browser.site.SiteOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a page that wants a passkey finds (SPEC, "Browsing features"): no Web Authentication
 * to detect, so it offers its other sign-ins, and the app keeps going. Before Web Authentication
 * was turned off, a page's first call ended the whole app (ADR 0017).
 */
@RunWith(AndroidJUnit4::class)
class PasskeysTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Makes a passkey where the browser offers it, as a site's sign-up does, and says what it found. */
    private val page = """
        <title>ready</title><script>
        function done(what) { document.title = what }
        try {
          if (typeof PublicKeyCredential == "undefined" && !("credentials" in navigator)) {
            done("no passkeys offered")
          } else if (typeof PublicKeyCredential == "undefined" || !navigator.credentials) {
            done("half offered")
          } else {
            navigator.credentials.create({ publicKey: {
              rp: { id: "localhost", name: "Okapi test" },
              user: { id: new Uint8Array([1, 2, 3, 4]), name: "okapi", displayName: "Okapi" },
              challenge: new Uint8Array(32),
              pubKeyCredParams: [{ type: "public-key", alg: -7 }],
              authenticatorSelection: { residentKey: "required" },
              timeout: 20000,
            } }).then(c => done("created " + c.type), e => done("refused " + e.name))
          }
        } catch (e) { done("threw " + e.name) }
        </script>
    """.trimIndent()

    @Test
    fun aPageFindsNoPasskeysAndTheAppKeepsGoing() {
        TestServer(mapOf("/" to page, "/after" to "<title>after</title>"), loopback = true).use { server ->
            val tab = onMain { Tab(context, WebProfile.of(ProfileId("test-passkeys"))) }
            try {
                // localhost, not 127.0.0.1: a passkey's site must have a name, and localhost is a secure context.
                onMain { tab.load(server.url("/").replace("127.0.0.1", "localhost")) }
                // The page learns it while its first script runs, without a prompt or a timeout to wait out.
                await("answered", timeoutMs = 30_000) { listOf("no passkeys", "half", "created", "refused", "threw").any(tab.title::startsWith) }
                assertEquals("no passkeys offered", onMain { tab.title })
                // The app, and the engine in it, are still there for the next page.
                onMain { tab.load(server.url("/after")) }
                await("the next page") { tab.title == "after" }
            } finally {
                onMain { tab.destroy() }
            }
        }
    }

    /**
     * A sign-in field that offers a passkey ("webauthn" among its autocomplete words) gets the
     * notice once the person enters it, for the site the engine shows, and the page still finds
     * no Web Authentication: nothing in it changes. Dismissed, it stays away for the site in this
     * Tab; the next page starts without it.
     */
    @Test
    fun aSignInThatOffersAPasskeyIsToldWhyItWontCome() {
        val signIn = "<title>sign in</title><input id=plain autocomplete=username><input id=passkey autocomplete='username webauthn'>" +
            "<script>document.title = 'sign in ' + typeof PublicKeyCredential + ' ' + ('credentials' in navigator)</script>"
        TestServer(mapOf("/sign-in" to signIn, "/next" to "<title>next</title>")).use { server ->
            val tab = onMain { Tab(context, WebProfile.of(ProfileId("test-passkey-notice"))) }
            try {
                onMain { tab.load(server.url("/sign-in")) }
                await("loaded") { tab.title.startsWith("sign in ") && !tab.isLoading }
                assertEquals("sign in undefined false", onMain { tab.title })
                // A sign-in field that offers no passkey raises nothing.
                runInPage(tab, "document.getElementById('plain').focus()")
                Thread.sleep(1_000)
                assertNull(onMain { tab.passkeyNotice })
                runInPage(tab, "document.getElementById('passkey').focus()")
                await("told") { tab.passkeyNotice != null }
                assertEquals(SiteOrigin.of(server.url("/")), onMain { tab.passkeyNotice })
                assertEquals("the page learns nothing new", "sign in undefined false", onMain { tab.title })
                onMain { tab.dismissPasskeyNotice() }
                runInPage(tab, "document.getElementById('plain').focus(); document.getElementById('passkey').focus()")
                Thread.sleep(1_000)
                assertNull(onMain { tab.passkeyNotice })
                onMain { tab.load(server.url("/next")) }
                await("the next page") { tab.title == "next" }
                assertNull(onMain { tab.passkeyNotice })
            } finally {
                onMain { tab.destroy() }
            }
        }
    }
}
