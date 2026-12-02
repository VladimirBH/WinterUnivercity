package ru.winterunivercity.throughtheages

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.location.LocationManagerCompat
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.log2
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

// A fresh target represents a recenter action even when the coordinates have not changed.
internal class MapLocationTarget(val fix: Location, val recenter: Boolean = true) {
    val latitude get() = fix.latitude
    val longitude get() = fix.longitude
    val zoom: Double
        get() {
            val accuracy = fix.accuracy.takeIf { fix.hasAccuracy() && it.isFinite() && it > 0f }
                ?: return 16.0
            // Keep a useful street view for a precise fix. Double the visible span
            // for each doubling of uncertainty above 25 meters.
            return (17.0 - log2(maxOf(25.0, accuracy.toDouble()) / 25.0)).coerceIn(12.0, 17.0)
        }
}

@Composable
internal fun LocatedCityMap(points: List<Marker>, modifier: Modifier, onMonumentClick: (String) -> Unit,
    request: Int,
    route: MonumentRoute?,
    onLocation: (Location) -> Unit,
) {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(LocationManager::class.java) }
    var location by remember { mutableStateOf<MapLocationTarget?>(null) }
    var locating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        locating = grants.values.any { it }
        if (!locating) {
            message = "Разрешите доступ к местоположению."
        }
    }

    LaunchedEffect(request) {
        if (request == 0) return@LaunchedEffect
        if (context.hasLocationPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            locating = true
        } else {
            launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    LaunchedEffect(locating) {
        if (!locating) return@LaunchedEffect
        message = null
        val precise = context.hasLocationPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val providers = buildList {
            if (precise) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { it in manager.allProviders && manager.isProviderEnabled(it) }
        if (providers.isEmpty()) {
            message = "Включите местоположение в настройках телефона."
        } else {
            try {
                val current = withTimeoutOrNull(20_000) { currentLocations(context, manager, providers).firstOrNull() }
                if (current == null) {
                    message = "Не удалось определить местоположение. Попробуйте ещё раз."
                    if (location != null) message = "Не удалось обновить положение. На карте показана последняя точка."
                } else {
                    location = MapLocationTarget(current)
                    onLocation(current)
                }
            } catch (_: SecurityException) {
                message = "Разрешите доступ к местоположению."
            }
        }
        locating = false
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reportFix by rememberUpdatedState(onLocation)
    LaunchedEffect(lifecycle, location != null) {
        if (location == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(6_000)
                if (!context.hasLocationPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) continue
                val provider = if (context.hasLocationPermission(Manifest.permission.ACCESS_FINE_LOCATION) &&
                    manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER
                    else LocationManager.NETWORK_PROVIDER
                if (!manager.isProviderEnabled(provider)) continue
                try {
                    withTimeoutOrNull(7_000) { currentLocations(context, manager, listOf(provider)).firstOrNull() }
                        ?.let { update ->
                            location = MapLocationTarget(update, recenter = false)
                            reportFix(update)
                        }
                } catch (_: SecurityException) {
                    break
                }
            }
        }
    }

    Box(modifier.clipToBounds()) {
        CityMap(points, Modifier.fillMaxSize(), location, onMonumentClick, route)
        Column(
            Modifier.align(Alignment.TopEnd).padding(12.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Surface(
                modifier = Modifier.size(48.dp).semantics {
                    role = Role.Button
                    if (locating) stateDescription = "Определяем местоположение"
                },
                enabled = !locating || location != null,
                shape = CircleShape,
                color = Card,
                contentColor = Ink,
                shadowElevation = 4.dp,
                onClick = {
                    message = null
                    if (context.hasLocationPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                        location?.let { location = MapLocationTarget(it.fix) }
                        locating = true
                    } else {
                        launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (locating) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = Ink, strokeWidth = 2.dp)
                    } else {
                        Icon(painterResource(R.drawable.ic_map_location), contentDescription = "Моё местоположение")
                    }
                }
            }
            message?.let {
                Surface(shape = RoundedCornerShape(8.dp)) {
                    Text(it, Modifier.padding(8.dp).semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
    }
}

private fun Context.hasLocationPermission(permission: String) =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission") // The caller selects providers after checking the location permission.
private fun currentLocations(context: Context, manager: LocationManager, providers: List<String>) = callbackFlow<Location> {
    val cancellation = CancellationSignal()
    var pending = providers.size
    try {
        for (provider in providers) {
            LocationManagerCompat.getCurrentLocation(manager, provider, cancellation, ContextCompat.getMainExecutor(context)) { fix ->
                if (fix != null) trySend(fix)
                if (--pending == 0) close()
            }
        }
        awaitClose()
    } finally {
        cancellation.cancel()
    }
}
