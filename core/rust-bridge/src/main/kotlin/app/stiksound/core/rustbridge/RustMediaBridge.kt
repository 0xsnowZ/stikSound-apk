package app.stiksound.core.rustbridge

import app.stiksound.core.domain.AudioFormat
import app.stiksound.core.domain.AudioProbeInfo
import app.stiksound.core.domain.ImageProbeInfo
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.PeakBuckets
import app.stiksound.core.domain.StickerFormat
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import app.stiksound.core.rustbridge.uniffi.FfiRgbaFrame
import app.stiksound.core.rustbridge.uniffi.FfiStikException
import app.stiksound.core.rustbridge.uniffi.FfiTimedRgbaFrame
import app.stiksound.core.rustbridge.uniffi.FfiValidatedWebp
import app.stiksound.core.rustbridge.uniffi.FfiZipEntry
import app.stiksound.core.rustbridge.uniffi.decodeGifCroppedFrames as ffiDecodeGifCroppedFrames
import app.stiksound.core.rustbridge.uniffi.encodeAnimatedWebpFromFrames as ffiEncodeAnimatedWebpFromFrames
import app.stiksound.core.rustbridge.uniffi.encodeAnimatedWebpFromGif as ffiEncodeAnimatedWebpFromGif
import app.stiksound.core.rustbridge.uniffi.encodeStaticWebpUnder100kb as ffiEncodeStaticWebpUnder100kb
import app.stiksound.core.rustbridge.uniffi.probeAudioAndPeaks as ffiProbeAudioAndPeaks
import app.stiksound.core.rustbridge.uniffi.readProjectZip as ffiReadProjectZip
import app.stiksound.core.rustbridge.uniffi.renderCroppedStickerRgba as ffiRenderCroppedStickerRgba
import app.stiksound.core.rustbridge.uniffi.renderSyncedWav as ffiRenderSyncedWav
import app.stiksound.core.rustbridge.uniffi.renderTrimmedPcmS16le as ffiRenderTrimmedPcmS16le
import app.stiksound.core.rustbridge.uniffi.sha256Hex as ffiSha256Hex
import app.stiksound.core.rustbridge.uniffi.sniffAndProbeImage as ffiSniffAndProbeImage
import app.stiksound.core.rustbridge.uniffi.sniffAudioFormatFixed as ffiSniffAudioFormatFixed
import app.stiksound.core.rustbridge.uniffi.validateWhatsappWebpBytes as ffiValidateWhatsappWebpBytes
import app.stiksound.core.rustbridge.uniffi.writeProjectZip as ffiWriteProjectZip

data class RgbaFrame(
    val width: Int,
    val height: Int,
    val rgba: ByteArray,
)

data class TimedRgbaFrame(
    val rgba: ByteArray,
    val durationMs: Int,
)

data class AudioProbeWithPeaks(
    val probe: AudioProbeInfo,
    val peaks: PeakBuckets,
)

data class ZipEntryData(
    val path: String,
    val bytes: ByteArray,
)

object RustMediaBridge {
    private inline fun <T> runMapped(fallback: StikSoundErrorCode, block: () -> T): T {
        return try {
            block()
        } catch (err: FfiStikException.Failure) {
            throw StikSoundException(StikSoundErrorCode.fromWire(err.code), err.detail, err.detail, err)
        } catch (err: Throwable) {
            if (err is StikSoundException) throw err
            throw StikSoundException(fallback, err.message ?: fallback.wire, cause = err)
        }
    }

