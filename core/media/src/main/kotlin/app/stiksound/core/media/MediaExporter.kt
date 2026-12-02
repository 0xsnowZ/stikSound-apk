package app.stiksound.core.media

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import app.stiksound.core.data.ProjectArchiveRepository
import app.stiksound.core.domain.AudioMode
import app.stiksound.core.domain.BundleMetadata
import app.stiksound.core.domain.ExportArtifact
import app.stiksound.core.domain.ExportProfileId
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.ProjectManifest
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import app.stiksound.core.domain.sanitizeExportName
import app.stiksound.core.rustbridge.RgbaFrame
import app.stiksound.core.rustbridge.RustMediaBridge
import app.stiksound.core.rustbridge.TimedRgbaFrame
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaExporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val videoProcessor: Media3VideoProcessor,
    private val archiveRepo: ProjectArchiveRepository,
) {
    suspend fun exportClassic(
        manifest: ProjectManifest,
        stickerBytes: ByteArray,
        audioBytes: ByteArray?,
        profileOverride: ExportProfileId? = null,
        maxWindowMsOverride: Int? = null,
    ): ExportArtifact = withContext(Dispatchers.IO) {
        val profile = profileOverride ?: manifest.export.profile
        if (profile == ExportProfileId.NATIVE_SOUND_STICKER) {
            throw StikSoundException(StikSoundErrorCode.EXPORT_UNSUPPORTED, "Native WhatsApp sound sticker profile is disabled.")
        }
        val sticker = manifest.stickers.firstOrNull()
            ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_IMAGE, "No sticker loaded.")
        val safeName = sanitizeExportName(manifest.project.name)
        val cropX = sticker.edit.crop_x ?: 0.5f
        val cropY = sticker.edit.crop_y ?: 0.5f
        val cropZoom = sticker.edit.crop_zoom ?: 1.0f
        val matte = sticker.edit.matte_color ?: Limits.DEFAULT_MATTE_COLOR

        when (profile) {
            ExportProfileId.STANDARD_WEBP -> {
                if (sticker.animated) {
                    throw StikSoundException(
                        StikSoundErrorCode.ANIMATED_WEBP_UNSUPPORTED,
                        "Static WebP export does not support animated stickers.",
                    )
                }
                val frame = RustMediaBridge.renderCroppedStickerRgba(
                    bytes = stickerBytes,
                    cropX = cropX,
                    cropY = cropY,
                    cropZoom = cropZoom,
                    forceExact512 = true,
                    matteHex = null,
                )
                val webp = encodeStaticWebpWithLossyFallback(frame)
                ExportArtifact(profile, "$safeName-sticker.webp", "image/webp", webp)
            }

            ExportProfileId.ANIMATED_WEBP -> {
                if (sticker.format.name == "WEBP" && sticker.animated && stickerBytes.size <= Limits.MAX_ANIMATED_WEBP_BYTES) {
                    RustMediaBridge.validateWhatsappWebp(stickerBytes, requireAnimated = true)
                    return@withContext ExportArtifact(profile, "$safeName-animated.webp", "image/webp", stickerBytes, sticker.duration_ms)
                }
                if (sticker.format.name != "GIF") {
                    throw StikSoundException(StikSoundErrorCode.ANIMATED_WEBP_UNSUPPORTED, "Animated WebP requires a GIF or video source.")
                }
                val cap = (maxWindowMsOverride ?: profile.maxAudioMs).coerceIn(Limits.MIN_TRIM_DURATION_MS, profile.maxAudioMs)
                val startMs = sticker.edit.video_start_ms ?: 0
                val endMs = (sticker.edit.video_end_ms ?: (startMs + cap)).coerceAtMost(startMs + cap)
                val webp = RustMediaBridge.encodeAnimatedWebpFromGif(stickerBytes, cropX, cropY, cropZoom, startMs, endMs)
                ExportArtifact(profile, "$safeName-animated.webp", "image/webp", webp, endMs - startMs)
            }

            ExportProfileId.SOUND_BUNDLE -> {
                val assoc = manifest.associations.firstOrNull()
                val aud = audioBytes ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_AUDIO, "Attach audio first.")
                if (assoc == null) throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_AUDIO, "Attach audio first.")

                val webpBytes = if (sticker.format.name == "WEBP" && sticker.animated && stickerBytes.size <= Limits.MAX_ANIMATED_WEBP_BYTES) {
                    stickerBytes
                } else {
                    val frame = RustMediaBridge.renderCroppedStickerRgba(stickerBytes, cropX, cropY, cropZoom, true, null)
                    encodeStaticWebpWithLossyFallback(frame)
                }

                val pcm = RustMediaBridge.renderTrimmedPcmS16Le(
                    bytes = aud,
                    startMs = assoc.start_ms,
                    endMs = assoc.end_ms,
                    volume = assoc.volume,
                    maxAllowedMs = maxWindowMsOverride ?: profile.maxAudioMs,
                )
                val oggOpus = OggOpusMuxer.encodePcmS16LeToOggOpus(pcm)
                val bundleManifest = manifest.copy(
                    bundle = BundleMetadata(created_at = Instant.now().toString()),
                )
                val zip = archiveRepo.buildSoundBundleZip(bundleManifest, webpBytes, oggOpus)
                ExportArtifact(profile, "$safeName-stiksound.zip", "application/zip", zip, assoc.end_ms - assoc.start_ms)
            }

            ExportProfileId.VIDEO_WEBM_ALPHA -> {
                throw StikSoundException(
                    StikSoundErrorCode.EXPORT_UNSUPPORTED,
                    "Transparent VP9 WebM encoding is unavailable on this Android build. Select MP4 or Animated WebP.",
                )
            }

            ExportProfileId.VIDEO_MP4 -> {
                val assoc = manifest.associations.firstOrNull()
                val allowSilent = sticker.audio_mode == AudioMode.NONE && sticker.animated
                if ((assoc == null || audioBytes == null) && !allowSilent) {
                    throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_AUDIO, "Attach audio before exporting.")
                }

                val maxAudioMs = (maxWindowMsOverride ?: profile.maxAudioMs).coerceIn(Limits.MIN_TRIM_DURATION_MS, profile.maxAudioMs)
                val gifMinMs = if (sticker.format.name == "GIF" && sticker.animated && (sticker.duration_ms ?: 0) > 0) {
                    sticker.duration_ms!!.coerceIn(Limits.MIN_TRIM_DURATION_MS, maxAudioMs)
                } else {
                    Limits.MIN_TRIM_DURATION_MS
                }
                val trimSpanMs = if (assoc != null) (assoc.end_ms - assoc.start_ms) else maxAudioMs
                val durationMs = maxOf(trimSpanMs, gifMinMs).coerceAtMost(maxAudioMs)

                val wavBytes = if (assoc != null && audioBytes != null && sticker.audio_mode != AudioMode.NONE) {
                    RustMediaBridge.renderSyncedWav(
                        bytes = audioBytes,
                        startMs = assoc.start_ms,
                        endMs = assoc.end_ms,
                        volume = assoc.volume,
                        audioOffsetMs = assoc.audio_offset_ms ?: 0,
                        targetDurationMs = durationMs,
                    )
                } else {
                    null
                }

                val outFile = File.createTempFile("stik_mp4_", ".mp4", context.cacheDir)
                try {
                    val frames: List<TimedRgbaFrame>
                    val frameW: Int
                    val frameH: Int
                    if (sticker.format.name == "GIF" && sticker.animated) {
                        val decoded = RustMediaBridge.decodeGifCroppedFrames(
                            gifBytes = stickerBytes,
                            cropX = cropX,
                            cropY = cropY,
                            cropZoom = cropZoom,
                            forceExact512 = true,
                            targetDurationMs = durationMs,
                        )
                        frames = decoded.map { f ->
                            // Composite each GIF frame onto solid matte for H.264 MP4
                            TimedRgbaFrame(compositeRgbaBytesOnMatte(f.rgba, matte), f.durationMs)
                        }
                        frameW = Limits.STICKER_DIMENSION_PX
                        frameH = Limits.STICKER_DIMENSION_PX
                    } else {
                        val rendered = RustMediaBridge.renderCroppedStickerRgba(
                            bytes = stickerBytes,
                            cropX = cropX,
                            cropY = cropY,
                            cropZoom = cropZoom,
                            forceExact512 = false,
                            matteHex = matte,
                        )
                        frames = listOf(TimedRgbaFrame(rendered.rgba, durationMs))
                        frameW = rendered.width
                        frameH = rendered.height
                    }

                    StillOrGifToMp4Encoder.encodeFramesWithWavToMp4(
                        frames = frames,
                        width = frameW,
                        height = frameH,
                        wavBytes = wavBytes,
                        targetDurationMs = durationMs,
                        outputFile = outFile,
                    )
                    val mp4Bytes = outFile.readBytes()
                    val sec = maxAudioMs / 1000
                    ExportArtifact(profile, "$safeName-${sec}s.mp4", "video/mp4", mp4Bytes, durationMs)
                } finally {
                    outFile.delete()
                }
            }

            ExportProfileId.NATIVE_SOUND_STICKER -> error("Unreachable")
        }
    }

    suspend fun exportVideoJob(
        sourceFile: File,
        projectName: String,
        displayWidth: Int,
        displayHeight: Int,
        startMs: Int,
        endMs: Int,
        cropX: Float,
        cropY: Float,
        cropZoom: Float,
        audioMode: AudioMode,
        replacementAudioBytes: ByteArray?,
        audioStartMs: Int,
        audioEndMs: Int,
        audioOffsetMs: Int,
        volume: Float,
        profile: ExportProfileId,
        maxWindowMs: Int,
    ): ExportArtifact = withContext(Dispatchers.IO) {
        val safeName = sanitizeExportName(projectName)
        val durationMs = (endMs - startMs).coerceIn(Limits.MIN_TRIM_DURATION_MS, maxWindowMs)

        when (profile) {
            ExportProfileId.ANIMATED_WEBP -> {
                val webp = videoProcessor.exportVideoToAnimatedWebp(
                    videoFile = sourceFile,
                    displayWidth = displayWidth,
                    displayHeight = displayHeight,
                    cropX = cropX,
                    cropY = cropY,
                    cropZoom = cropZoom,
                    startMs = startMs,
                    endMs = startMs + durationMs,
                )
                ExportArtifact(profile, "$safeName-animated.webp", "image/webp", webp, durationMs)
            }

            ExportProfileId.VIDEO_MP4 -> {
                val wavFile = if (audioMode == AudioMode.REPLACED) {
                    val rep = replacementAudioBytes
                        ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_AUDIO, "Attach replacement audio first.")
                    val wav = RustMediaBridge.renderSyncedWav(
                        bytes = rep,
                        startMs = audioStartMs,
                        endMs = audioEndMs,
                        volume = volume,
                        audioOffsetMs = audioOffsetMs,
                        targetDurationMs = durationMs,
                    )
                    File.createTempFile("stik_rep_", ".wav", context.cacheDir).apply { writeBytes(wav) }
                } else {
                    null
                }
                val outMp4 = File.createTempFile("stik_vid_", ".mp4", context.cacheDir)
                try {
                    videoProcessor.exportVideoMp4(
                        videoFile = sourceFile,
                        displayWidth = displayWidth,
                        displayHeight = displayHeight,
                        startMs = startMs,
                        endMs = startMs + durationMs,
                        cropX = cropX,
                        cropY = cropY,
                        cropZoom = cropZoom,
                        audioMode = audioMode,
                        replacementWavFile = wavFile,
                        outputMp4File = outMp4,
                    )
                    val sec = maxWindowMs / 1000
                    ExportArtifact(profile, "$safeName-${sec}s.mp4", "video/mp4", outMp4.readBytes(), durationMs)
                } finally {
                    wavFile?.delete()
                    outMp4.delete()
                }
            }

            ExportProfileId.VIDEO_WEBM_ALPHA -> {
                throw StikSoundException(
                    StikSoundErrorCode.EXPORT_UNSUPPORTED,
                    "Transparent VP9 WebM encoding is unavailable on this Android build.",
                )
            }

            else -> throw StikSoundException(StikSoundErrorCode.EXPORT_UNSUPPORTED, "Unsupported video job profile: ${profile.wire}")
        }
    }

    private fun encodeStaticWebpWithLossyFallback(frame: RgbaFrame): ByteArray {
        val losslessAttempt = runCatching { RustMediaBridge.encodeStaticWebpUnder100Kb(frame) }
        if (losslessAttempt.isSuccess) return losslessAttempt.getOrThrow()

        val bmp = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(frame.rgba))
        try {
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            for (q in listOf(92, 85, 78, 70, 60, 50, 40)) {
                val out = ByteArrayOutputStream()
                bmp.compress(format, q, out)
                val bytes = out.toByteArray()
                if (bytes.size <= Limits.MAX_STATIC_WEBP_BYTES) {
                    return bytes
                }
            }
        } finally {
            bmp.recycle()
        }
        throw StikSoundException(StikSoundErrorCode.STICKER_TOO_LARGE, "Could not compress WebP under 100 KiB.")
    }

    private fun compositeRgbaBytesOnMatte(rgba: ByteArray, matteHex: String): ByteArray {
        val clean = matteHex.trim().removePrefix("#")
        val mr = clean.take(2).toIntOrNull(16) ?: 255
        val mg = clean.drop(2).take(2).toIntOrNull(16) ?: 255
        val mb = clean.drop(4).take(2).toIntOrNull(16) ?: 255
        val out = ByteArray(rgba.size)
        var i = 0
        while (i + 3 < rgba.size) {
            val a = (rgba[i + 3].toInt() and 0xFF) / 255f
            val inv = 1f - a
            out[i] = ((rgba[i].toInt() and 0xFF) * a + mr * inv).toInt().coerceIn(0, 255).toByte()
            out[i + 1] = ((rgba[i + 1].toInt() and 0xFF) * a + mg * inv).toInt().coerceIn(0, 255).toByte()
            out[i + 2] = ((rgba[i + 2].toInt() and 0xFF) * a + mb * inv).toInt().coerceIn(0, 255).toByte()
            out[i + 3] = 0xFF.toByte()
            i += 4
        }
        return out
    }
}
