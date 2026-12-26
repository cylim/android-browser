package app.jrny.browser.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.jrny.browser.R
import app.jrny.browser.address.TrackingParameters
import app.jrny.browser.scan.QrEncoder

/**
 * The page's address as a QR code, for another device's camera, without its tracking parameters,
 * as Share sends it (SPEC, "Share, Copy link and Print"). It is drawn on the device and goes
 * nowhere; over a Private Tab its window can't be captured, as the page menu's can't.
 */
@Composable
fun QrCodeDialog(address: String, onDismiss: () -> Unit) {
    val shared = remember(address) { TrackingParameters.strip(address) }
    val code = remember(shared) { QrEncoder.encode(shared) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("qr-code-dialog"),
        title = { Text(stringResource(R.string.qr_code)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                if (code == null) {
                    Text(stringResource(R.string.qr_code_too_long), modifier = Modifier.testTag("qr-code-too-long"))
                } else {
                    val described = stringResource(R.string.qr_code_of, shared)
                    // Dark on white in either theme, as a camera reads it best, with its white border.
                    Canvas(
                        Modifier
                            .widthIn(max = 280.dp)
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .semantics { contentDescription = described }
                            .testTag("qr-code"),
                    ) {
                        val module = size.width / code.width
                        drawRect(Color.White)
                        for (y in 0 until code.height) for (x in 0 until code.width) {
                            if (code[x, y]) drawRect(Color.Black, Offset(x * module, y * module), Size(module + 0.5f, module + 0.5f))
                        }
                    }
                }
                Text(
                    shared,
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("qr-code-done")) { Text(stringResource(R.string.done)) } },
    )
}
