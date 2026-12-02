package ru.winterunivercity.throughtheages

import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.saveable.rememberSaveable
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.exceptions.DeadlineExceededException
import com.google.ar.core.ResolveAnchorOnTerrainFuture
import com.google.ar.core.TrackingState
import io.github.sceneview.ar.scene.SceneUnderstanding
import com.google.ar.core.exceptions.NotTrackingException
import io.github.sceneview.ar.ARSceneView
import android.location.Location
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Scale
import io.github.sceneview.rememberOnGestureListener
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberARView
import io.github.sceneview.rememberModelLoader
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.atan2
import kotlin.math.abs
import kotlinx.coroutines.CancellationException

@Composable
internal fun ChurchArScreen(
    title: String,
    model: ChurchModel,
    onBack: () -> Unit,
    onWithoutCamera: () -> Unit,
) {
    var status by remember(model) { mutableStateOf("Загружаем 3D-модель…") }
    var local by rememberSaveable(model.url) { mutableStateOf(model.localPlacement || !BuildConfig.GEOSPATIAL_CONFIGURED) }
    var cameraOverlay by rememberSaveable(model.url) { mutableStateOf(model.useCameraOverlay) }
    val manual = remember(model) { if (model.manualPlacement) ManualPlacementControls() else null }
    var adjusting by rememberSaveable(model.url) { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
        val compact = maxHeight < 660.dp || maxWidth < 360.dp
        val controlsMaxHeight = maxHeight * .54f
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                ChurchCameraScene(
                    model, local, onFallback = { if (manual != null) cameraOverlay = true else local = true },
                    onStatus = { status = it }, manual = manual, cameraOverlay = cameraOverlay,
                )
                CameraHeaderShade()
                Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    GuideHeader(title, onBack, dark = true)
                }
                model.site?.takeUnless { manual != null }?.let { site ->
                    ArMiniMap(site, compact, Modifier.align(Alignment.BottomEnd).padding(12.dp))
                }
            }
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(Night).windowInsetsPadding(WindowInsets.navigationBars)
                    .heightIn(max = controlsMaxHeight).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(if (manual == null) "Реконструкция в AR" else "Ручное размещение", color = OnNight, fontFamily = GuideHeadingFont, fontSize = 22.sp)
                Text(status, color = NightText, fontSize = 14.sp, lineHeight = 20.sp)
                if (manual != null) {
                    if (adjusting) {
                        ManualPlacementSliders(manual, cameraOverlay)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { adjusting = !adjusting }) {
                            Text(if (adjusting) "Скрыть настройку" else "Размер и поворот", color = OnNight)
                        }
                        TextButton(onClick = manual::reset) { Text("Сбросить", color = OnNight) }
                    }
                    if (!cameraOverlay && (adjusting || manual.hint != null)) {
                        GuideAction("Привязать по деталям пола", { manual.reset(); cameraOverlay = true },
                            ActionStyle.DARK_OUTLINE, height = 44)
                    }
                }
                if (manual == null && !model.useMarker && !model.useVisualAnchor && !local) GuideAction("Привязка без интернета", { local = true }, ActionStyle.DARK_OUTLINE)
                GuideAction("Смотреть без камеры", onWithoutCamera, ActionStyle.DARK_OUTLINE)
            }
        }
    }
}

@Composable
internal fun ChurchCameraScene(
    model: ChurchModel,
    local: Boolean,
    onFallback: () -> Unit,
    onStatus: (String) -> Unit,
    interaction: DetailInteraction? = null,
    manual: ManualPlacementControls? = null,
    cameraOverlay: Boolean = false,
) {
    if (model.useMarker || model.useVisualAnchor || cameraOverlay) {
        MarkerArScene(model, onStatus, interaction, manual = manual.takeIf { cameraOverlay })
    } else key(model, local) {
        ChurchArScene(model, local, onFallback, onStatus, interaction, manual)
    }
}

