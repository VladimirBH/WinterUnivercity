package ru.winterunivercity.throughtheages

import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import java.io.Serializable
import java.util.Locale

private val Park = Color(0xFFEDF2EA)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        var systemSplashExited by mutableStateOf(Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && savedInstanceState == null) {
            splashScreen.setOnExitAnimationListener { splashView ->
                splashView.remove()
                systemSplashExited = true
            }
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Ink, onPrimary = Card, background = Paper, onBackground = Ink)) {
                ProvideTextStyle(
                    MaterialTheme.typography.bodyLarge.copy(
                        fontFamily = GuideBodyFont,
                        letterSpacing = 0.sp,
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                    ),
                ) {
                    var showSplash by remember { mutableStateOf(savedInstanceState == null) }
                    Box(Modifier.fillMaxSize()) {
                        Box(if (showSplash) Modifier.semantics { hideFromAccessibility() } else Modifier) {
                            ThroughTheAges { immersive ->
                                val bars = WindowCompat.getInsetsController(window, window.decorView)
                                bars.isAppearanceLightStatusBars = !immersive
                                bars.isAppearanceLightNavigationBars = !immersive
                            }
                        }
                        if (showSplash) {
                            LaunchSplash(systemSplashExited = systemSplashExited, onFinished = { showSplash = false })
                        }
                    }
                }
            }
        }
    }
}

private enum class Screen { MAP, MONUMENT, ERAS, AR, MODEL, OFFLINE_COMPARISON, PHOTO, SOURCE, DETAIL_QUEST }
private data class Subject(val title: String, val builtYear: Int?) : Serializable {
    val attribution get() = title.uppercase(Locale.ROOT) + (builtYear?.let { " · $it" } ?: "")
}
private data class Destination(
    val screen: Screen,
    val path: String,
    val subject: Subject? = null,
    val model: ChurchModel? = null,
) : Serializable

@Composable
private fun ThroughTheAges(updateBars: (Boolean) -> Unit) {
    val context = LocalContext.current
    val api = remember(context) { GuideApi(context) }
    var navigation by rememberSaveable { mutableStateOf(arrayListOf(Destination(Screen.MAP, "/api/v1/map"))) }
    var visitorLocation by remember { mutableStateOf<android.location.Location?>(null) }
    var cameraRequest by rememberSaveable { mutableStateOf<ChurchModel?>(null) }

    val screenState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val destination = navigation.last()
    val parent = navigation.getOrNull(navigation.lastIndex - 1)
    val immersive = destination.screen == Screen.AR
    val dark = immersive || destination.screen == Screen.PHOTO
    val onBack: () -> Unit = {
        if (cameraRequest != null) cameraRequest = null
        else if (navigation.size > 1) navigation = ArrayList(navigation.dropLast(1))
    }
    fun open(next: Destination) {
        navigation = ArrayList(navigation + next)
    }
    fun openQuest(monument: Monument) {
        monument.detailQuest?.let { questPath ->
            open(Destination(Screen.DETAIL_QUEST, questPath, Subject(monument.title, monument.builtYear)))
        }
    }
    fun replace(next: Destination) {
        navigation = ArrayList(navigation.dropLast(1) + next)
    }

    BackHandler(enabled = cameraRequest != null || navigation.size > 1, onBack = onBack)
    SideEffect { updateBars(dark) }
    val background = when {
        dark -> Night
        destination.screen == Screen.MAP -> Card
        else -> Paper
    }
    Box(Modifier.fillMaxSize().background(background)) {
        val screenInsets = if (immersive) WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal) else WindowInsets.safeDrawing
        Box(Modifier.fillMaxSize().windowInsetsPadding(screenInsets)) {
            val path = destination.path
            when (destination.screen) {
                Screen.MAP -> GuideData(path, load = api::map) { map ->
                    screenState.SaveableStateProvider(path) {
                        MapScreen(map, api, visitorLocation, { visitorLocation = it },
                            onOpen = { open(Destination(Screen.MONUMENT, it)) },
                            onAr = { monument ->
                                open(Destination(Screen.ERAS, monument.ar, Subject(monument.title, monument.builtYear)))
                            },
                            onQuest = { questPath, title ->
                                open(Destination(Screen.DETAIL_QUEST, questPath, Subject(title, null)))
                            },
                        )
                    }
                }
                Screen.MONUMENT -> GuideData(path, onBack, api::monument, title = "Об объекте") { monument ->
                    val subject = Subject(monument.title, monument.builtYear)
                    MonumentDetails(
                        monument, onBack,
                        onAr = { open(Destination(Screen.ERAS, monument.ar, subject)) },
                        onSource = { open(Destination(Screen.SOURCE, monument.source, subject)) },
                        onQuest = monument.detailQuest?.let { { openQuest(monument) } },
                    )
                }
                Screen.ERAS -> GuideData(path, onBack, api::ar, title = "Выбор эпохи") { guide ->
                    val subject = requireNotNull(destination.subject)
                    val selected = guide.models.firstOrNull { it.viewId == destination.model?.viewId }
                        ?: guide.models.firstOrNull { it.site != null || it.marker != null }
                        ?: guide.models.firstOrNull()
                    ReconstructionErasScreen(
                        subject.title, guide.models, selected, onBack,
                        onSelect = { replace(destination.copy(model = it)) },
                        onCamera = { cameraRequest = it },
                        onManual = { cameraRequest = it.copy(manualPlacement = true) },
                        onModel = { open(Destination(Screen.MODEL, path, subject, it)) },
                        onComparison = {
                            val comparison = Destination(Screen.OFFLINE_COMPARISON, guide.fallbackUrl, subject)
                            if (parent == comparison) onBack() else open(comparison)
                        },
                    )
                }
                Screen.AR -> {
                    val subject = requireNotNull(destination.subject)
                    ChurchArScreen(
                        subject.title, requireNotNull(destination.model), onBack,
                        onWithoutCamera = { replace(destination.copy(screen = Screen.MODEL)) },
                    )
                }
                Screen.MODEL -> ReconstructionModelScreen(
                    requireNotNull(destination.subject).title, requireNotNull(destination.model), onBack,
                )
                Screen.PHOTO -> ComparisonPhotoScreen(path, requireNotNull(destination.subject).title, onBack)
                Screen.OFFLINE_COMPARISON -> screenState.SaveableStateProvider("comparison:$path") {
                    GuideData(path, onBack, api::comparison, title = "Сравнение эпох") { comparison ->
                        val subject = requireNotNull(destination.subject)
                        OfflineComparisonScreen(
                            comparison, subject.title, onBack,
                            onSource = { open(Destination(Screen.SOURCE, comparison.source, subject)) },
                            onCamera = {
                                if (parent?.screen == Screen.ERAS && parent.path == comparison.ar) onBack()
                                else open(Destination(Screen.ERAS, comparison.ar, subject))
                            },
                            onPhoto = { image, title -> open(Destination(Screen.PHOTO, image, Subject(title, null))) },
                            onModel = { model -> open(Destination(Screen.MODEL, path, subject, model)) },
                        )
                    }
                }
                Screen.SOURCE -> GuideData(path, onBack, api::source, title = "Источники", centered = true) { source ->
                    HistoricalSourceScreen(
                        source, requireNotNull(destination.subject).attribution,
                        onBack = onBack,
                        onHome = { navigation = arrayListOf(navigation.first()) },
                    )
                }
                Screen.DETAIL_QUEST -> GuideData(path, onBack, api::detailQuest, preview = api::detailQuestPreview, title = "Найди деталь") { quest ->
                    DetailQuestScreen(path, requireNotNull(destination.subject).title, quest, onBack)
                }
            }
            cameraRequest?.let { request ->
                val subject = requireNotNull(destination.subject)
                CameraRequestSheet(
                    request,
                    startDefaultMode = true,
                    onDismiss = { cameraRequest = null },
                    onCamera = { model ->
                        cameraRequest = null
                        open(Destination(Screen.AR, path, subject, model))
                    },
                    onWithoutCamera = {
                        cameraRequest = null
                        open(Destination(Screen.MODEL, path, subject, request))
                    },
                )
            }
        }
    }
}

