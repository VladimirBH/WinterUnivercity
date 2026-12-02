package ru.winterunivercity.throughtheages

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker as MapPin

private const val FIX_LIFETIME_MS = 20_000L

private fun Context.canShowPosition() = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
    PackageManager.PERMISSION_GRANTED

@Composable
internal fun ArMiniMap(site: ArSite, compact: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var expanded by rememberSaveable(site, compact) { mutableStateOf(!compact) }
    var allowed by remember { mutableStateOf(context.canShowPosition()) }
    var denied by rememberSaveable { mutableStateOf(false) }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = context.canShowPosition()
        denied = !allowed
    }
    LifecycleResumeEffect(Unit) {
        allowed = context.canShowPosition()
        onPauseOrDispose { }
    }
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.widthIn(max = 156.dp).clip(shape).background(Paper).border(1.dp, Border, shape)) {
        if (!allowed || !expanded) {
            Row(
                Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) {
                    when {
                        allowed -> expanded = true
                        denied -> context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                        else -> locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GuideGlyph(Glyph.PIN, Ink, Modifier.size(17.dp))
                Text(if (denied && !allowed) "Доступ к геолокации" else if (allowed) "Миникарта" else "Моя позиция",
                    color = Ink, fontSize = 12.sp, lineHeight = 15.sp)
            }
        } else {
            var fix by remember(site) { mutableStateOf<Location?>(null) }
            var available by remember { mutableStateOf(true) }
            WatchPosition(onFix = { fix = it }, onAvailability = { available = it }, onDenied = { allowed = false })
            val latest = fix
            LaunchedEffect(latest) {
                if (latest != null) {
                    val age = SystemClock.elapsedRealtime() - latest.elapsedRealtimeNanos / 1_000_000
                    delay((FIX_LIFETIME_MS - age).coerceAtLeast(0L))
                    fix = null
                }
            }
            val distance = latest?.let {
                val meters = FloatArray(1)
                Location.distanceBetween(it.latitude, it.longitude, site.latitude, site.longitude, meters)
                if (meters[0] < 1000) "${meters[0].roundToInt()} м" else String.format(Locale.forLanguageTag("ru"), "%.1f км", meters[0] / 1000)
            }
            Box(Modifier.width(146.dp).height(if (compact) 72.dp else 100.dp)) {
                PositionMap(site, latest, Modifier.fillMaxSize().semantics {
                    contentDescription = if (distance == null) "Положение объекта на карте" else
                        "Местоположение и объект. Север сверху. До объекта $distance"
                })
                val active = available && latest != null
                Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(12.dp)
                    .background(if (active) Color(0xFF218447) else Muted, CircleShape)
                    .border(2.dp, Paper, CircleShape)
                    .semantics { contentDescription = if (active) "Местоположение обновляется" else "Нет свежей геопозиции" })
                val uri = LocalUriHandler.current
                Text("© OpenStreetMap", Modifier.align(Alignment.BottomStart).background(Paper.copy(alpha = .9f))
                    .clickable { uri.openUri("https://www.openstreetmap.org/copyright") }.padding(horizontal = 3.dp),
                    color = Muted, fontSize = 10.sp, lineHeight = 12.sp)
            }

        }
    }
}

@SuppressLint("MissingPermission") // The map is composed only after coarse or fine access was granted.
@Composable
private fun WatchPosition(onFix: (Location?) -> Unit, onAvailability: (Boolean) -> Unit, onDenied: () -> Unit) {
    val context = LocalContext.current
    val fix by rememberUpdatedState(onFix)
    val availability by rememberUpdatedState(onAvailability)
    val denied by rememberUpdatedState(onDenied)
    LifecycleResumeEffect(context) {
        val manager = context.getSystemService(LocationManager::class.java)
        val precise = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { it in manager.allProviders && (precise || it != LocationManager.GPS_PROVIDER) }
        fun refresh() = availability(providers.any { manager.isProviderEnabled(it) })
        var last: Location? = null
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val age = SystemClock.elapsedRealtime() - location.elapsedRealtimeNanos / 1_000_000
                val previous = last
                if (age !in 0 until FIX_LIFETIME_MS || (previous != null &&
                    (location.elapsedRealtimeNanos <= previous.elapsedRealtimeNanos ||
                    (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos < 8_000_000_000L &&
                        location.accuracy > previous.accuracy + 35f)))) return
                last = location
                fix(location)
            }
            override fun onProviderEnabled(provider: String) = refresh()
            override fun onProviderDisabled(provider: String) {
                if (last?.provider == provider) { last = null; fix(null) }
                refresh()
            }
            @Deprecated("Legacy location callback")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        try {
            refresh()
            providers.forEach { provider ->
                manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
                if (manager.isProviderEnabled(provider)) manager.getLastKnownLocation(provider)?.let(listener::onLocationChanged)
            }
        } catch (_: SecurityException) { denied() }
        onPauseOrDispose { manager.removeUpdates(listener); fix(null) }
    }
}

@Composable
private fun PositionMap(site: ArSite, fix: Location?, modifier: Modifier) {
    val context = LocalContext.current
    val target = remember(site) { GeoPoint(site.latitude, site.longitude) }
    val map = remember(context, target) {
        Configuration.getInstance().apply {
            osmdroidBasePath = File(context.cacheDir, "osm")
            osmdroidTileCache = File(osmdroidBasePath, "tiles")
            userAgentValue = "WinterUnivercity/${BuildConfig.VERSION_NAME} (https://github.com/VladimirBH/WinterUnivercity)"
        }
        MapView(context).apply {
            setDestroyMode(false)
            setTileSource(TileSourceFactory.MAPNIK)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            setOnTouchListener { _, _ -> true }
            controller.setZoom(17.0)
            controller.setCenter(target)
            overlays.add(MapPin(this).also { pin ->
                pin.icon = ContextCompat.getDrawable(context, R.drawable.city_map_pin)
                pin.position = target
                pin.setAnchor(MapPin.ANCHOR_CENTER, MapPin.ANCHOR_BOTTOM)
            })
        }
    }
    val user = remember(map) { MapPin(map).apply { setAnchor(MapPin.ANCHOR_CENTER, MapPin.ANCHOR_CENTER) } }
    LifecycleResumeEffect(map) { map.onResume(); onPauseOrDispose { map.onPause() } }
    DisposableEffect(map) { onDispose { map.onDetach() } }
    AndroidView(factory = { map }, modifier = modifier)
    LaunchedEffect(map, fix) {
        map.overlays.remove(user)
        if (fix == null) {
            map.controller.setCenter(target)
            map.controller.setZoom(17.0)
        } else {
            val course = fix.hasBearing() && fix.hasSpeed() && fix.speed >= 0.6f
            user.icon = ContextCompat.getDrawable(context, if (course) R.drawable.ar_walk_direction else R.drawable.user_location_pin)
            user.rotation = if (course) -fix.bearing else 0f
            user.position = GeoPoint(fix.latitude, fix.longitude)
            map.overlays.add(user)
            val bounds = BoundingBox.fromGeoPointsSafe(listOf(target, user.position))
            map.doOnLayout {
                val border = (context.resources.displayMetrics.density * 24).roundToInt()
                map.zoomToBoundingBox(bounds, false, border.coerceAtMost((minOf(map.width, map.height) - 1) / 2), 18.0, null)
            }
        }
        map.invalidate()
    }
}
