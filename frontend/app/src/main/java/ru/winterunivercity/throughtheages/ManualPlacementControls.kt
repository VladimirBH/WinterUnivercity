package ru.winterunivercity.throughtheages

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.Matrix
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlin.math.hypot
import androidx.compose.runtime.Composable

@Stable
internal class ManualPlacementControls {
    var surfaceTap by mutableStateOf<SurfaceTap?>(null)
    var hint by mutableStateOf<String?>(null)
    var resetCount by mutableIntStateOf(0)
        private set
    var scale by mutableFloatStateOf(0.08f)
    var yaw by mutableFloatStateOf(0f)
    var cameraHeight by mutableFloatStateOf(1.6f)

    fun reset() {
        surfaceTap = null
        hint = null
        resetCount++
    }
}

internal class ManualCameraOrientation(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val sensor = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val deviceToWorld = FloatArray(16)
    private val orientation = FloatArray(16)
    private var ready = false

    fun start() {
        sensor?.let { manager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        manager.unregisterListener(this)
        ready = false
    }

    fun cameraToWorld(sensorOrientation: Int): FloatArray? =
        if (ready) orientation.copyOf().apply {
            Matrix.rotateM(this, 0, -sensorOrientation.toFloat(), 0f, 0f, 1f)
        } else null

    override fun onSensorChanged(event: SensorEvent) {
        // Android's sensor helper emits a row-major rotation matrix.
        SensorManager.getRotationMatrixFromVector(deviceToWorld, event.values)
        Matrix.transposeM(orientation, 0, deviceToWorld, 0)
        ready = true
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

@Composable
internal fun ManualPlacementSliders(controls: ManualPlacementControls, cameraOverlay: Boolean) {
    Text("Размер · ${(controls.scale * 100).roundToInt()}% от 1:1", color = OnNight, fontSize = 13.sp)
    Slider(controls.scale, { controls.scale = it }, valueRange = 0.02f..1f)
    Text("Поворот · ${controls.yaw.roundToInt()}°", color = OnNight, fontSize = 13.sp)
    Slider(controls.yaw, { controls.yaw = it }, valueRange = -180f..180f)
    if (cameraOverlay && controls.surfaceTap == null) {
        val heightCm = (controls.cameraHeight * 100).roundToInt()
        Text("Высота камеры над полом · $heightCm см", color = OnNight, fontSize = 13.sp)
        Slider(controls.cameraHeight, { controls.cameraHeight = it }, valueRange = 0.6f..2.2f)
    }
}

/** Tap ray and model orientation in the gravity-aligned sensor coordinate system. */
internal class ManualFloorTap private constructor(
    private val ray: FloatArray,
    private val outwardX: Float,
    private val outwardY: Float,
) {
    fun pose(cameraHeight: Float, cameraToWorld: FloatArray): FloatArray {
        val distance = -cameraHeight / ray[2]
        val modelToWorld = floatArrayOf(
            -outwardY, outwardX, 0f, 0f,
            0f, 0f, 1f, 0f,
            outwardX, outwardY, 0f, 0f,
            ray[0] * distance, ray[1] * distance, -cameraHeight, 1f,
        )
        val worldToCamera = FloatArray(16)
        Matrix.transposeM(worldToCamera, 0, cameraToWorld, 0)
        return FloatArray(16).also { Matrix.multiplyMM(it, 0, worldToCamera, 0, modelToWorld, 0) }
    }

    companion object {
        fun fromImage(frame: MarkerFrame, point: Offset, cameraToWorld: FloatArray): ManualFloorTap? {
            val cameraRay = frame.cameraRay(point) ?: return null
            if (!hasUprightProjection(frame, cameraRay, cameraToWorld)) return null
            val worldRay = FloatArray(4)
            Matrix.multiplyMV(worldRay, 0, cameraToWorld, 0, cameraRay, 0)
            val horizontal = hypot(worldRay[0], worldRay[1])
            if (worldRay[2] >= -horizontal * 0.12f) return null
            val outwardX = if (horizontal > 0.0001f) -worldRay[0] / horizontal else 1f
            val outwardY = if (horizontal > 0.0001f) -worldRay[1] / horizontal else 0f
            return ManualFloorTap(worldRay, outwardX, outwardY)
        }
    }
}

internal fun MarkerFrame.estimateFloorPose(point: Offset, cameraHeight: Float, cameraToWorld: FloatArray?): FloatArray? {
    cameraToWorld?.let { orientation ->
        ManualFloorTap.fromImage(this, point, orientation)?.pose(cameraHeight, orientation)?.let { return it }
    }
    // When the sensor pose cannot intersect the selected point, initialize a local plane
    // using the camera height and an estimated downward pitch.
    val ray = cameraRay(point) ?: return null
    val pose = FloatArray(16)
    for (pitch in floatArrayOf(25f, 40f, 55f, 70f, 85f)) {
        Matrix.setRotateM(pose, 0, rotation.toFloat(), 0f, 0f, 1f)
        Matrix.rotateM(pose, 0, pitch, 1f, 0f, 0f)
        val down = -(pose[4] * ray[0] + pose[5] * ray[1] + pose[6] * ray[2])
        if (down < -ray[2] * .18f) continue
        val distance = cameraHeight / down
        for (index in 0..2) pose[12 + index] = ray[index] * distance
        return pose
    }
    return null
}

private fun MarkerFrame.cameraRay(point: Offset): FloatArray? {
    val inverseProjection = FloatArray(16)
    val projection = FloatArray(16) { this.projection[it].toFloat() }
    if (!Matrix.invertM(inverseProjection, 0, projection, 0)) return null
    val clip = floatArrayOf(2f * point.x - 1f, 1f - 2f * point.y, -1f, 1f)
    val ray = FloatArray(4)
    Matrix.multiplyMV(ray, 0, inverseProjection, 0, clip, 0)
    ray[3] = 0f
    return ray.takeIf { it[2] < 0f && it.all(Float::isFinite) }
}

private fun hasUprightProjection(frame: MarkerFrame, ray: FloatArray, cameraToWorld: FloatArray): Boolean {
    val matrix = FloatArray(16) { frame.projection[it].toFloat() }
    val origin = FloatArray(4)
    val up = FloatArray(4)
    Matrix.multiplyMV(origin, 0, matrix, 0, ray, 0)
    // The third row is the world-up direction expressed in camera coordinates.
    Matrix.multiplyMV(up, 0, matrix, 0, floatArrayOf(cameraToWorld[2], cameraToWorld[6], cameraToWorld[10], 0f), 0)
    val vertical = (up[1] * origin[3] - origin[1] * up[3]) * frame.bitmap.height
    val horizontal = (up[0] * origin[3] - origin[0] * up[3]) * frame.bitmap.width
    return vertical > 0f && kotlin.math.abs(horizontal) <= vertical * 0.45f
}
