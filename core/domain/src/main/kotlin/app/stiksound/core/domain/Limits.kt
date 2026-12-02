package app.stiksound.core.domain

object Limits {
    const val MAX_IMAGE_BYTES: Int = 20 * 1024 * 1024 // 20 MB
    const val MAX_VIDEO_BYTES: Int = 100 * 1024 * 1024 // 100 MB
    const val MAX_SOURCE_VIDEO_DURATION_MS: Int = 180_000 // 3 minutes
    const val MAX_STICKER_CLIP_MS: Int = 10_000 // 10 s max export window
    const val MAX_VIDEO_DIMENSION: Int = 4096 // 4K UHD frame bound
    const val MAX_AUDIO_BYTES: Int = 25 * 1024 * 1024 // 25 MB
    const val MAX_AUDIO_DURATION_MS: Int = 180_000 // 3 minutes
    const val MIN_AUDIO_DURATION_MS: Int = 100
    const val MAX_IMAGE_PIXELS: Long = 40_000_000L // 40 MP decompression bomb cap
    const val MAX_IMAGE_DIMENSION: Int = 8000
    const val MAX_GIF_FRAMES: Int = 300
    const val MAX_GIF_CANVAS_BYTES: Long = 64L * 1024 * 1024
    const val MAX_GIF_FRAME_PIXELS: Long = 16_777_216L
    const val MAX_GIF_DECODED_BYTES: Long = 256L * 1024 * 1024
    const val MAX_PACKAGE_BYTES: Long = 100L * 1024 * 1024 // 100 MB uncompressed
    const val MAX_PACKAGE_FILES: Int = 32
    const val DEFAULT_VIDEO_MAX_AUDIO_MS: Int = 10_000
    const val DEFAULT_BUNDLE_MAX_AUDIO_MS: Int = 10_000
    const val MIN_TRIM_DURATION_MS: Int = 100
    const val DURATION_TOLERANCE_MS: Int = 50
    const val STICKER_DIMENSION_PX: Int = 512
    const val MAX_AUDIO_TRIM_MS: Int = 10_000
    const val MAX_RECORDING_MS: Int = 30_000 // Mic recording hard cap
    val AUDIO_DURATION_PRESETS: List<Int> = listOf(5_000, 10_000)
    const val MAX_STATIC_WEBP_BYTES: Int = 102_400 // 100 KiB
    const val MAX_ANIMATED_WEBP_BYTES: Int = 512_000 // 500 KiB
    const val MIN_ANIMATED_WEBP_FRAME_MS: Int = 8
    const val MIN_CROP_ZOOM: Float = 1.0f
    const val MAX_CROP_ZOOM: Float = 4.0f
    const val MAX_REDIRECTS: Int = 2
    const val MAX_SOCIAL_REDIRECTS: Int = 4
    const val FETCH_TIMEOUT_MS: Long = 20_000L
    const val MAX_HTML_FETCH_BYTES: Long = 2L * 1024 * 1024
    const val MAX_SOCIAL_PHOTO_BYTES: Long = 15L * 1024 * 1024
    const val EPHEMERAL_CACHE_QUOTA_BYTES: Long = 500L * 1024 * 1024
    const val STALE_JOB_TTL_MS: Long = 2L * 60 * 60 * 1000
    const val WAVEFORM_BUCKETS: Int = 1024
    const val OPUS_SAMPLE_RATE: Int = 48_000
    const val OPUS_CHANNELS: Int = 1
    const val OPUS_BITRATE_BPS: Int = 64_000
    const val DEFAULT_MATTE_COLOR: String = "#FFFFFF"

    // Android-native WhatsApp Sticker Pack limits
    const val MIN_WHATSAPP_PACK_STICKERS: Int = 3
    const val MAX_WHATSAPP_PACK_STICKERS: Int = 30
    const val WHATSAPP_TRAY_ICON_PX: Int = 96
    const val MAX_WHATSAPP_TRAY_ICON_BYTES: Int = 50 * 1024

    val ALLOWED_MYINSTANTS_HOSTS: Set<String> = setOf("www.myinstants.com", "myinstants.com")
}