    fun probeImage(bytes: ByteArray): ImageProbeInfo = runMapped(StikSoundErrorCode.UNSUPPORTED_IMAGE) {
        val raw = ffiSniffAndProbeImage(bytes)
        val fmt = StickerFormat.fromWire(raw.format)
            ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_IMAGE, "Unsupported format: ${raw.format}")
        ImageProbeInfo(
            format = fmt,
            width = raw.width.toInt(),
            height = raw.height.toInt(),
            hasAlpha = raw.hasAlpha,
            animated = raw.animated,
            frameCount = raw.frameCount.toInt(),
            durationMs = raw.durationMs.toInt(),
        )
    }

    fun renderCroppedStickerRgba(
        bytes: ByteArray,
        cropX: Float,
        cropY: Float,
        cropZoom: Float,
        forceExact512: Boolean,
        matteHex: String?,
    ): RgbaFrame = runMapped(StikSoundErrorCode.UNSUPPORTED_IMAGE) {
        val res = ffiRenderCroppedStickerRgba(
            bytes = bytes,
            cropX = cropX,
            cropY = cropY,
            cropZoom = cropZoom,
            forceExact512 = forceExact512,
            matteHex = matteHex,
        )
        RgbaFrame(res.width.toInt(), res.height.toInt(), res.rgba)
    }

    fun encodeStaticWebpUnder100Kb(frame: RgbaFrame): ByteArray = runMapped(StikSoundErrorCode.STICKER_TOO_LARGE) {
        ffiEncodeStaticWebpUnder100kb(
            FfiRgbaFrame(
                width = frame.width.toUInt(),
                height = frame.height.toUInt(),
                rgba = frame.rgba,
            ),
        )
    }

    fun decodeGifCroppedFrames(
        gifBytes: ByteArray,
        cropX: Float,
        cropY: Float,
        cropZoom: Float,
        forceExact512: Boolean,
        targetDurationMs: Int,
    ): List<TimedRgbaFrame> = runMapped(StikSoundErrorCode.UNSUPPORTED_IMAGE) {
        ffiDecodeGifCroppedFrames(
            gifBytes = gifBytes,
            cropX = cropX,
            cropY = cropY,
            cropZoom = cropZoom,
            forceExact512 = forceExact512,
            targetDurationMs = targetDurationMs.coerceAtLeast(1).toUInt(),
        ).map { TimedRgbaFrame(it.rgba, it.durationMs.toInt()) }
    }

    fun encodeAnimatedWebpFromFrames(frames: List<TimedRgbaFrame>): ByteArray =
        runMapped(StikSoundErrorCode.STICKER_TOO_LARGE) {
            ffiEncodeAnimatedWebpFromFrames(
                frames.map { FfiTimedRgbaFrame(it.rgba, it.durationMs.coerceAtLeast(Limits.MIN_ANIMATED_WEBP_FRAME_MS).toUInt()) },
            )
        }

    fun encodeAnimatedWebpFromGif(
        gifBytes: ByteArray,
        cropX: Float,
        cropY: Float,
        cropZoom: Float,
        startMs: Int,
        endMs: Int,
    ): ByteArray = runMapped(StikSoundErrorCode.STICKER_TOO_LARGE) {
        ffiEncodeAnimatedWebpFromGif(
            gifBytes = gifBytes,
            cropX = cropX,
            cropY = cropY,
            cropZoom = cropZoom,
            startMs = startMs.coerceAtLeast(0).toUInt(),
            endMs = endMs.coerceAtLeast(startMs + 1).toUInt(),
        )
    }

    fun validateWhatsappWebp(bytes: ByteArray, requireAnimated: Boolean): FfiValidatedWebp =
        runMapped(StikSoundErrorCode.STICKER_TOO_LARGE) {
            ffiValidateWhatsappWebpBytes(bytes, requireAnimated)
        }

    fun sniffAudioFormat(bytes: ByteArray): AudioFormat = runMapped(StikSoundErrorCode.UNSUPPORTED_AUDIO) {
        val fmt = ffiSniffAudioFormatFixed(bytes)
        AudioFormat.fromWire(fmt)
            ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_AUDIO, "Unsupported audio format: $fmt")
    }

    fun probeAudio(bytes: ByteArray): AudioProbeWithPeaks = runMapped(StikSoundErrorCode.UNSUPPORTED_AUDIO) {
        val res = ffiProbeAudioAndPeaks(bytes)
        val fmt = AudioFormat.fromWire(res.format)
            ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_AUDIO, "Unsupported audio format: ${res.format}")
        AudioProbeWithPeaks(
            probe = AudioProbeInfo(
                format = fmt,
                durationMs = res.durationMs.toInt(),
                sampleRate = res.sampleRate.toInt(),
                channels = res.channels.toInt(),
            ),
            peaks = PeakBuckets(
                buckets = res.mins.size,
                mins = res.mins.toFloatArray(),
                maxs = res.maxs.toFloatArray(),
            ),
        )
    }

    fun renderSyncedWav(
        bytes: ByteArray,
        startMs: Int,
        endMs: Int,
        volume: Float,
        audioOffsetMs: Int,
        targetDurationMs: Int,
    ): ByteArray = runMapped(StikSoundErrorCode.TRIM_OUT_OF_RANGE) {
        ffiRenderSyncedWav(
            bytes = bytes,
            startMs = startMs.coerceAtLeast(0).toUInt(),
            endMs = endMs.coerceAtLeast(startMs + 1).toUInt(),
            volume = volume,
            audioOffsetMs = audioOffsetMs.coerceAtLeast(0).toUInt(),
            targetDurationMs = targetDurationMs.coerceIn(Limits.MIN_TRIM_DURATION_MS, Limits.MAX_STICKER_CLIP_MS).toUInt(),
        )
    }

    fun renderTrimmedPcmS16Le(
        bytes: ByteArray,
        startMs: Int,
        endMs: Int,
        volume: Float,
        maxAllowedMs: Int,
    ): ByteArray = runMapped(StikSoundErrorCode.TRIM_OUT_OF_RANGE) {
        ffiRenderTrimmedPcmS16le(
            bytes = bytes,
            startMs = startMs.coerceAtLeast(0).toUInt(),
            endMs = endMs.coerceAtLeast(startMs + 1).toUInt(),
            volume = volume,
            maxAllowedMs = maxAllowedMs.coerceAtLeast(Limits.MIN_TRIM_DURATION_MS).toUInt(),
        )
    }

    fun readZipEntries(zipBytes: ByteArray): List<ZipEntryData> = runMapped(StikSoundErrorCode.PACKAGE_INVALID) {
        ffiReadProjectZip(zipBytes).map { ZipEntryData(it.path, it.bytes) }
    }

    fun writeZipEntries(entries: List<ZipEntryData>): ByteArray = runMapped(StikSoundErrorCode.PACKAGE_INVALID) {
        ffiWriteProjectZip(entries.map { FfiZipEntry(it.path, it.bytes) })
    }

    fun sha256(bytes: ByteArray): String = ffiSha256Hex(bytes)
}
