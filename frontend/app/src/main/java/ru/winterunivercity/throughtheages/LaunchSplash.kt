package ru.winterunivercity.throughtheages

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun LaunchSplash(systemSplashExited: Boolean, onFinished: () -> Unit) {
    val reveal = remember { Animatable(0f) }
    val opacity = remember { Animatable(1f) }
    val ready by rememberUpdatedState(systemSplashExited)
    val appName = stringResource(R.string.app_name)

    LaunchedEffect(Unit) {
        // Some Activity launches have no system splash to dismiss.
        withTimeoutOrNull(450) { snapshotFlow { ready }.first { it } }
        withFrameNanos { }
        reveal.animateTo(1f, tween(durationMillis = 860, easing = FastOutSlowInEasing))
        opacity.animateTo(0f, tween(durationMillis = 180))
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = opacity.value }
            .background(colorResource(R.color.ic_launcher_background))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            }
            .semantics {
                contentDescription = appName
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            },
        contentAlignment = Alignment.Center,
    ) {
        LauncherReveal(Modifier.widthIn(max = 344.dp).fillMaxWidth(0.9f).aspectRatio(1f)) { reveal.value }
    }
}

@Composable
internal fun AppLoadingIndicator(modifier: Modifier, description: String = "Загрузка") {
    val animation = rememberInfiniteTransition(label = "appLoading")
    val reveal = animation.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 860, delayMillis = 160, easing = FastOutSlowInEasing)),
        label = "launcherReveal",
    )
    LauncherReveal(
        modifier
            .background(colorResource(R.color.ic_launcher_background), RoundedCornerShape(percent = 24))
            .semantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            },
    ) { reveal.value }
}

@Composable
private fun LauncherReveal(modifier: Modifier, reveal: () -> Float) {
    val artwork = painterResource(R.drawable.ic_launcher_foreground)
    Canvas(modifier) {
        with(artwork) { draw(size, alpha = 0.14f) }

        val centerX = size.width / 2f
        // The launcher artwork ends at 283 out of 432 pixels.
        val baseline = size.height * 0.66f
        val radius = size.width
        val sweep = Path().apply {
            moveTo(centerX, baseline)
            arcTo(
                Rect(centerX - radius, baseline - radius, centerX + radius, baseline + radius),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 180f * reveal(),
                forceMoveTo = false,
            )
            close()
        }
        clipPath(sweep) {
            with(artwork) { draw(size) }
        }
    }
}