@Composable
internal fun NeighborhoodMap(map: GuideMap, modifier: Modifier, onMonumentClick: (String) -> Unit) {
    BoxWithConstraints(modifier.background(Park)) {
        Image(
            painterResource(R.drawable.neighborhood_map), "Схема района Кожевники",
            Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
        )
        Canvas(Modifier.fillMaxSize()) {
            val start = map.routePoints.firstOrNull() ?: return@Canvas
            val path = Path().apply {
                moveTo(start.x * size.width, start.y * size.height)
                map.routePoints.drop(1).forEach { lineTo(it.x * size.width, it.y * size.height) }
            }
            val routeStyle = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 4.dp.toPx())))
            drawPath(path, Card, style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round))
            drawPath(path, Color(0xFF466331), style = routeStyle)
            val center = Offset(start.x * size.width, start.y * size.height)
            drawCircle(Card, 12.dp.toPx(), center)
            drawCircle(Color(0xFFFFE99A), 10.dp.toPx(), center)
            drawCircle(Color(0xFF426139), 4.5.dp.toPx(), center)
        }
        Text("Кожевники", Modifier.offset(maxWidth * .05f, maxHeight * .04f), color = Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text("Великая ул.", Modifier.offset(maxWidth * .56f, maxHeight * .19f), color = Muted, fontSize = 11.sp)
        Text("Бредова-Звериная ул.", Modifier.offset(maxWidth * .04f, maxHeight * .37f), color = Muted, fontSize = 11.sp)
        Column(
            Modifier.align(Alignment.TopEnd).padding(20.dp).size(42.dp, 48.dp)
                .background(Card, RoundedCornerShape(11.dp)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Text("С", color = Ink, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold)
            GuideGlyph(Glyph.COMPASS, Color(0xFF315547), Modifier.size(22.dp))
        }
        for (marker in map.markers) {
            Box(
                Modifier.offset(maxWidth * marker.position.x - 22.dp, maxHeight * marker.position.y - 36.dp)
                    .size(44.dp).semantics { contentDescription = marker.title }
                    .clickable(role = Role.Button) { onMonumentClick(marker.card) },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painterResource(R.drawable.city_map_pin),
                    contentDescription = null,
                    modifier = Modifier.size(23.dp, 28.dp),
                    contentScale = ContentScale.FillBounds,
                )
            }
        }
        map.routePoints.firstOrNull()?.let { start ->
            Text(
                map.routeLabel,
                Modifier.offset(maxWidth * start.x - 68.dp, (maxHeight * start.y + 12.dp).coerceAtMost(maxHeight - 42.dp))
                    .background(Card, RoundedCornerShape(5.dp)).padding(horizontal = 18.dp, vertical = 5.dp),
                color = Muted, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium,
            )
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 20.dp, end = 24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("© OpenStreetMap contributors", color = Muted, fontSize = 10.sp, lineHeight = 13.sp)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(Modifier.size(62.dp, 7.dp)) {
                    val bar = Path().apply {
                        moveTo(0f, 0f); lineTo(0f, size.height * .8f); lineTo(size.width, size.height * .8f); lineTo(size.width, 0f)
                    }
                    drawPath(bar, Muted, style = Stroke(width = 1.dp.toPx()))
                }
                Text("50 м", color = Muted, fontSize = 10.sp, lineHeight = 13.sp)
            }
        }
    }
}

