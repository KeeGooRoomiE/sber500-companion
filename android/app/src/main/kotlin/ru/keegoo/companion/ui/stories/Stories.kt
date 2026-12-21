package ru.keegoo.companion.ui.stories

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import ru.keegoo.companion.data.api.model.StoryCardDto
import ru.keegoo.companion.data.api.model.StoryResponse
import ru.keegoo.companion.ui.motion.CompanionOrb
import ru.keegoo.companion.ui.motion.OrbMode
import ru.keegoo.companion.ui.theme.CompanionTheme
import kotlin.math.roundToInt

private const val CARD_DURATION_MS = 5_000
private val storyBackground = Brush.verticalGradient(listOf(Color(0xFF201540), Color(0xFF342264), Color(0xFF19112C)))
private val coverBackground = Brush.linearGradient(listOf(Color(0xFF342162), Color(0xFF6047AC)))
private val storyMuted = Color(0xFFE2D9FC)

@Composable
internal fun StoriesRow(state: StoriesState, onOpen: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.covers.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(state.covers, key = { it.cover.id }) { confirmed ->
                    val cover = confirmed.cover
                    val viewed = cover.id in state.viewed
                    val shape = RoundedCornerShape(28.dp)
                    Box(
                        modifier = Modifier
                            .size(104.dp)
                            .clip(shape)
                            .background(coverBackground)
                            .border(
                                width = if (viewed) 1.dp else 2.dp,
                                color = if (viewed) Color.White.copy(alpha = 0.35f) else Color(0xFFCAB6FF),
                                shape = shape,
                            )
                            .clickable(enabled = state.openingId == null, role = Role.Button) { onOpen(cover.id) }
                            .semantics { stateDescription = if (viewed) "Просмотрено" else "Новое" },
                    ) {
                        if (cover.cover == "recap") {
                            RecapArtwork("cover", Modifier.fillMaxWidth().height(78.dp), alignToBottom = true)
                            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                0.40f to Color.Transparent,
                                0.74f to Color(0xFF1B1228),
                            )))
                        }
                        if (cover.cover == "companion") {
                            CompanionOrb(
                                mode = OrbMode.Calm,
                                modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp).size(44.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.align(Alignment.BottomStart).padding(start = 11.dp, end = 9.dp, bottom = 11.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(cover.version, style = MaterialTheme.typography.labelSmall, color = storyMuted)
                            Text(cover.title, style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 2)
                        }
                        if (state.openingId == cover.id) {
                            CircularProgressIndicator(
                                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).size(14.dp),
                                color = Color.White,
                                strokeWidth = 2.dp,
                            )
                        }
                    }
                }
            }
        }
        state.notice?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun StoryViewer(story: StoryResponse, onViewed: () -> Unit, onClose: () -> Unit) {
    var page by rememberSaveable(story.id) { mutableIntStateOf(0) }
    var progress by rememberSaveable(story.id) { mutableFloatStateOf(0f) }
    var pressed by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportMenu by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var capture by remember { mutableStateOf<StoryCapture?>(null) }
    var pendingSave by remember { mutableStateOf<List<IndexedValue<StoryCardDto>>?>(null) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { sharing = false }
    val paused = pressed || dragging || exportMenu || exporting || sharing || pendingSave != null

    fun startExport(action: StoryExportAction, cards: List<IndexedValue<StoryCardDto>>) {
        exportMenu = false
        exporting = true
        feedback = null
        scope.launch {
            try {
                val intent = exportStoryCards(context, cards, action) { card ->
                    val request = StoryCapture(card)
                    capture = request
                    try {
                        withTimeout(5_000) { request.layer.await().toImageBitmap().asAndroidBitmap() }
                    } finally {
                        capture = null
                    }
                }
                if (intent == null) feedback = "Сохранено в галерею"
                else {
                    sharing = true
                    chooser.launch(intent)
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                feedback = "Не удалось подготовить изображение. Попробуй ещё раз"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                sharing = false
                feedback = "Не удалось экспортировать историю. Попробуй ещё раз"
            } finally {
                exporting = false
            }
        }
    }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val cards = pendingSave
        pendingSave = null
        if (granted && cards != null) startExport(StoryExportAction.Save, cards)
        else feedback = "Для сохранения нужен доступ к галерее"
    }

    fun selectExport(action: StoryExportAction, all: Boolean) {
        val cards = if (all) story.cards.withIndex().toList() else listOf(IndexedValue(page, story.cards[page]))
        if (
            action == StoryExportAction.Save && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingSave = cards
            exportMenu = false
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else startExport(action, cards)
    }

    fun step(offset: Int) {
        if (exportMenu || exporting || sharing) return
        val next = page + offset
        if (next in story.cards.indices) {
            page = next
            progress = 0f
        } else if (offset > 0) {
            onViewed()
            onClose()
        }
    }

    val previous by rememberUpdatedState { step(-1) }
    val next by rememberUpdatedState { step(1) }
    val viewed by rememberUpdatedState(onViewed)
    LaunchedEffect(story.id, page, paused, lifecycle) {
        if (paused) return@LaunchedEffect
        val activePage = page
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (page != activePage) return@repeatOnLifecycle
            if (progress < 1f) {
                val duration = ((1f - progress) * CARD_DURATION_MS).roundToInt().coerceAtLeast(1)
                animate(progress, 1f, animationSpec = tween(duration, easing = LinearEasing)) { value, _ ->
                    if (page == activePage && !pressed && !dragging && !exportMenu && !exporting && !sharing && pendingSave == null) progress = value
                }
            }
            if (page != activePage || pressed || dragging || exportMenu || exporting || sharing || pendingSave != null) return@repeatOnLifecycle
            if (page == story.cards.lastIndex) viewed() else next()
        }
    }

    val card = story.cards[page]
    // A fullscreen Dialog can report empty insets while the Activity still draws system bars.
    val hostBars = ViewCompat.getRootWindowInsets(LocalView.current)?.getInsetsIgnoringVisibility(
        WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
    )
    Dialog(
        onDismissRequest = { if (!exporting) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        val window = (view.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window) {
            if (window != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && window.attributes.fitInsetsTypes != 0) {
                    // The dialog content handles insets. Keep its window frame edge to edge too.
                    window.attributes = window.attributes.apply { fitInsetsTypes = 0 }
                }
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
            }
        }
        val hostInsets = WindowInsets(
            left = hostBars?.left ?: 0,
            top = hostBars?.top ?: 0,
            right = hostBars?.right ?: 0,
            bottom = hostBars?.bottom ?: 0,
        )
        val safeArea = WindowInsets.safeDrawing.union(hostInsets).asPaddingValues()
        Box(Modifier.fillMaxSize()) {
            capture?.let { request -> key(request) { StoryCaptureLayer(request) } }
            StoryBackdrop(card.theme)
            Column(
                modifier = Modifier.fillMaxSize().padding(safeArea).padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Карточка ${page + 1} из ${story.cards.size}" },
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    story.cards.indices.forEach { index ->
                        Canvas(Modifier.weight(1f).height(4.dp)) {
                            val radius = size.height / 2f
                            drawRoundRect(Color.White.copy(alpha = 0.28f), cornerRadius = CornerRadius(radius))
                            val fraction = if (index < page) 1f else if (index == page) progress else 0f
                            if (fraction > 0f) {
                                val width = size.width * fraction
                                drawRoundRect(
                                    Color.White,
                                    size = Size(width, size.height),
                                    cornerRadius = CornerRadius(minOf(radius, width / 2f)),
                                )
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(story.title, modifier = Modifier.weight(1f), color = storyMuted, style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = onClose, enabled = !exporting, modifier = Modifier.semantics { contentDescription = "Закрыть историю" }) {
                        Text("×", color = Color.White, style = MaterialTheme.typography.headlineMedium)
                    }
                }
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(story.id) {
                            detectTapGestures(
                                onPress = {
                                    pressed = true
                                    try {
                                        tryAwaitRelease()
                                    } finally {
                                        pressed = false
                                    }
                                },
                                onTap = { point ->
                                    if (point.x < size.width / 3f) previous()
                                    if (point.x > size.width * 2f / 3f) next()
                                },
                            )
                        }
                        .pointerInput(story.id) {
                            var distance = 0f
                            val threshold = 40.dp.toPx()
                            detectHorizontalDragGestures(
                                onDragStart = { distance = 0f; dragging = true },
                                onDragCancel = { dragging = false },
                                onDragEnd = {
                                    if (distance > threshold) previous()
                                    if (distance < -threshold) next()
                                    dragging = false
                                },
                                onHorizontalDrag = { change, amount -> change.consume(); distance += amount },
                            )
                        },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    key(page) {
                        StoryCardContent(
                            card,
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .heightIn(min = maxHeight * 0.37f)
                                .padding(bottom = 22.dp),
                        )
                    }
                }
                if (exporting || feedback != null) {
                    Text(
                        if (exporting) "Готовим изображения…" else feedback.orEmpty(),
                        style = MaterialTheme.typography.bodySmall, color = storyMuted, modifier = Modifier.padding(vertical = 6.dp),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = previous, enabled = page > 0 && !exporting, colors = ButtonDefaults.textButtonColors(contentColor = storyMuted)) {
                        Text("Назад")
                    }
                    if (story.exportable) {
                        TextButton(onClick = { exportMenu = true }, enabled = !exporting && !sharing,
                            colors = ButtonDefaults.textButtonColors(contentColor = storyMuted)) {
                            Text("Экспорт")
                        }
                    }
                    Button(onClick = next, enabled = !exporting, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE2D9FC), contentColor = Color(0xFF291B51))) {
                        Text(if (page == story.cards.lastIndex) "Готово" else "Дальше")
                    }
                }
            }
        }
    }
    if (exportMenu) {
        StoryExportMenu(onDismiss = { exportMenu = false }, onExport = ::selectExport)
    }
}

