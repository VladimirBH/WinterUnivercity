package ru.winterunivercity.throughtheages

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.Surface
import java.util.concurrent.atomic.AtomicReference
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.Objdetect
import kotlin.math.*

internal data class MarkerFrame(
    val bitmap: Bitmap,
    val projection: DoubleArray,
    val transform: FloatArray?,
    val rotation: Int,
    val surfaceTap: SurfaceTap? = null,
    val surfaceTracking: SurfaceTracking? = null,
)

internal class MarkerCamera(
    private val context: Context,
    private val anchor: MarkerAnchor?,
    private val facade: FacadeAnchor?,
    private val displayRotation: Int,
    private val onFrame: (MarkerFrame) -> Unit,
    private val onError: (String) -> Unit,
    private val surfaceRequest: AtomicReference<SurfaceTap?>? = null,
) : AutoCloseable {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val worker = HandlerThread("MarkerCamera").apply { start() }
    private val handler = Handler(worker.looper)
    private var tracker: MarkerTracker? = null
    private var reader: ImageReader? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var lastFrameTime = 0L
    @Volatile private var closed = false

    @SuppressLint("MissingPermission")
    fun start() {
        handler.post {
            try {
                val id = manager.cameraIdList.first { id ->
                    manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                        CameraCharacteristics.LENS_FACING_BACK
                }
                val camera = manager.getCameraCharacteristics(id)
                val sizes = camera.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
                val target = if (facade != null) Size(1280, 720) else Size(640, 480)
                val size = sizes.minBy { abs(it.width - target.width) + abs(it.height - target.height) }
                val rotation = ((camera.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) - displayRotation + 360) % 360
                val tracker = MarkerTracker(context, anchor, facade, camera, size, rotation, surfaceRequest != null)
                    .also { this.tracker = it }
                reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).apply {
                    setOnImageAvailableListener({ source ->
                        source.acquireLatestImage()?.use { image ->
                            if (!closed && image.timestamp - lastFrameTime >= 66_000_000L) {
                                lastFrameTime = image.timestamp
                                try {
                                    val frame = tracker.read(image, surfaceRequest?.get())
                                    main.post { if (!closed) onFrame(frame) }
                                } catch (error: Exception) {
                                    fail(error)
                                }
                            }
                        }
                    }, handler)
                }
                val output = checkNotNull(reader).surface
                manager.openCamera(id, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (closed) { camera.close(); return }
                        device = camera
                        configure(camera, output)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        fail()
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        fail(IllegalStateException("Camera2 error $error"))
                    }
                }, main)
            } catch (error: Exception) {
                if (!closed) fail(error)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun configure(camera: CameraDevice, output: Surface) {
        try {
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(output)
            }.build()
            camera.createCaptureSession(listOf(output), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(active: CameraCaptureSession) {
                    if (closed) { active.close(); return }
                    session = active
                    try {
                        active.setRepeatingRequest(request, null, handler)
                    } catch (error: Exception) {
                        fail(error)
                    }
                }

                override fun onConfigureFailed(active: CameraCaptureSession) {
                    active.close()
                    fail()
                }
            }, main)
        } catch (error: Exception) {
            fail(error)
        }
    }

    private fun fail(error: Throwable? = null) {
        if (error != null) Log.w("MarkerAr", "Marker camera failed", error)
        main.post {
            if (!closed) {
                close()
                onError("Не удалось запустить распознавание. Проверьте доступ к задней камере.")
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        session?.close()
        device?.close()
        handler.post {
            reader?.close()
            tracker?.release()
            worker.quitSafely()
        }
    }
}

private class MarkerTracker(
    context: Context,
    private val anchor: MarkerAnchor?,
    facadeAnchor: FacadeAnchor?,
    camera: CameraCharacteristics,
    size: Size,
    private val rotation: Int,
    trackSurface: Boolean,
) {
    private val width = size.width
    private val height = size.height
    private val detector = anchor?.let { ArucoDetector(Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50)) }
    private val facade = facadeAnchor?.let { FacadeTracker(context.assets, it) }
    private val intrinsics = cameraIntrinsics(camera, width, height)
    private val half = (anchor?.sizeMeters ?: 0.0) / 2
    private val corners3d = MatOfPoint3f(
        Point3(-half, half, 0.0), Point3(half, half, 0.0),
        Point3(half, -half, 0.0), Point3(-half, -half, 0.0),
    )
    private val distortion = MatOfDouble(0.0, 0.0, 0.0, 0.0)
    private val surface = if (trackSurface) ManualSurfaceTracker(intrinsics, distortion) else null
    private val projection = markerProjection(intrinsics, width, height, rotation)
    private val bytes = ByteArray(width * height * 3 / 2)
    private val yuv = Mat(height * 3 / 2, width, CvType.CV_8UC1)
    private val color = Mat()
    private val rotated = Mat()

    fun read(image: Image, tap: SurfaceTap?): MarkerFrame {
        val lumaSize = width * height
        copyPlane(image.planes[0], width, height, 0)
        copyPlane(image.planes[1], width / 2, height / 2, lumaSize)
        copyPlane(image.planes[2], width / 2, height / 2, lumaSize * 5 / 4)
        yuv.put(0, 0, bytes)
        val gray = yuv.rowRange(0, height)
        val surfaceResult: SurfaceResult?
        val transform = try {
            surfaceResult = surface?.read(gray, tap, rotation)
            if (surface != null) surfaceResult?.pose else detect(gray)
        } finally {
            gray.release()
        }
        Imgproc.cvtColor(yuv, color, Imgproc.COLOR_YUV2RGBA_I420)
        val preview = if (rotation == 0) color else {
            val code = when (rotation) {
                90 -> Core.ROTATE_90_CLOCKWISE
                180 -> Core.ROTATE_180
                else -> Core.ROTATE_90_COUNTERCLOCKWISE
            }
            Core.rotate(color, rotated, code)
            rotated
        }
        val bitmap = Bitmap.createBitmap(preview.cols(), preview.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(preview, bitmap)
        return MarkerFrame(bitmap, projection, transform, rotation, tap, surfaceResult?.status)
    }

    private fun copyPlane(plane: Image.Plane, columns: Int, rows: Int, offset: Int) {
        val buffer = plane.buffer
        val start = buffer.position()
        var target = offset
        for (row in 0 until rows) {
            val rowStart = start + row * plane.rowStride
            if (plane.pixelStride == 1) {
                buffer.position(rowStart)
                buffer.get(bytes, target, columns)
                target += columns
            } else {
                for (column in 0 until columns) bytes[target++] = buffer.get(rowStart + column * plane.pixelStride)
            }
        }
    }

    private fun detect(gray: Mat): FloatArray? {
        facade?.let { return it.detect(gray, intrinsics, distortion) }
        val marker = anchor ?: return null
        val corners = mutableListOf<Mat>()
        val ids = Mat()
        val imagePoints = MatOfPoint2f()
        val rotationVector = Mat()
        val translation = Mat()
        try {
            checkNotNull(detector).detectMarkers(gray, corners, ids)
            val index = corners.indices.firstOrNull { ids.get(it, 0)[0].toInt() == marker.id } ?: return null
            val observed = corners[index]
            imagePoints.fromArray(*Array(4) { i ->
                val xy = observed.get(0, i)
                Point(xy[0], xy[1])
            })
            if (Imgproc.contourArea(imagePoints) < 400.0) return null
            if (!Calib3d.solvePnP(corners3d, imagePoints, intrinsics, distortion, rotationVector, translation,
                    false, Calib3d.SOLVEPNP_IPPE_SQUARE)) return null
            return cameraPoseTransform(rotationVector, translation)
        } finally {
            corners.forEach(Mat::release)
            listOf(ids, imagePoints, rotationVector, translation).forEach(Mat::release)
        }
    }

    fun release() {
        surface?.close()
        facade?.close()
        listOf(intrinsics, corners3d, distortion, yuv, color, rotated).forEach(Mat::release)
    }
}

private fun cameraIntrinsics(camera: CameraCharacteristics, width: Int, height: Int): Mat {
    val active = camera.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        ?: android.graphics.Rect(0, 0, width, height)
    val pixelArray = camera.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
    val physical = camera.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
    val focal = camera.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
    val scale = max(width.toDouble() / active.width(), height.toDouble() / active.height())
    val nominal = max(width, height) * 0.85
    val physicalFx = if (pixelArray != null && physical != null && focal != null)
        focal * pixelArray.width / physical.width * scale else nominal
    val physicalFy = if (pixelArray != null && physical != null && focal != null)
        focal * pixelArray.height / physical.height * scale else nominal
    val validFocal = width * .25..width * 4.0
    val calibration = camera.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)?.takeIf {
        it.size >= 4 && it[0] * scale in validFocal && it[1] * scale in validFocal
    }
    val fx = calibration?.let { it[0] * scale } ?: physicalFx.takeIf { it in validFocal } ?: nominal
    val fy = calibration?.let { it[1] * scale } ?: physicalFy.takeIf { it in validFocal } ?: nominal
    val preCorrection = camera.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE) ?: active
    val cx = calibration?.get(2)?.let {
        (it + preCorrection.left - active.left) * scale - (active.width() * scale - width) / 2
    }?.takeIf { it in width * .2..width * .8 } ?: width / 2.0
    val cy = calibration?.get(3)?.let {
        (it + preCorrection.top - active.top) * scale - (active.height() * scale - height) / 2
    }?.takeIf { it in height * .2..height * .8 } ?: height / 2.0
    return Mat.eye(3, 3, CvType.CV_64F).apply {
        put(0, 0, fx, 0.0, cx, 0.0, fy, cy, 0.0, 0.0, 1.0)
    }
}

internal const val MARKER_NEAR = 0.05
internal const val MARKER_FAR = 500.0

private fun markerProjection(k: Mat, width: Int, height: Int, rotation: Int): DoubleArray {
    val result = DoubleArray(16)
    result[0] = 2 * k.get(0, 0)[0] / width
    result[5] = 2 * k.get(1, 1)[0] / height
    result[8] = 1 - 2 * k.get(0, 2)[0] / width
    result[9] = 2 * k.get(1, 2)[0] / height - 1
    result[10] = -(MARKER_FAR + MARKER_NEAR) / (MARKER_FAR - MARKER_NEAR)
    result[11] = -1.0
    result[14] = -2 * MARKER_FAR * MARKER_NEAR / (MARKER_FAR - MARKER_NEAR)
    val angle = Math.toRadians(rotation.toDouble())
    for (column in 0..3) {
        val i = column * 4
        val x = result[i]
        val y = result[i + 1]
        result[i] = cos(angle) * x + sin(angle) * y
        result[i + 1] = -sin(angle) * x + cos(angle) * y
    }
    return result
}
