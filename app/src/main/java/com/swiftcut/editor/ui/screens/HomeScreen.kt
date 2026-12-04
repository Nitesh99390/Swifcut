package com.swiftcut.editor.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.swiftcut.editor.model.EditorUiState
import com.swiftcut.editor.model.ExportResolution
import com.swiftcut.editor.model.OutputContainer
import com.swiftcut.editor.model.SavedTemplate
import android.content.Intent
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.platform.LocalContext
import com.swiftcut.editor.model.ExportedVideoItem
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
        animationSpec = tween(420),
        label = "splash_alpha"
    )

    LaunchedEffect(Unit) {
        started = true
        delay(950L)
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF0E2A38), AmoledBlack)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.scale(scale).alpha(alpha)
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(
                        Brush.linearGradient(listOf(AccentCyan, Color(0xFF3B82F6)))
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Bolt, contentDescription = null, tint = Color.Black, modifier = Modifier.size(48.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text("SwiftCut", color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp)
            Spacer(Modifier.height(4.dp))
            Text("10-HOUR INSTANT STUDIO", color = AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        }
    }
}

@Composable
fun HomeScreen(
    state: EditorUiState,
    onNewProject: () -> Unit,
    onFast10HrMode: () -> Unit,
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

    // Staggered entrance animation for cards
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    Scaffold(
        containerColor = AmoledBlack,
        bottomBar = {
            // Modern Floating Pill Bottom Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(30.dp))
                        .background(Color(0xFF14141C))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(30.dp))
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
                                .background(
                                    if (selected) AccentCyan.copy(alpha = 0.16f) else Color.Transparent
                                )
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
                fadeIn(tween(240)) + slideInVertically(tween(240)) { it / 16 } togetherWith
                    fadeOut(tween(180))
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
                        // Top Brand Header
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("SwiftCut", color = TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                                Text("Offline Pro Video Studio", color = TextSecondary, fontSize = 13.sp)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(AccentCyan.copy(alpha = 0.14f))
                                    .border(1.dp, AccentCyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text("v1.0.04", color = AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(Modifier.height(2.dp))

                        // Hero Card 1: NEW PROJECT (Vibrant Cyan-Midnight Glass Card)
                        AnimatedVisibility(
                            visible = visible,
                            enter = fadeIn(tween(320)) + slideInVertically(tween(320)) { 40 }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(26.dp))
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(Color(0xFF0E2936), Color(0xFF141522))
                                        )
                                    )
                                    .border(
                                        width = 1.dp,
                                        brush = Brush.linearGradient(listOf(AccentCyan.copy(alpha = 0.55f), Color.White.copy(alpha = 0.08f))),
                                        shape = RoundedCornerShape(26.dp)
                                    )
                                    .bounceClick(0.96f) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onNewProject()
                                    }
                                    .padding(24.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(58.dp)
                                            .clip(CircleShape)
                                            .background(Brush.linearGradient(listOf(AccentCyan, Color(0xFF3B82F6)))),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, tint = Color.Black, modifier = Modifier.size(32.dp))
                                    }
                                    Column {
                                        Text("NEW PROJECT", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp)
                                        Spacer(Modifier.height(4.dp))
                                        Text("Multi-track timeline, GIFs, blur canvas & lossless cut.", color = TextSecondary, fontSize = 13.sp)
                                    }
                                }
                            }
                        }

                        // Hero Card 2: FAST 10-HR MODE (Electric Amber-Plum Gradient)
                        AnimatedVisibility(
                            visible = visible,
                            enter = fadeIn(tween(420, delayMillis = 80)) + slideInVertically(tween(420, delayMillis = 80)) { 45 }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(
                                        Brush.linearGradient(
                                            colors = listOf(Color(0xFF28192A), Color(0xFF171320))
                                        )
                                    )
                                    .border(
                                        width = 1.dp,
                                        brush = Brush.linearGradient(listOf(TrackAudioAmber.copy(alpha = 0.45f), Color.White.copy(alpha = 0.08f))),
                                        shape = RoundedCornerShape(24.dp)
                                    )
                                    .bounceClick(0.96f) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onFast10HrMode()
                                    }
                                    .padding(22.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.Bolt, contentDescription = null, tint = TrackAudioAmber, modifier = Modifier.size(22.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Fast 10-Hr Mode", color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Text("1 Image + Long Audio -> 10-Hr MP4 in seconds via stream copy.", color = TextSecondary, fontSize = 12.sp)
                                    }
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = TrackAudioAmber, modifier = Modifier.size(22.dp))
                                }
                            }
                        }

                        // 2-Column Bento Cards: Batch Factory + Templates
                        AnimatedVisibility(
                            visible = visible,
                            enter = fadeIn(tween(500, delayMillis = 150)) + slideInVertically(tween(500, delayMillis = 150)) { 50 }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                BentoActionCard(
                                    title = "Batch Queue",
                                    subtitle = if (state.batchQueue.isNotEmpty()) "${state.batchQueue.size} queued" else "Multi-episode",
                                    icon = Icons.Default.QueueMusic,
                                    accent = TrackTextPurple,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenBatchMode()
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                BentoActionCard(
                                    title = "Templates",
                                    subtitle = "${state.savedTemplates.size} saved",
                                    icon = Icons.Default.Bookmarks,
                                    accent = Color(0xFF10B981),
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        activeTab = HomeTab.TEMPLATES
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "100% offline • zero watermark • instant stream-copy",
                            color = TextSecondary.copy(alpha = 0.5f),
                            fontSize = 11.sp,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        )
                    }
                }


                HomeTab.EXPORTS -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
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
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(EditorCard).padding(28.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.VideoLibrary, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(36.dp))
                                    Spacer(Modifier.height(8.dp))
                                    Text("No exported videos yet", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text("Export your first 10-hr video to see it here!", color = TextSecondary, fontSize = 12.sp)
                                }
                            }
                        } else {
                            state.recentExports.forEach { vid ->
                                val mb = String.format(java.util.Locale.US, "%.1f MB", vid.sizeBytes / (1024.0 * 1024.0))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(EditorCard)
                                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(68.dp)
                                            .height(44.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color.Black),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AsyncImage(
                                            model = vid.contentUri,
                                            contentDescription = vid.displayName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.55f)),
                                            contentAlignment = Alignment.Center
                                        ) {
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
                                    }) { Icon(Icons.Default.Share, contentDescription = "Share", tint = TrackAudioAmber, modifier = Modifier.size(19.dp)) }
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
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Saved Templates", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Load any saved Cover + GIF + Text + Filter setup in 1 tap.", color = TextSecondary, fontSize = 12.sp)
                        if (state.savedTemplates.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(EditorCard)
                                    .padding(28.dp),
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
                                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFFB7185))
                                    }
                                }
                            }
                        }
                    }
                }

                HomeTab.SETTINGS -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text("Studio Settings", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(EditorCard)
                                .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(20.dp))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Default Export Resolution", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ExportResolution.entries.forEach { res ->
                                    FilterChip(
                                        selected = state.exportSettings.resolution == res,
                                        onClick = { onSetDefaultResolution(res) },
                                        label = { Text(res.label) }
                                    )
                                }
                            }
                            Text("Default Output Container", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutputContainer.entries.forEach { c ->
                                    FilterChip(
                                        selected = state.exportSettings.container == c,
                                        onClick = { onSetDefaultContainer(c) },
                                        label = { Text(c.ext.uppercase()) }
                                    )
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(EditorCard)
                                .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(20.dp))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("About SwiftCut", color = AccentCyan, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("Version 1.0.04 Pro • arm64-v8a • 16KB Ready", color = TextPrimary, fontSize = 13.sp)
                            Text("Built for ultra-fast 10-hour audiobook & video exports using zero-reencode stream-copy muxing.", color = TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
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
            .clip(RoundedCornerShape(22.dp))
            .background(EditorCard)
            .border(1.dp, accent.copy(alpha = 0.30f), RoundedCornerShape(22.dp))
            .bounceClick(0.95f, onClick)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
        }
        Column {
            Text(title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(subtitle, color = TextSecondary, fontSize = 11.sp)
        }
    }
}
