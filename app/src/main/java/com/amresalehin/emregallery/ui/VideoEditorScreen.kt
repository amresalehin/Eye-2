package com.amresalehin.emregallery.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as Media3MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.capcraft.CapCraftLauncher
import com.amresalehin.emregallery.capcraft.VideoCropPreset
import com.amresalehin.emregallery.capcraft.VideoEditSpec
import com.amresalehin.emregallery.capcraft.VideoEditorEngine
import com.amresalehin.emregallery.capcraft.VideoEditorRequest
import com.amresalehin.emregallery.capcraft.VideoExportCodec
import com.amresalehin.emregallery.capcraft.VideoExportResolution
import com.amresalehin.emregallery.capcraft.VideoFilterPreset
import com.amresalehin.emregallery.capcraft.VideoMetadataInfo
import com.amresalehin.emregallery.capcraft.VideoOverlayPosition
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class VideoStudioTab(val label: String) {
    TRIM("Trim & Cut"),
    TRANSFORM("Transform"),
    TEXT("Text"),
    AUDIO("Audio & Speed"),
    COLOR("Color"),
    EXPORT("AI & Export"),
}

private val SPEED_OPTIONS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 4f)

/**
 * 100% native pure-Kotlin monochrome Video Editor Studio for Emre Gallery.
 * Powered by AndroidX Media3 Transformer & ExoPlayer plus Emre Gallery's bundled ONNX Runtime.
 */
@Composable
fun NativeVideoEditorScreen(
    request: VideoEditorRequest?,
    allGalleryMedia: List<MediaItem> = emptyList(),
    onBack: () -> Unit,
) {
    val galleryVideos = remember(allGalleryMedia) {
        allGalleryMedia.filter { it.isVideo && !it.isTrashed }
    }
    var activeUris by remember(request) {
        mutableStateOf(CapCraftLauncher.extractUris(request?.items.orEmpty()))
    }
    val launchedDirectly = remember(request) {
        CapCraftLauncher.extractUris(request?.items.orEmpty()).isNotEmpty()
    }

    if (activeUris.isEmpty()) {
        VideoPickerHub(
            galleryVideos = galleryVideos,
            onBack = onBack,
            onSelectUris = { uris -> activeUris = uris },
        )
    } else {
        VideoEditorStudio(
            uris = activeUris,
            onBack = {
                if (launchedDirectly) {
                    onBack()
                } else {
                    activeUris = emptyList()
                }
            },
            onExportFinished = onBack,
        )
    }
}

