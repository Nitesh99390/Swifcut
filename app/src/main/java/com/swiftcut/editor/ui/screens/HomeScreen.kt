package com.swiftcut.editor.ui.screens

import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.swiftcut.editor.BuildConfig
import com.swiftcut.editor.model.EditorUiState
import com.swiftcut.editor.model.ExportResolution
import com.swiftcut.editor.model.OutputContainer
import com.swiftcut.editor.model.SavedTemplate
import com.swiftcut.editor.ui.components.bounceClick
import com.swiftcut.editor.ui.components.formatTimecode
import com.swiftcut.editor.ui.theme.*
import kotlinx.coroutines.delay

enum class HomeTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    EXPORTS("Exports", Icons.Default.VideoLibrary),
    TEMPLATES("Templates", Icons.Default.Bookmarks),
    SETTINGS("Settings", Icons.Default.Settings)
}

@Composable
fun AnimatedSplashOverlay(onFinished: () -> Unit) {
    var started by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (started) 1f else 0.65f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 260f),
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
            .background(
                Brush.radialGradient(colors = listOf(Color(0xFF2D0E1D), AmoledBlack))
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.scale(scale).alpha(alpha)
        ) {
            Box(
                modifier = Modifier
                    .size(86.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Brush.linearGradient(listOf(AccentCyan, AccentCyanGlow))),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(50.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text("SwiftCut", color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(4.dp))
            Text("FAST VIDEO STUDIO", color = AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        }
    }
}

@Composable
fun HomeScreen(
    state: EditorUiState,
    onNewProject: () -> Unit,
    onResumeProject: () -> Unit,
    onOpenBatchMode: () -> Unit,
    onLoadTemplate: (SavedTemplate) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onSetDefaultResolution: (ExportResolution) -> Unit,
    onSetDefaultContainer: (OutputContainer) -> Unit,
    onRefreshExports: () -> Unit = {}
) {
    val context = LocalContext.current
    var activeTab by remember { mutableStateOf(HomeTab.HOME) }
    val haptic = LocalHapticFeedback.current
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    Scaffold(
        containerColor = AmoledBlack,
        bottomBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(32.dp))
                        .background(Color(0xFF14141B))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(32.dp))
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HomeTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(24.dp))
                                .background(if (selected) AccentCyan.copy(alpha = 0.16f) else Color.Transparent)
                                .border(
                                    width = if (selected) 1.dp else 0.dp,
                                    color = if (selected) AccentCyan.copy(alpha = 0.45f) else Color.Transparent,
                                    shape = RoundedCornerShape(24.dp)
                                )
                                .bounceClick(0.94f) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    activeTab = tab
                                }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = if (selected) AccentCyan else TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = tab.label,
                                color = if (selected) AccentCyan else TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        AnimatedContent(
            targetState = activeTab,
            transitionSpec = {
                fadeIn(tween(240)) + slideInVertically(tween(240)) { it / 16 } togetherWith fadeOut(tween(180))
            },
            label = "home_tab_anim",
            modifier = Modifier.fillMaxSize().padding(padding)
        ) { tab ->
            when (tab) {
                HomeTab.HOME -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Column {
                            Text("SwiftCut", color = TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                            Text("Video Editor", color = TextSecondary, fontSize = 13.sp)
                        }

                        // Single Unified Hero Card: NEW PROJECT (Rose-Obsidian Gradient)
                        AnimatedVisibility(
                            visible = visible,
                            enter = fadeIn(tween(320)) + slideInVertically(tween(320)) { 36 }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(28.dp))
                                    .background(
                                        Brush.linearGradient(colors = listOf(Color(0xFF28121E), Color(0xFF141118)))
                                    )
                                    .border(
                                        width = 1.dp,
                                        brush = Brush.linearGradient(listOf(AccentCyan.copy(alpha = 0.45f), Color.White.copy(alpha = 0.08f))),
                                        shape = RoundedCornerShape(28.dp)
                                    )
                                    .bounceClick(0.96f) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onNewProject()
                                    }
                                    .padding(26.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(62.dp)
                                            .clip(CircleShape)
                                            .background(AccentCyan),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                                    }
                                    Column {
                                        Text("NEW PROJECT", color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp)
                                        Spacer(Modifier.height(4.dp))
                                        Text("Your next 10-hr instant edit starts right here.", color = TextSecondary, fontSize = 13.sp)
                                    }
                                }
                            }
                        }

                        // Resume Active Session card (shown only if media is already loaded)
                        if (state.visualClip != null || state.audioClip != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(EditorCard)
                                    .border(1.dp, AccentCyan.copy(alpha = 0.35f), RoundedCornerShape(22.dp))
                                    .bounceClick(0.96f) { onResumeProject() }
                                    .padding(18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Box(
                                        modifier = Modifier.size(44.dp).clip(CircleShape).background(AccentCyan.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(24.dp))
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text("Resume Current Edit", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Text(
                                            state.audioClip?.displayName ?: state.visualClip?.displayName ?: "Active workspace",
                                            color = TextSecondary,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = AccentCyan)
                            }
                        }

                        // 2-Column Clean Bento Cards: Batch Queue + Templates
                        AnimatedVisibility(
                            visible = visible,
                            enter = fadeIn(tween(420, delayMillis = 90)) + slideInVertically(tween(420, delayMillis = 90)) { 40 }
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                BentoActionCard(
                                    title = "Batch Queue",
                                    subtitle = if (state.batchQueue.isNotEmpty()) "${state.batchQueue.size} queued" else "Multi-episode",
                                    icon = Icons.Default.QueueMusic,
                                    accent = AccentCyan,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenBatchMode()
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                BentoActionCard(
                                    title = "Open Template",
                                    subtitle = "${state.savedTemplates.size} saved",
                                    icon = Icons.Default.Folder,
                                    accent = AccentCyan,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        activeTab = HomeTab.TEMPLATES
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "offline • fast stream-copy • watermark-free",
                            color = TextSecondary.copy(alpha = 0.55f),
                            fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        )
                    }
                }

                HomeTab.EXPORTS -> {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text("Recent Exports", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                                Text("Movies/SwiftCut (${state.recentExports.size} videos)", color = TextSecondary, fontSize = 12.sp)
                            }
                            IconButton(onClick = onRefreshExports) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = AccentCyan)
                            }
                        }
                        if (state.recentExports.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(EditorCard).padding(28.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.VideoLibrary, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(36.dp))
                                    Spacer(Modifier.height(8.dp))
                                    Text("No exported videos yet", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text("Export your first video to see it here.", color = TextSecondary, fontSize = 12.sp)
                                }
                            }
                        } else {
                            state.recentExports.forEach { vid ->
                                val mb = String.format(java.util.Locale.US, "%.1f MB", vid.sizeBytes / (1024.0 * 1024.0))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(EditorCard)
                                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier.width(68.dp).height(44.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AsyncImage(model = vid.contentUri, contentDescription = vid.displayName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        Box(modifier = Modifier.size(22.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(vid.displayName, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${formatTimecode(vid.durationMs)} • $mb", color = TextSecondary, fontSize = 11.sp)
                                    }
                                    IconButton(onClick = {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "video/*"
                                            putExtra(Intent.EXTRA_STREAM, vid.contentUri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        runCatching { context.startActivity(Intent.createChooser(share, "Share Video")) }
                                    }) { Icon(Icons.Default.Share, contentDescription = "Share", tint = TextPrimary, modifier = Modifier.size(19.dp)) }
                                    IconButton(onClick = {
                                        val view = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(vid.contentUri, "video/*")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        runCatching { context.startActivity(view) }
                                    }) { Icon(Icons.Default.OpenInNew, contentDescription = "Play", tint = AccentCyan, modifier = Modifier.size(19.dp)) }
                                }
                            }
                        }
                    }
                }

                HomeTab.TEMPLATES -> {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Saved Templates", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Load any saved Cover + GIF + Text + Filter setup in 1 tap.", color = TextSecondary, fontSize = 12.sp)
                        if (state.savedTemplates.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(EditorCard).padding(28.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.Bookmarks, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(36.dp))
                                    Spacer(Modifier.height(8.dp))
                                    Text("No templates saved yet", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text("Design in Editor -> tap Templates -> Save", color = TextSecondary, fontSize = 12.sp)
                                }
                            }
                        } else {
                            state.savedTemplates.forEach { tpl ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(EditorCard)
                                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
                                        .bounceClick(0.97f) { onLoadTemplate(tpl) }
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(tpl.name, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${tpl.stickers.size} stickers • ${tpl.textLayers.size} texts • ${tpl.aspectRatioName}", color = TextSecondary, fontSize = 12.sp)
                                    }
                                    IconButton(onClick = { onDeleteTemplate(tpl.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AccentCyan)
                                    }
                                }
                            }
                        }
                    }
                }

                HomeTab.SETTINGS -> {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("Settings", color = TextPrimary, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(EditorCard)
                                .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(22.dp))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text("General", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            SettingInfoRow("Video Export Folder", "Default (Movies/SwiftCut)")
                            HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                            SettingInfoRow("Thumbnail Export Folder", "Default (Pictures/SwiftCut)")
                            HorizontalDivider(color = Color.White.copy(alpha = 0.06f))
                            Text("Default Export Resolution", color = TextPrimary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ExportResolution.entries.forEach { res ->
                                    FilterChip(selected = state.exportSettings.resolution == res, onClick = { onSetDefaultResolution(res) }, label = { Text(res.label) })
                                }
                            }
                            Text("Default Output Container", color = TextPrimary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutputContainer.entries.forEach { c ->
                                    FilterChip(selected = state.exportSettings.container == c, onClick = { onSetDefaultContainer(c) }, label = { Text(c.ext.uppercase()) })
                                }
                            }
                        }

                        // About Card (LibreCuts-inspired clean centered hero)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(24.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF23111B), EditorCard)))
                                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp))
                                .padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(AccentCyan),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                            }
                            Text("SwiftCut", color = TextPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                            Text(
                                "v${BuildConfig.VERSION_NAME}",
                                color = AccentCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .border(1.dp, AccentCyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                            Text(
                                "Privacy-friendly, offline 10-hour instant video studio for Android. Export watermark-free videos locally.",
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingInfoRow(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Text(subtitle, color = TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun BentoActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(EditorCard)
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp))
            .bounceClick(0.95f, onClick)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier.size(46.dp).clip(CircleShape).background(accent),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Column {
            Text(title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(subtitle, color = TextSecondary, fontSize = 12.sp)
        }
    }
}
