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
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.Objdetect
import kotlin.math.*

internal data class MarkerFrame(val bitmap: Bitmap, val projection: DoubleArray, val transform: FloatArray?)

internal class MarkerCamera(
    context: Context,
    private val anchor: MarkerAnchor,
    private val displayRotation: Int,
    private val onFrame: (MarkerFrame) -> Unit,
    private val onError: (String) -> Unit,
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
                val size = sizes.minBy { abs(it.width - 640) + abs(it.height - 480) }
                val rotation = ((camera.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) - displayRotation + 360) % 360
                val tracker = MarkerTracker(anchor, camera, size, rotation).also { this.tracker = it }
                reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).apply {
                    setOnImageAvailableListener({ source ->
                        source.acquireLatestImage()?.use { image ->
                            if (!closed && image.timestamp - lastFrameTime >= 66_000_000L) {
                                lastFrameTime = image.timestamp
                                try {
                                    val frame = tracker.read(image)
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
    private val anchor: MarkerAnchor,
    camera: CameraCharacteristics,
    size: Size,
    private val rotation: Int,
) {
    private val width = size.width
    private val height = size.height
    private val detector = ArucoDetector(Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50))
    private val intrinsics = cameraIntrinsics(camera, width, height)
    private val half = anchor.sizeMeters / 2
    private val corners3d = MatOfPoint3f(
        Point3(-half, half, 0.0), Point3(half, half, 0.0),
        Point3(half, -half, 0.0), Point3(-half, -half, 0.0),
    )
    private val distortion = MatOfDouble(0.0, 0.0, 0.0, 0.0)
    private val projection = markerProjection(intrinsics, width, height, rotation)
    private val bytes = ByteArray(width * height * 3 / 2)
    private val yuv = Mat(height * 3 / 2, width, CvType.CV_8UC1)
    private val color = Mat()
    private val rotated = Mat()

    fun read(image: Image): MarkerFrame {
        val lumaSize = width * height
        copyPlane(image.planes[0], width, height, 0)
        copyPlane(image.planes[1], width / 2, height / 2, lumaSize)
        copyPlane(image.planes[2], width / 2, height / 2, lumaSize * 5 / 4)
        yuv.put(0, 0, bytes)
        val gray = yuv.rowRange(0, height)
        val transform = try { detect(gray) } finally { gray.release() }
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
        return MarkerFrame(bitmap, projection, transform)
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
        val corners = mutableListOf<Mat>()
        val ids = Mat()
        val imagePoints = MatOfPoint2f()
        val rotationVector = Mat()
        val translation = Mat()
        val rotationMatrix = Mat()
        try {
            detector.detectMarkers(gray, corners, ids)
            val index = corners.indices.firstOrNull { ids.get(it, 0)[0].toInt() == anchor.id } ?: return null
            val observed = corners[index]
            imagePoints.fromArray(*Array(4) { i ->
                val xy = observed.get(0, i)
                Point(xy[0], xy[1])
            })
            if (Imgproc.contourArea(imagePoints) < 400.0) return null
            if (!Calib3d.solvePnP(corners3d, imagePoints, intrinsics, distortion, rotationVector, translation,
                    false, Calib3d.SOLVEPNP_IPPE_SQUARE)) return null
            if (translation.get(2, 0)[0] <= 0) return null
            Calib3d.Rodrigues(rotationVector, rotationMatrix)
            // OpenCV looks along +Z with Y down. The render camera looks along -Z with Y up.
            val transform = FloatArray(16)
            for (row in 0..2) {
                val sign = if (row == 0) 1 else -1
                for (column in 0..2) transform[column * 4 + row] =
                    (sign * rotationMatrix.get(row, column)[0]).toFloat()
                transform[12 + row] = (sign * translation.get(row, 0)[0]).toFloat()
            }
            transform[15] = 1f
            return transform
        } finally {
            corners.forEach(Mat::release)
            listOf(ids, imagePoints, rotationVector, translation, rotationMatrix).forEach(Mat::release)
        }
    }

    fun release() {
        listOf(intrinsics, corners3d, distortion, yuv, color, rotated).forEach(Mat::release)
    }
}

private fun cameraIntrinsics(camera: CameraCharacteristics, width: Int, height: Int): Mat {
    val active = requireNotNull(camera.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE))
    val calibration = camera.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)
    val pixelArray = requireNotNull(camera.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE))
    val physical = requireNotNull(camera.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE))
    val focal = requireNotNull(camera.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)).first()
    val scale = max(width.toDouble() / active.width(), height.toDouble() / active.height())
    val cropX = (active.width() * scale - width) / 2
    val cropY = (active.height() * scale - height) / 2
    val fx = (calibration?.get(0)?.toDouble() ?: (focal * pixelArray.width / physical.width).toDouble()) * scale
    val fy = (calibration?.get(1)?.toDouble() ?: (focal * pixelArray.height / physical.height).toDouble()) * scale
    val preCorrection = camera.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE) ?: active
    val cx = calibration?.get(2)?.let { (it + preCorrection.left - active.left) * scale - cropX } ?: width / 2.0
    val cy = calibration?.get(3)?.let { (it + preCorrection.top - active.top) * scale - cropY } ?: height / 2.0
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
