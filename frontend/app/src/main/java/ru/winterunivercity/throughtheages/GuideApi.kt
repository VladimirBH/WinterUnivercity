package ru.winterunivercity.throughtheages

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.ui.geometry.Offset
import java.io.IOException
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
    val detailQuest: String?,
)

internal data class Era(
    val id: String,
    val label: String,
    val title: String,
    val description: String,
    val image: String?,
    val model: ChurchModel?,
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
    val models: List<ChurchModel>,
)

internal data class ChurchModel(val url: String, val label: String, val site: ArSite?, val localPlacement: Boolean = false,
    val marker: MarkerAnchor? = null,
    val useMarker: Boolean = false,
    val useVisualAnchor: Boolean = false,
    val viewId: String = url,
) : java.io.Serializable {
    val hasVisualAnchor get() = url.substringAfterLast('/') == "Lazarus_1862_AR.glb"

    // Keep progress written by builds that stored bundled paths.
    val progressId get() = url.replaceFirst("/media/3dModeling/", "models/")
}

internal class GuideApi(context: Context) {
    private val assets = context.applicationContext.assets
    private val files = GuideFiles(context)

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
            optionalText("detailQuest") ?: bundledEntry(path)?.optionalText("detailQuest"),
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
                    era.optionalText("modelUrl")?.let { churchModel(it, era.getString("label")) },
                )
            },
            getString("source"),
            getString("ar"),
        )
    }

    suspend fun source(path: String): HistoricalSource = document(path) { parseSource() }

    suspend fun detailQuest(path: String): DetailQuest = document(path) {
        val modelData = getJSONObject("model")
        val model = churchModel(modelData.getString("modelUrl"), modelData.getString("label"), optJSONObject("placements"), markers())
            ?: throw IOException("Quest model unavailable")
        val tasks = getJSONArray("tasks").items { index ->
            val task = getJSONObject(index)
            DetailTask(
                task.getString("id"), task.getString("target"), task.getString("prompt"),
                task.getString("hint"), task.getString("answer"), task.getString("explanation"),
            )
        }
        if (tasks.isEmpty() || tasks.map { it.id }.toSet().size != tasks.size) {
            throw JSONException("Invalid quest tasks")
        }
        DetailQuest(model, getJSONObject("source").parseSource(), tasks)
    }

    suspend fun ar(path: String): ArGuide = document(path) {
        val slug = path.substringBeforeLast("/").substringAfterLast("/")
        val placements = optJSONObject("placements") ?: assets.open("ar-sites.json").bufferedReader().use { JSONObject(it.readText()).optJSONObject(slug) }
        val markers = markers()
        val models = optJSONArray("models")?.items { getJSONObject(it) }.orEmpty()
        val candidates = models.mapNotNull {
            churchModel(it.getString("modelUrl"), it.getString("label"), placements, markers)
                ?.copy(viewId = it.getString("viewId"))
        }
        ArGuide(
            getJSONObject("fallback").getString("url"),
            candidates.ifEmpty {
                listOfNotNull(churchModel(optString("modelUrl"), "Историческая реконструкция", placements, markers))
            },
        )
    }

    private fun JSONObject.markers() = optJSONObject("markerAnchors")
        ?: assets.open("marker-anchors.json").bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }

    private fun churchModel(url: String, label: String, placements: JSONObject? = null, markers: JSONObject? = null): ChurchModel? {
        if (!isGuideMedia(url) || !url.endsWith(".glb", ignoreCase = true)) return null
        val filename = Uri.decode(url.substringAfterLast('/'))
        return ChurchModel(
            url, label, placements?.optJSONObject(filename)?.let(::parseArSite),
            marker = markers?.optJSONObject(filename)?.let(MarkerAnchor::parse),
        )
    }

    private suspend fun <T> document(path: String, parse: JSONObject.() -> T): T = withContext(Dispatchers.IO) {
        if (!isGuidePath(path)) throw IOException("Invalid catalog path")
        for (origin in files.origins) {
            try {
                val body = files.request(origin, path) { it.bufferedReader(Charsets.UTF_8).readText() }
                val response = JSONObject(body).parse()
                files.cache(files.cached(origin, path)) { it.writeText(body) }
                Log.d("GuideApi", "GET $path: HTTP 200 ($origin)")
                return@withContext response
            } catch (error: IOException) {
                Log.d("GuideApi", "GET $path via $origin failed: ${error.message}")
            } catch (error: JSONException) {
                Log.d("GuideApi", "Invalid API response for $path via $origin: ${error.message}")
            }
        }
        for (origin in files.origins) {
            try {
                return@withContext JSONObject(files.cached(origin, path).readText()).parse()
            } catch (_: IOException) {
                // Continue to the built-in catalog.
            } catch (_: JSONException) {
                // Continue to the built-in catalog.
            }
        }
        Log.d("GuideApi", "Using bundled data for $path")
        val entry = bundledEntry(path) ?: throw IOException("Catalog entry unavailable offline: $path")
        entry.parse()
    }

    private fun bundledEntry(path: String): JSONObject? =
        assets.open("catalog.json").bufferedReader(Charsets.UTF_8).use {
            JSONObject(it.readText()).optJSONObject(path)
        }
}

private fun JSONObject.parseSource() = HistoricalSource(
    getString("title"), getString("caption"),
    getString("credit"), getString("collection"), getString("explanation"),
    optionalText("image"), optionalText("referenceUrl"),
)

private fun JSONObject.optionalText(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf(String::isNotBlank)

private fun JSONObject.getNullableYear(key: String): Int? = if (isNull(key)) null else getInt(key)

private inline fun <T> JSONArray.items(parse: JSONArray.(Int) -> T): List<T> =
    List(length()) { parse(it) }
