package ru.winterunivercity.throughtheages

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import com.google.android.filament.Engine
import com.google.android.filament.View
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.model.renderableEntities
import io.github.sceneview.rememberMaterialLoader
import io.github.sceneview.rememberOnGestureListener

internal data class DetailInteraction(
    val taskId: String?,
    val highlightedPart: String?,
    val onPick: (String) -> Unit,
)

@Composable
internal fun rememberDetailGestures(
    engine: Engine,
    view: View,
    model: ModelInstance?,
    interaction: DetailInteraction?,
    visible: Boolean,
): io.github.sceneview.gesture.GestureDetector.OnGestureListener? {
    if (model == null || interaction == null) return null

    val parts = remember(model) { model.renderableEntities.associateWith { model.asset.getName(it) } }
    val current by rememberUpdatedState(interaction)
    val canPick by rememberUpdatedState(visible)
    val handler = remember { Handler(Looper.getMainLooper()) }
    val active = remember(model, view) { booleanArrayOf(false) }
    DisposableEffect(active) {
        active[0] = true
        onDispose { active[0] = false }
    }

    val materialLoader = rememberMaterialLoader(engine)
    val highlight = remember(materialLoader) { materialLoader.createColorInstance(Color(0xFFFFC541)) }
    DisposableEffect(engine, parts, highlight, interaction.highlightedPart) {
        val selected = interaction.highlightedPart
        val renderables = engine.renderableManager
        val materials = if (selected == null) emptyMap() else parts.filterValues { it == selected }.keys
            .filter { renderables.getInstance(it) != 0 }
            .associateWith { entity ->
                val instance = renderables.getInstance(entity)
                List(renderables.getPrimitiveCount(instance)) { index ->
                    renderables.getMaterialInstanceAt(instance, index).also {
                        renderables.setMaterialInstanceAt(instance, index, highlight)
                    }
                }
            }
        onDispose {
            materials.forEach { (entity, original) ->
                val instance = renderables.getInstance(entity)
                if (instance != 0) {
                    original.forEachIndexed { index, material ->
                        renderables.setMaterialInstanceAt(instance, index, material)
                    }
                }
            }
        }
    }

    return rememberOnGestureListener(onSingleTapUp = { event, _ ->
        val task = current.taskId
        if (canPick && task != null) {
            val viewport = view.viewport
            val x = event.x.toInt()
            val y = viewport.height - 1 - event.y.toInt()
            if (x in 0 until viewport.width && y in 0 until viewport.height) {
                // Query the rendered mesh instead of its bounding box.
                view.pick(x, y, handler) { result ->
                    if (active[0] && canPick && current.taskId == task) {
                        parts[result.renderable]?.let(current.onPick)
                    }
                }
            }
        }
    })
}
