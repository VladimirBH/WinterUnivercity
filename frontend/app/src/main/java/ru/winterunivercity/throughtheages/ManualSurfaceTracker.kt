package ru.winterunivercity.throughtheages

import android.graphics.Bitmap
import android.opengl.Matrix
import androidx.compose.ui.geometry.Offset
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.features2d.BFMatcher
import org.opencv.features2d.ORB
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

internal data class SurfaceTap(val point: Offset, val initialPose: FloatArray, val bitmap: Bitmap)

internal enum class SurfaceTracking { WAITING, NEEDS_TEXTURE, TRACKED, RECOVERING, LOST }

internal data class SurfaceResult(val status: SurfaceTracking, val pose: FloatArray? = null)

/** Tracks floor and surrounding features in the same coordinate system as the original tap. */
internal class ManualSurfaceTracker(private val intrinsics: Mat, private val distortion: MatOfDouble) : AutoCloseable {
    private data class Landmark(val pixel: Point, val world: Point3, val onFloor: Boolean = true)
    private data class Match(val landmark: Landmark, val pixel: Point)
    private data class Estimate(val pose: FloatArray, val matches: List<Match>)
    private data class Reference(val landmarks: List<Landmark>, val descriptors: Mat, val camera: FloatArray)
    private data class SceneFrame(val pixels: List<Point>, val descriptors: Mat, val pose: FloatArray)

    private val orb = ORB.create(1600, 1.2f, 8, 16, 0, 2, ORB.HARRIS_SCORE, 23, 12)
    private val matcher = BFMatcher.create(Core.NORM_HAMMING, false)
    private val previousGray = Mat()
    private val recent = ArrayDeque<Reference>()
    private var original: Reference? = null
    private var sceneFrame: SceneFrame? = null
    private var previous = emptyList<Landmark>()
    private var previousPose: FloatArray? = null
    private var request: SurfaceTap? = null
    private var framesSinceReference = 0
    private var missedFrames = 0
    private val fx = intrinsics.get(0, 0)[0]
    private val fy = intrinsics.get(1, 1)[0]
    private val cx = intrinsics.get(0, 2)[0]
    private val cy = intrinsics.get(1, 2)[0]

    fun read(gray: Mat, tap: SurfaceTap?, rotation: Int): SurfaceResult {
        if (request !== tap) {
            clear()
            request = tap
            if (tap != null) original = captureTap(tap, rotation)
        }
        if (tap == null) return SurfaceResult(SurfaceTracking.WAITING)
        val firstReference = original ?: return SurfaceResult(SurfaceTracking.NEEDS_TEXTURE)
        framesSinceReference++
        val continuous = if (missedFrames == 0) estimate(follow(gray))?.takeIf { estimate ->
            previousPose?.let { cameraDistance(cameraOrigin(it), cameraOrigin(estimate.pose)) < .85 } == true
        } else null
        val lastReference = recent.lastOrNull() ?: firstReference
        val needsReference = continuous != null && framesSinceReference >= 4 &&
            (continuous.matches.size < 65 ||
                cameraDistance(lastReference.camera, cameraOrigin(continuous.pose)) > .18)
        val located = if (continuous != null && !needsReference) continuous else analyze(gray) { pixels, descriptors ->
            val known = continuous ?: recent.asReversed().asSequence().plus(sequenceOf(firstReference))
                .firstNotNullOfOrNull { estimate(match(it, pixels, descriptors)) }
            if (known != null && (needsReference || sceneFrame == null || missedFrames > 0)) {
                framesSinceReference = 0
                extend(gray, pixels, descriptors, known)
            } else known
        }
        if (located != null) {
            gray.copyTo(previousGray)
            previous = located.matches.map { it.landmark.copy(pixel = it.pixel) }
            previousPose = located.pose
            missedFrames = 0
            return SurfaceResult(SurfaceTracking.TRACKED, located.pose)
        }
        missedFrames++
        if (missedFrames <= 3 && previousPose != null) {
            return SurfaceResult(SurfaceTracking.RECOVERING, previousPose)
        }
        return SurfaceResult(SurfaceTracking.LOST)
    }

