package ru.winterunivercity.throughtheages

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.ViewOutlineProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import org.osmdroid.util.BoundingBox
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker as MapPin
import kotlin.math.ceil

internal const val MONUMENT_LABEL_ZOOM = 18.0

@Composable
internal fun OpenStreetMap(
    points: List<Marker>,
    modifier: Modifier,
    location: MapLocationTarget?,
    onMonumentClick: (String) -> Unit,
    route: MonumentRoute?,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val uriHandler = LocalUriHandler.current
    val openMonument by rememberUpdatedState(onMonumentClick)
    val map = remember(context) {
        Configuration.getInstance().apply {
            osmdroidBasePath = File(context.cacheDir, "osm")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
            userAgentValue = "WinterUnivercity/${BuildConfig.VERSION_NAME} (https://github.com/VladimirBH/WinterUnivercity)"
        }
        MapView(context).apply {
            outlineProvider = ViewOutlineProvider.BOUNDS
            clipToOutline = true
            setDestroyMode(false)
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
            controller.setZoom(17.0)
        }
    }

    DisposableEffect(map, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) map.onPause()
            map.onDetach()
        }
    }

    val userPin = remember(map) {
        MapPin(map).apply {
            title = "Моё местоположение"
            icon = ContextCompat.getDrawable(context, R.drawable.user_location_pin)
            setAnchor(MapPin.ANCHOR_CENTER, MapPin.ANCHOR_CENTER)
            setOnMarkerClickListener { _, _ -> true }
        }
    }
    DisposableEffect(map, points) {
        val locations = points.mapNotNull { marker ->
            val latitude = marker.latitude ?: return@mapNotNull null
            val longitude = marker.longitude ?: return@mapNotNull null
            marker to GeoPoint(latitude, longitude)
        }
        val pins = locations.map { (marker, point) ->
            MonumentPin(map, context, marker.title).apply {
                position = point
                title = marker.title
                setOnMarkerClickListener { _, _ ->
                    openMonument(marker.card)
                    true
                }
            }
        }
        map.overlays.addAll(pins)
        var showLabels = map.zoomLevelDouble >= MONUMENT_LABEL_ZOOM
        pins.forEach { it.showLabel(showLabels) }
        val zoomListener = object : MapListener {
            override fun onScroll(event: ScrollEvent): Boolean = false

            override fun onZoom(event: ZoomEvent): Boolean {
                val next = event.zoomLevel >= MONUMENT_LABEL_ZOOM
                if (next != showLabels) {
                    showLabels = next
                    pins.forEach { it.showLabel(next) }
                    map.invalidate()
                }
                return false
            }
        }
        map.addMapListener(zoomListener)
        if (locations.isNotEmpty() && location == null) {
            val coordinates = locations.map { it.second }
            if (coordinates.distinct().size == 1) {
                map.controller.setCenter(coordinates.first())
            } else {
                map.doOnLayout {
                    val pinPadding = (34 * context.resources.displayMetrics.density).toInt()
                    val padding = minOf(pinPadding, minOf(map.width, map.height) / 4)
                    map.zoomToBoundingBox(BoundingBox.fromGeoPoints(coordinates), false, padding, 17.0, null)
                }
            }
        }
        map.invalidate()
        onDispose {
            map.removeMapListener(zoomListener)
            map.overlays.removeAll(pins.toSet())
        }
    }

    LaunchedEffect(map, location) {
        if (location != null) {
            val point = GeoPoint(location.latitude, location.longitude)
            userPin.position = point
            map.overlays.remove(userPin)
            map.overlays.add(userPin)
            if (location.recenter) {
                map.controller.stopAnimation(false)
                map.controller.setZoom(location.zoom)
                map.controller.setCenter(point)
            }
            map.invalidate()
        }
    }

    LaunchedEffect(map, route) {
        map.overlays.removeAll { it is org.osmdroid.views.overlay.Polyline }
        if (route != null) {
            val line = org.osmdroid.views.overlay.Polyline(map).apply {
                setPoints(route.points)
                outlinePaint.color = 0xFF375BE8.toInt()
                outlinePaint.strokeWidth = 5 * context.resources.displayMetrics.density
                setOnClickListener { _, _, _ -> false }
            }
            map.overlays.add(0, line)
            map.doOnLayout {
                val padding = minOf(map.width, map.height) / 5
                map.zoomToBoundingBox(BoundingBox.fromGeoPoints(route.points), false, padding, 19.0, null)
            }
        }
        map.invalidate()
    }

    Box(modifier) {
        AndroidView(factory = { map }, modifier = Modifier.fillMaxSize())
        Text(
            "© OpenStreetMap contributors",
            color = Ink,
            fontSize = 11.sp,
            modifier = Modifier.align(Alignment.BottomStart)
                .background(Card)
                .clickable { uriHandler.openUri("https://www.openstreetmap.org/copyright") }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private class MonumentPin(map: MapView, context: Context, label: String) : MapPin(map) {
    private val pin = requireNotNull(ContextCompat.getDrawable(context, R.drawable.city_map_pin))
    private val withLabel by lazy { labeledPin(context, pin, label) }

    fun showLabel(visible: Boolean) {
        val current = if (visible) withLabel else pin
        icon = current
        setAnchor(ANCHOR_CENTER, pin.intrinsicHeight * (42f / 44f) / current.intrinsicHeight)
    }
}

private fun labeledPin(context: Context, pin: android.graphics.drawable.Drawable, label: String): BitmapDrawable {
    val metrics = context.resources.displayMetrics
    val padding = 5f * metrics.density
    val gap = 2f * metrics.density
    val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF20242A.toInt()
        textSize = 11f * metrics.scaledDensity
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    val textWidth = ceil(minOf(text.measureText(label), 148 * metrics.density)).toInt().coerceAtLeast(1)
    val layout = StaticLayout.Builder.obtain(label, 0, label.length, text, textWidth)
        .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
    val labelWidth = textWidth + padding * 2
    val width = maxOf(pin.intrinsicWidth, ceil(labelWidth).toInt())
    val labelTop = pin.intrinsicHeight + gap
    val bottom = labelTop + layout.height + gap * 2
    val bitmap = Bitmap.createBitmap(width, ceil(bottom).toInt(), Bitmap.Config.ARGB_8888).apply {
        density = metrics.densityDpi
    }
    val canvas = Canvas(bitmap)
    val pinLeft = (width - pin.intrinsicWidth) / 2
    pin.setBounds(pinLeft, 0, pinLeft + pin.intrinsicWidth, pin.intrinsicHeight)
    pin.draw(canvas)
    val labelLeft = (width - labelWidth) / 2
    canvas.drawRoundRect(
        labelLeft, labelTop, labelLeft + labelWidth, bottom, padding, padding,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE },
    )
    canvas.translate(labelLeft + padding, labelTop + gap)
    layout.draw(canvas)
    return BitmapDrawable(context.resources, bitmap)
}
