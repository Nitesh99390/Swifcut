package com.swiftcut.editor.ui.screens

import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.swiftcut.editor.BuildConfig
import com.swiftcut.editor.model.AspectRatioPreset
import com.swiftcut.editor.model.EditorUiState
import com.swiftcut.editor.model.ExportResolution
import com.swiftcut.editor.model.OutputContainer
import com.swiftcut.editor.model.SavedTemplate
import com.swiftcut.editor.model.VisualType
import com.swiftcut.editor.ui.components.CardSurface
import com.swiftcut.editor.ui.components.FieldLabel
import com.swiftcut.editor.ui.components.GrooveMotif
import com.swiftcut.editor.ui.components.IconTile
import com.swiftcut.editor.ui.components.SegmentedControl
import com.swiftcut.editor.ui.components.bounceClick
import com.swiftcut.editor.ui.components.formatClock
import com.swiftcut.editor.ui.theme.*
import kotlinx.coroutines.delay

enum class HomeTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Outlined.Home),
    EXPORTS("Exports", Icons.Outlined.Movie),
    TEMPLATES("Templates", Icons.Outlined.BookmarkBorder),
    SETTINGS("Settings", Icons.Outlined.Tune)
}

@Composable
fun AnimatedSplashOverlay(onFinished: () -> Unit) {
    var started by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (started) 1f else 0.7f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 260f),
        label = "splash_scale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(400),
        label = "splash_alpha"
    )

    LaunchedEffect(Unit) {
        started = true
        delay(850L)
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Night),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.scale(scale).alpha(alpha)
        ) {
            AppMark(size = 88)
            Spacer(Modifier.height(18.dp))
            Text("SwiftCut", style = SwiftType.Display, color = Paper)
            Spacer(Modifier.height(4.dp))
            Text("Long videos, made fast", style = SwiftType.Body, color = Mist)
        }
    }
}

/** The app mark: a marigold record with a play notch, drawn so it needs no bitmap. */
@Composable
private fun AppMark(size: Int) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((size * 0.3f).dp))
            .background(Marigold),
        contentAlignment = Alignment.Center
    ) {
        GrooveMotif(color = Ink.copy(alpha = 0.16f), modifier = Modifier.fillMaxSize().padding((size * 0.08f).dp))
        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Ink, modifier = Modifier.size((size * 0.5f).dp))
    }
}

@Composable
fun HomeScreen(
    state: EditorUiState,
    onNewProject: () -> Unit,
    onResumeProject: () -> Unit,
    onOpenBatchMode: () -> Unit,
    onOpenChapterJoiner: () -> Unit,
    onLoadTemplate: (SavedTemplate) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onSetDefaultResolution: (ExportResolution) -> Unit,
    onSetDefaultContainer: (OutputContainer) -> Unit,
    onRefreshExports: () -> Unit = {}
) {
    var activeTab by rememberSaveable { mutableStateOf(HomeTab.HOME) }
    val haptic = LocalHapticFeedback.current

    Scaffold(
        containerColor = Night,
        bottomBar = {
            HomeNavBar(activeTab = activeTab, onSelect = { tab ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                activeTab = tab
            })
        }
    ) { padding ->
        AnimatedContent(
            targetState = activeTab,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
            label = "home_tab_anim",
            modifier = Modifier.fillMaxSize().padding(padding)
        ) { tab ->
            when (tab) {
                HomeTab.HOME -> HomeTabContent(
                    state = state,
                    onNewProject = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onNewProject()
                    },
                    onResumeProject = onResumeProject,
                    onOpenBatchMode = onOpenBatchMode,
                    onOpenChapterJoiner = onOpenChapterJoiner,
                    onOpenTemplates = { activeTab = HomeTab.TEMPLATES }
                )
                HomeTab.EXPORTS -> ExportsTabContent(state, onRefreshExports)
                HomeTab.TEMPLATES -> TemplatesTabContent(state, onLoadTemplate, onDeleteTemplate)
                HomeTab.SETTINGS -> SettingsTabContent(state, onSetDefaultResolution, onSetDefaultContainer)
            }
        }
    }
}

