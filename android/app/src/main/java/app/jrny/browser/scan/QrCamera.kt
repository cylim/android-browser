package app.jrny.browser.scan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * The camera, through Android's own camera2, while the scanner shows (SPEC, "Scan a QR code"). It
 * shows what the back camera sees on [preview] and reads each frame for a QR code on a thread of
 * its own; [onFound] hears the first code's text, on that thread. No frame is kept or written.
 */
class QrCamera(private val context: Context, private val onFound: (String) -> Unit) {
    private val thread = HandlerThread("qr-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }
    private var device: CameraDevice? = null
    private var reader: ImageReader? = null
    @Volatile private var found = false
    // Set on the camera's thread, which is where the camera's callbacks run.
    private var closed = false
    // True from asking for the camera until it answers: the thread lives on until then, so a
    // camera that opens after the scanner has gone is still closed.
    @Volatile private var opening = false

    /** The back camera, or else the first one, with its frame size and how its sensor is turned. */
    class Choice(val id: String, val size: Size, val sensorDegrees: Int)

    fun choose(): Choice? {
        val manager = context.getSystemService(CameraManager::class.java)
        val ids = manager.cameraIdList.takeIf { it.isNotEmpty() } ?: return null
        val id = ids.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: ids.first()
        val characteristics = manager.getCameraCharacteristics(id)
        val sizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.YUV_420_888) ?: return null
        // Near 1280x720: enough for a code across the room, small enough to read many a second.
        val size = sizes.minByOrNull { abs(it.width * it.height - FRAME_PIXELS) } ?: return null
        return Choice(id, size, characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0)
    }

    /** Opens [choice]'s camera onto [preview]. The caller has the camera permission. */
    @SuppressLint("MissingPermission")
    fun open(choice: Choice, preview: SurfaceTexture) {
        preview.setDefaultBufferSize(choice.size.width, choice.size.height)
        val previewSurface = Surface(preview)
        val frames = ImageReader.newInstance(choice.size.width, choice.size.height, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ read(it) }, handler)
        }
        reader = frames
        val callback = object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                opening = false
                // Closed while it was opening: the scanner has gone.
                if (closed) return ended(camera)
                device = camera
                val outputs = listOf(OutputConfiguration(previewSurface), OutputConfiguration(frames.surface))
                // The camera can go between opening and this; then onDisconnected follows.
                runCatching {
                    camera.createCaptureSession(
                        SessionConfiguration(
                            SessionConfiguration.SESSION_REGULAR,
                            outputs,
                            executor,
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                        addTarget(previewSurface)
                                        addTarget(frames.surface)
                                        set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                    }.build()
                                    runCatching { session.setSingleRepeatingRequest(request, executor, object : CameraCaptureSession.CaptureCallback() {}) }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) = Unit
                            },
                        ),
                    )
                }
            }

            override fun onDisconnected(camera: CameraDevice) = gone(camera)

            override fun onError(camera: CameraDevice, error: Int) = gone(camera)
        }
        opening = true
        try {
            context.getSystemService(CameraManager::class.java).openCamera(choice.id, executor, callback)
        } catch (_: Exception) {
            // Refused outright, as by a device policy: the camera never answers.
            opening = false
        }
    }

    /** The camera went away, or failed to open. */
    private fun gone(camera: CameraDevice) {
        opening = false
        if (device == camera) device = null
        if (closed) ended(camera) else camera.close()
    }

    /** Closes [camera] after the scanner has gone, and with it the thread. */
    private fun ended(camera: CameraDevice) {
        camera.close()
        thread.quitSafely()
    }

    /** Reads the brightness plane of the newest frame, unless a code was found already. */
    private fun read(frames: ImageReader) {
        val image = frames.acquireLatestImage() ?: return
        image.use {
            if (found) return
            val plane = it.planes[0]
            val buffer = plane.buffer
            val bytes = ByteArray(plane.rowStride * it.height)
            buffer.get(bytes, 0, minOf(buffer.remaining(), bytes.size))
            val text = QrDecoder.decode(bytes, it.width, it.height, plane.rowStride) ?: return
            found = true
            onFound(text)
        }
    }

    /** Looks for a code again, after one was found. */
    fun resume() {
        found = false
    }

    /**
     * Closes the camera on its own thread, after any frame being read. A camera still opening is
     * closed as it opens, and only then does the thread end.
     */
    fun close() {
        handler.post {
            closed = true
            device?.close()
            device = null
            reader?.close()
            reader = null
            if (!opening) thread.quitSafely()
        }
    }

    private companion object {
        const val FRAME_PIXELS = 1280 * 720
    }
}
