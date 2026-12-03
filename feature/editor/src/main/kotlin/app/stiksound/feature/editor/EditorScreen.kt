package app.stiksound.feature.editor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.stiksound.core.domain.AudioMode
import app.stiksound.core.domain.ExportProfileId
import app.stiksound.core.domain.LibraryConsent
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.parseMatteHexRgb
import app.stiksound.core.ui.R
import app.stiksound.core.ui.components.AudioModeSelectorBar
import app.stiksound.core.ui.components.CheckerboardBackground
import app.stiksound.core.ui.components.ClassicAudioTimelineBar
import app.stiksound.core.ui.components.MatteSelectorBar
import app.stiksound.core.ui.components.SquareCropStage
import app.stiksound.core.ui.components.VideoTrimTimelineBar
import app.stiksound.core.ui.formatStikError
import app.stiksound.core.ui.theme.StikColors
import app.stiksound.feature.camera.CameraCaptureDialog
import app.stiksound.feature.library.LibraryConsentDialog
import app.stiksound.feature.library.LibraryScreen
import app.stiksound.feature.whatsapp.WhatsAppPacksDialog
import coil3.ImageLoader
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

@Composable
fun EditorRoute(
    appVersion: String,
    allowFlavorUpdateCheck: Boolean,
    incomingUri: Uri? = null,
    incomingText: String? = null,
    onConsumeIncoming: () -> Unit = {},
    viewModel: EditorViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isRecordingMic by viewModel.isRecordingMic.collectAsStateWithLifecycle()
    val micElapsedMs by viewModel.micElapsedMs.collectAsStateWithLifecycle()
    val consent by viewModel.libraryConsent.collectAsStateWithLifecycle()
    val updateCheckEnabled by viewModel.updateCheckEnabled.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.checkUpdatesIfAllowed(allowFlavorUpdateCheck, appVersion)
    }

    LaunchedEffect(incomingUri, incomingText) {
        if (incomingUri != null) {
            val mime = context.contentResolver.getType(incomingUri).orEmpty()
            if (mime.startsWith("audio/")) {
                viewModel.handleAudioUri(incomingUri)
            } else {
                viewModel.handleVisualUri(incomingUri)
            }
            onConsumeIncoming()
        } else if (!incomingText.isNullOrBlank()) {
            viewModel.handleIncomingShareText(incomingText)
            onConsumeIncoming()
        }
    }

    val imageLoader = remember(context) {
        ImageLoader.Builder(context)
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()
    }

    // Activity Result Launchers
    val pickVisualLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.handleVisualUri(uri)
    }
    val pickAudioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) viewModel.handleAudioUri(uri)
    }
    val openProjectLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.openProjectUri(uri)
    }
    val saveProjectLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.saveProjectToUri(uri)
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startMicRecording()
    }

    var menuOpen by remember { mutableStateOf(false) }
    var cameraOpen by remember { mutableStateOf(false) }
    var libraryOpen by remember { mutableStateOf(false) }
    var libraryConsentPromptOpen by remember { mutableStateOf(false) }
    var socialModalOpen by remember { mutableStateOf(false) }
    var searchModalOpen by remember { mutableStateOf(false) }
    var formatDialogOpen by remember { mutableStateOf(false) }
    var languageDialogOpen by remember { mutableStateOf(false) }
    var aboutDialogOpen by remember { mutableStateOf(false) }
    var whatsAppPacksOpen by remember { mutableStateOf(false) }
    var whatsAppPendingBytes by remember { mutableStateOf<ByteArray?>(null) }
    var whatsAppPendingAnimated by remember { mutableStateOf(false) }

    // Classic audio playback
    var isClassicPlaying by remember { mutableStateOf(false) }
    val classicAudioPlayer = remember { MediaPlayer() }
    DisposableEffect(Unit) {
        onDispose { runCatching { classicAudioPlayer.release() } }
    }

    // Video job ExoPlayer
    val activeVideoJob = state.activeVideoJob
    var isVideoPlaying by remember { mutableStateOf(false) }
    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }
    DisposableEffect(Unit) {
        onDispose { exoPlayer.release() }
    }

    LaunchedEffect(activeVideoJob?.workspace?.sourceFile?.absolutePath, activeVideoJob?.startMs, activeVideoJob?.endMs) {
        if (activeVideoJob == null) {
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            isVideoPlaying = false
        } else {
            val item = MediaItem.Builder()
                .setUri(Uri.fromFile(activeVideoJob.workspace.sourceFile))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(activeVideoJob.startMs.toLong())
                        .setEndPositionMs(activeVideoJob.endMs.toLong())
                        .build(),
                )
                .build()
            exoPlayer.setMediaItem(item)
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
            isVideoPlaying = true
        }
    }

    LaunchedEffect(activeVideoJob?.audioMode, activeVideoJob?.probed?.hasAudio) {
        val job = activeVideoJob
        exoPlayer.volume = if (job != null && job.audioMode == AudioMode.ORIGINAL && job.probed.hasAudio) job.volume else 0f
    }

    fun toggleClassicPlay() {
        if (isClassicPlaying) {
            runCatching { classicAudioPlayer.stop() }
            isClassicPlaying = false
            return
        }
        val audio = state.manifest.audios.firstOrNull() ?: return
        val assoc = state.manifest.associations.firstOrNull() ?: return
        val bytes = state.assets[audio.file] ?: return
        scope.launch {
            runCatching {
                val tmp = File.createTempFile("stik_prev_", ".${audio.format.ext}", context.cacheDir)
                tmp.writeBytes(bytes)
                classicAudioPlayer.reset()
                classicAudioPlayer.setDataSource(tmp.absolutePath)
                classicAudioPlayer.prepare()
                classicAudioPlayer.seekTo(assoc.start_ms)
                classicAudioPlayer.start()
                isClassicPlaying = true
                val playLen = (assoc.end_ms - assoc.start_ms).coerceAtLeast(100)
                delay(playLen.toLong())
                if (isClassicPlaying) {
                    runCatching { classicAudioPlayer.stop() }
                    isClassicPlaying = false
                }
                tmp.delete()
            }.onFailure {
                isClassicPlaying = false
            }
        }
    }

    if (libraryOpen) {
        LibraryScreen(
            onBack = { libraryOpen = false },
            onPickEntry = { entry ->
                libraryOpen = false
                viewModel.importFromLibrary(entry)
            },
        )
        return
    }

    val classicSticker = state.manifest.stickers.firstOrNull()
    val hasVisual = activeVideoJob != null || classicSticker != null
    val hasAudio = if (activeVideoJob != null) {
        activeVideoJob.audioMode != AudioMode.NONE
    } else {
        state.manifest.audios.isNotEmpty()
    }
    val canExport = hasVisual && (
        activeVideoJob != null ||
            hasAudio ||
            state.manifest.export.profile == ExportProfileId.STANDARD_WEBP ||
            state.manifest.export.profile == ExportProfileId.ANIMATED_WEBP
        )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StikColors.Bg)
            .safeDrawingPadding()
            .padding(14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Optional GitHub update banner (sideload flavor only)
        state.availableUpdate?.let { update ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(StikColors.Accent.copy(alpha = 0.14f))
                    .border(1.dp, StikColors.Accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.update_available_banner).replace("{version}", update.version),
                    color = Color(0xFFDCFCE7),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.update_download_link),
                    color = StikColors.OnAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(StikColors.Accent)
                        .clickable {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl))) }
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }

        // Top Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = viewModel::resetWorkspace,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(StikColors.Surface)
                        .border(1.dp, StikColors.Border, CircleShape),
                ) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.reset_tooltip), tint = StikColors.Text)
                }
                IconButton(
                    onClick = { socialModalOpen = true },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(StikColors.Surface)
                        .border(1.dp, StikColors.Border, CircleShape),
                ) {
                    Icon(Icons.Default.Link, contentDescription = stringResource(R.string.social_video_btn), tint = StikColors.Text)
                }
                IconButton(
                    onClick = { cameraOpen = true },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(StikColors.Surface)
                        .border(1.dp, StikColors.Border, CircleShape),
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = stringResource(R.string.camera_btn), tint = StikColors.Text)
                }
                IconButton(
                    onClick = {
                        if (consent == LibraryConsent.ACCEPTED) {
                            libraryOpen = true
                        } else {
                            libraryConsentPromptOpen = true
                        }
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(StikColors.Surface)
                        .border(1.dp, StikColors.Border, CircleShape),
                ) {
                    Icon(Icons.Default.Folder, contentDescription = stringResource(R.string.library_btn), tint = StikColors.Text)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    enabled = canExport && !state.isBusy,
                    onClick = { viewModel.renderExport() },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (canExport) StikColors.Accent else StikColors.Surface)
                        .border(1.dp, if (canExport) StikColors.Accent else StikColors.Border, CircleShape),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = stringResource(R.string.export_tooltip),
                        tint = if (canExport) StikColors.OnAccent else StikColors.Muted,
                    )
                }

                IconButton(
                    enabled = canExport && !state.isBusy,
                    onClick = { viewModel.renderExport(saveDirectlyToGallery = true) },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(StikColors.Surface)
                        .border(1.dp, StikColors.Border, CircleShape),
                ) {
                    Icon(
                        Icons.Default.Download,
                        contentDescription = stringResource(R.string.download_tooltip),
                        tint = if (canExport) StikColors.Text else StikColors.Muted,
                    )
                }

                Box {
                    IconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(StikColors.Surface)
                            .border(1.dp, StikColors.Border, CircleShape),
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = null, tint = StikColors.Text)
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        modifier = Modifier.background(StikColors.Surface),
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_format), color = StikColors.Text) },
                            onClick = { menuOpen = false; formatDialogOpen = true },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.wa_packs_menu), color = StikColors.Text) },
                            onClick = {
                                menuOpen = false
                                whatsAppPendingBytes = null
                                whatsAppPacksOpen = true
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_open_project), color = StikColors.Text) },
                            onClick = {
                                menuOpen = false
                                openProjectLauncher.launch(arrayOf("application/zip", "*/*"))
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_save_project), color = StikColors.Text) },
                            enabled = state.manifest.stickers.isNotEmpty(),
                            onClick = {
                                menuOpen = false
                                saveProjectLauncher.launch("${state.manifest.project.name}.stiksound.zip")
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_language), color = StikColors.Text) },
                            onClick = { menuOpen = false; languageDialogOpen = true },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_about), color = StikColors.Text) },
                            onClick = { menuOpen = false; aboutDialogOpen = true },
                        )
                    }
                }
            }
        }

        // Error or Toast Banner
        state.activeError?.let { err ->
            val copy = formatStikError(context, err)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(StikColors.Danger.copy(alpha = 0.16f))
                    .border(1.dp, StikColors.Danger, RoundedCornerShape(12.dp))
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(copy.title, color = StikColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(copy.action, color = StikColors.Muted, fontSize = 11.sp)
                }
                IconButton(onClick = viewModel::clearError) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close), tint = StikColors.Text)
                }
            }
        }

        state.toastMessage?.let { msg ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(StikColors.Accent.copy(alpha = 0.16f))
                    .border(1.dp, StikColors.Accent, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(msg, color = StikColors.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = viewModel::clearToast) {
                    Text(stringResource(R.string.close), color = StikColors.Accent, fontSize = 11.sp)
                }
            }
        }

        // Center Workspace Stage
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            val ready = state.readyArtifact
            if (ready != null) {
                ReadyPreviewCard(
                    artifact = ready,
                    imageLoader = imageLoader,
                    onShare = {
                        scope.launch {
                            val intent = viewModel.buildShareIntent(ready)
                            context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_btn)))
                        }
                    },
                    onSave = viewModel::saveReadyToGallery,
                    onQuickSendToWhatsApp = {
                        scope.launch {
                            val isAnim = ready.profile == ExportProfileId.ANIMATED_WEBP
                            val intent = viewModel.prepareQuickWhatsAppStickerIntent(ready.bytes, isAnim)
                            if (intent != null) {
                                context.startActivity(intent)
                            }
                        }
                    },
                    onAddToWhatsApp = {
                        whatsAppPendingBytes = ready.bytes
                        whatsAppPendingAnimated = ready.profile == ExportProfileId.ANIMATED_WEBP
                        whatsAppPacksOpen = true
                    },
                    onBack = viewModel::dismissReadyArtifact,
                )
            } else if (activeVideoJob != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SquareCropStage(
                        sourceWidth = activeVideoJob.probed.displayWidth,
                        sourceHeight = activeVideoJob.probed.displayHeight,
                        cropX = activeVideoJob.cropX,
                        cropY = activeVideoJob.cropY,
                        cropZoom = activeVideoJob.cropZoom,
                        forceExact512 = true,
                        matteColor = null,
                        hasAudio = activeVideoJob.probed.hasAudio || activeVideoJob.audioMode == AudioMode.REPLACED,
                        isMuted = activeVideoJob.audioMode == AudioMode.NONE,
                        allowZoom = true,
                        onChangeCrop = viewModel::updateVideoCrop,
                        onTapStage = {
                            if (exoPlayer.isPlaying) {
                                exoPlayer.pause()
                                isVideoPlaying = false
                            } else {
                                exoPlayer.play()
                                isVideoPlaying = true
                            }
                        },
                        modifier = Modifier.size(260.dp),
                    ) { stageMod ->
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    player = exoPlayer
                                    useController = false
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                                }
                            },
                            modifier = stageMod,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.crop_zoom_label), color = StikColors.Muted, fontSize = 11.sp)
                        Slider(
                            value = activeVideoJob.cropZoom,
                            onValueChange = { z -> viewModel.updateVideoCrop(activeVideoJob.cropX, activeVideoJob.cropY, z) },
                            valueRange = Limits.MIN_CROP_ZOOM..Limits.MAX_CROP_ZOOM,
                            colors = SliderDefaults.colors(thumbColor = StikColors.Accent, activeTrackColor = StikColors.Accent),
                            modifier = Modifier.weight(1f),
                        )
                        Text("${"%.1f".format(activeVideoJob.cropZoom)}×", color = StikColors.Text, fontSize = 11.sp)
                        Text(
                            text = stringResource(R.string.crop_center_btn),
                            color = StikColors.Text,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(StikColors.Surface)
                                .border(1.dp, StikColors.Border, RoundedCornerShape(999.dp))
                                .clickable { viewModel.updateVideoCrop(0.5f, 0.5f, activeVideoJob.cropZoom) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                        Text(
                            text = stringResource(R.string.crop_reset_btn),
                            color = StikColors.Text,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(StikColors.Surface)
                                .border(1.dp, StikColors.Border, RoundedCornerShape(999.dp))
                                .clickable { viewModel.updateVideoCrop(0.5f, 0.5f, 1.0f) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            } else if (classicSticker != null) {
                val bytes = state.assets[classicSticker.file]
                val hasTransparency = state.sourceHasTransparentPixels || state.hasBackgroundCutout
                val matte = if (state.transparentBg || !hasTransparency) null else Color(parseMatteHexRgb(classicSticker.edit.matte_color))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    SquareCropStage(
                        sourceWidth = classicSticker.width,
                        sourceHeight = classicSticker.height,
                        cropX = classicSticker.edit.crop_x ?: 0.5f,
                        cropY = classicSticker.edit.crop_y ?: 0.5f,
                        cropZoom = classicSticker.edit.crop_zoom ?: 1.0f,
                        forceExact512 = state.manifest.export.profile == ExportProfileId.STANDARD_WEBP ||
                            state.manifest.export.profile == ExportProfileId.ANIMATED_WEBP,
                        matteColor = matte,
                        hasAudio = hasAudio,
                        isMuted = false,
                        allowZoom = true,
                        onChangeCrop = viewModel::updateClassicCrop,
                        onTapStage = { toggleClassicPlay() },
                        modifier = Modifier.size(260.dp),
                    ) { stageMod ->
                        if (bytes != null) {
                            key(classicSticker.file, bytes.size, state.hasBackgroundCutout) {
                                val req = remember(classicSticker.file, bytes.size, state.hasBackgroundCutout) {
                                    ImageRequest.Builder(context)
                                        .data(bytes)
                                        .memoryCacheKey("${classicSticker.file}_${bytes.size}_${state.hasBackgroundCutout}")
                                        .build()
                                }
                                Image(
                                    painter = rememberAsyncImagePainter(model = req, imageLoader = imageLoader),
                                    contentDescription = classicSticker.source_name,
                                    contentScale = ContentScale.FillBounds,
                                    modifier = stageMod,
                                )
                            }
                        }
                    }

                    MatteSelectorBar(
                        transparentSelected = state.transparentBg,
                        allowTransparent = true,
                        matteHex = classicSticker.edit.matte_color ?: Limits.DEFAULT_MATTE_COLOR,
                        hasCutout = state.hasBackgroundCutout,
                        hasTransparency = hasTransparency,
                        canRemoveBackground = !classicSticker.animated,
                        onToggleCutout = viewModel::toggleBackgroundCutout,
                        onSelectTransparent = { viewModel.selectTransparentMatte(true) },
                        onSelectMatteHex = { hex -> viewModel.selectTransparentMatte(false, hex) },
                    )
                    if (hasAudio && (state.transparentBg ||
                            state.manifest.export.profile == ExportProfileId.STANDARD_WEBP ||
                            state.manifest.export.profile == ExportProfileId.ANIMATED_WEBP)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(StikColors.Surface)
                                .border(1.dp, StikColors.Border, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.editor_transparent_audio_note),
                                color = StikColors.Muted,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = stringResource(R.string.editor_switch_mp4_audio),
                                color = StikColors.Accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { viewModel.selectTransparentMatte(false) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            } else {
                // Empty drop / pick zone
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.5.dp, StikColors.Border, RoundedCornerShape(18.dp))
                        .clickable {
                            pickVisualLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    CheckerboardBackground(modifier = Modifier.fillMaxSize())
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .padding(24.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(StikColors.Bg.copy(alpha = 0.88f))
                            .padding(20.dp),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = StikColors.Accent, modifier = Modifier.size(34.dp))
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.sticker_drop_title), color = StikColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.sticker_drop_hint), color = StikColors.Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                }
            }

            if (state.isBusy) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(StikColors.Bg.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(color = StikColors.Accent)
                        state.busyMessage?.let { msg ->
                            Text(msg, color = StikColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }

        // Bottom Timeline / Audio Dock
        if (activeVideoJob != null) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AudioModeSelectorBar(
                    mode = activeVideoJob.audioMode,
                    hasOriginalAudio = activeVideoJob.probed.hasAudio,
                    audioOffsetMs = activeVideoJob.audioOffsetMs,
                    maxOffsetMs = state.maxDurationMs,
                    enabled = !state.isBusy,
                    onChangeMode = { m ->
                        if (m == AudioMode.REPLACED && activeVideoJob.replacementAudioBytes == null) {
                            pickAudioLauncher.launch("audio/*")
                        } else {
                            viewModel.setVideoAudioMode(m)
                        }
                    },
                    onChangeOffsetMs = viewModel::setVideoAudioOffset,
                )
                VideoTrimTimelineBar(
                    durationMs = activeVideoJob.probed.durationMs,
                    startMs = activeVideoJob.startMs,
                    endMs = activeVideoJob.endMs,
                    maxWindowMs = state.maxDurationMs,
                    effectiveFps = activeVideoJob.probed.effectiveFps,
                    isPlaying = isVideoPlaying,
                    isBusy = state.isBusy,
                    peaks = activeVideoJob.replacementPeaks,
                    onChangeRange = viewModel::updateVideoWindow,
                    onChangeMaxWindowMs = viewModel::setMaxDurationMs,
                    onTogglePlay = {
                        if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                            isVideoPlaying = false
                        } else {
                            exoPlayer.play()
                            isVideoPlaying = true
                        }
                    },
                    onStepFrame = { deltaMs ->
                        exoPlayer.pause()
                        isVideoPlaying = false
                        val next = (exoPlayer.currentPosition + deltaMs).coerceIn(
                            activeVideoJob.startMs.toLong(),
                            activeVideoJob.endMs.toLong(),
                        )
                        exoPlayer.seekTo(next)
                    },
                )
            }
        } else {
            val audio = state.manifest.audios.firstOrNull()
            val assoc = state.manifest.associations.firstOrNull()
            ClassicAudioTimelineBar(
                hasAudio = audio != null && assoc != null,
                durationMs = audio?.duration_ms ?: 0,
                startMs = assoc?.start_ms ?: 0,
                endMs = assoc?.end_ms ?: 0,
                maxWindowMs = state.maxDurationMs,
                peaks = state.waveformPeaks,
                isPlaying = isClassicPlaying,
                isBusy = state.isBusy,
                isRecording = isRecordingMic,
                recordingElapsedMs = micElapsedMs,
                urlInput = state.urlInput,
                onUrlInputChange = viewModel::setUrlInput,
                onSubmitUrl = viewModel::importMyInstantsUrl,
                onOpenSearch = { searchModalOpen = true },
                onPickAudioFile = { pickAudioLauncher.launch("audio/*") },
                onStartRecording = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        viewModel.startMicRecording()
                    } else {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                onStopRecording = viewModel::stopMicRecording,
                onTogglePlay = { toggleClassicPlay() },
                onChangeRange = viewModel::updateClassicAudioTrim,
                onChangeMaxWindowMs = viewModel::setMaxDurationMs,
            )
        }
    }

    if (cameraOpen) {
        CameraCaptureDialog(
            maxDurationMs = state.maxDurationMs,
            onCapturedPhoto = { bytes, name ->
                cameraOpen = false
                viewModel.importCapturedPhoto(bytes, name)
            },
            onCapturedVideo = { file, name ->
                cameraOpen = false
                viewModel.importCapturedVideo(file, name)
            },
            onDismiss = { cameraOpen = false },
        )
    }

    if (libraryConsentPromptOpen) {
        LibraryConsentDialog(
            onAccept = {
                viewModel.acceptLibraryConsent()
                libraryConsentPromptOpen = false
                libraryOpen = true
            },
            onDecline = {
                viewModel.declineLibraryConsent()
                libraryConsentPromptOpen = false
            },
        )
    }

    if (searchModalOpen) {
        MyInstantsSearchDialog(
            results = state.myInstantsResults,
            searching = state.myInstantsSearching,
            onSearch = { q ->
                val lang = context.resources.configuration.locales[0]?.language ?: "en"
                viewModel.searchMyInstants(q, lang)
            },
            onSelectResult = { res ->
                searchModalOpen = false
                viewModel.importMyInstantsUrl(res.mediaUrl ?: res.pageUrl)
            },
            onDismiss = { searchModalOpen = false },
        )
    }

    if (socialModalOpen) {
        SocialImportDialog(
            onImportInstagramPhotoUrl = viewModel::importSocialPhotoUrl,
            onPickLocalVideo = {
                pickVisualLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            },
            onDismiss = { socialModalOpen = false },
        )
    }

    if (formatDialogOpen) {
        ExportFormatDialog(
            activeProfile = state.manifest.export.profile,
            isVideoJob = activeVideoJob != null,
            isAnimatedSticker = classicSticker?.animated == true,
            onSelect = viewModel::setExportProfile,
            onDismiss = { formatDialogOpen = false },
        )
    }

    if (languageDialogOpen) {
        LanguagePickerDialog(onDismiss = { languageDialogOpen = false })
    }

    if (aboutDialogOpen) {
        AboutLicensesDialog(
            appVersion = appVersion,
            allowFlavorUpdateCheck = allowFlavorUpdateCheck,
            updateCheckEnabled = updateCheckEnabled,
            onToggleUpdateCheck = { enabled ->
                viewModel.setUpdateCheckEnabled(enabled, allowFlavorUpdateCheck, appVersion)
            },
            onDismiss = { aboutDialogOpen = false },
        )
    }

    if (whatsAppPacksOpen) {
        WhatsAppPacksDialog(
            pendingStickerWebp = whatsAppPendingBytes,
            pendingStickerAnimated = whatsAppPendingAnimated,
            onDismiss = { whatsAppPacksOpen = false },
        )
    }
}

