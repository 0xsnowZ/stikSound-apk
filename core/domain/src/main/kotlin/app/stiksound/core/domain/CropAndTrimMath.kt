package app.stiksound.core.domain

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class SquareCropRect(
    val srcX: Int,
    val srcY: Int,
    val cropSide: Int,
    val outputSize: Int,
)

data class AudioTrimRange(
    val startMs: Int,
    val endMs: Int,
    val volume: Float = 1f,
    val fadeInMs: Int = 0,
    val fadeOutMs: Int = 0,
)

/**
 * Exact Kotlin mirror of `@stiksound/core`'s `computeSquareCrop`.
 */
fun computeSquareCrop(
    srcWidth: Int,
    srcHeight: Int,
    cropX: Float = 0.5f,
    cropY: Float = 0.5f,
    cropZoom: Float = 1.0f,
    forceExact512: Boolean = false,
): SquareCropRect {
    val safeW = max(1, srcWidth)
    val safeH = max(1, srcHeight)
    val baseSide = min(safeW, safeH)
    val zoom = if (cropZoom.isFinite()) cropZoom.coerceIn(Limits.MIN_CROP_ZOOM, Limits.MAX_CROP_ZOOM) else 1.0f

    val cropSide = if (zoom <= 1.0f) {
        baseSide
    } else {
        val rawSide = max(2, (baseSide.toDouble() / zoom).roundToInt())
        val even = if (rawSide <= 2) rawSide else rawSide - (rawSide % 2)
        min(even, baseSide)
    }

    val outputSize = if (forceExact512) {
        Limits.STICKER_DIMENSION_PX
    } else {
        val rawOut = min(Limits.STICKER_DIMENSION_PX, cropSide)
        if (rawOut <= 2) rawOut else rawOut - (rawOut % 2)
    }

    val nx = if (cropX.isFinite()) cropX.coerceIn(0f, 1f) else 0.5f
    val ny = if (cropY.isFinite()) cropY.coerceIn(0f, 1f) else 0.5f

    val srcX = ((safeW - cropSide) * nx).roundToInt()
    val srcY = ((safeH - cropSide) * ny).roundToInt()

    return SquareCropRect(srcX = srcX, srcY = srcY, cropSide = cropSide, outputSize = outputSize)
}

fun defaultTrimForDuration(
    durationMs: Int,
    maxAudioMs: Int = Limits.DEFAULT_VIDEO_MAX_AUDIO_MS,
): AudioTrimRange {
    val clamped = max(Limits.MIN_TRIM_DURATION_MS, durationMs)
    val endMs = min(clamped, maxAudioMs)
    return AudioTrimRange(startMs = 0, endMs = endMs)
}

fun slideTrimWindow(
    desiredStartMs: Int,
    windowDurationMs: Int,
    totalDurationMs: Int,
    maxAudioMs: Int = Limits.DEFAULT_VIDEO_MAX_AUDIO_MS,
): Pair<Int, Int> {
    val safeWindow = max(
        Limits.MIN_TRIM_DURATION_MS,
        min(windowDurationMs, min(maxAudioMs, totalDurationMs)),
    )
    val maxStart = max(0, totalDurationMs - safeWindow)
    val start = desiredStartMs.coerceIn(0, maxStart)
    return start to (start + safeWindow)
}

fun validateAudioTrim(
    edit: AudioTrimRange,
    totalDurationMs: Int,
    maxAudioMs: Int = Limits.DEFAULT_VIDEO_MAX_AUDIO_MS,
    minTrimMs: Int = Limits.MIN_TRIM_DURATION_MS,
) {
    if (edit.startMs < 0 || edit.endMs > totalDurationMs) {
        throw StikSoundException(StikSoundErrorCode.TRIM_OUT_OF_RANGE, "Trim bounds exceed audio duration.")
    }
    val effectiveMinMs = max(
        Limits.MIN_TRIM_DURATION_MS,
        min(totalDurationMs, min(minTrimMs, maxAudioMs)),
    )
    val selectedMs = edit.endMs - edit.startMs
    if (selectedMs < effectiveMinMs || selectedMs > maxAudioMs) {
        throw StikSoundException(
            StikSoundErrorCode.TRIM_OUT_OF_RANGE,
            "Selected duration $selectedMs ms must be within $effectiveMinMs..$maxAudioMs ms.",
        )
    }
    if (edit.fadeInMs < 0 || edit.fadeOutMs < 0 || edit.fadeInMs + edit.fadeOutMs > selectedMs) {
        throw StikSoundException(StikSoundErrorCode.TRIM_OUT_OF_RANGE, "Fade durations exceed selected audio length.")
    }
}

fun clampVolume(volume: Float): Float =
    if (volume.isFinite()) volume.coerceIn(0f, 1f) else 1f

fun parseMatteHexRgb(hex: String?): Int {
    val clean = (hex ?: Limits.DEFAULT_MATTE_COLOR).trim().removePrefix("#")
    if (clean.length == 6 && clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        return (0xFF shl 24) or clean.toInt(16)
    }
    return 0xFFFFFFFF.toInt()
}

fun sanitizeExportName(projectName: String): String {
    val safe = projectName
        .lowercase()
        .trim()
        .replace(Regex("\\s+"), "-")
        .replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f.]+"), "")
        .replace(Regex("[^a-z0-9_-]"), "-")
        .replace(Regex("-+"), "-")
        .trim('-')
        .take(40)
    return safe.ifEmpty { "stiksound" }
}
