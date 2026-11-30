package ru.winterunivercity.throughtheages

import android.content.Context
import android.util.Log
import androidx.compose.ui.geometry.Offset
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class Marker(
    val title: String,
    val subtitle: String,
    val card: String,
    val position: Offset,
    val latitude: Double?,
    val longitude: Double?,
    val thumbnail: String?,
) {
    val mapLabel: String
        get() = when (card.substringAfterLast('/')) {
            "tserkov-lazarya" -> "Церковь Лазаря"
            "tserkov-petra-i-pavla-v-kozhevnikah" -> "Церковь Петра и Павла"
            else -> title
        }
}

internal data class GuideMap(
    val title: String,
    val city: String,
    val markers: List<Marker>,
    val routeLabel: String,
    val routePoints: List<Offset>,
)

internal data class Monument(
    val title: String,
    val ensemble: String,
    val builtYear: Int?,
    val dismantledYear: Int?,
    val description: String,
    val address: String,
    val source: String,
    val ar: String,
    val thumbnail: String?,
    val hint: String?,
)

internal data class Era(
    val id: String,
    val label: String,
    val title: String,
    val description: String,
    val image: String?,
)

internal data class Comparison(val title: String, val eras: List<Era>, val source: String, val ar: String)

internal data class HistoricalSource(
    val title: String,
    val caption: String,
    val credit: String,
    val collection: String,
    val explanation: String,
    val image: String?,
    val referenceUrl: String?,
)

internal data class ArGuide(
    val fallbackUrl: String,
    val model: ChurchModel?,
)

internal data class ChurchModel(val asset: String, val label: String, val site: ArSite?, val localPlacement: Boolean = false,
    val marker: MarkerAnchor? = null,
    val useMarker: Boolean = false,
) : java.io.Serializable

internal class GuideApi(context: Context) {
    private val assets = context.applicationContext.assets
    private val backendUrls = when {
        BuildConfig.BACKEND_URL.isNotEmpty() -> listOf(BuildConfig.BACKEND_URL)
        BuildConfig.DEBUG -> listOf("http://127.0.0.1:8080", "http://10.0.2.2:8080")
        else -> emptyList()
    }

    suspend fun map(path: String): GuideMap = document(path) {
        val route = getJSONObject("route")
        GuideMap(
            getString("title"),
            getString("city"),
            getJSONArray("markers").items { index ->
                val marker = getJSONObject(index)
                Marker(
                    marker.getString("title"),
                    marker.getString("subtitle"),
                    marker.getString("card"),
                    Offset(marker.getDouble("x").toFloat(), marker.getDouble("y").toFloat()),
                    marker.optDouble("latitude").takeIf { it in -90.0..90.0 },
                    marker.optDouble("longitude").takeIf { it in -180.0..180.0 },
                    marker.optionalText("thumbnail"),
                )
            },
            route.getString("label"),
            route.getJSONArray("points").items { index ->
                val point = getJSONArray(index)
                Offset(point.getDouble(0).toFloat(), point.getDouble(1).toFloat())
            },
        )
    }

    suspend fun monument(path: String): Monument = document(path) {
        Monument(
            getString("title"), getString("ensemble"),
            getNullableYear("builtYear"), getNullableYear("dismantledYear"), getString("description"),
            getString("address"),
            getString("source"), getString("ar"),
            optionalText("thumbnail"), optionalText("hint"),
        )
    }

    suspend fun comparison(path: String): Comparison = document(path) {
        Comparison(
            getString("title"),
            getJSONArray("views").items { index ->
                val era = getJSONObject(index)
                Era(
                    era.getString("id"), era.getString("label"), era.getString("title"),
                    era.getString("description"), era.optionalText("image"),
                )
            },
            getString("source"),
            getString("ar"),
        )
    }

    suspend fun source(path: String): HistoricalSource = document(path) {
        HistoricalSource(
            getString("title"), getString("caption"),
            getString("credit"), getString("collection"), getString("explanation"),
            optionalText("image"), optionalText("referenceUrl"),
        )
    }

    suspend fun ar(path: String): ArGuide = document(path) {
        val slug = path.substringBeforeLast("/").substringAfterLast("/")
        val placements = optJSONObject("placements") ?: assets.open("ar-sites.json").bufferedReader().use { JSONObject(it.readText()).optJSONObject(slug) }
        val models = optJSONArray("models")?.items { getJSONObject(it) }.orEmpty()
        val candidates = models.mapNotNull {
            bundledModel(it.getString("modelUrl"), it.getString("label"), placements)
        }
        ArGuide(
            getJSONObject("fallback").getString("url"),
            candidates.firstOrNull { it.site != null } ?: candidates.firstOrNull() ?: bundledModel(optString("modelUrl"), "Историческая реконструкция", placements),
        )
    }

    private fun bundledModel(url: String, label: String, placements: JSONObject?): ChurchModel? {
        val prefix = "/media/3dModeling/"
        if (!url.startsWith(prefix)) return null
        val filename = url.removePrefix(prefix)
        if (!filename.endsWith(".glb") || filename !in assets.list("models").orEmpty()) return null
        val marker = assets.open("marker-anchors.json").bufferedReader(Charsets.UTF_8).use {
            JSONObject(it.readText()).optJSONObject(filename)?.let(MarkerAnchor::parse)
        }
        val asset = if (filename == "Lazarus_1862_AR.glb") "Lazarus_1862_AR_metric_estimate.glb" else filename
        return ChurchModel("models/$asset", label, placements?.optJSONObject(filename)?.let(::parseArSite), marker = marker)
    }

    private suspend fun <T> document(path: String, parse: JSONObject.() -> T): T = withContext(Dispatchers.IO) {
        if (!path.startsWith('/') || path.startsWith("//") ||
            path.any { it == '\\' || it == '?' || it == '#' || it.isISOControl() } ||
            path.split('/').any { it == "." || it == ".." }
        ) {
            throw IOException("Invalid catalog path")
        }
        for (backendUrl in backendUrls) {
            try {
                val connection = URL("$backendUrl$path").openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 2_000
                    connection.readTimeout = 4_000
                    connection.instanceFollowRedirects = false
                    connection.useCaches = false
                    val status = connection.responseCode
                    if (status != HttpURLConnection.HTTP_OK) throw IOException("HTTP $status")
                    val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                        JSONObject(it.readText()).parse()
                    }
                    Log.d("GuideApi", "GET $path: HTTP $status ($backendUrl)")
                    return@withContext response
                } finally {
                    connection.disconnect()
                }
            } catch (error: IOException) {
                Log.d("GuideApi", "GET $path via $backendUrl failed: ${error.message}")
            } catch (error: JSONException) {
                Log.d("GuideApi", "Invalid API response for $path via $backendUrl: ${error.message}")
            }
        }
        Log.d("GuideApi", "Using bundled data for $path")
        assets.open("catalog.json").bufferedReader(Charsets.UTF_8).use {
            val entry = JSONObject(it.readText()).optJSONObject(path)
                ?: throw IOException("Catalog entry unavailable offline: $path")
            entry.parse()
        }
    }
}

private fun JSONObject.optionalText(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf(String::isNotBlank)

private fun JSONObject.getNullableYear(key: String): Int? = if (isNull(key)) null else getInt(key)

private inline fun <T> JSONArray.items(parse: JSONArray.(Int) -> T): List<T> =
    List(length()) { parse(it) }