@Composable
private fun ReadyPreviewCard(
    artifact: app.stiksound.core.domain.ExportArtifact,
    imageLoader: ImageLoader,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onQuickSendToWhatsApp: () -> Unit,
    onAddToWhatsApp: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val isWebp = artifact.profile == ExportProfileId.STANDARD_WEBP || artifact.profile == ExportProfileId.ANIMATED_WEBP
    val isMp4 = artifact.mimeType == "video/mp4"

    val (previewPlayer, previewTempFile) = remember(artifact.fileName, isMp4) {
        if (!isMp4) {
            null to null
        } else {
            val f = File.createTempFile("ready_prev_", ".mp4", context.cacheDir).apply { writeBytes(artifact.bytes) }
            val player = ExoPlayer.Builder(context).build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
                prepare()
                playWhenReady = true
            }
            player to f
        }
    }
    DisposableEffect(previewPlayer, previewTempFile) {
        onDispose {
            previewPlayer?.release()
            previewTempFile?.delete()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .clip(RoundedCornerShape(18.dp))
            .background(StikColors.Surface)
            .border(1.5.dp, StikColors.Accent, RoundedCornerShape(18.dp))
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(200.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (previewPlayer != null) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = previewPlayer
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (isWebp) {
                CheckerboardBackground(modifier = Modifier.fillMaxSize())
                key(artifact.fileName, artifact.bytes.size) {
                    Image(
                        painter = rememberAsyncImagePainter(model = artifact.bytes, imageLoader = imageLoader),
                        contentDescription = artifact.fileName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                Text(artifact.fileName, color = StikColors.Text, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.padding(12.dp))
            }
        }

        val sizeKb = (artifact.bytes.size / 1024.0).roundToInt()
        Text(
            text = "${artifact.fileName} · ${sizeKb} KiB" + (artifact.durationMs?.let { " · ${"%.1f".format(it / 1000.0)}s" } ?: ""),
            color = StikColors.Muted,
            fontSize = 12.sp,
        )

        if (isWebp) {
            ActionPill(
                text = stringResource(R.string.wa_quick_send_sticker),
                accent = true,
                onClick = onQuickSendToWhatsApp,
                modifier = Modifier.fillMaxWidth(),
            )
            ActionPill(
                text = stringResource(R.string.wa_add_to_pack),
                accent = false,
                onClick = onAddToWhatsApp,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActionPill(
                text = stringResource(R.string.share_btn),
                accent = !isWebp,
                onClick = onShare,
                modifier = Modifier.weight(1f),
            )
            ActionPill(
                text = stringResource(R.string.save_gallery_btn),
                accent = false,
                onClick = onSave,
                modifier = Modifier.weight(1f),
            )
        }

        if (isWebp) {
            Text(
                text = stringResource(R.string.wa_webp_note),
                color = StikColors.Muted,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
            )
        } else if (isMp4) {
            Text(
                text = stringResource(R.string.wa_mp4_sound_note),
                color = StikColors.Muted,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
            )
        }

        ActionPill(
            text = stringResource(R.string.back_to_edit_btn),
            accent = false,
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ActionPill(
    text: String,
    accent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (accent) StikColors.Accent else StikColors.Bg)
            .border(1.dp, if (accent) StikColors.Accent else StikColors.Border, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (accent) StikColors.OnAccent else StikColors.Text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
