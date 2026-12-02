package ru.winterunivercity.throughtheages

import android.util.Log
import android.view.Surface
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.romainguy.kotlin.math.Float4
import dev.romainguy.kotlin.math.Mat4
import io.github.sceneview.SceneView
import io.github.sceneview.SurfaceType
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.node.Node
import io.github.sceneview.rememberCameraNode
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberView
import kotlinx.coroutines.CancellationException
import org.opencv.android.OpenCVLoader

@Composable
internal fun MarkerArScene(
    model: ChurchModel,
    onStatus: (String) -> Unit,
    interaction: DetailInteraction? = null,
) {
    val visual = model.useVisualAnchor
    val anchor = if (visual) null else requireNotNull(model.marker)
    val context = LocalContext.current
    val activityView = LocalView.current
    val displayRotation = when (activityView.display?.rotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }
    val supported = remember { OpenCVLoader.initLocal() }
    val engine = rememberEngine()
    val loader = rememberModelLoader(engine)
    val cameraNode = rememberCameraNode(engine) {
        position = Position(0f)
        rotation = Rotation(0f)
    }
    val loaded by produceState<Result<ModelInstance>?>(null, loader, model.url) {
        try {
            value = Result.success(checkNotNull(loader.loadGuideModel(context, model)))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("MarkerAr", "Could not load model", error)
            value = Result.failure(error)
        }
    }
    var frame by remember { mutableStateOf<MarkerFrame?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(model, supported, displayRotation) {
        cameraError = null
        val camera = if (supported) {
            MarkerCamera(context, anchor, visual, displayRotation, { frame = it }, {
                frame = null
                cameraError = it
            }).also { it.start() }
        } else null
        onPauseOrDispose {
            camera?.close()
            frame = null
        }
    }

    val current = frame
    val status = when {
        !supported -> "Распознавание по камере недоступно на этом устройстве."
        cameraError != null -> cameraError.orEmpty()
        current == null -> "Открываем заднюю камеру…"
        loaded?.isFailure == true -> "Не удалось загрузить 3D-модель."
        current.transform == null && visual -> "Держите в кадре красную дверь и несколько окон белого здания."
        current.transform == null -> "Наведите камеру на метку № ${anchor?.id} и держите её в кадре."
        loaded == null -> "Загружаем 3D-модель…"
        visual -> "Фасад распознан · пробное положение, без обмера фундамента."
        else -> "Реконструкция 1:1 · Держите метку в кадре."
    }
    SideEffect { onStatus(status) }
    if (current == null) return
    val parentNode = remember { arrayOfNulls<Node>(1) }
    val modelInstance = loaded?.getOrNull()
    val cameraImage = remember(current.bitmap) { current.bitmap.asImageBitmap() }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val aspect = current.bitmap.width.toFloat() / current.bitmap.height
        val previewWidth = minOf(maxWidth, maxHeight * aspect)
        val previewHeight = previewWidth / aspect
        val viewport = Modifier.size(previewWidth, previewHeight)
        Image(cameraImage, contentDescription = null, modifier = viewport, contentScale = ContentScale.FillBounds)
        if (modelInstance != null) {
            val view = rememberView(engine)
            val gestures = rememberDetailGestures(engine, view, modelInstance, interaction, current.transform != null)
            SceneView(
                modifier = viewport,
                engine = engine,
                modelLoader = loader,
                view = view,
                onGestureListener = gestures,
                surfaceType = SurfaceType.TextureSurface,
                isOpaque = false,
                cameraNode = cameraNode,
                cameraManipulator = null,
                autoCenterContent = false,
                onFrame = {
                    cameraNode.camera.setCustomProjection(current.projection, MARKER_NEAR, MARKER_FAR)
                    val pose = current.transform
                    val node = parentNode[0]
                    if (node != null) {
                        node.isVisible = pose != null
                        if (pose != null) {
                            node.transform = Mat4(
                                Float4(pose[0], pose[1], pose[2], pose[3]),
                                Float4(pose[4], pose[5], pose[6], pose[7]),
                                Float4(pose[8], pose[9], pose[10], pose[11]),
                                Float4(pose[12], pose[13], pose[14], pose[15]),
                            )
                        }
                    }
                },
            ) {
                val bounds = modelInstance.asset.boundingBox
                Node(isVisible = false, apply = { parentNode[0] = this }) {
                    Node(
                        position = if (visual) Position(0f, 0f, 6f)
                            else Position(checkNotNull(anchor).rightMeters, anchor.upMeters, anchor.outwardMeters),
                        rotation = Rotation(0f, anchor?.yawDegrees ?: 0f, 0f),
                    ) {
                        ModelNode(
                            modelInstance = modelInstance,
                            autoAnimate = false,
                            position = Position(-bounds.center[0], bounds.halfExtent[1] - bounds.center[1], -bounds.center[2]),
                        )
                    }
                }
            }
        }
    }
}
