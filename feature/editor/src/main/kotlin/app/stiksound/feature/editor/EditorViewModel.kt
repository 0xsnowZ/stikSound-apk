package app.stiksound.feature.editor

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.stiksound.core.data.EphemeralJobManager
import app.stiksound.core.data.EphemeralVideoJobWorkspace
import app.stiksound.core.data.LibraryEntryUi
import app.stiksound.core.data.LibraryRepository
import app.stiksound.core.data.ProjectArchiveRepository
import app.stiksound.core.data.SettingsDataStore
import app.stiksound.core.domain.Association
import app.stiksound.core.domain.AudioAsset
import app.stiksound.core.domain.AudioFormat
import app.stiksound.core.domain.AudioMode
import app.stiksound.core.domain.AudioSource
import app.stiksound.core.domain.ExportArtifact
import app.stiksound.core.domain.ExportProfileId
import app.stiksound.core.domain.ExportTargetConfig
import app.stiksound.core.domain.LibraryConsent
import app.stiksound.core.domain.LibraryKind
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.PeakBuckets
import app.stiksound.core.domain.ProjectInfo
import app.stiksound.core.domain.ProjectManifest
import app.stiksound.core.domain.StickerAsset
import app.stiksound.core.domain.StickerEdit
import app.stiksound.core.domain.StickerFormat
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import app.stiksound.core.domain.clampVolume
import app.stiksound.core.domain.defaultTrimForDuration
import app.stiksound.core.domain.slideTrimWindow
import app.stiksound.core.domain.validateAudioTrim
import app.stiksound.core.media.BackgroundRemovalEngine
import app.stiksound.core.media.Media3VideoProcessor
import app.stiksound.core.media.MediaExporter
import app.stiksound.core.media.MicRecorder
import app.stiksound.core.media.ProbedVideoClip
import app.stiksound.core.network.AvailableRelease
import app.stiksound.core.network.InstagramPublicPhotoFetcher
import app.stiksound.core.network.MyInstantsRepository
import app.stiksound.core.network.MyInstantsSearchResult
import app.stiksound.core.network.UpdateChecker
import app.stiksound.core.rustbridge.RustMediaBridge
import app.stiksound.feature.whatsapp.WhatsAppPackRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.util.UUID
import javax.inject.Inject

data class ActiveVideoJobState(
    val workspace: EphemeralVideoJobWorkspace,
    val probed: ProbedVideoClip,
    val sourceName: String,
    val startMs: Int,
    val endMs: Int,
    val cropX: Float = 0.5f,
    val cropY: Float = 0.5f,
    val cropZoom: Float = 1.0f,
    val audioMode: AudioMode,
    val audioOffsetMs: Int = 0,
    val replacementAudioBytes: ByteArray? = null,
    val replacementAudioName: String? = null,
    val replacementAudioDurationMs: Int = 0,
    val replacementAudioStartMs: Int = 0,
    val replacementAudioEndMs: Int = 0,
    val replacementPeaks: PeakBuckets? = null,
    val volume: Float = 1.0f,
)

data class EditorUiState(
    val manifest: ProjectManifest,
    val assets: Map<String, ByteArray> = emptyMap(),
    val waveformPeaks: PeakBuckets? = null,
    val activeVideoJob: ActiveVideoJobState? = null,
    val maxDurationMs: Int = Limits.DEFAULT_VIDEO_MAX_AUDIO_MS,
    val isBusy: Boolean = false,
    val busyMessage: String? = null,
    val readyArtifact: ExportArtifact? = null,
    val activeError: Throwable? = null,
    val toastMessage: String? = null,
    val urlInput: String = "",
    val transparentBg: Boolean = false,
    val sourceHasTransparentPixels: Boolean = false,
    val hasBackgroundCutout: Boolean = false,
    val cutoutOriginalSticker: StickerAsset? = null,
    val cutoutOriginalBytes: ByteArray? = null,
    val myInstantsResults: List<MyInstantsSearchResult> = emptyList(),
    val myInstantsSearching: Boolean = false,
    val availableUpdate: AvailableRelease? = null,
)