@Composable
private fun HomeNavBar(activeTab: HomeTab, onSelect: (HomeTab) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Dusk)) {
        HorizontalDivider(color = Hairline, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(80.dp)
                .padding(horizontal = 6.dp)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HomeTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 60.dp, height = 32.dp)
                            .clip(CircleShape)
                            .background(if (selected) Marigold else Color.Transparent),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(tab.icon, contentDescription = null, tint = if (selected) Ink else Mist, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = tab.label,
                        style = SwiftType.Caption.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (selected) Paper else Mist,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeTabContent(
    state: EditorUiState,
    onNewProject: () -> Unit,
    onResumeProject: () -> Unit,
    onOpenBatchMode: () -> Unit,
    onOpenChapterJoiner: () -> Unit,
    onOpenTemplates: () -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("SwiftCut", style = SwiftType.Display, color = Paper)
            Text("Long videos from one picture and one audio", style = SwiftType.Body, color = Mist)
        }

        // One orchestrated entrance: the New project card rises in, everything else is still.
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(320)) + slideInVertically(tween(320)) { it / 8 }
        ) {
            NewProjectCard(onClick = onNewProject)
        }

        if (state.visualClip != null || state.audioClip != null) {
            ContinueCard(state = state, onClick = onResumeProject)
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Tools", style = SwiftType.Title, color = Paper)
            CardSurface(modifier = Modifier.fillMaxWidth()) {
                ToolRow(
                    icon = Icons.Default.QueueMusic,
                    title = "Batch queue",
                    subtitle = "One video per audio file, back to back",
                    trailing = { if (state.batchQueue.isNotEmpty()) CountPill(state.batchQueue.size) else Chevron() },
                    onClick = onOpenBatchMode
                )
                HorizontalDivider(color = Hairline, thickness = 1.dp)
                ToolRow(
                    icon = Icons.Default.MergeType,
                    title = "Chapter joiner",
                    subtitle = "Many chapters into one video, with YouTube timestamps",
                    trailing = { if (state.chapterQueue.isNotEmpty()) CountPill(state.chapterQueue.size) else Chevron() },
                    onClick = onOpenChapterJoiner
                )
                HorizontalDivider(color = Hairline, thickness = 1.dp)
                ToolRow(
                    icon = Icons.Default.BookmarkBorder,
                    title = "Templates",
                    subtitle = "Reuse a saved cover, text and overlay setup",
                    trailing = {
                        Text(
                            if (state.savedTemplates.isEmpty()) "None yet" else "${state.savedTemplates.size} saved",
                            style = SwiftType.Label,
                            color = Dim
                        )
                    },
                    onClick = onOpenTemplates
                )
            }
        }

        Text(
            text = "Works offline. Exports never carry a watermark.",
            style = SwiftType.Label.copy(fontWeight = FontWeight.Normal),
            color = Dim,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun NewProjectCard(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Marigold)
            .bounceClick(0.97f, onClick)
    ) {
        GrooveMotif(
            color = Ink.copy(alpha = 0.14f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 96.dp, y = (-92).dp)
                .size(280.dp)
        )
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("New\nproject", style = SwiftType.Hero, color = Ink)
            Text(
                "Add a cover image or a looping clip, drop in a long audio, and export in minutes.",
                style = SwiftType.Body,
                color = Ink,
                modifier = Modifier.widthIn(max = 260.dp)
            )
            Row(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(CircleShape)
                    .background(Ink)
                    .padding(start = 16.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = Marigold, modifier = Modifier.size(20.dp))
                Text("Start editing", style = SwiftType.Button.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = Marigold)
            }
        }
    }
}

