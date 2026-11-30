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
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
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
    Column(Modifier.fillMaxSize().background(Night)) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            ChurchArScene(model, preview, onStatus = { status = it })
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
private fun ChurchArScene(model: ChurchModel, preview: Boolean, onStatus: (String) -> Unit) {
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
    var message by remember(model) { mutableStateOf("Определяем местоположение…") }
    var pending by remember(model) { mutableStateOf<ResolveAnchorOnTerrainFuture?>(null) }
    var failed by remember(model) { mutableStateOf(false) }
    fun resetPlacement() {
        pending?.cancel()
        pending = null
        anchor?.detach()
        anchor = null
        failed = false
    }
    DisposableEffect(model) { onDispose { resetPlacement() } }
    val status = when {
        sessionError is UnavailableDeviceNotCompatibleException -> "Устройство не поддерживает геопривязку AR."
        sessionError != null -> "Не удалось запустить AR. Проверьте разрешения и сервисы Google Play для AR."
        loaded?.isFailure == true -> "Не удалось загрузить 3D-модель."
        instance == null -> "Загружаем 3D-модель…"
        else -> message
    }
    SideEffect { onStatus(status) }
    if (instance == null || sessionError != null) return

    val baseOffset = remember(instance) {
        val bounds = instance.asset.boundingBox
        val center = bounds.center
        Position(-center[0], bounds.halfExtent[1] - center[1], -center[2])
    }
    val site = model.placement
    val distance = remember { FloatArray(1) }
    ARSceneView(
        modifier = Modifier.fillMaxSize(),
        engine = engine,
        modelLoader = loader,
        planeRenderer = false,
        sessionConfiguration = { session, config ->
            if (session.isGeospatialModeSupported(Config.GeospatialMode.ENABLED)) {
                config.geospatialMode = Config.GeospatialMode.ENABLED
            }
        },
        onSessionUpdated = update@{ session, frame ->
            if (failed) return@update
            val earth = session.earth
            when {
                earth == null -> {
                    message = "Геопривязка недоступна на этом устройстве."
                    return@update
                }
                earth.earthState != Earth.EarthState.ENABLED -> {
                    message = "Сервис геопривязки недоступен. Проверьте интернет и настройки ARCore."
                    return@update
                }
                earth.trackingState != TrackingState.TRACKING || frame.camera.trackingState != TrackingState.TRACKING -> {
                    message = "Уточняем положение. Медленно осмотрите окружающие здания камерой."
                    return@update
                }
            }
            val pose = earth.cameraGeospatialPose
            Location.distanceBetween(pose.latitude, pose.longitude, site.latitude, site.longitude, distance)
            when {
                distance[0] > 100f -> message = "Подойдите ближе к отмеченному на карте месту храма."
                anchor != null -> message = if (anchor?.trackingState == TrackingState.TRACKING)
                    "${model.label} · Реконструкция на местности" else "Уточняем положение храма…"
                pose.horizontalAccuracy > 5.0 || pose.orientationYawAccuracy > 10.0 ->
                    message = "Уточняем положение. Направьте камеру на фасады вокруг вас."
                else -> try {
                    val request = pending
                    if (request == null) {
                        val halfAngle = Math.toRadians(-site.clockwiseDegreesFromNorth) / 2.0
                        pending = earth.resolveAnchorOnTerrainAsync(site.latitude, site.longitude,
                            site.metersAboveTerrain, 0f, sin(halfAngle).toFloat(), 0f, cos(halfAngle).toFloat(), null)
                        message = "Определяем уровень земли…"
                    } else if (request.state == FutureState.DONE) {
                        if (request.resultTerrainAnchorState == Anchor.TerrainAnchorState.SUCCESS) {
                            anchor = request.resultAnchor
                        } else {
                            failed = true
                            message = "Не удалось определить уровень земли. Откройте AR снова или продолжите без камеры."
                        }
                        pending = null
                    }
                } catch (_: NotTrackingException) {
                    message = "Уточняем положение…"
                } catch (error: Exception) {
                    Log.w("ChurchAr", "Terrain anchor failed", error)
                    failed = true
                    message = "Не удалось привязать храм к местности. Попробуйте открыть AR снова."
                }
            }
        },
        onSessionPaused = { resetPlacement() },
        onSessionFailed = { sessionError = it },
    ) {
        anchor?.let { placement ->
            AnchorNode(anchor = placement) {
                ModelNode(modelInstance = instance, autoAnimate = false, scaleToUnits = null, position = baseOffset)
            }
        }
    }
}
