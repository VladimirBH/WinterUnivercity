package ru.winterunivercity.throughtheages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import android.location.Location
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapScreen(
    map: GuideMap, api: GuideApi, location: Location?, onLocation: (Location) -> Unit,
    onOpen: (String) -> Unit, onAr: (Monument) -> Unit, onQuest: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val markers = map.markers
    val geographic = remember(markers) { markers.filter { it.latitude != null && it.longitude != null } }
    var locationRequest by remember { mutableIntStateOf(0) }
    var routeRequested by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf<Location?>(null) }
    var selectedPath by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = markers.firstOrNull { it.card == selectedPath }
    var mode by remember(selectedPath) { mutableStateOf(TravelMode.WALK) }
    var plans by remember(selectedPath, origin) { mutableStateOf<Map<TravelMode, MonumentRoute?>>(emptyMap()) }
    var routeAttempt by remember { mutableIntStateOf(0) }
    val route = plans[mode]
    val detail = key(selectedPath) {
        val loaded by produceState<Monument?>(null) {
            selected?.let {
                try { value = api.monument(it.card) }
                catch (error: kotlinx.coroutines.CancellationException) { throw error }
                catch (_: Exception) { }
            }
        }
        loaded
    }
    LaunchedEffect(selectedPath, origin, routeAttempt) {
        plans = emptyMap()
        val destination = selected ?: return@LaunchedEffect
        val start = origin ?: return@LaunchedEffect
        if (destination.latitude == null || destination.longitude == null) return@LaunchedEffect
        for (profile in TravelMode.entries) {
            val result = try { findRoute(start, destination, profile) }
                catch (error: kotlinx.coroutines.CancellationException) { throw error }
                catch (_: Exception) { null }
            plans = plans + (profile to result)
        }
    }
    val scope = rememberCoroutineScope()
    val scaffold = rememberBottomSheetScaffoldState()
    val sheet = scaffold.bottomSheetState
    val expanded = sheet.targetValue == SheetValue.Expanded
    LaunchedEffect(selectedPath) {
        if (selectedPath != null) {
            snapshotFlow { sheet.hasExpandedState }.first { it }
            sheet.expand()
        }
    }

    fun select(path: String) {
        val index = markers.indexOfFirst { it.card == path }
        if (index < 0) return
        if (selectedPath != path) {
            origin = null
            routeRequested = false
        }
        selectedPath = path
        if (geographic.isNotEmpty() && location == null && context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            == PackageManager.PERMISSION_GRANTED) locationRequest++
        if (sheet.currentValue == SheetValue.PartiallyExpanded && selected?.card == path) {
            scope.launch { sheet.expand() }
        }
    }
    fun toggleSheet() {
        scope.launch { if (expanded) sheet.partialExpand() else sheet.expand() }
    }
    BackHandler(enabled = expanded) {
        if (selected != null) {
            selectedPath = null
            origin = null
            routeRequested = false
        } else scope.launch { sheet.partialExpand() }
    }
    Column(Modifier.fillMaxSize().background(Paper)) {
        MapToolbar(map)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val peek = (38.dp + with(LocalDensity.current) { 30.sp.toDp() }).coerceAtMost(maxHeight * .40f)
            val maxSheet = (maxHeight * if (route == null) .76f else .63f).coerceAtLeast(peek)
            BottomSheetScaffold(
                modifier = Modifier.fillMaxSize(),
                scaffoldState = scaffold,
                sheetPeekHeight = peek,
                sheetMaxWidth = maxWidth,
                sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                sheetContainerColor = Card,
                sheetContentColor = Ink,
                sheetShadowElevation = 5.dp,
                sheetDragHandle = null,
                sheetContent = {
                    Column(Modifier.fillMaxWidth().heightIn(max = maxSheet)) {
                        Column(
                            Modifier.fillMaxWidth().height(peek).clickable(
                                role = Role.Button, onClick = ::toggleSheet,
                                onClickLabel = if (expanded) "Свернуть" else "Развернуть",
                            ).semantics { stateDescription = if (expanded) "Развёрнуто" else "Свёрнуто" }
                                .padding(horizontal = 20.dp),
                        ) {
                            Spacer(Modifier.height(8.dp))
                            SheetHandle()
                            Row(
                                Modifier.fillMaxWidth().weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(if (selected == null) "Объекты на карте" else "Выбранный объект",
                                    Modifier.weight(1f), color = Ink, fontSize = 21.sp, lineHeight = 26.sp,
                                    fontFamily = GuideHeadingFont, fontWeight = FontWeight.Bold)
                                if (markers.isNotEmpty() && selected == null) {
                                    val count = "${markers.size}"
                                    Text(count, Modifier.clip(CircleShape).background(PaleYellow)
                                        .padding(horizontal = 9.dp, vertical = 3.dp), color = Ink, fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        HorizontalDivider(color = Border)
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                            if (selected == null) {
                                if (markers.isEmpty()) Text("В каталоге пока нет объектов.",
                                    Modifier.padding(20.dp), color = Muted)
                                for (marker in markers) {
                                    PlaceRow(marker) { select(marker.card) }
                                }
                            } else {
                                PlaceRow(selected, onOpen = { onOpen(selected.card) })
                                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val questPath = selected.detailQuest ?: detail?.detailQuest
                                    detail?.description?.let { Text(it, color = Muted, fontSize = 14.sp, lineHeight = 19.sp) }
                                    val meters = location?.distanceTo(selected)
                                    val distance = when {
                                        route != null -> "%.1f км по маршруту".format(route.kilometers)
                                        meters == null -> "Определи своё местоположение"
                                        meters < 1_000 -> "${meters.roundToInt()} м по прямой"
                                        else -> "%.1f км по прямой".format(meters / 1000f)
                                    }
                                    Text(distance, color = Ink, fontWeight = FontWeight.SemiBold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Моё местоположение", Modifier.clickable {
                                            locationRequest++
                                        }.heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically), color = Ink)
                                    }
                                    if (selected.latitude != null && selected.longitude != null) {
                                        GuideAction("Построить маршрут", {
                                            routeRequested = true
                                            locationRequest++
                                        }, if (questPath != null) ActionStyle.OUTLINE else ActionStyle.ACCENT, icon = Glyph.COMPASS)
                                    }
                                    questPath?.let {
                                        GuideAction("Найди деталь", { onQuest(it, selected.title) }, ActionStyle.ACCENT, arrow = true)
                                    }
                                    if (origin != null) {
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            for (profile in TravelMode.entries) {
                                                val option = plans[profile]
                                                val label = when {
                                                    option != null -> "${option.minutes} мин"
                                                    profile in plans -> "Нет пути"
                                                    else -> "…"
                                                }
                                                FilterChip(selected = mode == profile, onClick = { mode = profile },
                                                    leadingIcon = {
                                                        Icon(painterResource(profile.icon), null, Modifier.size(18.dp))
                                                    },
                                                    label = { Text("${profile.title} · $label") })
                                            }
                                        }
                                        if (plans.size == TravelMode.entries.size && plans.values.all { it == null }) {
                                            Text("Маршрут недоступен. Проверь интернет и попробуй снова.", color = Muted)
                                        }
                                    }
                                    Button(onClick = { detail?.let(onAr) }, enabled = detail?.hasArModel == true,
                                        modifier = Modifier.fillMaxWidth()) { Text("Посмотреть в AR") }
                                    detail?.let {
                                        val message = if (it.hasArModel) "Чтобы увидеть реконструкцию на месте, подойдите к объекту."
                                            else "AR-модель пока недоступна."
                                        Text(message, color = Muted, fontSize = 13.sp)
                                    }
                                }
                                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) {
                                    selectedPath = null
                                    origin = null
                                    routeRequested = false
                                }, contentAlignment = Alignment.Center) {
                                    Text("Все объекты", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                },
            ) {
                // Leave the map and its attribution inside the visible part of the viewport,
                // including while the native sheet follows a drag.
                val mapModifier = Modifier.fillMaxSize().layout { measurable, constraints ->
                    val top = runCatching { sheet.requireOffset().roundToInt() }
                        .getOrDefault(constraints.maxHeight - peek.roundToPx())
                        .coerceIn(0, constraints.maxHeight)
                    val placeable = measurable.measure(constraints.copy(minHeight = top, maxHeight = top))
                    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
                }.clipToBounds()
                if (geographic.isEmpty()) NeighborhoodMap(map, mapModifier, ::select)
                else LocatedCityMap(geographic, mapModifier, ::select, locationRequest, route) { fix ->
                    onLocation(fix)
                    if (routeRequested) {
                        origin = fix
                        routeAttempt++
                        routeRequested = false
                    }
                }
            }
        }
    }
}

@Composable
private fun MapToolbar(map: GuideMap) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        Text(map.title, color = Ink, fontSize = 27.sp, lineHeight = 32.sp,
            fontFamily = GuideHeadingFont, fontWeight = FontWeight.Bold, letterSpacing = (-.8).sp)
        Text(map.city, color = Muted, fontSize = 13.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun PlaceRow(marker: Marker, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        CatalogPhoto(marker.thumbnail, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
        Column(Modifier.weight(1f)) {
            Text(marker.title, color = Ink, fontSize = 16.sp, lineHeight = 20.sp,
                fontFamily = GuideHeadingFont, fontWeight = FontWeight.SemiBold)
            Text(marker.subtitle, color = Muted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