@Composable
private fun ContinueCard(state: EditorUiState, onClick: () -> Unit) {
    val visual = state.visualClip
    val audio = state.audioClip
    val title = audio?.displayName ?: visual?.displayName ?: "Current project"
    val coverLabel = when (visual?.type) {
        VisualType.STATIC_IMAGE -> "Image cover"
        VisualType.LOOP_VIDEO -> "Loop video"
        VisualType.STANDARD_VIDEO -> "Video"
        null -> "No picture yet"
    }
    val audioLabel = audio?.let { "${formatClock((it.trimEndMs - it.trimStartMs).coerceAtLeast(0L))} of audio" } ?: "no audio yet"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Dusk)
            .border(1.dp, Hairline, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(Indigo),
            contentAlignment = Alignment.Center
        ) {
            if (visual != null && visual.type == VisualType.STATIC_IMAGE) {
                AsyncImage(model = visual.uri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = Marigold, modifier = Modifier.size(24.dp))
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Continue editing", style = SwiftType.Label.copy(fontWeight = FontWeight.Normal), color = Mist)
            Text(title, style = SwiftType.BodyStrong, color = Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "$coverLabel, $audioLabel",
                style = SwiftType.Label.copy(fontWeight = FontWeight.Normal, fontFeatureSettings = "tnum"),
                color = Dim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Marigold)
    }
}

@Composable
private fun ToolRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailing: @Composable () -> Unit,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IconTile(icon)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = SwiftType.BodyStrong, color = Paper)
            Text(subtitle, style = SwiftType.Label.copy(fontWeight = FontWeight.Normal), color = Mist)
        }
        trailing()
    }
}

@Composable
private fun CountPill(count: Int) {
    Text(
        text = count.toString(),
        style = SwiftType.Label.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        color = Ink,
        modifier = Modifier
            .clip(CircleShape)
            .background(Marigold)
            .padding(horizontal = 10.dp, vertical = 3.dp)
    )
}

@Composable
private fun Chevron() {
    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Dim, modifier = Modifier.size(20.dp))
}

@Composable
private fun TabHeader(title: String, subtitle: String?, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = SwiftType.Display, color = Paper)
            if (subtitle != null) Text(subtitle, style = SwiftType.Body, color = Mist)
        }
        action?.invoke()
    }
}