@Composable
internal fun ColumnScope.SheetHandle() {
    Box(Modifier.align(Alignment.CenterHorizontally).size(34.dp, 4.dp).background(Border, RoundedCornerShape(2.dp)))
}

@Composable
internal fun MonumentYears(built: Int?, builtEnd: Int?, dismantled: Int?) {
    if (built == null && dismantled == null) return
    Row(Modifier.fillMaxWidth()) {
        if (built != null) {
            val date = if (builtEnd != null && builtEnd != built) "$built–$builtEnd" else built.toString()
            MonumentYear(date, "Постройка", Modifier.fillMaxWidth(.53f))
        }
        if (dismantled != null) MonumentYear(dismantled.toString(), "Год утраты")
    }
}

@Composable
private fun MonumentYear(year: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(year, color = Ink, fontSize = 25.sp, lineHeight = 30.sp, fontFamily = GuideHeadingFont, fontWeight = FontWeight.Bold)
        Text(label, Modifier.padding(top = 4.dp), color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

@Composable
private fun MonumentDetails(
    monument: Monument,
    onBack: () -> Unit,
    onAr: () -> Unit,
    onSource: () -> Unit,
    onQuest: (() -> Unit)?,
) {
    GuidePage("Об объекте", onBack) {
        Spacer(Modifier.height(21.dp))
        val context = monument.ensemble.ifBlank { monument.subtitle }
        if (context.isNotBlank()) Text(context, color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(7.dp))
        Text(monument.title, color = Ink, fontSize = 35.sp, lineHeight = 41.sp, fontFamily = GuideHeadingFont, fontWeight = FontWeight.Bold, letterSpacing = (-1.05).sp)
        onQuest?.let {
            Spacer(Modifier.height(14.dp))
            GuideAction("Найди деталь", it, ActionStyle.OUTLINE, arrow = true, height = 50)
        }
        Spacer(Modifier.height(14.dp))
        CatalogPhoto(
            monument.thumbnail,
            Modifier.fillMaxWidth().aspectRatio(350f / 219f).clip(RoundedCornerShape(12.dp)),
            description = monument.title,
        )
        Spacer(Modifier.height(17.dp))
        MonumentYears(monument.builtYear, monument.builtYearEnd, monument.dismantledYear)
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = Border)
        Spacer(Modifier.height(16.dp))
        Text(monument.description, color = Muted, fontSize = 15.sp, lineHeight = 22.sp)
        Spacer(Modifier.height(34.dp))
        Row(Modifier.padding(start = 13.dp), horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Box(Modifier.size(36.dp).background(Color(0xFFE3EEE1), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                GuideGlyph(Glyph.PIN, Color(0xFF315547), Modifier.size(19.dp))
            }
            Column(Modifier.padding(top = 1.dp)) {
                Text(monument.address, color = Ink, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                monument.hint?.let { hint ->
                    Text(hint, Modifier.padding(top = 5.dp), color = Muted, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        Spacer(Modifier.weight(1f))
        GuideAction("Смотреть в AR", onAr, ActionStyle.ACCENT, Glyph.SCAN,
            arrow = monument.hasArModel, radius = 16, enabled = monument.hasArModel)
        if (!monument.hasArModel) {
            Text("AR-модель пока недоступна.", Modifier.padding(top = 8.dp), color = Muted, fontSize = 13.sp)
        }
        if (monument.hasReconstructionSource) {
            Spacer(Modifier.height(10.dp))
            GuideAction("Как восстановили облик", onSource, ActionStyle.OUTLINE, icon = Glyph.DOCUMENT, height = 50)
        }
    }
}
