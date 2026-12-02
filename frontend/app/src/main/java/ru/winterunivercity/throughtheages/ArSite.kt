package ru.winterunivercity.throughtheages

import org.json.JSONObject

internal data class ArSite(
    val latitude: Double, val longitude: Double, val height: Double,
    val heading: Double, val condition: String,
) : java.io.Serializable {
    val overlaysExistingBuilding get() = condition == "builtOver" || condition == "surviving"
}

internal fun parseArSite(json: JSONObject): ArSite? {
    val condition = json.optString("condition")
    if (json.optString("display") != "historicalFootprint") return null
    if (condition !in setOf("lost", "ruins", "surviving", "builtOver")) return null
    val lat = json.optDouble("latitude")
    val lon = json.optDouble("longitude")
    val height = json.optDouble("heightAboveTerrain")
    val heading = json.optDouble("headingDegrees")
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || !height.isFinite() || !heading.isFinite()) return null
    return ArSite(lat, lon, height, heading, condition)
}