@Composable
private fun EmptyCard(icon: ImageVector, title: String, body: String) {
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconTile(icon, size = 48.dp)
            Spacer(Modifier.height(4.dp))
            Text(title, style = SwiftType.BodyStrong, color = Paper)
            Text(body, style = SwiftType.Label.copy(fontWeight = FontWeight.Normal), color = Mist, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ExportsTabContent(state: EditorUiState, onRefreshExports: () -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(start = 20.dp, end = 12.dp, top = 28.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TabHeader(
            title = "Exports",
            subtitle = "Movies/SwiftCut, ${state.recentExports.size} ${if (state.recentExports.size == 1) "video" else "videos"}",
            action = {
                IconButton(onClick = onRefreshExports) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = Marigold)
                }
            }
        )
        Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.recentExports.isEmpty()) {
                EmptyCard(Icons.Default.VideoLibrary, "No videos yet", "Videos you export show up here.")
            } else {
                state.recentExports.forEach { vid ->
                    val size = String.format(java.util.Locale.US, "%.1f GB", vid.sizeBytes / (1024.0 * 1024.0 * 1024.0))
                        .takeIf { vid.sizeBytes >= 1024L * 1024L * 1024L }
                        ?: String.format(java.util.Locale.US, "%.0f MB", vid.sizeBytes / (1024.0 * 1024.0))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Dusk)
                            .border(1.dp, Hairline, RoundedCornerShape(18.dp))
                            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(width = 72.dp, height = 44.dp).clip(RoundedCornerShape(10.dp)).background(PreviewBlack),
                            contentAlignment = Alignment.Center
                        ) {
                            AsyncImage(model = vid.contentUri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(vid.displayName, style = SwiftType.BodySmall.copy(fontWeight = FontWeight.SemiBold), color = Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(formatClock(vid.durationMs), style = SwiftType.Caption.copy(fontFeatureSettings = "tnum"), color = Dim)
                                Text(size, style = SwiftType.Caption.copy(fontFeatureSettings = "tnum"), color = Dim)
                            }
                        }
                        IconButton(onClick = {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "video/*"
                                putExtra(Intent.EXTRA_STREAM, vid.contentUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(Intent.createChooser(share, "Share video")) }
                        }) { Icon(Icons.Default.Share, contentDescription = "Share ${vid.displayName}", tint = Paper, modifier = Modifier.size(20.dp)) }
                        IconButton(onClick = {
                            val view = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(vid.contentUri, "video/*")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(view) }
                        }) { Icon(Icons.Default.PlayArrow, contentDescription = "Play ${vid.displayName}", tint = Marigold, modifier = Modifier.size(24.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplatesTabContent(
    state: EditorUiState,
    onLoadTemplate: (SavedTemplate) -> Unit,
    onDeleteTemplate: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TabHeader(title = "Templates", subtitle = "Load a saved cover, text, overlay and filter setup in one tap.")
        if (state.savedTemplates.isEmpty()) {
            EmptyCard(Icons.Default.BookmarkBorder, "No templates yet", "In the editor, open Templates and tap Save.")
        } else {
            CardSurface(modifier = Modifier.fillMaxWidth()) {
                state.savedTemplates.forEachIndexed { index, tpl ->
                    if (index > 0) HorizontalDivider(color = Hairline, thickness = 1.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onLoadTemplate(tpl) }
                            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(tpl.name, style = SwiftType.BodyStrong, color = Paper, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                templateSummary(tpl),
                                style = SwiftType.Label.copy(fontWeight = FontWeight.Normal),
                                color = Mist
                            )
                        }
                        IconButton(onClick = { onDeleteTemplate(tpl.id) }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete ${tpl.name}", tint = Mist)
                        }
                    }
                }
            }
        }
    }
}

internal fun templateSummary(tpl: SavedTemplate): String {
    val overlays = tpl.stickers.size
    val texts = tpl.textLayers.size
    val aspect = AspectRatioPreset.entries.firstOrNull { it.name == tpl.aspectRatioName }?.label ?: "16:9"
    return "$overlays ${if (overlays == 1) "overlay" else "overlays"}, $texts ${if (texts == 1) "text" else "texts"}, $aspect"
}

@Composable
private fun SettingsTabContent(
    state: EditorUiState,
    onSetDefaultResolution: (ExportResolution) -> Unit,
    onSetDefaultContainer: (OutputContainer) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        TabHeader(title = "Settings", subtitle = null)

        CardSurface(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Export defaults", style = SwiftType.Title, color = Paper)
                SettingInfoRow("Videos are saved to", "Movies/SwiftCut")
                SettingInfoRow("Still frames are saved to", "Pictures/SwiftCut")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FieldLabel("Resolution")
                    val resolutions = ExportResolution.entries
                    SegmentedControl(
                        options = resolutions.map { it.label },
                        selectedIndex = resolutions.indexOf(state.exportSettings.resolution),
                        onSelect = { onSetDefaultResolution(resolutions[it]) }
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FieldLabel("Format")
                    val containers = OutputContainer.entries
                    SegmentedControl(
                        options = containers.map { it.ext.uppercase() },
                        selectedIndex = containers.indexOf(state.exportSettings.container),
                        onSelect = { onSetDefaultContainer(containers[it]) }
                    )
                    Text("MKV keeps MP3 and Opus audio without converting it.", style = SwiftType.Caption, color = Dim)
                }
            }
        }

        CardSurface(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppMark(size = 56)
                Text("SwiftCut", style = SwiftType.Title.copy(fontSize = 20.sp), color = Paper)
                Text(
                    "Version ${BuildConfig.VERSION_NAME}",
                    style = SwiftType.Label.copy(fontWeight = FontWeight.SemiBold),
                    color = Marigold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Indigo)
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
                Text(
                    "An offline studio for 10-hour videos. Everything stays on your phone, and exports never carry a watermark.",
                    style = SwiftType.Label.copy(fontWeight = FontWeight.Normal),
                    color = Mist,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun SettingInfoRow(title: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = SwiftType.Label.copy(fontWeight = FontWeight.Normal), color = Mist)
        Text(value, style = SwiftType.BodyStrong.copy(fontSize = 15.sp), color = Paper)
    }
}
