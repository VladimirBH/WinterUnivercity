package ru.winterunivercity.throughtheages

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.sceneview.RenderQuality
import io.github.sceneview.SceneView
import io.github.sceneview.SurfaceType
import io.github.sceneview.math.Position
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.rememberCameraManipulator
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberView
import kotlinx.coroutines.CancellationException

@Composable
internal fun ReconstructionErasScreen(
    title: String,
    models: List<ChurchModel>,
    selected: ChurchModel?,
    onBack: () -> Unit,
    onSelect: (ChurchModel) -> Unit,
    onCamera: (ChurchModel) -> Unit,
    onManual: (ChurchModel) -> Unit,
    onModel: (ChurchModel) -> Unit,
    onComparison: () -> Unit,
) {
    GuidePage("Выбор эпохи", onBack) {
        Spacer(Modifier.height(20.dp))
        Text(title, color = Ink, fontSize = 30.sp, lineHeight = 36.sp, fontFamily = GuideHeadingFont, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        if (selected == null) {
            Text("Для этого объекта доступно сравнение по изображениям.", color = Muted)
        } else {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                for (model in models) {
                    val active = model.viewId == selected.viewId
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(active, role = Role.RadioButton, onClick = { onSelect(model) })
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = active, onClick = null)
                        Text(model.label, color = Ink)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            if (selected.site != null || selected.marker != null || selected.visualAnchor != null) {
                GuideAction("Смотреть в AR", { onCamera(selected) }, ActionStyle.ACCENT, Glyph.CAMERA, arrow = true)
                Spacer(Modifier.height(10.dp))
            }
            GuideAction("Разместить вручную", { onManual(selected) }, ActionStyle.OUTLINE, Glyph.CAMERA)
            Spacer(Modifier.height(10.dp))
            GuideAction("Смотреть без камеры", { onModel(selected) }, ActionStyle.OUTLINE, arrow = true)
        }
        Spacer(Modifier.height(10.dp))
        GuideAction("Сравнить эпохи", onComparison, ActionStyle.PLAIN)
    }
}

@Composable
internal fun ReconstructionModelScreen(title: String, model: ChurchModel, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
            GuideHeader("3D-реконструкция", onBack)
            Text("$title · ${model.label}", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 5.dp))
        }
        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f).background(Card),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.fillMaxWidth().height(minOf(maxHeight, maxWidth * 1.25f))) {
                ReconstructionScene(model)
            }
        }
        Text(
            "Проведите пальцем, чтобы повернуть модель. Меняйте масштаб двумя пальцами.",
            Modifier.padding(horizontal = 20.dp, vertical = 16.dp), color = Muted, fontSize = 14.sp,
        )
    }
}

@Composable
internal fun ReconstructionScene(model: ChurchModel, interaction: DetailInteraction? = null) {
    val context = LocalContext.current
    val engine = rememberEngine()
    val loader = rememberModelLoader(engine)
    val loaded by produceState<Result<ModelInstance>?>(null, loader, model.url) {
        value = try {
            Result.success(checkNotNull(loader.loadGuideModel(context, model)))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("Reconstruction", "Could not load ${model.url}", error)
            Result.failure(error)
        }
    }
    val instance = loaded?.getOrNull()
    if (instance == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (loaded == null) AppLoadingIndicator(Modifier.size(80.dp), "Загружаем 3D-модель")
            else Text("Не удалось открыть 3D-модель", color = Muted)
        }
        return
    }
    val view = rememberView(engine)
    val gestures = rememberDetailGestures(engine, view, instance, interaction, visible = true)
    SceneView(
        modifier = Modifier.fillMaxSize(),
        engine = engine,
        modelLoader = loader,
        view = view,
        onGestureListener = gestures,
        surfaceType = SurfaceType.TextureSurface,
        renderQuality = RenderQuality.Performance,
        isOpaque = false,
        cameraManipulator = rememberCameraManipulator(orbitHomePosition = Position(-2f, 0.8f, 3f)),
    ) {
        ModelNode(modelInstance = instance, autoAnimate = false, scaleToUnits = 2f)
    }
}