@Composable
private fun StoryBackdrop(theme: String?) {
    val background = remember(theme) { theme?.let(::recapBackground) ?: storyBackground }
    BoxWithConstraints(Modifier.fillMaxSize().background(background)) {
        if (theme == null) {
            CompanionOrb(
                mode = OrbMode.Calm,
                modifier = Modifier.align(Alignment.TopCenter)
                    .offset(y = maxHeight * 0.17f)
                    .size(minOf(maxWidth * 0.43f, maxHeight * 0.26f)),
            )
        } else {
            val artHeight = minOf(maxWidth, maxHeight * 0.68f)
            Box(Modifier.fillMaxWidth().offset(y = maxHeight * 0.12f).height(artHeight)) {
                RecapArtwork(theme, Modifier.matchParentSize(), alignToBottom = true)
                Box(
                    Modifier.matchParentSize().background(Brush.verticalGradient(
                        0f to recapShade(theme),
                        0.18f to Color.Transparent,
                        0.72f to Color.Transparent,
                        0.88f to recapBaseColor.copy(alpha = 0.4f),
                        1f to recapBaseColor,
                    )),
                )
            }
            Box(
                Modifier.matchParentSize().background(Brush.verticalGradient(
                    0.44f to Color.Transparent,
                    0.67f to recapBaseColor,
                )),
            )
        }
    }
}

