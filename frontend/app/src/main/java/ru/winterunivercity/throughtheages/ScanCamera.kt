package ru.winterunivercity.throughtheages

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.ar.core.ArCoreApk

@Composable
internal fun CameraRequestSheet(
    path: String,
    api: GuideApi,
    onDismiss: () -> Unit,
    onCamera: (ArGuide) -> Unit,
    onPreview: (ArGuide, ChurchModel) -> Unit,
    onWithoutCamera: (ArGuide) -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var denied by rememberSaveable(path) { mutableStateOf(false) }
    var cameraGranted by rememberSaveable(path) { mutableStateOf(false) }
    var localRequested by rememberSaveable(path) { mutableStateOf(false) }
    var markerRequested by rememberSaveable(path) { mutableStateOf(false) }
    val permissions = arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    fun permitted() = (if (markerRequested) arrayOf(Manifest.permission.CAMERA) else permissions).all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        val granted = permitted()
        denied = !granted
        cameraGranted = granted
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(
            Modifier.matchParentSize().background(Scrim)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        )
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = maxHeight)
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(Card)
                .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                .verticalScroll(rememberScrollState())
                .padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 6.dp),
        ) {
            SheetHandle()
            Spacer(Modifier.height(12.dp))
            Box(Modifier.size(52.dp).background(PaleYellow, androidx.compose.foundation.shape.CircleShape),
                contentAlignment = Alignment.Center) {
                GuideGlyph(Glyph.CAMERA, Ink, Modifier.size(25.dp))
            }
            Spacer(Modifier.height(23.dp))
            GuideData(path, onDismiss, api::ar, modal = true) { guide ->
                val availability by produceState<ArCoreApk.Availability?>(null, context, guide.model) {
                    if (guide.model != null) ArCoreApk.getInstance().checkAvailabilityAsync(context) { value = it }
                }
                fun openCamera() {
                    val model = guide.model ?: return
                    onCamera(guide.copy(model = model.copy(localPlacement = localRequested, useMarker = markerRequested)))
                }
                fun requestCamera(local: Boolean) {
                    markerRequested = false
                    localRequested = local
                    if (permitted()) openCamera() else launcher.launch(permissions)
                }
                LaunchedEffect(guide, cameraGranted) {
                    if (cameraGranted) {
                        cameraGranted = false
                        openCamera()
                    }
                }
                Text(
                    "Откройте камеру", color = Ink, fontSize = 31.sp, lineHeight = 38.sp,
                    letterSpacing = (-.6).sp, fontFamily = GuideHeadingFont, fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(14.dp))
                val canOpen = guide.model?.site != null && availability?.isSupported == true
                val instruction = when {
                    guide.model == null -> "3D-модель этого памятника недоступна."
                    guide.model.site == null -> "Для этого места точка показа ещё не задана. Доступно сравнение эпох."
                    availability == null -> "Проверяем поддержку AR…"
                    !canOpen && guide.model.marker != null -> "На этом устройстве можно открыть реконструкцию по метке у памятника."
                    !canOpen -> "AR недоступна на этом устройстве. Можно сравнить эпохи без камеры."
                    !BuildConfig.GEOSPATIAL_CONFIGURED -> "Реконструкция привязывается по спутникам и компасу. Для этого нужно точное местоположение."
                    else -> "Рядом с памятником осмотрите окрестности через камеру. Для привязки Google ARCore использует данные камеры и точное местоположение."
                }
                Text(instruction, color = Muted, fontSize = 15.sp, lineHeight = 22.sp)
                Spacer(Modifier.height(27.dp))
                if (canOpen) {
                    Text("Как Google обрабатывает данные", modifier = Modifier.clickable {
                        uriHandler.openUri("https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data")
                    }, color = Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    if (denied) {
                        Text("Разрешите камеру и точное местоположение в настройках или продолжите без камеры.", color = Muted, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    val hasPermission = permitted()
                    GuideAction(
                        if (hasPermission) "Открыть камеру" else "Продолжить в AR",
                        { requestCamera(!BuildConfig.GEOSPATIAL_CONFIGURED) },
                        style = ActionStyle.ACCENT, icon = Glyph.CAMERA, arrow = true, radius = 16,
                    )
                    if (BuildConfig.GEOSPATIAL_CONFIGURED) {
                        GuideAction("По спутникам без интернета", { requestCamera(true) }, ActionStyle.OUTLINE)
                    }
                }
                if (guide.model?.marker != null) {
                    GuideAction("Открыть по метке", {
                        markerRequested = true
                        if (permitted()) openCamera() else launcher.launch(arrayOf(Manifest.permission.CAMERA))
                    }, ActionStyle.OUTLINE, icon = Glyph.CAMERA)
                    if (denied && markerRequested) {
                        Text("Разрешите доступ к камере в настройках.", color = Muted, fontSize = 13.sp)
                    }
                }
                guide.model?.let { model ->
                    Spacer(Modifier.height(10.dp))
                    GuideAction("Открыть 3D · ${model.label}", { onPreview(guide, model) }, ActionStyle.OUTLINE, radius = 16, height = 49)
                    if (model.asset == "models/Lazarus_1862_AR_metric_estimate.glb") {
                        Spacer(Modifier.height(8.dp))
                        val medieval = model.copy(asset = "models/Lazarus_1461_metric.glb", label = "1461 год")
                        GuideAction("Открыть 3D · 1461 год", { onPreview(guide, medieval) }, ActionStyle.OUTLINE, radius = 16, height = 49)
                    }
                }
                Spacer(Modifier.height(10.dp))
                GuideAction("Смотреть без камеры", { onWithoutCamera(guide) }, ActionStyle.OUTLINE, radius = 16, height = 49)
                Spacer(Modifier.height(6.dp))
                GuideAction("Вернуться к памятнику", onDismiss, ActionStyle.PLAIN, height = 44)
            }
        }
    }
}
