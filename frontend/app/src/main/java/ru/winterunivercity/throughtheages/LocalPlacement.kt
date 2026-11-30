package ru.winterunivercity.throughtheages

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import com.google.ar.core.Pose
import kotlin.math.*

/** Relates the rear camera optical axis to true north and to the current AR session. */
internal class LocalPlacement(context: Context, private val site: ArSite) : SensorEventListener, LocationListener {
    private val locations = context.getSystemService(LocationManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val rotation = FloatArray(9)
    private var magneticBearing: Double? = null
    private var headingTime = 0L
    private var fix: Location? = null
    var status = "Ожидаем спутниковый сигнал…"
        private set

    @SuppressLint("MissingPermission")
    fun start() {
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (!sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)) {
            status = "На устройстве недоступен компас для локальной привязки."
            return
        }
        try {
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, this, Looper.getMainLooper())
            if (!locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) status = "Включите спутниковую геолокацию."
        } catch (_: SecurityException) {
            status = "Разрешите точное местоположение."
        } catch (_: IllegalArgumentException) {
            status = "На устройстве недоступна спутниковая геолокация."
        }
    }

    fun stop() {
        locations.removeUpdates(this)
        sensors.unregisterListener(this)
        fix = null
        magneticBearing = null
    }

    override fun onLocationChanged(location: Location) { fix = location }
    override fun onProviderDisabled(provider: String) { fix = null; status = "Включите спутниковую геолокацию." }
    override fun onProviderEnabled(provider: String) { status = "Ожидаем спутниковый сигнал…" }
    @Deprecated("Legacy location callback")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rotation, event.values)
        val east = -rotation[2].toDouble()
        val north = -rotation[5].toDouble()
        magneticBearing = if (hypot(east, north) > .4 && event.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM)
            atan2(east, north) else null
        headingTime = event.timestamp
    }

    fun pose(camera: Pose): Pose? {
        val location = fix ?: return null
        val now = SystemClock.elapsedRealtimeNanos()
        if (now - location.elapsedRealtimeNanos > 10_000_000_000L || !location.hasAccuracy() || location.accuracy > 10f) {
            status = "Ожидаем спутниковые координаты с погрешностью до 10 м."
            return null
        }
        val bearing = magneticBearing
        if (bearing == null || now - headingTime > 1_000_000_000L) {
            status = "Держите камеру вертикально. Для калибровки компаса опишите телефоном восьмёрку."
            return null
        }
        val target = FloatArray(2)
        Location.distanceBetween(location.latitude, location.longitude, site.latitude, site.longitude, target)
        if (target[0] > 100) {
            status = "Подойдите к храму, чтобы увидеть реконструкцию на месте."
            return null
        }
        val declination = GeomagneticField(location.latitude.toFloat(), location.longitude.toFloat(),
            location.altitude.toFloat(), System.currentTimeMillis()).declination
        val forward = camera.zAxis
        val north = atan2(-forward[0].toDouble(), forward[2].toDouble()) - bearing - Math.toRadians(declination.toDouble())
        val direction = north + Math.toRadians(target[1].toDouble())
        val halfYaw = -(north + Math.toRadians(site.heading)) / 2
        // Ground height is approximate in local mode. Assume the visitor is standing at site level.
        return Pose(floatArrayOf(camera.tx() + target[0] * sin(direction).toFloat(),
            camera.ty() - 1.6f + site.height.toFloat(), camera.tz() - target[0] * cos(direction).toFloat()),
            floatArrayOf(0f, sin(halfYaw).toFloat(), 0f, cos(halfYaw).toFloat()))
    }
}
