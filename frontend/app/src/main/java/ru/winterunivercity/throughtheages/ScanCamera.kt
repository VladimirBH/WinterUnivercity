package ru.winterunivercity.throughtheages

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.ar.core.ArCoreApk

private enum class CameraMode { GEOSPATIAL, LOCAL, MARKER, VISUAL, MANUAL, CAMERA_OVERLAY }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CameraRequestSheet(
    model: ChurchModel,
    onDismiss: () -> Unit,
    onCamera: (ChurchModel) -> Unit,
    onWithoutCamera: () -> Unit,
    withoutCameraLabel: String = "Смотреть без камеры",
    startDefaultMode: Boolean = false,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val facade = model.visualAnchor
    val useFacadeByDefault = facade == FacadeAnchor.PETER_PAUL
    val startFacade = startDefaultMode && useFacadeByDefault && !model.manualPlacement
    var startedDefault by rememberSaveable(model.url) { mutableStateOf(false) }
    var requested by rememberSaveable(model.url) { mutableStateOf<CameraMode?>(null) }
    var denied by rememberSaveable(model.url) { mutableStateOf<CameraMode?>(null) }

    val availability by produceState<ArCoreApk.Availability?>(null, context, model.site, model.manualPlacement, startFacade) {
        if (!startFacade && (model.site != null || model.manualPlacement)) {
            ArCoreApk.getInstance().checkAvailabilityAsync(context) { value = it }
        }
    }
    val canLocate = model.site != null && availability?.isSupported == true

    fun open(mode: CameraMode) {
        onCamera(model.copy(
            localPlacement = mode == CameraMode.LOCAL,
            useMarker = mode == CameraMode.MARKER,
            useVisualAnchor = mode == CameraMode.VISUAL,
            manualPlacement = mode == CameraMode.MANUAL || mode == CameraMode.CAMERA_OVERLAY,
            useCameraOverlay = mode == CameraMode.CAMERA_OVERLAY,
        ))
    }
    fun permissions(mode: CameraMode) = if (mode == CameraMode.GEOSPATIAL || mode == CameraMode.LOCAL)
        arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        else arrayOf(Manifest.permission.CAMERA)
    fun permitted(mode: CameraMode) = permissions(mode).all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val mode = requested
        requested = null
        if (mode != null) {
            if (permitted(mode)) open(mode) else denied = mode
        }
    }
    fun request(mode: CameraMode) {
        denied = null
        if (permitted(mode)) open(mode) else {
            requested = mode
            launcher.launch(permissions(mode))
        }
    }
    val manualMode = if (availability?.isSupported == true) CameraMode.MANUAL else CameraMode.CAMERA_OVERLAY
    val defaultMode = when {
        model.manualPlacement -> availability?.let { manualMode }
        startFacade -> CameraMode.VISUAL
        else -> null
    }
    LaunchedEffect(defaultMode) {
        if (defaultMode != null && !startedDefault && denied == null) {
            startedDefault = true
            request(defaultMode)
        }
    }
    if ((startFacade || model.manualPlacement) && denied == null) return

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = Paper,
        contentColor = Ink,
        scrimColor = Scrim,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(44.dp).background(PaleYellow, CircleShape), contentAlignment = Alignment.Center) {
                    GuideGlyph(Glyph.CAMERA, Ink, Modifier.size(22.dp))
                }
                Text("Как посмотреть реконструкцию", Modifier.weight(1f).semantics { heading() },
                    color = Ink, fontSize = 25.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, fontFamily = GuideHeadingFont)
            }
            Spacer(Modifier.height(16.dp))
            val instruction = when {
                model.manualPlacement -> "Коснитесь нужной точки в кадре, чтобы поставить модель."
                useFacadeByDefault -> facade.instruction
                canLocate && BuildConfig.GEOSPATIAL_CONFIGURED -> "На месте направьте камеру на фасады. Google ARCore использует камеру и точное местоположение для привязки модели."
                canLocate -> "На месте разрешите камеру и точное местоположение. Модель появится по координатам объекта."
                facade != null -> facade.instruction
                model.marker != null -> "На месте наведите камеру на метку, чтобы увидеть реконструкцию."
                model.site != null && availability == null -> "Проверяем поддержку AR…"
                else -> "На этом устройстве можно изучить реконструкцию без камеры."
            }
            Text(instruction, color = Muted, fontSize = 15.sp, lineHeight = 21.sp)
            if (!model.manualPlacement && canLocate && BuildConfig.GEOSPATIAL_CONFIGURED) {
                TextButton(onClick = { uriHandler.openUri("https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data") }) {
                    Text("Как Google обрабатывает данные", color = Ink)
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (model.manualPlacement) {
                    GuideAction("Открыть камеру", { request(manualMode) }, ActionStyle.ACCENT, Glyph.CAMERA)
                }
                if (!model.manualPlacement && useFacadeByDefault) {
                    GuideAction("Открыть AR на месте", { request(CameraMode.VISUAL) }, ActionStyle.ACCENT, Glyph.CAMERA)
                }
                if (!model.manualPlacement && canLocate) {
                    GuideAction(if (useFacadeByDefault) "Использовать координаты" else "Открыть AR на месте", {
                        request(if (BuildConfig.GEOSPATIAL_CONFIGURED) CameraMode.GEOSPATIAL else CameraMode.LOCAL)
                    }, if (useFacadeByDefault) ActionStyle.OUTLINE else ActionStyle.ACCENT, Glyph.CAMERA)
                    if (BuildConfig.GEOSPATIAL_CONFIGURED) {
                        GuideAction("По спутникам без интернета", { request(CameraMode.LOCAL) }, ActionStyle.OUTLINE, Glyph.COMPASS)
                    }
                }
                if (!model.manualPlacement && facade == FacadeAnchor.LAZARUS) {
                    GuideAction("По фасаду · пробный режим", { request(CameraMode.VISUAL) },
                        if (canLocate) ActionStyle.OUTLINE else ActionStyle.ACCENT, Glyph.CAMERA)
                }
                if (!model.manualPlacement && model.marker != null) {
                    GuideAction("Сканировать метку", { request(CameraMode.MARKER) },
                        if (canLocate || model.visualAnchor != null) ActionStyle.OUTLINE else ActionStyle.ACCENT, Glyph.SCAN)
                }
                denied?.let { mode ->
                    val detail = if (permissions(mode).size == 1) "камере" else "камере и точному местоположению"
                    Text("Разрешите доступ к $detail в настройках телефона или выберите просмотр без камеры.",
                        color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = Border)
            Spacer(Modifier.height(16.dp))
            GuideAction(withoutCameraLabel, onWithoutCamera, ActionStyle.OUTLINE)
        }
    }
}
