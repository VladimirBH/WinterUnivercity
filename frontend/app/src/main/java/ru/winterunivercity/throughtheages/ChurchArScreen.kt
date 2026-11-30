package ru.winterunivercity.throughtheages

import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.saveable.rememberSaveable
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
import io.github.sceneview.SceneView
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
    preview: Boolean = false,
) {
    var status by remember(model) { mutableStateOf("Загружаем 3D-модель…") }
    var local by rememberSaveable(model.asset) { mutableStateOf(model.localPlacement || !BuildConfig.GEOSPATIAL_CONFIGURED) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
        val compact = maxHeight < 660.dp || maxWidth < 360.dp
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (model.useMarker && !preview) {
                    MarkerArScene(model, onStatus = { status = it })
                } else key(model, local) { ChurchArScene(model, local, preview, onFallback = { local = true }, onStatus = { status = it }) }
                CameraHeaderShade()
                Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    GuideHeader(title, onBack, dark = true)
                }
                if (!preview) model.site?.let { site ->
                    ArMiniMap(site, compact, Modifier.align(Alignment.BottomEnd).padding(12.dp))
                }
            }
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(Night).windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Размещение храма", color = OnNight, fontFamily = GuideHeadingFont, fontSize = 22.sp)
                Text(status, color = NightText, fontSize = 14.sp, lineHeight = 20.sp)
                if (!preview && !model.useMarker && !local) GuideAction("Привязка без интернета", { local = true }, ActionStyle.DARK_OUTLINE)
                GuideAction("Смотреть без камеры", onWithoutCamera, ActionStyle.DARK_OUTLINE)
            }
        }
    }
}

@Composable
private fun ChurchArScene(model: ChurchModel, local: Boolean, preview: Boolean, onFallback: () -> Unit, onStatus: (String) -> Unit) {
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
    if (preview) {
        SideEffect {
            onStatus(when {
                loaded?.isFailure == true -> "Не удалось загрузить 3D-модель."
                instance == null -> "Загружаем 3D-модель…"
                else -> "${model.label} · Проведите пальцем, чтобы повернуть модель."
            })
        }
        if (instance != null) {
            SceneView(modifier = Modifier.fillMaxSize(), engine = engine, modelLoader = loader) {
                ModelNode(modelInstance = instance, autoAnimate = false, scaleToUnits = 1.5f, centerOrigin = Position(0f))
            }
        }
        return
    }

    var sessionError by remember(model) { mutableStateOf<Exception?>(null) }
    var anchor by remember(model) { mutableStateOf<Anchor?>(null) }
    val site = model.site ?: return
    val context = LocalContext.current
    val positioning = remember(site, local) { if (local) LocalPlacement(context, site) else null }
    LifecycleResumeEffect(positioning) {
        positioning?.start()
        onPauseOrDispose { positioning?.stop() }
    }
    var pending by remember { mutableStateOf<ResolveAnchorOnTerrainFuture?>(null) }
    var message by remember { mutableStateOf("Определяем местоположение…") }
    var visible by remember { mutableStateOf(false) }
    val status = when {
        loaded?.isFailure == true -> "Не удалось загрузить модель."
        instance == null -> "Загружаем реконструкцию…"
        sessionError != null -> "Не удалось запустить камеру ARCore (${sessionError?.javaClass?.simpleName}). Проверьте разрешение камеры и обновление сервисов Google Play для AR."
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
        geospatialMode = if (local) Config.GeospatialMode.DISABLED else Config.GeospatialMode.ENABLED,
        sceneUnderstanding = SceneUnderstanding(occlusion = !overlayBuilding, planeVisualization = false),
        depthMode = if (overlayBuilding) Config.DepthMode.DISABLED else Config.DepthMode.AUTOMATIC,
        onSessionFailed = {
            Log.w("ChurchAr", "AR session failed (local=$local)", it)
            if (local) sessionError = it else onFallback()
        },
        onSessionPaused = { visible = false },
        onSessionUpdated = update@{ session, frame ->
            visible = false
            if (positioning != null) {
                if (frame.camera.trackingState != TrackingState.TRACKING) {
                    message = "Локальная привязка · Плавно перемещайте камеру."
                    return@update
                }
                if (anchor == null) {
                    val pose = positioning.pose(frame.camera.pose)
                    if (pose != null) {
                        try { anchor = session.createAnchor(pose) } catch (_: NotTrackingException) { return@update }
                    }
                }
                visible = anchor?.trackingState == TrackingState.TRACKING
                message = if (visible) "Спутники и компас · Приблизительное положение · ${model.label}" else positioning.status
                return@update
            }
            val earth = session.earth
            if (earth == null || earth.earthState != Earth.EarthState.ENABLED) {
                onFallback()
                return@update
            }
            if (earth.trackingState != TrackingState.TRACKING || frame.camera.trackingState != TrackingState.TRACKING) {
                message = "Осмотрите здания вокруг, чтобы определить положение камеры."
                return@update
            }
            val pose = earth.cameraGeospatialPose
            Location.distanceBetween(pose.latitude, pose.longitude, site.latitude, site.longitude, distance)
            if (distance[0] > 100) {
                message = "Подойдите к храму, чтобы увидеть реконструкцию на месте."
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
                        onFallback()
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
                onFallback()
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
