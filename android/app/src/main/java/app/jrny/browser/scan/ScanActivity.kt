package app.jrny.browser.scan

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.jrny.browser.JrnyApplication
import app.jrny.browser.R
import app.jrny.browser.address.SharedText
import app.jrny.browser.ui.theme.JrnyTheme

/**
 * The QR code scanner, a screen of its own over the browser (SPEC, "Scan a QR code"). It asks for
 * the camera as it opens, shows what the camera sees, and once it reads a code, shows the code's
 * text: nothing opens until the person chooses "Open" or "Search". Its answer is that text.
 */
class ScanActivity : ComponentActivity() {

    /**
     * Starts the scanner, for a Private Tab when its input is true, and gives the text the person
     * chose to open, or null.
     */
    object Contract : ActivityResultContract<Boolean, String?>() {
        override fun createIntent(context: Context, input: Boolean) = Intent(context, ScanActivity::class.java).putExtra(EXTRA_PRIVATE, input)

        override fun parseResult(resultCode: Int, intent: Intent?): String? =
            intent?.getStringExtra(EXTRA_TEXT)?.takeIf { resultCode == Activity.RESULT_OK }
    }

    private var granted by mutableStateOf(false)
    private var refused by mutableStateOf(false)

    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        granted = yes
        refused = !yes
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Over a Private Tab, as the browser window is: no screenshot, and a blank card in the
        // recent-apps list, which would otherwise show the camera and the code (SPEC, "Private Tabs").
        if (intent.getBooleanExtra(EXTRA_PRIVATE, false)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (!granted && savedInstanceState == null) ask.launch(Manifest.permission.CAMERA)
        val theme = (application as JrnyApplication).services.settings.settings.value.theme
        setContent {
            JrnyTheme(theme) {
                ScanScreen(
                    granted = granted,
                    refused = refused,
                    onAllow = ::allow,
                    onChosen = { text ->
                        setResult(RESULT_OK, Intent().putExtra(EXTRA_TEXT, text))
                        finish()
                    },
                    onClose = ::finish,
                )
            }
        }
    }

    /** Asks again, or, once Android no longer shows its question, opens the app's settings. */
    private fun allow() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            ask.launch(Manifest.permission.CAMERA)
        } else {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from Android's settings, maybe with the camera allowed.
        if (!granted && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) granted = true
    }

    companion object {
        const val EXTRA_TEXT = "text"
        const val EXTRA_PRIVATE = "private"
    }
}

/** True when the device has a camera to scan with: only then does the address field offer it. */
fun canScan(context: Context): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

/**
 * The scanner's screen: the camera's view while [granted], with a close button, and what it read
 * once it has. Without the camera, a line on why and a way to allow it.
 */
@Composable
fun ScanScreen(
    granted: Boolean,
    refused: Boolean,
    onAllow: () -> Unit,
    onChosen: (String) -> Unit,
    onClose: () -> Unit,
    /** What was read; tests set it, the camera does otherwise. */
    initialFound: String? = null,
) {
    var found by remember { mutableStateOf(initialFound) }
    var camera by remember { mutableStateOf<QrCamera?>(null) }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("scanner")) {
        if (granted) CameraPreview(onCamera = { camera = it }, onFound = { found = it })
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp)) {
            IconButton(onClick = onClose, modifier = Modifier.testTag("scanner-close")) {
                Icon(Icons.Filled.Close, stringResource(R.string.close), tint = Color.White)
            }
            Box(Modifier.weight(1f))
            val text = found
            when {
                text != null -> FoundCard(
                    text,
                    onOpen = { onChosen(text) },
                    onAgain = {
                        found = null
                        camera?.resume()
                    },
                )
                !granted && refused -> Card {
                    Text(stringResource(R.string.scan_needs_camera), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onAllow, modifier = Modifier.padding(top = 8.dp).testTag("scanner-allow")) { Text(stringResource(R.string.scan_allow_camera)) }
                }
                granted -> Text(
                    stringResource(R.string.scan_hint),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

/** What the code says, whole, and the way to open it: nothing opens by itself. */
@Composable
private fun FoundCard(text: String, onOpen: () -> Unit, onAgain: () -> Unit) {
    val link = SharedText.of(text) is SharedText.Link
    Card {
        Text(
            stringResource(if (link) R.string.scan_found_link else R.string.scan_found_text),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 6, modifier = Modifier.padding(top = 8.dp).testTag("scanner-text"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
            OutlinedButton(onClick = onAgain, modifier = Modifier.testTag("scanner-again")) { Text(stringResource(R.string.scan_again)) }
            Button(onClick = onOpen, modifier = Modifier.testTag("scanner-open")) { Text(stringResource(if (link) R.string.scan_open else R.string.scan_search)) }
        }
    }
}

/** What the camera sees, at its own shape, across the screen's width. */
@Composable
private fun CameraPreview(onCamera: (QrCamera?) -> Unit, onFound: (String) -> Unit) {
    val context = LocalContext.current
    val activity = context as? Activity
    val camera = remember {
        QrCamera(context.applicationContext) { text -> activity?.runOnUiThread { onFound(text) } }
    }
    val choice = remember { runCatching { camera.choose() }.getOrNull() }
    DisposableEffect(camera) {
        onCamera(camera)
        onDispose {
            onCamera(null)
            camera.close()
        }
    }
    if (choice == null) return
    // The frames come turned as the sensor is; across the screen, sideways from the display's turn.
    val display = if (Build.VERSION.SDK_INT >= 30) activity?.display else @Suppress("DEPRECATION") activity?.windowManager?.defaultDisplay
    val rotation = display?.rotation ?: Surface.ROTATION_0
    val displayDegrees = rotation * 90
    val sideways = (choice.sensorDegrees - displayDegrees + 360) % 180 != 0
    val ratio = if (sideways) choice.size.height.toFloat() / choice.size.width else choice.size.width.toFloat() / choice.size.height
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { viewContext ->
                TextureView(viewContext).apply {
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                            setTransform(turned(rotation, width, height, choice))
                            camera.open(choice, surface)
                        }

                        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) =
                            setTransform(turned(rotation, width, height, choice))

                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture) = true
                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                    }
                }
            },
            modifier = Modifier.aspectRatio(ratio).testTag("scanner-preview"),
        )
    }
}

/**
 * Turns the camera's picture upright on a display that is turned a quarter or half way, as the
 * camera's frames don't follow the display (the camera2 sample's configureTransform).
 */
private fun turned(rotation: Int, width: Int, height: Int, choice: QrCamera.Choice): Matrix {
    val matrix = Matrix()
    val view = RectF(0f, 0f, width.toFloat(), height.toFloat())
    val cx = view.centerX()
    val cy = view.centerY()
    if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
        val buffer = RectF(0f, 0f, choice.size.height.toFloat(), choice.size.width.toFloat())
        buffer.offset(cx - buffer.centerX(), cy - buffer.centerY())
        matrix.setRectToRect(view, buffer, Matrix.ScaleToFit.FILL)
        val scale = maxOf(height.toFloat() / choice.size.height, width.toFloat() / choice.size.width)
        matrix.postScale(scale, scale, cx, cy)
        matrix.postRotate(90f * (rotation - 2), cx, cy)
    } else if (rotation == Surface.ROTATION_180) {
        matrix.postRotate(180f, cx, cy)
    }
    return matrix
}
