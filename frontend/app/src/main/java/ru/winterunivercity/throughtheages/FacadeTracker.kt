package ru.winterunivercity.throughtheages

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.features2d.BFMatcher
import org.opencv.features2d.ORB
import org.opencv.imgproc.Imgproc
import kotlin.math.hypot

// Both references use a vertical plane in meters, with +Z pointing out of the wall.
internal enum class FacadeAnchor(
    val reference: String,
    val imageCorners: List<Point>,
    val leftMeters: Double,
    val rightMeters: Double,
    val topMeters: Double,
    val modelDepthOffset: Float,
    val modelYaw: Float,
    val instruction: String,
    val trackedStatus: String,
) {
    LAZARUS(
        "lazarus-wall.jpg",
        listOf(Point(1.0, 12.0), Point(1072.0, 16.0), Point(1072.0, 96.0), Point(1.0, 85.0)),
        -15.0, 15.0, 2.5, 6f, 0f,
        "Держите в кадре красную дверь и несколько окон белого здания.",
        "Фасад распознан · пробное положение, без обмера фундамента.",
    ),
    PETER_PAUL(
        "peter-paul-west.jpg",
        listOf(Point(148.0, 620.0), Point(1101.0, 593.0), Point(1160.0, 1094.0), Point(146.0, 1114.0)),
        -7.0, 6.0, 6.5,
        // The modeled west wall is at X ≈ -6.4. The rotation maps it to +Z.
        -6.4f, 90f,
        "Наведите камеру на кирпичный фасад с зелёной дверью. Держите дверь и арки в кадре.",
        "Реконструкция XIX века поверх существующего здания · пробное совмещение.",
    ),
}

internal class FacadeTracker(assets: AssetManager, private val anchor: FacadeAnchor) : AutoCloseable {
    private val features = ORB.create(2400, 1.2f, 8, 12, 0, 2, ORB.HARRIS_SCORE, 23, 12)
    private val matcher = BFMatcher.create(Core.NORM_HAMMING, false)
    private val descriptors = Mat()
    private val referencePoints: List<Point>
    private val wallPoints: List<Point3>

