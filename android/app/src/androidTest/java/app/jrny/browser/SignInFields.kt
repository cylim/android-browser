package app.jrny.browser

import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withTagValue
import org.hamcrest.Matchers.`is`

/**
 * Types [text] into the HTTP sign-in dialog's field [tag] ("http-auth-username" or
 * "http-auth-password"). They are Android's own text fields, so Autofill learns the site from
 * them, and Compose's test input doesn't reach them.
 */
fun typeInSignIn(tag: String, text: String) {
    onView(withTagValue(`is`(tag))).inRoot(isDialog()).perform(replaceText(text))
}