@Composable
private fun VideoPickerHub(
    galleryVideos: List<MediaItem>,
    onBack: () -> Unit,
    onSelectUris: (List<Uri>) -> Unit,
) {
    BackHandler(onBack = onBack)
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var selectedUris by remember { mutableStateOf<List<String>>(emptyList()) }

    val systemPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 12)
    ) { uris ->
        if (uris.isNotEmpty()) onSelectUris(uris)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.onBackground,
                )
            }
            Text(
                text = if (selectedUris.isEmpty()) "Video Editor" else "${selectedUris.size} selected",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onBackground,
                modifier = Modifier.weight(1f),
            )
            if (selectedUris.isNotEmpty()) {
                Button(
                    onClick = { onSelectUris(selectedUris.map(Uri::parse)) },
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = if (selectedUris.size > 1) "Merge (${selectedUris.size})" else "Edit",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            } else {
                OutlinedButton(
                    onClick = {
                        systemPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                        )
                    },
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Pick", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        Text(
            text = "Tap a video to edit, or select multiple to merge in sequence",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )

        if (galleryVideos.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.VideoLibrary,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        text = "No videos in your gallery yet",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.onSurface,
                    )
                    Button(
                        onClick = {
                            systemPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        }
                    ) {
                        Text("Choose Video")
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(galleryVideos, key = { it.id }) { item ->
                    val index = selectedUris.indexOf(item.uri)
                    val isSelected = index >= 0
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.surfaceContainerHigh)
                            .then(
                                if (isSelected) {
                                    Modifier.border(2.dp, colors.primary, RoundedCornerShape(12.dp))
                                } else {
                                    Modifier
                                }
                            )
                            .clickable {
                                if (selectedUris.isEmpty()) {
                                    onSelectUris(listOf(Uri.parse(item.uri)))
                                } else {
                                    selectedUris = if (isSelected) {
                                        selectedUris - item.uri
                                    } else {
                                        selectedUris + item.uri
                                    }
                                }
                            },
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(item.uri)
                                .crossfade(true)
                                .build(),
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) colors.primary else Color.Black.copy(alpha = 0.55f)
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                                .clickable {
                                    selectedUris = if (isSelected) {
                                        selectedUris - item.uri
                                    } else {
                                        selectedUris + item.uri
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = colors.onPrimary,
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(6.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.65f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Videocam,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun VideoEditorStudio(
    uris: List<Uri>,
    onBack: () -> Unit,
    onExportFinished: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    var metadata by remember(uris) { mutableStateOf(VideoMetadataInfo(0L, 0, 0, 0)) }
    var spec by remember(uris) { mutableStateOf(VideoEditSpec()) }
    var activeTab by remember { mutableStateOf(VideoStudioTab.TRIM) }
    var isPlaying by remember { mutableStateOf(false) }
    var currentPositionMs by remember { mutableLongStateOf(0L) }
    var isProcessing by remember { mutableStateOf(false) }
    var processingLabel by remember { mutableStateOf("Exporting") }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var isRunningAiCutout by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { audioUri ->
        if (audioUri != null) {
            val name = resolveDisplayName(context, audioUri) ?: "Audio Track"
            spec = spec.copy(
                backgroundAudioUri = audioUri,
                backgroundAudioName = name,
            )
            statusMessage = "Added music: $name"
        }
    }

    val exoPlayer = remember(uris) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ALL
            uris.forEach { uri -> addMediaItem(Media3MediaItem.fromUri(uri)) }
            prepare()
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            activeJob?.cancel()
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(uris) {
        val info = VideoEditorEngine.probeMetadata(context, uris.first())
        metadata = info
        if (info.durationMs > 0L) {
            spec = spec.copy(startMs = 0L, endMs = info.durationMs)
        }
    }

    LaunchedEffect(spec.speed, spec.muteAudio) {
        exoPlayer.setPlaybackSpeed(spec.speed.coerceIn(0.25f, 4f))
        exoPlayer.volume = if (spec.muteAudio) 0f else 1f
    }

    LaunchedEffect(exoPlayer, spec.startMs, spec.endMs, spec.cutStartMs, spec.cutEndMs, uris.size) {
        while (true) {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            currentPositionMs = pos
            if (uris.size == 1 && spec.endMs > spec.startMs && exoPlayer.isPlaying) {
                val cs = spec.cutStartMs
                val ce = spec.cutEndMs
                if (pos < spec.startMs || pos >= spec.endMs) {
                    exoPlayer.seekTo(spec.startMs)
                } else if (cs != null && ce != null && ce > cs && pos >= cs && pos < ce) {
                    exoPlayer.seekTo(ce.coerceAtMost(spec.endMs))
                }
            }
            delay(120L)
        }
    }

    BackHandler {
        if (isProcessing) {
            activeJob?.cancel()
            isProcessing = false
        } else {
            onBack()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = {
                    if (isProcessing) {
                        activeJob?.cancel()
                        isProcessing = false
                    } else {
                        onBack()
                    }
                }
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.onBackground,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (uris.size > 1) "Merge ${uris.size} Clips" else "Video Editor",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metadata.displayWidth > 0 && metadata.displayHeight > 0) {
                    Text(
                        text = "${metadata.displayWidth}×${metadata.displayHeight} · ${VideoEditorEngine.formatDuration(metadata.durationMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            IconButton(
                enabled = !isProcessing && !isRunningAiCutout,
                onClick = {
                    spec = VideoEditSpec(startMs = 0L, endMs = metadata.durationMs)
                    statusMessage = "Edits reset"
                },
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Reset edits",
                    tint = colors.onBackground,
                )
            }
            Button(
                enabled = !isProcessing && !isRunningAiCutout,
                onClick = {
                    exoPlayer.pause()
                    isProcessing = true
                    processingLabel = "Exporting"
                    exportProgress = 0f
                    statusMessage = null
                    activeJob = scope.launch {
                        runCatching {
                            VideoEditorEngine.exportVideo(
                                context = context,
                                uris = uris,
                                spec = spec,
                                primaryMetadata = metadata,
                                onProgress = { p -> exportProgress = p },
                            )
                        }.onSuccess { saved ->
                            isProcessing = false
                            statusMessage = "Saved ${saved.displayName} (${VideoEditorEngine.formatSize(saved.sizeBytes)})"
                            onExportFinished()
                        }.onFailure { err ->
                            isProcessing = false
                            statusMessage = err.message ?: "Export failed"
                        }
                    }
                },
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Export", style = MaterialTheme.typography.labelLarge)
            }
        }

        // Video Preview Viewport
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        player = exoPlayer
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) {
                        view.player = exoPlayer
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        rotationZ = spec.rotationDegrees.toFloat()
                        scaleX = if (spec.flipHorizontal) -1f else 1f
                        scaleY = if (spec.flipVertical) -1f else 1f
                    },
            )

            // Live Text / Watermark Preview Badge
            val previewText = spec.overlayText.trim()
            if (previewText.isNotEmpty()) {
                val badgeAlignment = when (spec.overlayPosition) {
                    VideoOverlayPosition.TOP -> Alignment.TopCenter
                    VideoOverlayPosition.CENTER -> Alignment.Center
                    VideoOverlayPosition.BOTTOM -> Alignment.BottomCenter
                }
                val bottomPad = if (spec.overlayPosition == VideoOverlayPosition.BOTTOM) 58.dp else 18.dp
                Box(
                    modifier = Modifier
                        .align(badgeAlignment)
                        .padding(top = 18.dp, bottom = bottomPad, start = 16.dp, end = 16.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (spec.overlayDarkPill) Color(0xBF121212) else Color(0xD7F5F5F5)
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = if (spec.overlayDarkPill) Color.White else Color(0xFF141414),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Play / Pause pill + scrubber
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                IconButton(
                    onClick = {
                        if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                        } else {
                            if (uris.size == 1 && currentPositionMs >= spec.endMs && spec.endMs > spec.startMs) {
                                exoPlayer.seekTo(spec.startMs)
                            }
                            exoPlayer.play()
                        }
                    },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = Color.White,
                    )
                }
                Text(
                    text = VideoEditorEngine.formatDuration(currentPositionMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
                val totalMs = (exoPlayer.duration.takeIf { it > 0L } ?: metadata.durationMs).coerceAtLeast(1L)
                Slider(
                    value = (currentPositionMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f),
                    onValueChange = { fraction ->
                        val target = (fraction * totalMs).toLong()
                        exoPlayer.seekTo(target)
                        currentPositionMs = target
                    },
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = VideoEditorEngine.formatDuration(totalMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.8f),
                )
            }

            // Export / Audio Extraction Progress Overlay
            if (isProcessing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.78f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = colors.surfaceContainer,
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 28.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "$processingLabel ${(exportProgress * 100).toInt()}%",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.onSurface,
                            )
                            LinearProgressIndicator(
                                progress = { exportProgress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedButton(
                                onClick = {
                                    activeJob?.cancel()
                                    isProcessing = false
                                    statusMessage = "$processingLabel cancelled"
                                }
                            ) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            }
        }

        if (statusMessage != null) {
            Text(
                text = statusMessage.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Studio Tab Selector
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(VideoStudioTab.entries) { tab ->
                val selected = tab == activeTab
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (selected) colors.primary else colors.surfaceContainerLow,
                    border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant),
                    modifier = Modifier.clickable { activeTab = tab },
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = if (selected) colors.onPrimary else colors.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }

        // Active Control Panel
        Surface(
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.outlineVariant),
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(236.dp),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (activeTab) {
                    VideoStudioTab.TRIM -> {
                        if (uris.size > 1) {
                            item {
                                Text(
                                    text = "Merging ${uris.size} videos in order. All Transform, Text, Audio, Color, and Export settings apply across the sequence.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        } else {
                            item {
                                val durationMs = metadata.durationMs.coerceAtLeast(1000L)
                                val (safeStart, safeEnd) = VideoEditorEngine.sanitizeTrimRange(
                                    spec.startMs,
                                    spec.endMs,
                                    durationMs,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "Start: ${VideoEditorEngine.formatDuration(safeStart)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.onSurface,
                                    )
                                    Text(
                                        text = "Clip: ${VideoEditorEngine.formatDuration((safeEnd - safeStart).coerceAtLeast(0L))}",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.onSurface,
                                    )
                                    Text(
                                        text = "End: ${VideoEditorEngine.formatDuration(safeEnd)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.onSurface,
                                    )
                                }
                                RangeSlider(
                                    value = safeStart.toFloat()..safeEnd.toFloat(),
                                    onValueChange = { range ->
                                        val s = range.start.toLong()
                                        val e = range.endInclusive.toLong()
                                        val (cs, ce) = VideoEditorEngine.sanitizeTrimRange(s, e, durationMs)
                                        spec = spec.copy(startMs = cs, endMs = ce)
                                    },
                                    valueRange = 0f..durationMs.toFloat(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val (cs, ce) = VideoEditorEngine.sanitizeTrimRange(
                                                currentPositionMs,
                                                spec.endMs,
                                                durationMs,
                                            )
                                            spec = spec.copy(startMs = cs, endMs = ce)
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("Set Start Here")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val (cs, ce) = VideoEditorEngine.sanitizeTrimRange(
                                                spec.startMs,
                                                currentPositionMs,
                                                durationMs,
                                            )
                                            spec = spec.copy(startMs = cs, endMs = ce)
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("Set End Here")
                                    }
                                }
                            }
                            item {
                                val durationMs = metadata.durationMs.coerceAtLeast(1000L)
                                val (safeStart, safeEnd) = VideoEditorEngine.sanitizeTrimRange(
                                    spec.startMs,
                                    spec.endMs,
                                    durationMs,
                                )
                                val hasCut = spec.cutStartMs != null && spec.cutEndMs != null
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = if (hasCut) {
                                            "Cut Out: ${VideoEditorEngine.formatDuration(spec.cutStartMs ?: 0L)} – ${VideoEditorEngine.formatDuration(spec.cutEndMs ?: 0L)}"
                                        } else {
                                            "Cut Out Middle Segment"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.onSurface,
                                    )
                                    if (hasCut) {
                                        OutlinedButton(
                                            onClick = { spec = spec.copy(cutStartMs = null, cutEndMs = null) },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            Text("Clear Cut")
                                        }
                                    } else {
                                        OutlinedButton(
                                            enabled = safeEnd - safeStart >= 1500L,
                                            onClick = {
                                                val span = safeEnd - safeStart
                                                val cs = safeStart + (span / 3L)
                                                val ce = safeStart + ((span * 2L) / 3L)
                                                spec = spec.copy(cutStartMs = cs, cutEndMs = ce)
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            Text("Add Cut")
                                        }
                                    }
                                }
                                if (hasCut && safeEnd > safeStart + 500L) {
                                    val cs = (spec.cutStartMs ?: safeStart).coerceIn(safeStart, safeEnd - 200L)
                                    val ce = (spec.cutEndMs ?: safeEnd).coerceIn(cs + 200L, safeEnd)
                                    RangeSlider(
                                        value = cs.toFloat()..ce.toFloat(),
                                        onValueChange = { range ->
                                            val s = range.start.toLong().coerceIn(safeStart, safeEnd - 200L)
                                            val e = range.endInclusive.toLong().coerceIn(s + 200L, safeEnd)
                                            spec = spec.copy(cutStartMs = s, cutEndMs = e)
                                        },
                                        valueRange = safeStart.toFloat()..safeEnd.toFloat(),
                                    )
                                }
                            }
                        }
                    }

                    VideoStudioTab.TRANSFORM -> {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { spec = spec.copy(rotationDegrees = (spec.rotationDegrees + 90) % 360) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    Icon(Icons.Filled.ScreenRotation, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("${spec.rotationDegrees}°")
                                }
                                OutlinedButton(
                                    onClick = { spec = spec.copy(flipHorizontal = !spec.flipHorizontal) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    Icon(Icons.Filled.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (spec.flipHorizontal) "Flip H ✓" else "Flip H")
                                }
                                OutlinedButton(
                                    onClick = { spec = spec.copy(flipVertical = !spec.flipVertical) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    Icon(Icons.Filled.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (spec.flipVertical) "Flip V ✓" else "Flip V")
                                }
                            }
                        }
                        item {
                            Text(
                                text = "Aspect Crop",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(VideoCropPreset.entries) { preset ->
                                    SelectableChip(
                                        label = preset.label,
                                        selected = spec.cropPreset == preset,
                                        onClick = { spec = spec.copy(cropPreset = preset) },
                                    )
                                }
                            }
                        }
                    }

                    VideoStudioTab.TEXT -> {
                        item {
                            OutlinedTextField(
                                value = spec.overlayText,
                                onValueChange = { if (it.length <= 80) spec = spec.copy(overlayText = it) },
                                label = { Text("Caption or Watermark") },
                                singleLine = true,
                                trailingIcon = {
                                    if (spec.overlayText.isNotEmpty()) {
                                        IconButton(onClick = { spec = spec.copy(overlayText = "") }) {
                                            Icon(Icons.Default.Close, contentDescription = "Clear text")
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    VideoOverlayPosition.entries.forEach { pos ->
                                        SelectableChip(
                                            label = pos.label,
                                            selected = spec.overlayPosition == pos,
                                            onClick = { spec = spec.copy(overlayPosition = pos) },
                                        )
                                    }
                                }
                                SelectableChip(
                                    label = if (spec.overlayDarkPill) "Dark Pill" else "Light Pill",
                                    selected = spec.overlayDarkPill,
                                    onClick = { spec = spec.copy(overlayDarkPill = !spec.overlayDarkPill) },
                                )
                            }
                        }
                    }

                    VideoStudioTab.AUDIO -> {
                        item {
                            Text(
                                text = "Playback & Export Speed (${spec.speed}x)",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(SPEED_OPTIONS) { factor ->
                                    SelectableChip(
                                        label = "${factor}x",
                                        selected = kotlin.math.abs(spec.speed - factor) < 0.01f,
                                        onClick = { spec = spec.copy(speed = factor) },
                                    )
                                }
                            }
                        }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Mute Original Audio",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurface,
                                )
                                Switch(
                                    checked = spec.muteAudio,
                                    onCheckedChange = { spec = spec.copy(muteAudio = it) },
                                )
                            }
                        }
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = { audioPicker.launch(arrayOf("audio/*")) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Filled.Audiotrack, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = spec.backgroundAudioName ?: "Add Background Music",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (spec.backgroundAudioUri != null) {
                                    IconButton(
                                        onClick = {
                                            spec = spec.copy(backgroundAudioUri = null, backgroundAudioName = null)
                                            statusMessage = "Background music removed"
                                        }
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove music", tint = colors.onSurface)
                                    }
                                }
                            }
                        }
                        item {
                            OutlinedButton(
                                enabled = !isProcessing && !isRunningAiCutout,
                                onClick = {
                                    exoPlayer.pause()
                                    isProcessing = true
                                    processingLabel = "Extracting Audio"
                                    exportProgress = 0f
                                    statusMessage = null
                                    activeJob = scope.launch {
                                        runCatching {
                                            VideoEditorEngine.extractAudio(
                                                context = context,
                                                uri = uris.first(),
                                                spec = spec,
                                                metadata = metadata,
                                                onProgress = { p -> exportProgress = p },
                                            )
                                        }.onSuccess { saved ->
                                            isProcessing = false
                                            statusMessage = "Extracted ${saved.displayName} (${VideoEditorEngine.formatSize(saved.sizeBytes)}) to Music/EmreGallery"
                                        }.onFailure { err ->
                                            isProcessing = false
                                            statusMessage = err.message ?: "Audio extraction failed"
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Filled.Audiotrack, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Extract Audio Track (.m4a)")
                            }
                        }
                    }

                    VideoStudioTab.COLOR -> {
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(VideoFilterPreset.entries) { preset ->
                                    SelectableChip(
                                        label = preset.label,
                                        selected = spec.filterPreset == preset,
                                        onClick = { spec = spec.copy(filterPreset = preset) },
                                    )
                                }
                            }
                        }
                        item {
                            AdjustmentSliderRow(
                                label = "Brightness",
                                value = spec.brightness,
                                range = -0.6f..0.6f,
                                valueLabel = "%+.0f%%".format(spec.brightness * 100f),
                                onValueChange = { spec = spec.copy(brightness = it) },
                            )
                            AdjustmentSliderRow(
                                label = "Contrast",
                                value = spec.contrast,
                                range = -0.6f..0.6f,
                                valueLabel = "%+.0f%%".format(spec.contrast * 100f),
                                onValueChange = { spec = spec.copy(contrast = it) },
                            )
                            AdjustmentSliderRow(
                                label = "Saturation",
                                value = spec.saturation,
                                range = -1f..1f,
                                valueLabel = "%+.0f%%".format(spec.saturation * 100f),
                                onValueChange = { spec = spec.copy(saturation = it) },
                            )
                            AdjustmentSliderRow(
                                label = "Hue",
                                value = spec.hue,
                                range = -180f..180f,
                                valueLabel = "%+.0f°".format(spec.hue),
                                onValueChange = { spec = spec.copy(hue = it) },
                            )
                        }
                    }

                    VideoStudioTab.EXPORT -> {
                        item {
                            Text(
                                text = "Frame & On-Device AI (ONNX Runtime)",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    enabled = !isProcessing && !isRunningAiCutout,
                                    onClick = {
                                        scope.launch {
                                            runCatching {
                                                VideoEditorEngine.captureFrame(
                                                    context = context,
                                                    uri = uris.first(),
                                                    positionMs = currentPositionMs,
                                                )
                                            }.onSuccess { saved ->
                                                statusMessage = "Saved frame: ${saved.displayName}"
                                            }.onFailure { err ->
                                                statusMessage = err.message ?: "Could not capture frame"
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Save Frame")
                                }
                                OutlinedButton(
                                    enabled = !isProcessing && !isRunningAiCutout,
                                    onClick = {
                                        exoPlayer.pause()
                                        isRunningAiCutout = true
                                        statusMessage = "Running on-device AI cutout…"
                                        scope.launch {
                                            runCatching {
                                                VideoEditorEngine.captureAiCutoutFrame(
                                                    context = context,
                                                    uri = uris.first(),
                                                    positionMs = currentPositionMs,
                                                    onStatus = { msg -> statusMessage = msg },
                                                )
                                            }.onSuccess { saved ->
                                                isRunningAiCutout = false
                                                statusMessage = "Saved AI Cutout PNG: ${saved.displayName}"
                                            }.onFailure { err ->
                                                isRunningAiCutout = false
                                                statusMessage = err.message ?: "AI cutout failed"
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    if (isRunningAiCutout) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    } else {
                                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text("AI Cutout")
                                }
                            }
                        }
                        item {
                            Text(
                                text = "Resolution",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(VideoExportResolution.entries) { res ->
                                    SelectableChip(
                                        label = res.label,
                                        selected = spec.resolution == res,
                                        onClick = { spec = spec.copy(resolution = res) },
                                    )
                                }
                            }
                        }
                        item {
                            Text(
                                text = "Video Codec",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                VideoExportCodec.entries.forEach { codec ->
                                    SelectableChip(
                                        label = codec.label,
                                        selected = spec.codec == codec,
                                        onClick = { spec = spec.copy(codec = codec) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment
}

@Composable
private fun SelectableChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.primary else colors.surfaceContainer,
        border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = colors.onPrimary,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) colors.onPrimary else colors.onSurface,
            )
        }
    }
}

@Composable
private fun AdjustmentSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    onValueChange: (Float) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurface,
            modifier = Modifier.width(74.dp),
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = valueLabel,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.width(44.dp),
        )
    }
}
