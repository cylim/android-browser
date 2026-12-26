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
 * What is wrong with a certificate Okapi refused (SPEC, "Error pages"), with the engine's error
 * code. For a device of the person's own it is the second of two steps past it: what letting it
 * through does, and "Continue", which takes no tap for a moment ([ArmedButton]). A site on the
 * internet gets no way past, and the dialog says why.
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
                if (refused.code.isNotEmpty()) {
                    Text(
                        stringResource(R.string.certificate_error_code, refused.code),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp).testTag("certificate-code"),
                    )
                }
                if (refused.canContinue) {
                    Text(stringResource(R.string.certificate_continue_warning, refused.host), modifier = Modifier.padding(top = 8.dp))
                } else {
                    Text(stringResource(R.string.certificate_no_way_past), modifier = Modifier.padding(top = 8.dp).testTag("certificate-no-way-past"))
                }
            }
        },
        confirmButton = {
            if (refused.canContinue) {
                ArmedButton(refused, onClick = onContinue, modifier = Modifier.testTag("certificate-continue")) {
                    Text(stringResource(R.string.certificate_continue, refused.host), color = MaterialTheme.colorScheme.error)
                }
            } else {
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("certificate-cancel")) { Text(stringResource(R.string.close)) }
            }
        },
        dismissButton = if (refused.canContinue) {
            { TextButton(onClick = onDismiss, modifier = Modifier.testTag("certificate-cancel")) { Text(stringResource(R.string.cancel)) } }
        } else {
            null
        },
    )
}