@dagger.hilt.android.lifecycle.HiltViewModel
class EditorViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val storage: DeviceStorageBridge,
    private val videoProcessor: Media3VideoProcessor,
    private val exporter: MediaExporter,
    private val jobManager: EphemeralJobManager,
    private val libraryRepo: LibraryRepository,
    private val archiveRepo: ProjectArchiveRepository,
    private val myInstantsRepo: MyInstantsRepository,
    private val igPhotoFetcher: InstagramPublicPhotoFetcher,
    private val micRecorder: MicRecorder,
    private val settings: SettingsDataStore,
    private val updateChecker: UpdateChecker,
    private val bgRemover: BackgroundRemovalEngine,
    private val whatsAppPackRepo: WhatsAppPackRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EditorUiState(manifest = createBlankManifest()))
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    val isRecordingMic: StateFlow<Boolean> = micRecorder.isRecording
    val micElapsedMs: StateFlow<Int> = micRecorder.elapsedMs
    val libraryConsent: StateFlow<LibraryConsent> = libraryRepo.consentFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryConsent.UNSET)
    val updateCheckEnabled: StateFlow<Boolean> = settings.updateCheckEnabledFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    init {
        bgRemover.warmup()
        viewModelScope.launch {
            jobManager.recoverStaleJobs()
        }
    }

    fun checkUpdatesIfAllowed(allowFlavorUpdateCheck: Boolean, appVersion: String) {
        if (!allowFlavorUpdateCheck) return
        viewModelScope.launch {
            if (!settings.updateCheckEnabledFlow.first()) return@launch
            val (lastCheck, cachedVer, cachedUrl) = settings.readCachedUpdate()
            val now = System.currentTimeMillis()
            if (now - lastCheck < 15 * 60_000L && cachedVer != null && cachedUrl != null) {
                if (updateChecker.compareSemver(cachedVer, appVersion) > 0) {
                    _uiState.update { it.copy(availableUpdate = AvailableRelease(cachedVer, cachedUrl)) }
                }
                return@launch
            }
            val latest = updateChecker.checkLatestRelease(appVersion)
            settings.writeCachedUpdate(now, latest?.version, latest?.releaseUrl)
            _uiState.update { it.copy(availableUpdate = latest) }
        }
    }

    fun setUpdateCheckEnabled(enabled: Boolean, allowFlavorUpdateCheck: Boolean, appVersion: String) {
        viewModelScope.launch {
            settings.setUpdateCheckEnabled(enabled)
            if (enabled && allowFlavorUpdateCheck) {
                val latest = updateChecker.checkLatestRelease(appVersion)
                settings.writeCachedUpdate(System.currentTimeMillis(), latest?.version, latest?.releaseUrl)
                _uiState.update { it.copy(availableUpdate = latest) }
            } else if (!enabled) {
                _uiState.update { it.copy(availableUpdate = null) }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(activeError = null) }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun setUrlInput(value: String) {
        _uiState.update { it.copy(urlInput = value) }
    }

    fun resetWorkspace() {
        val jobId = _uiState.value.activeVideoJob?.workspace?.jobId
        viewModelScope.launch { jobManager.cleanupJob(jobId) }
        if (micRecorder.isRecording.value) micRecorder.cancel()
        val prevProfile = _uiState.value.manifest.export.profile
        _uiState.value = EditorUiState(
            manifest = createBlankManifest(prevProfile),
            maxDurationMs = _uiState.value.maxDurationMs,
            availableUpdate = _uiState.value.availableUpdate,
        )
    }

    fun handleVisualUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null, readyArtifact = null) }
            try {
                val mime = storage.resolveMimeType(uri).orEmpty()
                val name = storage.getDisplayName(uri)
                if (mime.startsWith("video/") || name.endsWith(".mp4", true) || name.endsWith(".mov", true) || name.endsWith(".webm", true)) {
                    importVideoFromUri(uri, name)
                } else if (name.endsWith(".stiksound.zip", true) || mime == "application/zip") {
                    val (_, bytes) = storage.readUriBounded(uri, Limits.MAX_PACKAGE_BYTES)
                    openProjectBytes(bytes)
                } else {
                    val (_, bytes) = storage.readUriBounded(uri, Limits.MAX_VIDEO_BYTES.toLong())
                    val videoFmt = videoProcessor.sniffVideoContainer(bytes)
                    if (videoFmt != null) {
                        val ws = jobManager.createJob(videoFmt.ext)
                        ws.sourceFile.writeBytes(bytes)
                        finalizeVideoJob(ws, name)
                    } else {
                        importClassicImageBytes(bytes, name)
                    }
                }
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun handleAudioUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null, readyArtifact = null) }
            try {
                val (name, bytes) = storage.readUriBounded(uri, Limits.MAX_AUDIO_BYTES.toLong())
                importAudioBytes(bytes, name, AudioSource(type = "local"))
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun handleIncomingShareText(text: String) {
        val trimmed = text.trim()
        if (myInstantsRepo.canResolve(trimmed)) {
            _uiState.update { it.copy(urlInput = trimmed) }
            importMyInstantsUrl(trimmed)
        } else {
            importSocialPhotoUrl(trimmed)
        }
    }

    fun importCapturedPhoto(bytes: ByteArray, fileName: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null, readyArtifact = null) }
            try {
                importClassicImageBytes(bytes, fileName)
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun importCapturedVideo(videoFile: File, fileName: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null, readyArtifact = null) }
            try {
                val ws = jobManager.createJob("mp4")
                videoFile.copyTo(ws.sourceFile, overwrite = true)
                videoFile.delete()
                finalizeVideoJob(ws, fileName)
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun importSocialPhotoUrl(rawUrl: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null, readyArtifact = null) }
            try {
                val imported = igPhotoFetcher.fetchPublicPhoto(rawUrl)
                importClassicImageBytes(imported.imageBytes, imported.fileName)
                _uiState.update {
                    it.copy(toastMessage = context.getString(app.stiksound.core.ui.R.string.social_photo_imported_toast))
                }
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun importMyInstantsUrl(rawUrl: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null, readyArtifact = null) }
            try {
                val resolved = myInstantsRepo.resolve(rawUrl)
                val name = resolved.title ?: resolved.mediaUrl.substringAfterLast('/')
                importAudioBytes(
                    bytes = resolved.bytes,
                    sourceName = name,
                    source = AudioSource(
                        type = "myinstants",
                        page_url = resolved.pageUrl,
                        media_url = resolved.mediaUrl,
                        title = resolved.title,
                    ),
                )
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun searchMyInstants(query: String, localeCode: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(myInstantsSearching = true, activeError = null) }
            try {
                val results = myInstantsRepo.search(query, localeCode, limit = 10)
                _uiState.update { it.copy(myInstantsSearching = false, myInstantsResults = results) }
            } catch (e: Throwable) {
                _uiState.update { it.copy(myInstantsSearching = false, activeError = e) }
            }
        }
    }

    fun startMicRecording() {
        micRecorder.start(
            onAutoStopped = { rec ->
                viewModelScope.launch {
                    _uiState.update { it.copy(isBusy = true) }
                    runCatching {
                        importAudioBytes(rec.bytes, rec.name, AudioSource(type = "local"))
                    }.onFailure { err ->
                        _uiState.update { it.copy(isBusy = false, activeError = err) }
                    }.also {
                        rec.file.delete()
                    }
                }
            },
            onError = { err ->
                _uiState.update { it.copy(activeError = err) }
            },
        )
    }

    fun stopMicRecording() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null) }
            try {
                val rec = micRecorder.stop()
                importAudioBytes(rec.bytes, rec.name, AudioSource(type = "local"))
                rec.file.delete()
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun importFromLibrary(entry: LibraryEntryUi) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null, readyArtifact = null) }
            try {
                if (entry.kind == LibraryKind.VIDEO) {
                    val file = libraryRepo.getFile(entry.id)
                        ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Library video file missing.")
                    val ws = jobManager.createJob(entry.format)
                    file.copyTo(ws.sourceFile, overwrite = true)
                    finalizeVideoJob(ws, entry.sourceName, skipLibrarySave = true)
                } else if (entry.kind == LibraryKind.AUDIO) {
                    val bytes = libraryRepo.getBytes(entry.id)
                        ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Library audio file missing.")
                    importAudioBytes(bytes, entry.sourceName, AudioSource(type = "local"), skipLibrarySave = true)
                } else {
                    val bytes = libraryRepo.getBytes(entry.id)
                        ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Library image file missing.")
                    importClassicImageBytes(bytes, entry.sourceName, skipLibrarySave = true)
                }
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun openProjectUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null, readyArtifact = null) }
            try {
                val (_, bytes) = storage.readUriBounded(uri, Limits.MAX_PACKAGE_BYTES)
                openProjectBytes(bytes)
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun saveProjectToUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null) }
            try {
                val state = _uiState.value
                val zipBytes = archiveRepo.saveProjectZip(state.manifest, state.assets)
                storage.writeBytesToDocumentUri(uri, zipBytes)
                _uiState.update { it.copy(isBusy = false, toastMessage = "${state.manifest.project.name}.stiksound.zip") }
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun updateClassicCrop(cropX: Float, cropY: Float, cropZoom: Float) {
        _uiState.update { state ->
            val sticker = state.manifest.stickers.firstOrNull() ?: return@update state
            val updated = sticker.copy(
                edit = sticker.edit.copy(
                    crop_x = cropX.coerceIn(0f, 1f),
                    crop_y = cropY.coerceIn(0f, 1f),
                    crop_zoom = cropZoom.coerceIn(Limits.MIN_CROP_ZOOM, Limits.MAX_CROP_ZOOM),
                ),
            )
            state.copy(
                manifest = state.manifest.copy(
                    project = state.manifest.project.copy(updated_at = nowUtc()),
                    stickers = listOf(updated),
                ),
                readyArtifact = null,
            )
        }
    }

    fun toggleBackgroundCutout() {
        val state = _uiState.value
        val currentSticker = state.manifest.stickers.firstOrNull() ?: return
        if (state.hasBackgroundCutout) {
            val origSticker = state.cutoutOriginalSticker
            val origBytes = state.cutoutOriginalBytes
            if (origSticker != null && origBytes != null) {
                val nextAssets = state.assets.toMutableMap()
                nextAssets.remove(currentSticker.file)
                nextAssets[origSticker.file] = origBytes
                val restoredSticker = origSticker.copy(edit = currentSticker.edit)
                _uiState.update { cur ->
                    val nextTransparent = cur.sourceHasTransparentPixels && cur.transparentBg
                    val hasAudio = cur.manifest.audios.isNotEmpty()
                    val nextProfile = if (!nextTransparent && (hasAudio || restoredSticker.animated)) {
                        ExportProfileId.VIDEO_MP4
                    } else {
                        cur.manifest.export.profile
                    }
                    cur.copy(
                        manifest = cur.manifest.copy(
                            project = cur.manifest.project.copy(updated_at = nowUtc()),
                            stickers = listOf(restoredSticker),
                            export = cur.manifest.export.copy(profile = nextProfile),
                        ),
                        assets = nextAssets,
                        hasBackgroundCutout = false,
                        cutoutOriginalSticker = null,
                        cutoutOriginalBytes = null,
                        transparentBg = nextTransparent,
                        readyArtifact = null,
                    )
                }
            }
            return
        }
        removeBackgroundAndApply(targetTransparent = true, targetHex = null)
    }

    fun selectTransparentMatte(transparent: Boolean, hex: String? = null) {
        val state = _uiState.value
        val sticker = state.manifest.stickers.firstOrNull()
        if (state.activeVideoJob == null &&
            sticker != null &&
            !sticker.animated &&
            !state.sourceHasTransparentPixels &&
            !state.hasBackgroundCutout
        ) {
            removeBackgroundAndApply(targetTransparent = transparent, targetHex = hex)
            return
        }
        applyMatteState(transparent = transparent, hex = hex)
    }

    private fun applyMatteState(transparent: Boolean, hex: String? = null) {
        _uiState.update { state ->
            val sticker = state.manifest.stickers.firstOrNull()
            val resolvedHex = hex ?: sticker?.edit?.matte_color ?: Limits.DEFAULT_MATTE_COLOR
            val nextSticker = sticker?.copy(
                edit = sticker.edit.copy(matte_color = resolvedHex),
            )
            val hasAudio = state.manifest.audios.isNotEmpty()
            val isAnimated = state.activeVideoJob != null || sticker?.animated == true
            val profile = if (transparent) {
                if (state.manifest.export.profile == ExportProfileId.VIDEO_MP4) {
                    if (isAnimated) ExportProfileId.ANIMATED_WEBP else ExportProfileId.STANDARD_WEBP
                } else {
                    state.manifest.export.profile
                }
            } else {
                when {
                    (isAnimated || hasAudio) && (state.manifest.export.profile == ExportProfileId.STANDARD_WEBP || state.manifest.export.profile == ExportProfileId.ANIMATED_WEBP) ->
                        ExportProfileId.VIDEO_MP4
                    !isAnimated && !hasAudio ->
                        ExportProfileId.STANDARD_WEBP
                    else ->
                        state.manifest.export.profile
                }
            }
            state.copy(
                transparentBg = transparent,
                manifest = state.manifest.copy(
                    export = state.manifest.export.copy(profile = profile),
                    stickers = if (nextSticker != null) listOf(nextSticker) else state.manifest.stickers,
                ),
                readyArtifact = null,
            )
        }
    }

    private fun removeBackgroundAndApply(targetTransparent: Boolean, targetHex: String?) {
        val snapshot = _uiState.value
        val sticker = snapshot.manifest.stickers.firstOrNull() ?: return
        val sourceBytes = snapshot.cutoutOriginalBytes ?: snapshot.assets[sticker.file] ?: return
        if (sticker.animated) {
            applyMatteState(transparent = targetTransparent, hex = targetHex)
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = context.getString(app.stiksound.core.ui.R.string.bg_removing_status),
                    activeError = null,
                    readyArtifact = null,
                )
            }
            try {
                val cutoutPng = bgRemover.removeBackground(sourceBytes)
                val probe = RustMediaBridge.probeImage(cutoutPng)
                val cutoutFile = "assets/${genId("stk")}.png"

                _uiState.update { cur ->
                    val currentSticker = cur.manifest.stickers.firstOrNull() ?: sticker
                    val nextAssets = cur.assets.toMutableMap()
                    nextAssets.remove(currentSticker.file)
                    nextAssets[cutoutFile] = cutoutPng

                    val resolvedHex = targetHex ?: currentSticker.edit.matte_color ?: Limits.DEFAULT_MATTE_COLOR
                    val cutoutSticker = currentSticker.copy(
                        file = cutoutFile,
                        format = StickerFormat.PNG,
                        width = probe.width,
                        height = probe.height,
                        has_alpha = true,
                        edit = currentSticker.edit.copy(matte_color = resolvedHex),
                    )
                    val hasAudio = cur.manifest.audios.isNotEmpty()
                    val nextProfile = when {
                        targetTransparent -> ExportProfileId.STANDARD_WEBP
                        hasAudio -> ExportProfileId.VIDEO_MP4
                        else -> ExportProfileId.STANDARD_WEBP
                    }
                    cur.copy(
                        manifest = cur.manifest.copy(
                            project = cur.manifest.project.copy(updated_at = nowUtc()),
                            stickers = listOf(cutoutSticker),
                            export = cur.manifest.export.copy(profile = nextProfile),
                        ),
                        assets = nextAssets,
                        hasBackgroundCutout = true,
                        cutoutOriginalSticker = cur.cutoutOriginalSticker ?: sticker,
                        cutoutOriginalBytes = cur.cutoutOriginalBytes ?: sourceBytes,
                        transparentBg = targetTransparent,
                        isBusy = false,
                        busyMessage = null,
                        readyArtifact = null,
                    )
                }
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "Background removal failed", e)
                _uiState.update { it.copy(isBusy = false, busyMessage = null, activeError = e) }
            }
        }
    }

    fun setExportProfile(profile: ExportProfileId) {
        _uiState.update { state ->
            state.copy(
                manifest = state.manifest.copy(export = state.manifest.export.copy(profile = profile)),
                readyArtifact = null,
            )
        }
    }

    fun updateClassicAudioTrim(startMs: Int, endMs: Int) {
        _uiState.update { state ->
            val audio = state.manifest.audios.firstOrNull() ?: return@update state
            val assoc = state.manifest.associations.firstOrNull() ?: return@update state
            val gifMin = resolveGifMinMs(state.manifest.stickers.firstOrNull(), state.maxDurationMs)
            val safeRange = slideTrimWindow(startMs, endMs - startMs, audio.duration_ms, state.maxDurationMs)
            val desiredSpan = maxOf(safeRange.second - safeRange.first, gifMin).coerceAtMost(minOf(audio.duration_ms, state.maxDurationMs))
            val fixedStart = safeRange.first.coerceIn(0, (audio.duration_ms - desiredSpan).coerceAtLeast(0))
            val fixedEnd = (fixedStart + desiredSpan).coerceAtMost(audio.duration_ms)
            val nextAssoc = assoc.copy(start_ms = fixedStart, end_ms = fixedEnd)
            state.copy(
                manifest = state.manifest.copy(associations = listOf(nextAssoc)),
                readyArtifact = null,
            )
        }
    }

    fun setMaxDurationMs(maxMs: Int) {
        val clamped = if (maxMs <= 5_000) 5_000 else 10_000
        _uiState.update { state ->
            val nextJob = state.activeVideoJob?.let { job ->
                val maxEnd = minOf(job.probed.durationMs, job.startMs + clamped)
                val end = job.endMs.coerceIn((job.startMs + Limits.MIN_TRIM_DURATION_MS).coerceAtMost(maxEnd), maxEnd)
                job.copy(endMs = end)
            }
            val nextAssoc = state.manifest.associations.firstOrNull()?.let { assoc ->
                val audio = state.manifest.audios.firstOrNull()
                if (audio != null) {
                    val end = minOf(audio.duration_ms, assoc.start_ms + clamped)
                    assoc.copy(end_ms = end)
                } else {
                    assoc
                }
            }
            state.copy(
                maxDurationMs = clamped,
                activeVideoJob = nextJob,
                manifest = state.manifest.copy(
                    associations = if (nextAssoc != null) listOf(nextAssoc) else state.manifest.associations,
                ),
                readyArtifact = null,
            )
        }
    }

    fun updateVideoCrop(cropX: Float, cropY: Float, cropZoom: Float) {
        _uiState.update { state ->
            val job = state.activeVideoJob ?: return@update state
            state.copy(
                activeVideoJob = job.copy(
                    cropX = cropX.coerceIn(0f, 1f),
                    cropY = cropY.coerceIn(0f, 1f),
                    cropZoom = cropZoom.coerceIn(Limits.MIN_CROP_ZOOM, Limits.MAX_CROP_ZOOM),
                ),
                readyArtifact = null,
            )
        }
    }

    fun updateVideoWindow(startMs: Int, endMs: Int) {
        _uiState.update { state ->
            val job = state.activeVideoJob ?: return@update state
            val maxDur = job.probed.durationMs
            val s = startMs.coerceIn(0, (maxDur - Limits.MIN_TRIM_DURATION_MS).coerceAtLeast(0))
            val e = endMs.coerceIn(s + Limits.MIN_TRIM_DURATION_MS, minOf(maxDur, s + state.maxDurationMs))
            state.copy(activeVideoJob = job.copy(startMs = s, endMs = e), readyArtifact = null)
        }
    }

    fun setVideoAudioMode(mode: AudioMode) {
        _uiState.update { state ->
            val job = state.activeVideoJob ?: return@update state
            val effective = if (mode == AudioMode.ORIGINAL && !job.probed.hasAudio) AudioMode.NONE else mode
            state.copy(activeVideoJob = job.copy(audioMode = effective), readyArtifact = null)
        }
    }

    fun setVideoAudioOffset(offsetMs: Int) {
        _uiState.update { state ->
            val job = state.activeVideoJob ?: return@update state
            state.copy(
                activeVideoJob = job.copy(audioOffsetMs = offsetMs.coerceIn(0, state.maxDurationMs)),
                readyArtifact = null,
            )
        }
    }

    fun renderExport(profileOverride: ExportProfileId? = null, saveDirectlyToGallery: Boolean = false) {
        Log.i("EditorViewModel", "renderExport start: override=$profileOverride save=$saveDirectlyToGallery")
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, activeError = null) }
            try {
                val state = _uiState.value
                val job = state.activeVideoJob
                val artifact = if (job != null) {
                    val targetProfile = profileOverride ?: state.manifest.export.profile
                    val effectiveProfile = if (targetProfile == ExportProfileId.STANDARD_WEBP || targetProfile == ExportProfileId.SOUND_BUNDLE) {
                        ExportProfileId.VIDEO_MP4
                    } else {
                        targetProfile
                    }
                    exporter.exportVideoJob(
                        sourceFile = job.workspace.sourceFile,
                        projectName = job.sourceName.substringBeforeLast('.'),
                        displayWidth = job.probed.displayWidth,
                        displayHeight = job.probed.displayHeight,
                        startMs = job.startMs,
                        endMs = job.endMs,
                        cropX = job.cropX,
                        cropY = job.cropY,
                        cropZoom = job.cropZoom,
                        audioMode = job.audioMode,
                        replacementAudioBytes = job.replacementAudioBytes,
                        audioStartMs = job.replacementAudioStartMs,
                        audioEndMs = job.replacementAudioEndMs,
                        audioOffsetMs = job.audioOffsetMs,
                        volume = clampVolume(job.volume),
                        profile = effectiveProfile,
                        maxWindowMs = state.maxDurationMs,
                    )
                } else {
                    val sticker = state.manifest.stickers.firstOrNull()
                        ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_IMAGE, "Load a sticker first.")
                    val stickerBytes = state.assets[sticker.file]
                        ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Sticker bytes missing.")
                    val audioBytes = state.manifest.audios.firstOrNull()?.let { state.assets[it.file] }
                    exporter.exportClassic(
                        manifest = state.manifest,
                        stickerBytes = stickerBytes,
                        audioBytes = audioBytes,
                        profileOverride = profileOverride,
                        maxWindowMsOverride = state.maxDurationMs,
                        applyMatteBackground = !state.transparentBg,
                    )
                }

                if (saveDirectlyToGallery) {
                    val loc = storage.saveArtifactToDevice(artifact)
                    val msg = context.getString(app.stiksound.core.ui.R.string.saved_to_gallery).replace("{location}", loc)
                    _uiState.update { it.copy(isBusy = false, readyArtifact = artifact, toastMessage = msg) }
                } else {
                    _uiState.update { it.copy(isBusy = false, readyArtifact = artifact) }
                }
            } catch (e: Throwable) {
                Log.e("EditorViewModel", "renderExport failed", e)
                _uiState.update { it.copy(isBusy = false, activeError = e) }
            }
        }
    }

    fun dismissReadyArtifact() {
        _uiState.update { it.copy(readyArtifact = null) }
    }

    suspend fun buildShareIntent(artifact: ExportArtifact) = storage.buildShareIntent(artifact)

    suspend fun prepareQuickWhatsAppStickerIntent(webpBytes: ByteArray, isAnimated: Boolean): Intent? {
        _uiState.update { it.copy(isBusy = true, activeError = null) }
        return try {
            val pack = whatsAppPackRepo.quickInstallPackForSticker(webpBytes, isAnimated)
            val intent = whatsAppPackRepo.buildInstallIntent(pack)
            if (intent == null) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        toastMessage = context.getString(app.stiksound.core.ui.R.string.wa_not_installed),
                    )
                }
            } else {
                _uiState.update { it.copy(isBusy = false) }
            }
            intent
        } catch (e: Throwable) {
            Log.e("EditorViewModel", "Quick WhatsApp sticker install failed", e)
            _uiState.update { it.copy(isBusy = false, activeError = e) }
            null
        }
    }

    fun saveReadyToGallery() {
        val art = _uiState.value.readyArtifact ?: return
        viewModelScope.launch {
            runCatching { storage.saveArtifactToDevice(art) }
                .onSuccess { loc ->
                    val msg = context.getString(app.stiksound.core.ui.R.string.saved_to_gallery).replace("{location}", loc)
                    _uiState.update { it.copy(toastMessage = msg) }
                }
                .onFailure { err -> _uiState.update { it.copy(activeError = err) } }
        }
    }

    fun acceptLibraryConsent() = viewModelScope.launch { libraryRepo.acceptConsent() }
    fun declineLibraryConsent() = viewModelScope.launch { libraryRepo.declineConsent() }

    private suspend fun importVideoFromUri(uri: Uri, displayName: String) {
        val ext = displayName.substringAfterLast('.', "mp4")
        val ws = jobManager.createJob(ext)
        storage.copyUriToFileBounded(uri, ws.sourceFile, Limits.MAX_VIDEO_BYTES.toLong())
        finalizeVideoJob(ws, displayName)
    }

    private suspend fun finalizeVideoJob(
        ws: EphemeralVideoJobWorkspace,
        sourceName: String,
        skipLibrarySave: Boolean = false,
    ) {
        val probed = try {
            videoProcessor.probeVideo(ws.sourceFile)
        } catch (e: Throwable) {
            jobManager.cleanupJob(ws.jobId)
            throw e
        }

        val prevJobId = _uiState.value.activeVideoJob?.workspace?.jobId
        if (prevJobId != null && prevJobId != ws.jobId) {
            jobManager.cleanupJob(prevJobId)
        }

        val maxWin = _uiState.value.maxDurationMs
        val initialEnd = minOf(probed.durationMs, maxWin)
        val audioMode = if (probed.hasAudio) AudioMode.ORIGINAL else AudioMode.NONE

        val jobState = ActiveVideoJobState(
            workspace = ws,
            probed = probed,
            sourceName = sourceName,
            startMs = 0,
            endMs = initialEnd,
            audioMode = audioMode,
        )
        _uiState.update {
            it.copy(
                activeVideoJob = jobState,
                isBusy = false,
                readyArtifact = null,
            )
        }

        if (!skipLibrarySave) {
            viewModelScope.launch {
                runCatching {
                    libraryRepo.putFileFromDiskIfAccepted(
                        sourceFile = ws.sourceFile,
                        sourceName = sourceName,
                        kind = LibraryKind.VIDEO,
                        format = probed.container.ext,
                        width = probed.displayWidth,
                        height = probed.displayHeight,
                        durationMs = probed.durationMs,
                        animated = true,
                        thumbBytes = probed.thumbJpegBytes,
                    )
                }
            }
        }
    }

    private suspend fun importClassicImageBytes(
        bytes: ByteArray,
        sourceName: String,
        skipLibrarySave: Boolean = false,
    ) {
        val prevJobId = _uiState.value.activeVideoJob?.workspace?.jobId
        if (prevJobId != null) jobManager.cleanupJob(prevJobId)

        val probe = RustMediaBridge.probeImage(bytes)
        val format = probe.format
        val id = genId("stk")
        val file = "assets/$id.${format.ext}"
        val sticker = StickerAsset(
            id = id,
            file = file,
            source_name = sourceName.take(255).ifBlank { "$id.${format.ext}" },
            format = format,
            width = probe.width,
            height = probe.height,
            has_alpha = probe.hasAlpha,
            animated = probe.animated,
            duration_ms = if (probe.durationMs > 0) probe.durationMs else null,
        )

        val prev = _uiState.value
        val nextAssets = prev.assets.toMutableMap()
        prev.manifest.stickers.forEach { nextAssets.remove(it.file) }
        nextAssets[file] = bytes

        val existingAudio = prev.manifest.audios.firstOrNull()?.takeIf { it.source.type != "video-track" }
        val assoc = existingAudio?.let { aud ->
            val old = prev.manifest.associations.firstOrNull()
            val gifMin = resolveGifMinMs(sticker, prev.maxDurationMs)
            val end = old?.end_ms ?: minOf(aud.duration_ms, prev.maxDurationMs)
            val start = old?.start_ms ?: 0
            val fixedEnd = maxOf(end, minOf(aud.duration_ms, start + gifMin))
            Association(
                id = old?.id ?: genId("asc"),
                sticker_id = sticker.id,
                audio_id = aud.id,
                start_ms = start,
                end_ms = fixedEnd,
                volume = old?.volume ?: 1f,
            )
        }

        val updatedManifest = prev.manifest.copy(
            project = prev.manifest.project.copy(
                name = sourceName.substringBeforeLast('.').take(80).ifEmpty { "Sticker" },
                updated_at = nowUtc(),
            ),
            stickers = listOf(sticker),
            audios = if (existingAudio != null) listOf(existingAudio) else emptyList(),
            associations = if (assoc != null) listOf(assoc) else emptyList(),
            active_association_id = assoc?.id,
        )

        val hasAlphaPx = bgRemover.hasTransparentPixels(bytes, animatedHint = probe.animated)
        val resolvedProfile = when {
            existingAudio != null -> ExportProfileId.VIDEO_MP4
            probe.animated -> if (prev.manifest.export.profile == ExportProfileId.ANIMATED_WEBP) ExportProfileId.ANIMATED_WEBP else ExportProfileId.VIDEO_MP4
            else -> ExportProfileId.STANDARD_WEBP
        }
        val finalManifest = updatedManifest.copy(
            export = updatedManifest.export.copy(profile = resolvedProfile),
        )
        _uiState.update {
            it.copy(
                manifest = finalManifest,
                assets = nextAssets,
                activeVideoJob = null,
                sourceHasTransparentPixels = hasAlphaPx,
                hasBackgroundCutout = false,
                cutoutOriginalSticker = null,
                cutoutOriginalBytes = null,
                transparentBg = false,
                isBusy = false,
                busyMessage = null,
                readyArtifact = null,
            )
        }

        if (!skipLibrarySave) {
            viewModelScope.launch {
                runCatching {
                    libraryRepo.putBytesIfAccepted(
                        bytes = bytes,
                        sourceName = sourceName,
                        kind = if (probe.animated && format == StickerFormat.GIF) LibraryKind.GIF else LibraryKind.IMAGE,
                        format = format.ext,
                        width = probe.width,
                        height = probe.height,
                        durationMs = probe.durationMs.takeIf { it > 0 },
                        animated = probe.animated,
                    )
                }
            }
        }
    }

    private suspend fun importAudioBytes(
        bytes: ByteArray,
        sourceName: String,
        source: AudioSource,
        skipLibrarySave: Boolean = false,
    ) {
        val probed = RustMediaBridge.probeAudio(bytes)
        val audioInfo = probed.probe
        val state = _uiState.value
        val activeJob = state.activeVideoJob

        if (activeJob != null) {
            val trim = defaultTrimForDuration(audioInfo.durationMs, state.maxDurationMs)
            _uiState.update {
                it.copy(
                    activeVideoJob = activeJob.copy(
                        audioMode = AudioMode.REPLACED,
                        replacementAudioBytes = bytes,
                        replacementAudioName = sourceName,
                        replacementAudioDurationMs = audioInfo.durationMs,
                        replacementAudioStartMs = trim.startMs,
                        replacementAudioEndMs = trim.endMs,
                        replacementPeaks = probed.peaks,
                    ),
                    isBusy = false,
                    urlInput = "",
                    readyArtifact = null,
                )
            }
        } else {
            val id = genId("aud")
            val file = "assets/$id.${audioInfo.format.ext}"
            val asset = AudioAsset(
                id = id,
                file = file,
                source_name = sourceName.take(255).ifBlank { "$id.${audioInfo.format.ext}" },
                format = audioInfo.format,
                duration_ms = audioInfo.durationMs,
                sample_rate = audioInfo.sampleRate,
                channels = audioInfo.channels,
                source = source,
            )
            val nextAssets = state.assets.toMutableMap()
            state.manifest.audios.forEach { nextAssets.remove(it.file) }
            nextAssets[file] = bytes

            val sticker = state.manifest.stickers.firstOrNull()
            val assoc = sticker?.let { s ->
                val trim = defaultTrimForDuration(audioInfo.durationMs, state.maxDurationMs)
                val gifMin = resolveGifMinMs(s, state.maxDurationMs)
                Association(
                    id = genId("asc"),
                    sticker_id = s.id,
                    audio_id = asset.id,
                    start_ms = trim.startMs,
                    end_ms = maxOf(trim.endMs, minOf(audioInfo.durationMs, gifMin)),
                )
            }

            _uiState.update {
                val switchesToMp4 = state.manifest.export.profile == ExportProfileId.STANDARD_WEBP ||
                    state.manifest.export.profile == ExportProfileId.ANIMATED_WEBP
                val nextProfile = if (switchesToMp4) ExportProfileId.VIDEO_MP4 else state.manifest.export.profile
                it.copy(
                    manifest = state.manifest.copy(
                        project = state.manifest.project.copy(updated_at = nowUtc()),
                        stickers = sticker?.let { s -> listOf(s.copy(audio_mode = AudioMode.REPLACED)) } ?: emptyList(),
                        audios = listOf(asset),
                        associations = if (assoc != null) listOf(assoc) else emptyList(),
                        active_association_id = assoc?.id,
                        export = state.manifest.export.copy(profile = nextProfile),
                    ),
                    transparentBg = if (switchesToMp4) false else it.transparentBg,
                    assets = nextAssets,
                    waveformPeaks = probed.peaks,
                    isBusy = false,
                    urlInput = "",
                    readyArtifact = null,
                )
            }
        }

        if (!skipLibrarySave) {
            viewModelScope.launch {
                runCatching {
                    libraryRepo.putBytesIfAccepted(
                        bytes = bytes,
                        sourceName = sourceName,
                        kind = LibraryKind.AUDIO,
                        format = audioInfo.format.ext,
                        durationMs = audioInfo.durationMs,
                    )
                }
            }
        }
    }

    private suspend fun openProjectBytes(zipBytes: ByteArray) {
        // Clear any active video job before hydrating opened .stiksound.zip
        val prevJobId = _uiState.value.activeVideoJob?.workspace?.jobId
        if (prevJobId != null) jobManager.cleanupJob(prevJobId)

        val opened = archiveRepo.openProjectZip(zipBytes)
        val firstAudio = opened.manifest.audios.firstOrNull()
        val peaks = firstAudio?.let { aud ->
            opened.assets[aud.file]?.let { bytes ->
                runCatching { RustMediaBridge.probeAudio(bytes).peaks }.getOrNull()
            }
        }
        val assoc = opened.manifest.associations.firstOrNull()
        val maxWindow = if (assoc != null && assoc.end_ms - assoc.start_ms <= 5_000) 5_000 else Limits.DEFAULT_VIDEO_MAX_AUDIO_MS

        val openedSticker = opened.manifest.stickers.firstOrNull()
        val hasAlphaPx = openedSticker?.let { stk ->
            opened.assets[stk.file]?.let { bgRemover.hasTransparentPixels(it, animatedHint = stk.animated) }
        } ?: false

        _uiState.update {
            it.copy(
                manifest = opened.manifest,
                assets = opened.assets,
                waveformPeaks = peaks,
                activeVideoJob = null,
                maxDurationMs = maxWindow,
                sourceHasTransparentPixels = hasAlphaPx,
                hasBackgroundCutout = false,
                cutoutOriginalSticker = null,
                cutoutOriginalBytes = null,
                transparentBg = false,
                isBusy = false,
                busyMessage = null,
                readyArtifact = null,
            )
        }
    }

    private fun resolveGifMinMs(sticker: StickerAsset?, maxAudioMs: Int): Int {
        if (sticker != null && sticker.format == StickerFormat.GIF && sticker.animated && (sticker.duration_ms ?: 0) > 0) {
            return sticker.duration_ms!!.coerceIn(Limits.MIN_TRIM_DURATION_MS, maxAudioMs)
        }
        return Limits.MIN_TRIM_DURATION_MS
    }

    private fun createBlankManifest(profile: ExportProfileId = ExportProfileId.VIDEO_MP4): ProjectManifest {
        val now = nowUtc()
        return ProjectManifest(
            schema_version = "2.0",
            project = ProjectInfo(id = genId("prj"), name = "Untitled sticker", created_at = now, updated_at = now),
            export = ExportTargetConfig(profile = profile),
        )
    }

    private fun genId(prefix: String): String =
        "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(12)}"

    private fun nowUtc(): String = Instant.now().toString()

    override fun onCleared() {
        super.onCleared()
        micRecorder.cancel()
        val jobId = _uiState.value.activeVideoJob?.workspace?.jobId
        if (jobId != null) {
            kotlinx.coroutines.runBlocking { jobManager.cleanupJob(jobId) }
        }
    }
}
