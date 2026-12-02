package app.stiksound.core.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import app.stiksound.core.domain.AudioMode
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.StickerFormat
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import app.stiksound.core.domain.computeSquareCrop
import app.stiksound.core.rustbridge.RustMediaBridge
import app.stiksound.core.rustbridge.TimedRgbaFrame
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ProbedVideoClip(
    val container: StickerFormat,
    val durationMs: Int,
    val codedWidth: Int,
    val codedHeight: Int,
    val rotationDeg: Int,
    val displayWidth: Int,
    val displayHeight: Int,
    val effectiveFps: Float,
    val hasAudio: Boolean,
    val thumbJpegBytes: ByteArray?,
)

@Singleton
class Media3VideoProcessor @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    suspend fun probeVideo(videoFile: File): ProbedVideoClip = withContext(Dispatchers.IO) {
        if (!videoFile.exists() || videoFile.length() == 0L) {
            throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_VIDEO, "Video file missing or empty.")
        }
        if (videoFile.length() > Limits.MAX_VIDEO_BYTES) {
            throw StikSoundException(StikSoundErrorCode.FILE_TOO_LARGE, "Video exceeds 100 MB limit.")
        }

        val header = videoFile.inputStream().use { inp ->
            val buf = ByteArray(32)
            val n = inp.read(buf)
            if (n > 0) buf.copyOf(n) else ByteArray(0)
        }
        val container = sniffVideoContainer(header)
            ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_VIDEO, "Unsupported video container.")

        val retriever = MediaMetadataRetriever()
        val extractor = MediaExtractor()
        try {
            retriever.setDataSource(videoFile.absolutePath)
            extractor.setDataSource(videoFile.absolutePath)

            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull() ?: 0
            val codedW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val codedH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0) % 360

            if (codedW <= 0 || codedH <= 0 || durationMs < Limits.MIN_TRIM_DURATION_MS) {
                throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_VIDEO, "Invalid video dimensions or duration.")
            }
            if (durationMs > Limits.MAX_SOURCE_VIDEO_DURATION_MS) {
                throw StikSoundException(StikSoundErrorCode.FILE_TOO_LARGE, "Video exceeds 180 s limit.")
            }
            if (maxOf(codedW, codedH) > Limits.MAX_VIDEO_DIMENSION) {
                throw StikSoundException(StikSoundErrorCode.FILE_TOO_LARGE, "Video exceeds 4096 px frame bound.")
            }

            var hasAudio = false
            var fps = 30f
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    hasAudio = true
                } else if (mime.startsWith("video/") && fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    fps = fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat().coerceIn(1f, 120f)
                }
            }

            val swap = rot == 90 || rot == 270
            val dispW = if (swap) codedH else codedW
            val dispH = if (swap) codedW else codedH

            val thumbBytes = runCatching {
                val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return@runCatching null
                val scale = (256f / maxOf(frame.width, frame.height).coerceAtLeast(1)).coerceAtMost(1f)
                val tw = (frame.width * scale).toInt().coerceAtLeast(1)
                val th = (frame.height * scale).toInt().coerceAtLeast(1)
                val scaled = if (tw != frame.width || th != frame.height) {
                    Bitmap.createScaledBitmap(frame, tw, th, true).also { frame.recycle() }
                } else {
                    frame
                }
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                scaled.recycle()
                baos.toByteArray()
            }.getOrNull()

            ProbedVideoClip(
                container = container,
                durationMs = durationMs,
                codedWidth = codedW,
                codedHeight = codedH,
                rotationDeg = rot,
                displayWidth = dispW,
                displayHeight = dispH,
                effectiveFps = fps,
                hasAudio = hasAudio,
                thumbJpegBytes = thumbBytes,
            )
        } catch (e: StikSoundException) {
            throw e
        } catch (e: Exception) {
            throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_VIDEO, "Could not inspect video: ${e.message}", cause = e)
        } finally {
            runCatching { retriever.release() }
            runCatching { extractor.release() }
        }
    }

    @OptIn(UnstableApi::class)
    suspend fun exportVideoMp4(
        videoFile: File,
        displayWidth: Int,
        displayHeight: Int,
        startMs: Int,
        endMs: Int,
        cropX: Float,
        cropY: Float,
        cropZoom: Float,
        audioMode: AudioMode,
        replacementWavFile: File?,
        outputMp4File: File,
    ) = withContext(Dispatchers.Main) {
        val clip = MediaItem.Builder()
            .setUri(Uri.fromFile(videoFile))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs.toLong())
                    .setEndPositionMs(endMs.toLong())
                    .build(),
            )
            .build()

        val cropRect = computeSquareCrop(displayWidth, displayHeight, cropX, cropY, cropZoom, forceExact512 = true)
        val leftNdc = (cropRect.srcX.toFloat() / displayWidth) * 2f - 1f
        val rightNdc = ((cropRect.srcX + cropRect.cropSide).toFloat() / displayWidth) * 2f - 1f
        // OpenGL NDC Y runs -1 (bottom) to +1 (top), while image Y runs 0 (top) to H (bottom)
        val topNdc = 1f - (cropRect.srcY.toFloat() / displayHeight) * 2f
        val bottomNdc = 1f - ((cropRect.srcY + cropRect.cropSide).toFloat() / displayHeight) * 2f

        val videoEffects: List<Effect> = listOf(
            Crop(leftNdc, rightNdc, bottomNdc, topNdc),
            Presentation.createForWidthAndHeight(
                Limits.STICKER_DIMENSION_PX,
                Limits.STICKER_DIMENSION_PX,
                Presentation.LAYOUT_SCALE_TO_FIT,
            ),
        )

        val videoEdited = EditedMediaItem.Builder(clip)
            .setRemoveAudio(audioMode != AudioMode.ORIGINAL)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()

        val sequences = ArrayList<EditedMediaItemSequence>()
        sequences.add(EditedMediaItemSequence.Builder(listOf(videoEdited)).build())

        if (audioMode == AudioMode.REPLACED && replacementWavFile != null && replacementWavFile.exists()) {
            val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(replacementWavFile)))
                .setRemoveVideo(true)
                .build()
            sequences.add(EditedMediaItemSequence.Builder(listOf(audioItem)).build())
        }

        val composition = Composition.Builder(sequences).build()
        if (outputMp4File.exists()) outputMp4File.delete()

        suspendCancellableCoroutine<Unit> { cont ->
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(
                    object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            if (cont.isActive) {
                                cont.resumeWithException(
                                    StikSoundException(
                                        StikSoundErrorCode.ENCODE_FAILED,
                                        "Media3 Transformer export failed: ${exportException.message}",
                                        cause = exportException,
                                    ),
                                )
                            }
                        }
                    },
                )
                .build()

            cont.invokeOnCancellation { transformer.cancel() }
            transformer.start(composition, outputMp4File.absolutePath)
        }
    }

    /**
     * Extracts cropped 512x512 RGBA frames from `videoFile` for `[startMs, endMs]` and
     * encodes a WhatsApp-compliant Animated WebP (`<= 500 KiB`) via Rust `image-engine`.
     */
    suspend fun exportVideoToAnimatedWebp(
        videoFile: File,
        displayWidth: Int,
        displayHeight: Int,
        cropX: Float,
        cropY: Float,
        cropZoom: Float,
        startMs: Int,
        endMs: Int,
    ): ByteArray = withContext(Dispatchers.IO) {
        val spanMs = (endMs - startMs).coerceIn(Limits.MIN_TRIM_DURATION_MS, Limits.MAX_STICKER_CLIP_MS)
        val fps = if (spanMs <= 5_200) 15 else 12
        val stepMs = (1000 / fps).coerceAtLeast(Limits.MIN_ANIMATED_WEBP_FRAME_MS)
        val frameCount = (spanMs / stepMs).coerceIn(2, 160)

        val crop = computeSquareCrop(displayWidth, displayHeight, cropX, cropY, cropZoom, forceExact512 = true)
        val retriever = MediaMetadataRetriever()
        val frames = ArrayList<TimedRgbaFrame>(frameCount)
        try {
            retriever.setDataSource(videoFile.absolutePath)
            for (i in 0 until frameCount) {
                val timeUs = (startMs.toLong() + i.toLong() * stepMs) * 1000L
                val rawBmp = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: continue
                val rgbaBmp = if (rawBmp.config != Bitmap.Config.ARGB_8888) {
                    rawBmp.copy(Bitmap.Config.ARGB_8888, false).also { rawBmp.recycle() }
                } else {
                    rawBmp
                }
                val safeX = crop.srcX.coerceIn(0, (rgbaBmp.width - 1).coerceAtLeast(0))
                val safeY = crop.srcY.coerceIn(0, (rgbaBmp.height - 1).coerceAtLeast(0))
                val safeSide = crop.cropSide.coerceIn(1, minOf(rgbaBmp.width - safeX, rgbaBmp.height - safeY))
                val cropped = Bitmap.createBitmap(rgbaBmp, safeX, safeY, safeSide, safeSide)
                rgbaBmp.recycle()
                val scaled = if (cropped.width != 512 || cropped.height != 512) {
                    Bitmap.createScaledBitmap(cropped, 512, 512, true).also { cropped.recycle() }
                } else {
                    cropped
                }
                val buf = ByteBuffer.allocate(512 * 512 * 4)
                scaled.copyPixelsToBuffer(buf)
                scaled.recycle()
                frames.add(TimedRgbaFrame(buf.array(), stepMs))
            }
        } finally {
            runCatching { retriever.release() }
        }

        if (frames.size < 2) {
            throw StikSoundException(StikSoundErrorCode.ENCODE_FAILED, "Not enough frames extracted from video.")
        }
        RustMediaBridge.encodeAnimatedWebpFromFrames(frames)
    }

    fun sniffVideoContainer(bytes: ByteArray): StickerFormat? {
        if (bytes.size < 12) return null
        if (bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() && bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()) {
            return StickerFormat.WEBM
        }
        val box = String(bytes, 4, 4, Charsets.US_ASCII)
        if (box == "ftyp") {
            val brand = String(bytes, 8, 4, Charsets.US_ASCII)
            if (brand == "M4A " || brand == "M4B " || brand == "M4P ") return null
            return if (brand == "qt  ") StickerFormat.MOV else StickerFormat.MP4
        }
        if (box == "moov" || box == "mdat" || box == "wide" || box == "free") {
            return StickerFormat.MOV
        }
        return null
    }
}