    private fun captureTap(tap: SurfaceTap, rotation: Int): Reference? {
        val rgba = Mat()
        val gray = Mat()
        val raw = Mat()
        return try {
            Utils.bitmapToMat(tap.bitmap, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            val (frame, center) = when (rotation) {
                90 -> raw.also { Core.rotate(gray, it, Core.ROTATE_90_COUNTERCLOCKWISE) } to
                    Offset(tap.point.y, 1f - tap.point.x)
                180 -> raw.also { Core.rotate(gray, it, Core.ROTATE_180) } to
                    Offset(1f - tap.point.x, 1f - tap.point.y)
                270 -> raw.also { Core.rotate(gray, it, Core.ROTATE_90_CLOCKWISE) } to
                    Offset(1f - tap.point.y, tap.point.x)
                else -> gray to tap.point
            }
            val radius = min(frame.cols(), frame.rows()) * .44
            val origin = Point(center.x.toDouble() * frame.cols(), center.y.toDouble() * frame.rows())
            analyze(frame) { pixels, descriptors ->
                val inverse = inverse(tap.initialPose)
                val landmarks = pixels.mapIndexedNotNull { index, pixel ->
                    if (pixelDistance(origin, pixel) > radius) return@mapIndexedNotNull null
                    floorPoint(inverse, pixel)?.let { Landmark(pixel, it) to index }
                }
                reference(landmarks, descriptors, cameraOrigin(tap.initialPose))
            }
        } finally {
            listOf(rgba, gray, raw).forEach(Mat::release)
        }
    }

    private fun extend(gray: Mat, pixels: List<Point>, descriptors: Mat, estimate: Estimate): Estimate {
        if (estimate.matches.size < 16 || descriptors.empty()) return estimate
        val inverse = inverse(estimate.pose)
        val radius = min(gray.cols(), gray.rows()) * .22
        val mapped = mapSurroundings(pixels, descriptors, estimate.pose)
        val landmarks = pixels.mapIndexedNotNull { index, pixel ->
            var closest = estimate.matches.first()
            var distance = Double.POSITIVE_INFINITY
            var neighbors = 0
            for (match in estimate.matches) {
                val gap = pixelDistance(match.pixel, pixel)
                if (match.landmark.onFloor && gap < radius) neighbors++
                if (gap < distance) {
                    closest = match
                    distance = gap
                }
            }
            val landmark = when {
                distance < 3 -> closest.landmark.copy(pixel = pixel)
                index in mapped -> Landmark(pixel, mapped.getValue(index), onFloor = false)
                neighbors >= 3 -> floorPoint(inverse, pixel)?.let { Landmark(pixel, it) }
                else -> null
            }
            landmark?.let { it to index }
        }
        val candidate = reference(landmarks, descriptors, cameraOrigin(estimate.pose)) ?: return estimate
        val last = recent.lastOrNull() ?: original
        if (last == null || cameraDistance(last.camera, candidate.camera) > .17) {
            recent.addLast(candidate)
            if (recent.size > 8) recent.removeFirst().descriptors.release()
        } else {
            candidate.descriptors.release()
        }
        val withNewPoints = estimate.matches.toMutableList()
        for ((landmark, _) in landmarks.sortedBy { it.first.onFloor }) {
            if (withNewPoints.size >= 160) break
            if (withNewPoints.none { pixelDistance(it.pixel, landmark.pixel) < 12 }) {
                withNewPoints.add(Match(landmark, landmark.pixel))
            }
        }
        return estimate.copy(matches = withNewPoints)
    }

    private fun mapSurroundings(pixels: List<Point>, descriptors: Mat, pose: FloatArray): Map<Int, Point3> {
        val seed = sceneFrame
        if (seed == null) {
            sceneFrame = SceneFrame(pixels, descriptors.clone(), pose)
            return emptyMap()
        }
        val first = cameraOrigin(seed.pose)
        val second = cameraOrigin(pose)
        val baseline = cameraDistance(first, second)
        if (baseline < .22) return emptyMap()
        sceneFrame = SceneFrame(pixels, descriptors.clone(), pose)
        try {
            if (baseline > 1.2) return emptyMap()
            val firstInverse = inverse(seed.pose)
            val secondInverse = inverse(pose)
            return correspondences(seed.descriptors, descriptors).mapNotNull { match ->
                val a = seed.pixels[match.queryIdx]
                val b = pixels[match.trainIdx]
                val point = triangulate(firstInverse, a, secondInverse, b) ?: return@mapNotNull null
                if (abs(point.y) < .20 || point.y !in -.6..8.0 ||
                    !projects(seed.pose, point, a, 2.0) || !projects(pose, point, b, 2.0)) null
                else match.trainIdx to point
            }.toMap()
        } finally {
            seed.descriptors.release()
        }
    }

    private fun triangulate(first: FloatArray, a: Point, second: FloatArray, b: Point): Point3? {
        val u = worldRay(first, a)
        val v = worldRay(second, b)
        val w = DoubleArray(3) { (first[12 + it] - second[12 + it]).toDouble() }
        val uv = dot(u, v)
        val denominator = 1 - uv * uv
        if (denominator < .0025) return null // At least about three degrees of parallax.
        val uw = dot(u, w)
        val vw = dot(v, w)
        val depthA = (uv * vw - uw) / denominator
        val depthB = (vw - uv * uw) / denominator
        if (depthA !in .25..12.0 || depthB !in .25..12.0) return null
        val coordinates = DoubleArray(3) {
            (first[12 + it] + depthA * u[it] + second[12 + it] + depthB * v[it]) / 2
        }
        return Point3(coordinates[0], coordinates[1], coordinates[2])
    }

    private fun worldRay(inverse: FloatArray, pixel: Point): DoubleArray {
        val ray = DoubleArray(3) { row ->
            inverse[row] * (pixel.x - cx) / fx - inverse[row + 4] * (pixel.y - cy) / fy - inverse[row + 8]
        }
        val length = sqrt(dot(ray, ray))
        return DoubleArray(3) { ray[it] / length }
    }

    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    private fun reference(landmarks: List<Pair<Landmark, Int>>, frame: Mat, camera: FloatArray): Reference? {
        val picked = landmarks.filter { !it.first.onFloor }.take(100) +
            landmarks.filter { it.first.onFloor }.take(180)
        if (picked.size < 18) return null
        val descriptors = Mat(picked.size, frame.cols(), frame.type())
        val row = ByteArray(frame.cols())
        picked.forEachIndexed { index, (_, source) ->
            frame.get(source, 0, row)
            descriptors.put(index, 0, row)
        }
        return Reference(picked.map { it.first }, descriptors, camera)
    }

    private inline fun <T> analyze(gray: Mat, action: (List<Point>, Mat) -> T): T {
        val points = MatOfKeyPoint()
        val descriptors = Mat()
        val mask = Mat()
        return try {
            orb.detectAndCompute(gray, mask, points, descriptors)
            action(points.toArray().map { it.pt }, descriptors)
        } finally {
            listOf(points, descriptors, mask).forEach(Mat::release)
        }
    }

    private fun follow(gray: Mat): List<Match> {
        if (previous.size < 12) return emptyList()
        val from = MatOfPoint2f(*previous.map { it.pixel }.toTypedArray())
        val to = MatOfPoint2f()
        val back = MatOfPoint2f()
        val forwardStatus = MatOfByte()
        val backwardStatus = MatOfByte()
        val error = MatOfFloat()
        try {
            Video.calcOpticalFlowPyrLK(previousGray, gray, from, to, forwardStatus, error)
            Video.calcOpticalFlowPyrLK(gray, previousGray, to, back, backwardStatus, error)
            val forwardOk = forwardStatus.toArray()
            val backwardOk = backwardStatus.toArray()
            val current = to.toArray()
            val returned = back.toArray()
            return previous.mapIndexedNotNull { index, landmark ->
                val pixel = current[index]
                if (forwardOk[index] == 0.toByte() || backwardOk[index] == 0.toByte() ||
                    pixelDistance(returned[index], landmark.pixel) > 1.5 ||
                    pixel.x !in 3.0..(gray.cols() - 3.0) || pixel.y !in 3.0..(gray.rows() - 3.0)) null
                else Match(landmark, pixel)
            }
        } finally {
            listOf(from, to, back, forwardStatus, backwardStatus, error).forEach(Mat::release)
        }
    }

    private fun match(reference: Reference, pixels: List<Point>, descriptors: Mat) =
        correspondences(reference.descriptors, descriptors).map {
            Match(reference.landmarks[it.queryIdx], pixels[it.trainIdx])
        }

    private fun correspondences(reference: Mat, descriptors: Mat): List<DMatch> {
        if (descriptors.rows() < 2) return emptyList()
        val matches = mutableListOf<MatOfDMatch>()
        return try {
            matcher.knnMatch(reference, descriptors, matches, 2)
            matches.mapNotNull { row ->
                val pair = row.toArray()
                pair.firstOrNull()?.takeIf { pair.size == 2 && it.distance < .75f * pair[1].distance }
            }.sortedBy { it.distance }.distinctBy { it.trainIdx }
        } finally {
            matches.forEach(Mat::release)
        }
    }

    private fun estimate(matches: List<Match>): Estimate? {
        val floor = matches.filter { it.landmark.onFloor }
        val planar = estimateFloor(floor)
        val spatial = matches.size - floor.size
        if (planar != null) {
            val verified = verify(planar.pose, matches)
            if (verified.size >= 24 || spatial < 12) return planar.copy(matches = verified)
        }
        return if (spatial >= 12) estimateScene(matches) ?: planar else planar
    }

    private fun estimateScene(matches: List<Match>): Estimate? {
        val points = MatOfPoint3f(*matches.map { it.landmark.world }.toTypedArray())
        val pixels = MatOfPoint2f(*matches.map { it.pixel }.toTypedArray())
        val rotation = Mat()
        val translation = Mat()
        val inliers = Mat()
        try {
            if (!Calib3d.solvePnPRansac(points, pixels, intrinsics, distortion, rotation, translation,
                    false, 80, 3f, .99, inliers, Calib3d.SOLVEPNP_EPNP)) return null
            val pose = cameraPoseTransform(rotation, translation, requirePositiveDepth = false) ?: return null
            if (cameraOrigin(pose)[1] !in .2f..4f) return null
            val verified = verify(pose, matches)
            return if (verified.size >= 15 && verified.count { !it.landmark.onFloor } >= 10)
                Estimate(pose, verified) else null
        } finally {
            listOf(points, pixels, rotation, translation, inliers).forEach(Mat::release)
        }
    }

    private fun verify(pose: FloatArray, matches: List<Match>) =
        matches.filter { projects(pose, it.landmark.world, it.pixel, 4.0) }

    private fun projects(pose: FloatArray, point: Point3, pixel: Point, tolerance: Double): Boolean {
        val depth = -(pose[2] * point.x + pose[6] * point.y + pose[10] * point.z + pose[14])
        if (depth < .05) return false
        val x = pose[0] * point.x + pose[4] * point.y + pose[8] * point.z + pose[12]
        val y = pose[1] * point.x + pose[5] * point.y + pose[9] * point.z + pose[13]
        return hypot(fx * x / depth + cx - pixel.x, cy - fy * y / depth - pixel.y) <= tolerance
    }

    private fun estimateFloor(matches: List<Match>): Estimate? {
        if (matches.size < 12) return null
        val source = MatOfPoint2f(*matches.map { Point(it.landmark.world.x, it.landmark.world.z) }.toTypedArray())
        val imagePoints = MatOfPoint2f(*matches.map { it.pixel }.toTypedArray())
        val floor = MatOfPoint3f()
        val inliers = Mat()
        val rotation = Mat()
        val translation = Mat()
        try {
            val homography = Calib3d.findHomography(source, imagePoints, Calib3d.RANSAC, 3.0, inliers)
            val valid = !homography.empty()
            homography.release()
            if (!valid) return null
            val chosen = matches.filterIndexed { index, _ -> inliers.get(index, 0)[0] != 0.0 }
            if (chosen.size < 10 || chosen.size * 2 < matches.size) return null
            val selectedFloor = chosen.map { it.landmark.world }
            if (selectedFloor.maxOf { it.x } - selectedFloor.minOf { it.x } < .15 ||
                selectedFloor.maxOf { it.z } - selectedFloor.minOf { it.z } < .15) return null
            val selectedPixels = chosen.map { it.pixel }
            floor.fromArray(*selectedFloor.toTypedArray())
            imagePoints.fromArray(*selectedPixels.toTypedArray())
            if (!Calib3d.solvePnP(floor, imagePoints, intrinsics, distortion, rotation, translation,
                    false, Calib3d.SOLVEPNP_IPPE)) return null
            val pose = cameraPoseTransform(rotation, translation, requirePositiveDepth = false) ?: return null
            if (cameraOrigin(pose)[1] !in .2f..4f) return null
            val verified = verify(pose, chosen)
            return if (verified.size >= 10 && verified.size * 2 >= chosen.size) Estimate(pose, verified) else null
        } finally {
            listOf(source, imagePoints, floor, inliers, rotation, translation).forEach(Mat::release)
        }
    }

    private fun floorPoint(cameraToFloor: FloatArray, pixel: Point): Point3? {
        val ray = floatArrayOf(((pixel.x - cx) / fx).toFloat(), (-(pixel.y - cy) / fy).toFloat(), -1f, 0f)
        val direction = FloatArray(4)
        Matrix.multiplyMV(direction, 0, cameraToFloor, 0, ray, 0)
        if (direction[1] > -.04f) return null
        val depth = -cameraToFloor[13] / direction[1]
        if (depth !in .25f..10f) return null
        return Point3(
            (cameraToFloor[12] + direction[0] * depth).toDouble(), 0.0,
            (cameraToFloor[14] + direction[2] * depth).toDouble(),
        )
    }

    private fun inverse(pose: FloatArray) = FloatArray(16).also { Matrix.invertM(it, 0, pose, 0) }

    private fun cameraOrigin(pose: FloatArray) = FloatArray(3) { column ->
        val i = column * 4
        -(pose[i] * pose[12] + pose[i + 1] * pose[13] + pose[i + 2] * pose[14])
    }

    private fun cameraDistance(a: FloatArray, b: FloatArray) =
        hypot((a[0] - b[0]).toDouble(), (a[2] - b[2]).toDouble())

    private fun pixelDistance(a: Point, b: Point) = hypot(a.x - b.x, a.y - b.y)

    private fun clear() {
        original?.descriptors?.release()
        original = null
        sceneFrame?.descriptors?.release()
        sceneFrame = null
        recent.forEach { it.descriptors.release() }
        recent.clear()
        previousGray.release()
        previous = emptyList()
        previousPose = null
        framesSinceReference = 0
        missedFrames = 0
    }

    override fun close() {
        clear()
        matcher.clear()
        orb.clear()
    }
}
