package ru.winterunivercity.throughtheages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import java.util.Locale
import org.json.JSONException

private sealed interface GuideResult<out T> {
    data object Loading : GuideResult<Nothing>
    data object Unavailable : GuideResult<Nothing>
    data class Ready<T>(val value: T) : GuideResult<T>
}

@Composable
internal fun <T> GuideData(
    path: String,
    onBack: (() -> Unit)? = null,
    load: suspend (String) -> T,
    preview: (suspend (String) -> T?)? = null,
    title: String = "",
    centered: Boolean = false,
    content: @Composable (T) -> Unit,
) {
    var attempt by remember(path) { mutableIntStateOf(0) }
    val result by produceState<GuideResult<T>>(GuideResult.Loading, path, attempt) {
        value = GuideResult.Loading
        val local = try {
            preview?.invoke(path)?.let { GuideResult.Ready(it) }
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
        if (local != null) value = local
        value = try {
            GuideResult.Ready(load(path))
        } catch (_: IOException) {
            local ?: GuideResult.Unavailable
        } catch (_: JSONException) {
            local ?: GuideResult.Unavailable
        }
    }
    when (val current = result) {
        is GuideResult.Ready -> content(current.value)
        else -> Column(Modifier.fillMaxSize().background(Paper)) {
            if (onBack != null) GuidePageHeader(title, onBack, centered)
            Box(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (current == GuideResult.Loading) {
                    AppLoadingIndicator(Modifier.size(80.dp))
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Не удалось загрузить данные", color = Ink)
                        GuideAction("Повторить", { attempt++ }, ActionStyle.OUTLINE)
                    }
                }
            }
        }
    }
}

@Composable
internal fun OfflineComparisonScreen(
    comparison: Comparison,
    monumentTitle: String,
    onBack: () -> Unit,
    onSource: () -> Unit,
    onCamera: (() -> Unit)?,
    onPhoto: (String, String) -> Unit,
    onModel: (ChurchModel) -> Unit,
) {
    GuidePage("Сравнение эпох", onBack) {
        Spacer(Modifier.height(16.dp))
        Text(comparison.title, Modifier.semantics { heading() }, color = Ink, fontSize = 34.sp, lineHeight = 40.sp, fontFamily = GuideHeadingFont, fontWeight = FontWeight.Bold, letterSpacing = (-1.2).sp)
        Spacer(Modifier.height(4.dp))
        Text(monumentTitle, color = Muted, fontSize = 15.sp, lineHeight = 22.sp)
        Spacer(Modifier.height(20.dp))
        comparison.eras.forEachIndexed { index, era ->
            if (index > 0) Spacer(Modifier.height(12.dp))
            val image = era.image
            val openPhoto = if (image == null) Modifier else Modifier.clickable(
                role = Role.Button, onClickLabel = "Открыть на весь экран",
                onClick = { onPhoto(image, era.title) },
            )
            BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(openPhoto)) {
                val tileWidth = maxWidth
                val height = tileWidth * (if (era.id == "today") (190f / 350f) else (239f / 350f))
                val today = era.id == "today"
                val earlyLazarus = era.image == "/media/reconstruction.jpg" ||
                    era.image == "/media/3dModeling/Lazarus_1461_preview.png"
                if (earlyLazarus) {
                    Box(Modifier.fillMaxWidth().height(height).background(Color(0xFFEFF1F4))) {
                        GuideImage(
                            R.drawable.lazarus_reconstruction,
                            Modifier.align(Alignment.TopCenter).offset(y = height * (36f / 239f))
                                .size(tileWidth * (120f / 350f), height * (190f / 239f)),
                            era.title, ContentScale.Fit,
                        )
                    }
                } else if (image != null) {
                    CatalogPhoto(image, Modifier.fillMaxWidth().height(height), era.title)
                }
                val suffix = if (today) era.title.lowercase(Locale.ROOT) else "реконструкция"
                Text(
                    era.label + " · " + suffix,
                    Modifier.padding(12.dp).background(Card, RoundedCornerShape(6.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
                    color = Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                )
                if (image != null) {
                    Text(
                        "На весь экран",
                        Modifier.align(Alignment.BottomEnd).padding(10.dp)
                            .background(Card, RoundedCornerShape(6.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
                        color = Ink, fontSize = 12.sp,
                    )
                }
            }
            era.model?.let { model ->
                Spacer(Modifier.height(6.dp))
                GuideAction("Открыть 3D-модель · ${era.label}", { onModel(model) }, ActionStyle.OUTLINE, arrow = true, height = 48)
            }
        }
        Spacer(Modifier.height(20.dp))
        GuideAction("Как восстановили облик", onSource, icon = Glyph.DOCUMENT, arrow = true)
        Spacer(Modifier.height(10.dp))
        if (onCamera != null) GuideAction("Попробовать с камерой", onCamera, ActionStyle.OUTLINE, icon = Glyph.CAMERA, height = 54)
    }
}

@Composable
internal fun HistoricalSourceScreen(
    source: HistoricalSource,
    attribution: String,
    onBack: () -> Unit,
    onHome: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val lazarusDrawing = source.image == "/media/drawing.jpg"
    GuidePage("Источники", onBack, centered = true) {
        Spacer(Modifier.height(16.dp))
        Text(attribution, color = Ink, fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
        Spacer(Modifier.height(8.dp))
        Text(source.title, Modifier.semantics { heading() }, color = Ink, fontSize = 32.sp,
            lineHeight = 37.sp, fontFamily = GuideArchiveFont, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))
        val mount = RoundedCornerShape(18.dp)
        val frame = RoundedCornerShape(4.dp)
        Column(
            Modifier.fillMaxWidth().clip(mount).background(Color(0xFFF0E6D5))
                .border(1.dp, Color(0xFFDFD2BE), mount)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
        ) {
            if (source.image != null) {
                CatalogPhoto(
                    source.image,
                    Modifier.fillMaxWidth().aspectRatio(316f / 181f).clip(frame)
                        .border(4.dp, Color(0xFFDFC9AA), frame),
                    source.caption,
                    if (lazarusDrawing) ContentScale.Crop else ContentScale.Fit,
                )
                Spacer(Modifier.height(18.dp))
            }
            Text(source.caption, color = Ink, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(15.dp))
        Column(Modifier.fillMaxWidth()) {
            Text(source.credit, color = Ink, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(5.dp))
            val collection = if (lazarusDrawing) {
                "1850–1860-е годы · ${source.collection}\nГоскаталог № 18451467"
            } else source.collection
            if (collection.isNotBlank()) Text(collection, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = Border)
            Spacer(Modifier.height(15.dp))
            Text(if (lazarusDrawing) "Что видно на чертеже" else "Об источнике", color = Ink, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(5.dp))
            Text(source.explanation, color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
            source.referenceUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                TextButton(onClick = { uriHandler.openUri(url) }) { Text("Открыть источник") }
            }
        }
        Spacer(Modifier.height(23.dp))
        Spacer(Modifier.weight(1f))
        GuideAction("На главную", onHome, icon = Glyph.LEFT)
    }
}
