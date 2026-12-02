package ru.winterunivercity.throughtheages

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val MaxPhotoZoom = 6f

@Composable
internal fun ComparisonPhotoScreen(path: String, title: String, onBack: () -> Unit) {
    val photo = rememberCatalogPhoto(path)
    val painter = photo.painter
    var zoom by remember(path) { mutableFloatStateOf(1f) }
    var offset by remember(path) { mutableStateOf(Offset.Zero) }

    Column(Modifier.fillMaxSize().background(Night)) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            GuideHeader(title, onBack, dark = true)
        }
        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f).clipToBounds(),
            contentAlignment = Alignment.Center,
        ) {
            if (painter == null) {
                if (photo.loading) CircularProgressIndicator(color = Yellow)
                else Text("Изображение недоступно", color = OnNight)
            } else {
                val viewport = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
                val intrinsic = painter.intrinsicSize
                val fitted = if (intrinsic.isSpecified && intrinsic.width > 0 && intrinsic.height > 0) {
                    val fit = minOf(viewport.width / intrinsic.width, viewport.height / intrinsic.height)
                    Size(intrinsic.width * fit, intrinsic.height * fit)
                } else viewport
                val center = Offset(viewport.width / 2f, viewport.height / 2f)
                fun changeZoom(factor: Float, focus: Offset = center, pan: Offset = Offset.Zero) {
                    val nextZoom = (zoom * factor).coerceIn(1f, MaxPhotoZoom)
                    val relativeFocus = focus - center
                    val nextOffset = relativeFocus + (offset - relativeFocus) * (nextZoom / zoom) + pan
                    val maxX = ((fitted.width * nextZoom - viewport.width) / 2f).coerceAtLeast(0f)
                    val maxY = ((fitted.height * nextZoom - viewport.height) / 2f).coerceAtLeast(0f)
                    offset = Offset(nextOffset.x.coerceIn(-maxX, maxX), nextOffset.y.coerceIn(-maxY, maxY))
                    zoom = nextZoom
                }
                LaunchedEffect(viewport, fitted) { changeZoom(1f) }
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(viewport, fitted) {
                            detectTransformGestures { centroid, pan, scale, _ -> changeZoom(scale, centroid, pan) }
                        }
                        .pointerInput(viewport, fitted) {
                            detectTapGestures(onDoubleTap = { point ->
                                changeZoom(if (zoom > 1f) 1f / zoom else 2f, point)
                            })
                        },
                ) {
                    Image(
                        painter, title,
                        Modifier.fillMaxSize().graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            translationX = offset.x
                            translationY = offset.y
                        },
                        contentScale = ContentScale.Fit,
                    )
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(12.dp).background(Night),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(
                        onClick = { changeZoom(1f / 1.5f) },
                        enabled = zoom > 1f,
                        modifier = Modifier.semantics { contentDescription = "Уменьшить" },
                    ) { Text("−", color = if (zoom > 1f) OnNight else NightText, fontSize = 23.sp) }
                    TextButton(
                        onClick = { changeZoom(1.5f) },
                        enabled = zoom < MaxPhotoZoom,
                        modifier = Modifier.semantics { contentDescription = "Увеличить" },
                    ) { Text("+", color = if (zoom < MaxPhotoZoom) OnNight else NightText, fontSize = 23.sp) }
                }
            }
        }
    }
}
