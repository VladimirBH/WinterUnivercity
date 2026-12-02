package ru.winterunivercity.throughtheages

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class DetailTask(
    val id: String,
    val target: String,
    val prompt: String,
    val hint: String,
    val answer: String,
    val explanation: String,
)

internal data class DetailQuest(val model: ChurchModel, val source: HistoricalSource, val tasks: List<DetailTask>)

@Composable
internal fun DetailQuestScreen(path: String, monumentTitle: String, quest: DetailQuest, onBack: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("detail_quests", Context.MODE_PRIVATE) }
    val progressKey = "$path:${quest.model.progressId}"
    val taskIds = remember(quest.tasks) { quest.tasks.map { it.id }.toSet() }
    var completed by remember(progressKey, taskIds) {
        mutableStateOf(preferences.getStringSet(progressKey, emptySet()).orEmpty().intersect(taskIds))
    }
    fun saveProgress(ids: Set<String>) {
        completed = ids
        preferences.edit().putStringSet(progressKey, ids).apply()
    }

    val hasCameraMode = quest.model.site != null || quest.model.marker != null
    var cameraSheet by rememberSaveable(progressKey) { mutableStateOf(hasCameraMode && completed.isEmpty()) }
    var cameraModel by rememberSaveable(progressKey) { mutableStateOf<ChurchModel?>(null) }
    var status by remember(cameraModel) { mutableStateOf("Загружаем реконструкцию…") }
    var revealedId by rememberSaveable(progressKey) { mutableStateOf<String?>(null) }
    var showSource by rememberSaveable(progressKey) { mutableStateOf(false) }
    var playthrough by remember(progressKey) { mutableIntStateOf(0) }
    val revealed = quest.tasks.firstOrNull { it.id == revealedId && it.id in completed }
    val task = revealed ?: quest.tasks.firstOrNull { it.id !in completed }
    var showHint by rememberSaveable(progressKey, task?.id) { mutableStateOf(false) }
    var missed by rememberSaveable(progressKey, task?.id) { mutableStateOf(false) }
    val selection = DetailInteraction(task?.id?.takeIf { revealed == null && !cameraSheet }, revealed?.target) { part ->
        if (task != null && revealedId != task.id && task.id !in completed) {
            if (part == task.target) {
                saveProgress(completed + task.id)
                revealedId = task.id
                missed = false
            } else {
                missed = true
                showHint = true
            }
        }
    }
    val inCamera = cameraModel != null
    val switchMode: () -> Unit = {
        if (inCamera) cameraModel = null else cameraSheet = true
    }
    val back: () -> Unit = {
        when {
            cameraSheet -> cameraSheet = false
            inCamera -> cameraModel = null
            else -> onBack()
        }
    }
    BackHandler(enabled = cameraSheet || inCamera, onBack = back)

    BoxWithConstraints(Modifier.fillMaxSize().background(if (inCamera) Night else Paper)) {
        // Keep the 3D viewport stable as the task panel changes, including on completion.
        val panelSize = if (inCamera) Modifier.heightIn(max = maxHeight * 0.53f) else Modifier.height(maxHeight * 0.40f)
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                GuideHeader("Найди деталь", back, dark = inCamera)
                Text(
                    "$monumentTitle · ${quest.model.label}",
                    color = if (inCamera) NightText else Muted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(if (inCamera) Night else Card)) {
                val model = cameraModel
                if (model != null) {
                    val local = model.localPlacement || !BuildConfig.GEOSPATIAL_CONFIGURED
                    ChurchCameraScene(
                        model, local,
                        onFallback = { cameraModel = model.copy(localPlacement = true) },
                        onStatus = { status = it },
                        interaction = selection,
                    )
                } else if (!cameraSheet) {
                    key(playthrough) {
                        ReconstructionScene(quest.model, selection)
                    }
                }
            }

            Column(
                Modifier.fillMaxWidth().then(panelSize)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                val textColor = if (inCamera) OnNight else Ink
                val secondary = if (inCamera) NightText else Muted
                val outline = if (inCamera) ActionStyle.DARK_OUTLINE else ActionStyle.OUTLINE
                if (inCamera) Text(status, color = secondary, fontSize = 12.sp)
                Text("Найдено: ${completed.size} из ${quest.tasks.size}", color = secondary, fontSize = 13.sp)
                when {
                    revealed != null -> {
                        Text(revealed.answer, color = textColor, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        Text(revealed.explanation, color = textColor, fontSize = 15.sp, lineHeight = 20.sp)
                        TextButton(onClick = { showSource = true }) { Text("Посмотреть источник", color = textColor) }
                        GuideAction(
                            if (completed.size == quest.tasks.size) "Завершить" else "Следующее задание",
                            {
                                revealedId = null
                                showHint = false
                                if (completed.size == quest.tasks.size) cameraModel = null
                            },
                            ActionStyle.ACCENT, height = 46,
                        )
                    }
                    task != null -> {
                        Text(task.prompt, color = textColor, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (inCamera) "Смените точку обзора и нажмите на деталь."
                            else "Поверните модель и нажмите на деталь. Меняйте масштаб двумя пальцами.",
                            color = secondary, fontSize = 13.sp,
                        )
                        if (missed) Text("Это другая деталь. Попробуйте ещё раз.", color = textColor, fontSize = 13.sp)
                        if (showHint) {
                            Text(task.hint, color = textColor, fontSize = 14.sp, lineHeight = 19.sp)
                        } else {
                            TextButton(onClick = { showHint = true }) { Text("Подсказка", color = textColor) }
                        }
                    }
                    else -> {
                        Text("Все детали найдены", color = textColor, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        GuideAction("Пройти заново", {
                            saveProgress(emptySet())
                            revealedId = null
                            playthrough++
                        }, outline, height = 46)
                    }
                }
                if (hasCameraMode && task != null) {
                    GuideAction(if (inCamera) "Открыть 3D-модель" else "Искать в AR", switchMode, outline, height = 46)
                }
            }
        }
        if (cameraSheet) {
            CameraRequestSheet(
                quest.model,
                onDismiss = { cameraSheet = false },
                onCamera = { model ->
                    cameraModel = model
                    cameraSheet = false
                },
                onWithoutCamera = { cameraSheet = false },
                withoutCameraLabel = "Открыть 3D-модель",
            )
        }
    }
    if (showSource) {
        val uriHandler = LocalUriHandler.current
        AlertDialog(
            onDismissRequest = { showSource = false },
            containerColor = Card,
            title = { Text(quest.source.title) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (quest.source.image != null) {
                        CatalogPhoto(
                            quest.source.image, Modifier.fillMaxWidth().height(270.dp).clipToBounds(),
                            quest.source.title, ContentScale.Fit,
                        )
                    }
                    if (quest.source.caption.isNotBlank()) Text(quest.source.caption)
                    if (quest.source.credit.isNotBlank()) Text(quest.source.credit, color = Muted)
                    if (quest.source.collection.isNotBlank()) Text(quest.source.collection, color = Muted)
                    quest.source.referenceUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                        TextButton(onClick = { uriHandler.openUri(url) }) { Text("Открыть источник") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSource = false }) { Text("Закрыть") } },
        )
    }
}