@Composable
private fun ChurchArScene(
    model: ChurchModel,
    local: Boolean,
    onFallback: () -> Unit,
    onStatus: (String) -> Unit,
    interaction: DetailInteraction?,
    manual: ManualPlacementControls?,
) {
    val engine = rememberEngine()
    val loader = rememberModelLoader(engine)
    val context = LocalContext.current
    val loaded by produceState<Result<ModelInstance>?>(null, loader, model.url) {
        value = try {
            Result.success(checkNotNull(loader.loadGuideModel(context, model)))
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.w("ChurchAr", "Could not load ${model.url}", exception)
            Result.failure(exception)
        }
    }
    val instance = loaded?.getOrNull()
    var sessionError by remember(model) { mutableStateOf<Exception?>(null) }
    var anchor by remember(model) { mutableStateOf<Anchor?>(null) }
    val site = model.site
    if (site == null && manual == null) return
    val positioning = remember(site, local, manual) {
        if (local && manual == null && site != null) LocalPlacement(context, site) else null
    }
    val placementFrame = remember { arrayOfNulls<Frame>(1) }
    var facingYaw by remember { mutableFloatStateOf(0f) }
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
        manual?.hint != null -> manual.hint.orEmpty()
        else -> message
    }
    SideEffect { onStatus(status) }
    DisposableEffect(Unit) {
        onDispose { pending?.cancel() }
    }
    if (manual != null) {
        LaunchedEffect(manual.resetCount) {
            anchor?.detach()
            anchor = null
            visible = false
        }
    }
    if (instance == null || sessionError != null) return
    val bounds = remember(instance) { instance.asset.boundingBox }
    val offset = Position(-bounds.center[0], bounds.halfExtent[1] - bounds.center[1], -bounds.center[2])
    val overlayBuilding = manual != null || site?.overlaysExistingBuilding == true
    val distance = remember { FloatArray(1) }
    val view = rememberARView(engine)
    val gestures = if (manual == null) rememberDetailGestures(engine, view, instance, interaction, visible)
    else rememberOnGestureListener(onSingleTapConfirmed = tap@{ tap, _ ->
        val frame = placementFrame[0]
        if (frame == null) {
            manual.hint = "Дождитесь, пока камера начнёт отслеживать поверхность."
            return@tap
        }
        try {
            val camera = frame.camera.pose
            val hit = frame.hitTest(tap.x, tap.y).filter {
                val plane = it.trackable as? Plane
                plane?.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                    plane.subsumedBy == null && plane.trackingState == TrackingState.TRACKING &&
                    plane.isPoseInPolygon(it.hitPose) && camera.ty() - it.hitPose.ty() in 0.35f..2.6f
            }.minByOrNull { abs(camera.ty() - it.hitPose.ty() - manual.cameraHeight) }
            if (hit != null) {
                // Use the detected contact position with ARCore's gravity-aligned world axes.
                val position = hit.hitPose
                val next = hit.trackable.createAnchor(Pose.makeTranslation(position.tx(), position.ty(), position.tz()))
                facingYaw = Math.toDegrees(atan2(camera.tx() - position.tx(), camera.tz() - position.tz()).toDouble()).toFloat()
                anchor?.detach()
                anchor = next
                manual.hint = null
            } else {
                manual.hint = "В этой точке пол не обнаружен. Переместите камеру и коснитесь подсвеченной поверхности."
            }
        } catch (_: NotTrackingException) {
        } catch (_: DeadlineExceededException) {
        }
    })
    ARSceneView(
        modifier = Modifier.fillMaxSize(),
        engine = engine,
        modelLoader = loader,
        view = view,
        onGestureListener = gestures,
        planeRenderer = manual != null && anchor == null,
        planeFindingMode = if (manual != null) Config.PlaneFindingMode.HORIZONTAL else Config.PlaneFindingMode.DISABLED,
        geospatialMode = if (local || manual != null) Config.GeospatialMode.DISABLED else Config.GeospatialMode.ENABLED,
        sceneUnderstanding = SceneUnderstanding(occlusion = !overlayBuilding, planeVisualization = manual != null && anchor == null),
        depthMode = if (overlayBuilding) Config.DepthMode.DISABLED else Config.DepthMode.AUTOMATIC,
        onSessionFailed = {
            Log.w("ChurchAr", "AR session failed (local=$local)", it)
            if (manual != null || !local) onFallback() else sessionError = it
        },
        onSessionPaused = {
            visible = false
            placementFrame[0] = null
        },
        onSessionUpdated = update@{ session, frame ->
            if (manual != null) {
                placementFrame[0] = frame.takeIf { it.camera.trackingState == TrackingState.TRACKING }
                visible = placementFrame[0] != null && anchor?.trackingState == TrackingState.TRACKING
                message = when {
                    visible -> "Коснитесь другой точки, чтобы переместить модель."
                    anchor != null -> "Восстанавливаем привязку. Плавно наведите камеру на знакомый участок."
                    else -> "Плавно наведите камеру на землю или пол и коснитесь найденной поверхности."
                }
                return@update
            }
            visible = false
            val placementSite = checkNotNull(site)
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
            Location.distanceBetween(pose.latitude, pose.longitude, placementSite.latitude, placementSite.longitude, distance)
            if (distance[0] > 100) {
                message = "Подойдите к месту реконструкции на расстояние до 100 м."
                return@update
            }
            if (pose.horizontalAccuracy > 3 || pose.orientationYawAccuracy > 8) {
                message = "Уточняем положение. Плавно поверните камеру к деталям окружающих зданий."
                return@update
            }
            try {
                if (anchor == null) {
                    val angle = Math.toRadians(-placementSite.heading) / 2
                    val request = pending ?: earth.resolveAnchorOnTerrainAsync(
                        placementSite.latitude, placementSite.longitude, placementSite.height, 0f, sin(angle).toFloat(), 0f, cos(angle).toFloat(), null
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
                    placementSite.condition == "ruins" -> "Реконструкция на месте сохранившихся фрагментов · ${model.label}"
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
                if (manual != null) {
                    Node(rotation = Rotation(0f, facingYaw + manual.yaw, 0f), scale = Scale(manual.scale), isVisible = visible) {
                        ModelNode(modelInstance = instance, autoAnimate = false, position = offset)
                    }
                } else {
                    ModelNode(isVisible = visible, modelInstance = instance, autoAnimate = false, position = offset)
                }
            }
        }
    }
}