    init {
        val bitmap = assets.open("visual-anchors/${anchor.reference}").use { stream ->
            requireNotNull(BitmapFactory.decodeStream(stream))
        }
        val image = Mat()
        val gray = Mat()
        val mask = Mat.zeros(bitmap.height, bitmap.width, CvType.CV_8UC1)
        val wallCorners = MatOfPoint2f(*anchor.imageCorners.toTypedArray())
        val metricCorners = MatOfPoint2f(
            Point(anchor.leftMeters, anchor.topMeters), Point(anchor.rightMeters, anchor.topMeters),
            Point(anchor.rightMeters, 0.0), Point(anchor.leftMeters, 0.0),
        )
        val polygon = MatOfPoint(*wallCorners.toArray())
        val keypoints = MatOfKeyPoint()
        val pixels = MatOfPoint2f()
        val mapped = MatOfPoint2f()
        val toWall = Imgproc.getPerspectiveTransform(wallCorners, metricCorners)
        try {
            Utils.bitmapToMat(bitmap, image)
            Imgproc.cvtColor(image, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.fillConvexPoly(mask, polygon, Scalar(255.0))
            if (anchor == FacadeAnchor.LAZARUS) {
                // Exclude the foreground car and sapling.
                Imgproc.rectangle(mask, Point(758.0, 60.0), Point(852.0, 103.0), Scalar(0.0), -1)
                Imgproc.rectangle(mask, Point(172.0, 40.0), Point(214.0, 103.0), Scalar(0.0), -1)
            }
            features.detectAndCompute(gray, mask, keypoints, descriptors)
            referencePoints = keypoints.toArray().map { it.pt }
            pixels.fromArray(*referencePoints.toTypedArray())
            Core.perspectiveTransform(pixels, mapped, toWall)
            wallPoints = mapped.toArray().map { Point3(it.x, it.y, 0.0) }
        } finally {
            bitmap.recycle()
            listOf(image, gray, mask, wallCorners, metricCorners, polygon, keypoints, pixels, mapped, toWall).forEach(Mat::release)
        }
    }

    fun detect(gray: Mat, intrinsics: Mat, distortion: MatOfDouble): FloatArray? {
        val mask = Mat()
        val framePoints = MatOfKeyPoint()
        val frameDescriptors = Mat()
        val matches = mutableListOf<MatOfDMatch>()
        val imagePoints = MatOfPoint2f()
        val sourcePoints = MatOfPoint2f()
        val objectPoints = MatOfPoint3f()
        val projectedPoints = MatOfPoint2f()
        val rotation = Mat()
        val translation = Mat()
        val inliers = Mat()
        try {
            features.detectAndCompute(gray, mask, framePoints, frameDescriptors)
            if (frameDescriptors.rows() < 2 || descriptors.empty()) return null
            matcher.knnMatch(descriptors, frameDescriptors, matches, 2)
            val pairs = matches.mapNotNull { row ->
                val pair = row.toArray()
                pair.firstOrNull()?.takeIf { pair.size == 2 && it.distance < 0.72f * pair[1].distance }
            }.sortedBy { it.distance }.distinctBy { it.trainIdx }
            if (pairs.size < 12) return null
            val frame = framePoints.toArray()
            val observed = pairs.map { frame[it.trainIdx].pt }
            val ground = pairs.map { wallPoints[it.queryIdx] }
            imagePoints.fromArray(*observed.toTypedArray())
            sourcePoints.fromArray(*pairs.map { referencePoints[it.queryIdx] }.toTypedArray())
            val homography = Calib3d.findHomography(sourcePoints, imagePoints, Calib3d.RANSAC, 4.0, inliers)
            val foundPlane = !homography.empty()
            homography.release()
            if (!foundPlane) return null
            val indices = pairs.indices.filter { inliers.get(it, 0)[0] != 0.0 }
            if (indices.size < 10 || indices.size * 2 < pairs.size) return null
            val anchors = indices.map(ground::get)
            val minimumWidth = if (anchor == FacadeAnchor.PETER_PAUL) 3.0 else 4.0
            if (anchors.maxOf { it.x } - anchors.minOf { it.x } < minimumWidth ||
                anchors.maxOf { it.y } - anchors.minOf { it.y } < 0.5) return null
            val verified = indices.map(observed::get)
            imagePoints.fromArray(*verified.toTypedArray())
            objectPoints.fromArray(*anchors.toTypedArray())
            if (!Calib3d.solvePnP(objectPoints, imagePoints, intrinsics, distortion, rotation, translation,
                    false, Calib3d.SOLVEPNP_IPPE)) return null
            Calib3d.projectPoints(objectPoints, rotation, translation, intrinsics, distortion, projectedPoints)
            val errors = projectedPoints.toArray().zip(verified) { p, q -> hypot(p.x - q.x, p.y - q.y) }.sorted()
            if (errors[errors.size / 2] > 6.0) return null
            return cameraPoseTransform(rotation, translation, requireFront = true)
        } finally {
            matches.forEach(Mat::release)
            listOf(mask, framePoints, frameDescriptors, imagePoints, sourcePoints, objectPoints, projectedPoints,
                rotation, translation, inliers).forEach(Mat::release)
        }
    }

    override fun close() {
        features.clear()
        matcher.clear()
        descriptors.release()
    }
}

internal fun cameraPoseTransform(
    rotation: Mat,
    translation: Mat,
    requireFront: Boolean = false,
    requirePositiveDepth: Boolean = true,
): FloatArray? {
    if (requirePositiveDepth && translation.get(2, 0)[0] <= 0) return null
    val matrix = Mat()
    try {
        Calib3d.Rodrigues(rotation, matrix)
        if (requireFront && matrix.get(2, 2)[0] >= -0.1) return null
        // OpenCV looks along +Z with +Y down. The render camera uses -Z and +Y up.
        val transform = FloatArray(16)
        for (row in 0..2) {
            val sign = if (row == 0) 1 else -1
            for (column in 0..2) {
                transform[column * 4 + row] = (sign * matrix.get(row, column)[0]).toFloat()
            }
            transform[12 + row] = (sign * translation.get(row, 0)[0]).toFloat()
        }
        transform[15] = 1f
        return transform.takeIf { values -> values.all(Float::isFinite) }
    } finally {
        matrix.release()
    }
}