@Composable
private fun StoryCardContent(card: StoryCardDto, modifier: Modifier = Modifier) {
    val theme = card.theme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(card.title, color = Color.White, style = MaterialTheme.typography.headlineMedium)
        card.metric?.let { metric ->
            Text(metric, color = theme?.let(::recapAccent) ?: Color.White, style = MaterialTheme.typography.displayMedium)
        }
        Text(card.body, color = storyMuted, style = MaterialTheme.typography.bodyLarge)
        if (!card.facts.isNullOrEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.11f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                card.facts.forEach { fact ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(fact.label, modifier = Modifier.weight(1f), color = storyMuted, style = MaterialTheme.typography.bodySmall)
                        Text(fact.value, color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        if (card.where.isNotBlank()) {
            Text(
                card.where,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.12f))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (theme != null) Text("Companion · Итоги года", color = storyMuted, style = MaterialTheme.typography.labelSmall)
    }
}

private class StoryCapture(val card: StoryCardDto) {
    val layer = CompletableDeferred<GraphicsLayer>()
}

@Composable
private fun StoryCaptureLayer(request: StoryCapture) {
    val graphicsLayer = rememberGraphicsLayer()
    CompositionLocalProvider(LocalDensity provides Density(3f, 1f)) {
        BoxWithConstraints(
            modifier = Modifier.requiredSize(360.dp, 640.dp).drawWithContent {
                graphicsLayer.record { this@drawWithContent.drawContent() }
                drawLayer(graphicsLayer)
                request.layer.complete(graphicsLayer)
            },
        ) {
            StoryBackdrop(request.card.theme)
            StoryCardContent(
                request.card,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .heightIn(min = maxHeight * 0.40f)
                    .padding(start = 20.dp, end = 20.dp, bottom = 32.dp),
            )
        }
    }
}

@Composable
private fun StoryExportMenu(onDismiss: () -> Unit, onExport: (StoryExportAction, Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Экспорт итогов") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (all in listOf(false, true)) {
                    Column {
                        Text(if (all) "Все карточки" else "Текущая карточка", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { onExport(StoryExportAction.Save, all) }) { Text("Сохранить") }
                            TextButton(onClick = { onExport(StoryExportAction.Share, all) }) { Text("Поделиться") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Preview(name = "Что нового", widthDp = 393, heightDp = 480)
@Composable
private fun StoryCardPreview() {
    CompanionTheme {
        Box(Modifier.fillMaxSize()) {
            StoryBackdrop(theme = null)
            StoryCardContent(StoryCardDto(
                "Что повлияло на твой день",
                "После оценки можно отметить несколько факторов или добавить своё уточнение.",
                "Главная · Как прошёл день?",
            ), modifier = Modifier.align(Alignment.BottomCenter).padding(20.dp))
        }
    }
}
