package ru.winterunivercity.throughtheages

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val Ink = Color(0xFF20242A)
internal val Muted = Color(0xFF545C66)
internal val Paper = Color.White
internal val Card = Color.White
internal val Border = Color(0xFFDFE3E8)
internal val Yellow = Color(0xFFFFCC00)
internal val PaleYellow = Color(0xFFFFF1BF)
internal val ActionDark = Color(0xFF222A35)
internal val Night = Color(0xFF202832)
internal val NightBorder = Color(0xFF46524A)
internal val NightText = Color(0xFFC3CEC6)
internal val OnNight = Color(0xFFFAFBF7)
internal val Scrim = Color(0xAD101814)

@OptIn(ExperimentalTextApi::class)
private fun guideFont(resource: Int, vararg weights: FontWeight): FontFamily = FontFamily(
    weights.map { weight ->
        Font(resource, weight = weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
    },
)

internal val GuideBodyFont = guideFont(R.font.inter_variable, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold)
internal val GuideHeadingFont = guideFont(R.font.onest_variable, FontWeight.Bold)
internal val GuideArchiveFont = guideFont(R.font.manrope_variable, FontWeight.Bold)

internal enum class Glyph(val drawable: Int) {
    LEFT(R.drawable.icon_left),
    RIGHT(R.drawable.icon_right),
    CAMERA(R.drawable.icon_camera),
    SCAN(R.drawable.icon_scan),
    DOCUMENT(R.drawable.icon_document),
    BRAND(R.drawable.icon_brand_header),
    COMPASS(R.drawable.icon_compass),
    PIN(R.drawable.icon_pin),
    CHECK(R.drawable.icon_check),
    LAYERS(R.drawable.icon_layers),
}
internal enum class ActionStyle { FILLED, OUTLINE, ACCENT, DARK_OUTLINE, PLAIN }

@Composable
internal fun GuidePage(
    title: String,
    onBack: () -> Unit,
    centered: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        GuidePageHeader(title, onBack, centered)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            val viewportHeight = maxHeight
            val scroll = rememberScrollState()
            val indicator by animateFloatAsState(if (scroll.isScrollInProgress) 0.45f else 0f, label = "scrollIndicator")
            Column(
                Modifier.fillMaxWidth().drawWithContent {
                    drawContent()
                    if (indicator > 0f && scroll.maxValue > 0) {
                        val thumb = size.height * size.height / (size.height + scroll.maxValue)
                        val top = (size.height - thumb) * scroll.value / scroll.maxValue
                        val x = size.width - 3.dp.toPx()
                        drawLine(Ink.copy(alpha = indicator), Offset(x, top), Offset(x, top + thumb), 2.dp.toPx())
                    }
                }.verticalScroll(scroll)
                    .heightIn(min = viewportHeight).padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun GuidePageHeader(title: String, onBack: () -> Unit, centered: Boolean = false) {
    Box(Modifier.fillMaxWidth().zIndex(1f).background(Paper).padding(start = 20.dp, top = 12.dp, end = 20.dp)) {
        GuideHeader(title, onBack, centered)
    }
}

@Composable
internal fun GuideHeader(label: String, onBack: () -> Unit, centered: Boolean = false, dark: Boolean = false) {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
        Text(
            label,
            Modifier.fillMaxWidth().padding(start = 60.dp, end = if (centered) 60.dp else 0.dp),
            color = if (dark) OnNight else Ink,
            fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        BackArrow(onBack, dark)
    }
}

@Composable
internal fun BackArrow(onBack: () -> Unit, dark: Boolean = false) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        Modifier.size(48.dp).clip(shape)
            .background(if (dark) Night.copy(alpha = .88f) else Card)
            .border(1.dp, if (dark) NightBorder else Border, shape)
            .semantics { contentDescription = "Назад" }
            .clickable(role = Role.Button, onClick = onBack),
        contentAlignment = Alignment.Center,
    ) { GuideGlyph(Glyph.LEFT, if (dark) OnNight else Ink, Modifier.size(20.dp)) }
}

@Composable
internal fun GuideAction(
    label: String,
    onClick: () -> Unit,
    style: ActionStyle = ActionStyle.FILLED,
    icon: Glyph? = null,
    arrow: Boolean = false,
    radius: Int = 14,
    height: Int = 52,
    enabled: Boolean = true,
) {
    val background = if (!enabled) Border else when (style) {
        ActionStyle.FILLED -> ActionDark
        ActionStyle.ACCENT -> Yellow
        else -> Color.Transparent
    }
    val outline = when (style) {
        ActionStyle.OUTLINE -> Border
        ActionStyle.DARK_OUTLINE -> NightBorder
        else -> Color.Transparent
    }
    val foreground = when {
        !enabled -> Muted
        style == ActionStyle.FILLED || style == ActionStyle.DARK_OUTLINE -> OnNight
        else -> Ink
    }
    val shape = RoundedCornerShape(radius.dp)
    Box(
        Modifier.fillMaxWidth().heightIn(min = height.coerceAtLeast(48).dp).clip(shape).background(background)
            .border(1.dp, outline, shape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (icon == null && !arrow) {
            Text(label, color = foreground, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    GuideGlyph(icon, foreground, Modifier.size(20.dp))
                    Spacer(Modifier.width(9.dp))
                }
                Text(label, Modifier.weight(1f), color = foreground, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                if (arrow) GuideGlyph(Glyph.RIGHT, foreground, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun GuideImage(
    drawable: Int,
    modifier: Modifier = Modifier,
    description: String? = null,
    scale: ContentScale = ContentScale.Crop,
) {
    Image(painterResource(drawable), description, modifier, contentScale = scale)
}

// Use the original Figma artwork for its catalog entries and the bundled project
// photographs for the other monument and historical views.
@Composable
internal fun CatalogPhoto(
    path: String?,
    modifier: Modifier,
    description: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val photo = rememberCatalogPhoto(path)
    if (photo.painter != null) Image(photo.painter, description, modifier, contentScale = contentScale)
    else if (path != null && isGuideMedia(path)) Box(modifier)
}

internal data class CatalogPhotoState(val painter: Painter?, val loading: Boolean = false)

@Composable
internal fun rememberCatalogPhoto(path: String?): CatalogPhotoState {
    val drawable = when (path) {
        "/media/today.jpg" -> R.drawable.lazarus_today
        "/media/drawing.jpg" -> R.drawable.lazarus_drawing
        "/media/reconstruction.jpg", "/media/3dModeling/Lazarus_1461_preview.png" -> R.drawable.lazarus_reconstruction
        else -> null
    }
    if (drawable != null) {
        return CatalogPhotoState(painterResource(drawable))
    }
    if (path == null || !isGuideMedia(path)) return CatalogPhotoState(null)
    val context = LocalContext.current
    val image by produceState<Result<ImageBitmap>?>(null, context, path) {
        value = null
        value = withContext(Dispatchers.IO) {
            val files = GuideFiles(context)
            try {
                val bundled = files.bundledMedia(path)
                val downloaded = if (bundled == null) files.downloadedMedia(path, 16L * 1024 * 1024) else null
                fun openImage() = if (bundled != null) context.assets.open(bundled) else downloaded?.inputStream()
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                openImage()?.use { BitmapFactory.decodeStream(it, null, options) }
                if (options.outWidth <= 0 || options.outHeight <= 0) throw IOException("Catalog image unavailable")
                options.inSampleSize = 1
                while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 2048) {
                    options.inSampleSize *= 2
                }
                options.inJustDecodeBounds = false
                val bitmap = openImage()?.use { BitmapFactory.decodeStream(it, null, options) }
                    ?: throw IOException("Could not decode catalog image")
                Result.success(bitmap.asImageBitmap())
            } catch (error: IOException) {
                Result.failure(error)
            }
        }
    }
    val bitmap = image?.getOrNull()
    return CatalogPhotoState(remember(bitmap) { bitmap?.let(::BitmapPainter) }, loading = image == null)
}

@Composable
internal fun CameraHeaderShade() {
    Box(
        Modifier.fillMaxWidth().height(118.dp)
            .background(Brush.verticalGradient(listOf(Color(0xEB141C18), Color.Transparent))),
    )
}

@Composable
internal fun GuideGlyph(glyph: Glyph, tint: Color, modifier: Modifier) {
    Image(
        painter = painterResource(glyph.drawable),
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(tint),
    )
}
