package ru.winterunivercity.throughtheages

import org.json.JSONObject
import java.io.Serializable

internal data class MarkerAnchor(
    val id: Int,
    val sizeMeters: Double,
    val rightMeters: Float,
    val upMeters: Float,
    val outwardMeters: Float,
    val yawDegrees: Float,
) : Serializable {
    companion object {
        fun parse(json: JSONObject): MarkerAnchor? {
            val id = json.optInt("id", -1)
            val size = json.optDouble("sizeMeters")
            val right = json.optDouble("rightMeters").toFloat()
            val up = json.optDouble("upMeters").toFloat()
            val outward = json.optDouble("outwardMeters").toFloat()
            val yaw = json.optDouble("yawDegrees").toFloat()
            if (id !in 0..49 || size !in 0.05..2.0 || !right.isFinite() ||
                !up.isFinite() || !outward.isFinite() || !yaw.isFinite()) return null
            return MarkerAnchor(id, size, right, up, outward, yaw)
        }
    }
}
