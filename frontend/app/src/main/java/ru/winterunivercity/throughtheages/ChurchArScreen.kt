package ru.winterunivercity.throughtheages

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.ar.core.Anchor
import com.google.ar.core.Config
import com.google.ar.core.Earth
import com.google.ar.core.FutureState
import com.google.ar.core.ResolveAnchorOnTerrainFuture
import com.google.ar.core.TrackingState
import io.github.sceneview.ar.scene.SceneUnderstanding
import com.google.ar.core.exceptions.NotTrackingException
import io.github.sceneview.ar.ARSceneView
import android.location.Location
import io.github.sceneview.math.Position
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelLoader
import kotlin.math.sin
import kotlin.math.cos
import kotlinx.coroutines.CancellationException

@Composable
internal fun ChurchArScreen(
    title: String,
    model: ChurchModel,
    onBack: () -> Unit,
    onWithoutCamera: () -> Unit,
) {
    var status by remember(model) { mutableStateOf("Загружаем 3D-модель…") }
    Column(Modifier.fillMaxSize().background(Night)) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            ChurchArScene(model, onStatus = { status = it })
            CameraHeaderShade()
            Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 20.dp, vertical = 25.dp)) {
                GuideHeader(title, onBack, dark = true)
            }
        }
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Night).windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Размещение храма", color = OnNight, fontFamily = GuideHeadingFont, fontSize = 29.sp)
            Text(status, color = NightText, fontSize = 14.sp, lineHeight = 20.sp)
            GuideAction("Смотреть без камеры", onWithoutCamera, ActionStyle.DARK_OUTLINE)
        }
    }
}

@Composable
private fun ChurchArScene(model: ChurchModel, onStatus: (String) -> Unit) {
    val engine = rememberEngine()
    val loader = rememberModelLoader(engine)
    val loaded by produceState<Result<ModelInstance>?>(null, loader, model.asset) {
        value = try {
            Result.success(checkNotNull(loader.loadModelInstance(model.asset)))
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.w("ChurchAr", "Could not load ${model.asset}", exception)
            Result.failure(exception)
        }
    }
    val instance = loaded?.getOrNull()
    var sessionError by remember(model) { mutableStateOf<Exception?>(null) }
    var anchor by remember(model) { mutableStateOf<Anchor?>(null) }
    val site = model.site ?: return
    var pending by remember { mutableStateOf<ResolveAnchorOnTerrainFuture?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("Определяем местоположение…") }
    var visible by remember { mutableStateOf(false) }
    val status = when {
        loaded?.isFailure == true -> "Не удалось загрузить модель."
        instance == null -> "Загружаем реконструкцию…"
        sessionError != null -> "Геопространственный AR недоступен на устройстве."
        failure != null -> failure!!
        else -> message
    }
    SideEffect { onStatus(status) }
    DisposableEffect(Unit) {
        onDispose { pending?.cancel() }
    }
    if (instance == null || sessionError != null) return
    val bounds = remember(instance) { instance.asset.boundingBox }
    val offset = Position(-bounds.center[0], bounds.halfExtent[1] - bounds.center[1], -bounds.center[2])
    val overlayBuilding = site.condition == "builtOver" || site.condition == "surviving"
    val distance = remember { FloatArray(1) }
    ARSceneView(
        modifier = Modifier.fillMaxSize(),
        engine = engine,
        modelLoader = loader,
        planeRenderer = false,
        planeFindingMode = Config.PlaneFindingMode.DISABLED,
        geospatialMode = Config.GeospatialMode.ENABLED,
        sceneUnderstanding = SceneUnderstanding(occlusion = !overlayBuilding, planeVisualization = false),
        depthMode = if (overlayBuilding) Config.DepthMode.DISABLED else Config.DepthMode.AUTOMATIC,
        onSessionFailed = { sessionError = it },
        onSessionPaused = { visible = false },
        onSessionUpdated = update@{ session, frame ->
            if (failure != null) return@update
            visible = false
            val earth = session.earth
            if (earth == null || earth.earthState != Earth.EarthState.ENABLED) {
                message = "Геолокализация недоступна. Проверьте сеть и настройку ARCore API."
                return@update
            }
            if (earth.trackingState != TrackingState.TRACKING || frame.camera.trackingState != TrackingState.TRACKING) {
                message = "Осмотрите здания вокруг, чтобы определить положение камеры."
                return@update
            }
            val pose = earth.cameraGeospatialPose
            Location.distanceBetween(pose.latitude, pose.longitude, site.latitude, site.longitude, distance)
            if (distance[0] > 100) {
                message = "Подойдите к памятнику ближе чем на 100 м."
                return@update
            }
            if (pose.horizontalAccuracy > 3 || pose.orientationYawAccuracy > 8) {
                message = "Уточняем положение. Плавно поверните камеру к деталям окружающих зданий."
                return@update
            }
            try {
                if (anchor == null) {
                    val angle = Math.toRadians(-site.heading) / 2
                    val request = pending ?: earth.resolveAnchorOnTerrainAsync(
                        site.latitude, site.longitude, site.height, 0f, sin(angle).toFloat(), 0f, cos(angle).toFloat(), null
                    ).also { pending = it }
                    message = "Определяем высоту поверхности…"
                    if (request.state != FutureState.DONE) return@update
                    if (request.resultTerrainAnchorState != Anchor.TerrainAnchorState.SUCCESS) {
                        failure = "Не удалось определить поверхность в этой точке. Попробуйте открыть AR позже."
                        return@update
                    }
                    anchor = request.resultAnchor
                    pending = null
                }
                visible = anchor?.trackingState == TrackingState.TRACKING
                message = when {
                    !visible -> "Уточняем положение реконструкции…"
                    overlayBuilding -> "Реконструкция поверх современного вида · ${model.label}"
                    site.condition == "ruins" -> "Реконструкция на месте сохранившихся фрагментов · ${model.label}"
                    else -> "Исторический облик · ${model.label}"
                }
            } catch (_: NotTrackingException) {
                message = "Восстанавливаем геопространственную привязку…"
            } catch (error: RuntimeException) {
                Log.w("ChurchAr", "Terrain anchor resolution failed", error)
                failure = "Не удалось привязать модель к местности."
            }
        },
    ) {
        anchor?.let { placement ->
            AnchorNode(anchor = placement) {
                ModelNode(isVisible = visible, modelInstance = instance, autoAnimate = false, position = offset)
            }
        }
    }
}
