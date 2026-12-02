package ru.winterunivercity.throughtheages

import android.location.Location
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal enum class TravelMode(val title: String, val costing: String, val icon: Int) {
    WALK("Пешком", "pedestrian", R.drawable.travel_walk),
    BIKE("Велосипед", "bicycle", R.drawable.travel_bike),
    CAR("На машине", "auto", R.drawable.travel_car),
}

internal data class MonumentRoute(val points: List<GeoPoint>, val kilometers: Double, val minutes: Int)

internal fun Location.distanceTo(marker: Marker): Float? {
    val latitude = marker.latitude ?: return null
    val longitude = marker.longitude ?: return null
    val result = FloatArray(1)
    Location.distanceBetween(this.latitude, this.longitude, latitude, longitude, result)
    return result[0]
}

internal suspend fun findRoute(origin: Location, destination: Marker, mode: TravelMode): MonumentRoute =
    withContext(Dispatchers.IO) {
        fun point(lat: Double, lon: Double) = JSONObject().put("lat", lat).put("lon", lon)
        val request = JSONObject()
            .put("locations", JSONArray().put(point(origin.latitude, origin.longitude))
                .put(point(requireNotNull(destination.latitude), requireNotNull(destination.longitude))))
            .put("costing", mode.costing)
            .put("shape_format", "polyline6")
            .put("units", "kilometers")
        val url = Uri.parse("https://valhalla1.openstreetmap.de/route").buildUpon()
            .appendQueryParameter("json", request.toString()).build()
        val connection = URL(url.toString()).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 6_000
            connection.readTimeout = 8_000
            if (connection.responseCode != 200) throw IOException("Routing HTTP ${connection.responseCode}")
            val trip = connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                JSONObject(it.readText()).getJSONObject("trip")
            }
            val summary = trip.getJSONObject("summary")
            val legs = trip.getJSONArray("legs")
            val points = buildList {
                for (index in 0 until legs.length()) {
                    addAll(decodeRouteShape(legs.getJSONObject(index).getString("shape")))
                }
            }
            if (points.size < 2) throw IOException("Empty route")
            MonumentRoute(points, summary.getDouble("length"), kotlin.math.ceil(summary.getDouble("time") / 60).toInt().coerceAtLeast(1))
        } finally {
            connection.disconnect()
        }
    }


private fun decodeRouteShape(encoded: String): List<GeoPoint> = buildList {
    var cursor = 0
    var latitude = 0L
    var longitude = 0L
    fun nextDelta(): Long {
        var bits = 0L
        var shift = 0
        while (cursor < encoded.length && shift <= 30) {
            val chunk = encoded[cursor++].code - 63
            if (chunk !in 0..63) throw IOException("Invalid route shape")
            bits = bits or ((chunk and 31).toLong() shl shift)
            if (chunk < 32) return if (bits and 1L == 0L) bits shr 1 else (bits shr 1).inv()
            shift += 5
        }
        throw IOException("Incomplete route shape")
    }
    while (cursor < encoded.length) {
        latitude += nextDelta()
        longitude += nextDelta()
        add(GeoPoint(latitude / 1_000_000.0, longitude / 1_000_000.0))
    }
}
