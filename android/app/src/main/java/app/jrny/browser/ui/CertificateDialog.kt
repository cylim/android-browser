package app.jrny.browser.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.engine.CertificateExceptions.Problem
import app.jrny.browser.tab.RefusedCertificate

/**
 * The second of two steps past a certificate Okapi refused for a device of the person's own
 * (SPEC, "Error pages"): what is wrong with it, whom it names and who issued it, what letting it
 * through does, and "Continue", which takes no tap for a moment ([ArmedButton]).
 */
@Composable
fun CertificateDialog(refused: RefusedCertificate, onContinue: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val problems = remember(refused) { refused.problems }
    fun date(of: java.util.Date) = DateFormat.getLongDateFormat(context).format(of)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("certificate-dialog"),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.certificate_problem_title, refused.host),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                problems.forEach { problem ->
                    Text(
                        when (problem) {
                            is Problem.Expired -> stringResource(R.string.certificate_problem_expired, date(problem.on))
                            is Problem.NotYetValid -> stringResource(R.string.certificate_problem_not_yet_valid, date(problem.from))
                            is Problem.WrongSite -> problem.name?.let { stringResource(R.string.certificate_problem_wrong_site, it) }
                                ?: stringResource(R.string.certificate_problem_no_site)
                            Problem.SelfSigned -> stringResource(R.string.certificate_problem_self_signed)
                            Problem.UnknownIssuer -> stringResource(R.string.certificate_problem_unknown_issuer)
                        },
                        modifier = Modifier.padding(bottom = 8.dp).testTag("certificate-problem"),
                    )
                }
                val warning = if (refused.canContinue) R.string.certificate_continue_warning else R.string.certificate_public_warning
                Text(stringResource(warning, refused.host), modifier = Modifier.padding(top = 8.dp))
            }
        },
        // A public site has no way past: its details only say what is wrong.
        confirmButton = {
            if (refused.canContinue) {
                ArmedButton(refused, onClick = onContinue, modifier = Modifier.testTag("certificate-continue")) {
                    Text(stringResource(R.string.certificate_continue, refused.host), color = MaterialTheme.colorScheme.error)
                }
            } else {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("certificate-cancel")) { Text(stringResource(R.string.close)) }
            }
        },
        dismissButton = {
            if (refused.canContinue) {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("certificate-cancel")) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
