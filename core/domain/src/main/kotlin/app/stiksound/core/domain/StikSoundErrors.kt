package app.stiksound.core.domain

enum class StikSoundErrorCode(val wire: String) {
    UNSUPPORTED_IMAGE("unsupported-image"),
    ANIMATED_WEBP_UNSUPPORTED("animated-webp-unsupported"),
    UNSUPPORTED_VIDEO("unsupported-video"),
    UNSUPPORTED_AUDIO("unsupported-audio"),
    UNSUPPORTED_CODEC("unsupported-codec"),
    ENCODE_FAILED("encode-failed"),
    FILE_TOO_LARGE("file-too-large"),
    URL_REJECTED("url-rejected"),
    UNSUPPORTED_SOCIAL_RESOURCE("unsupported-social-resource"),
    SOCIAL_AUTH_REQUIRED("social-auth-required"),
    IMPORT_CANCELLED("import-cancelled"),
    EXTRACTOR_UNAVAILABLE("extractor-unavailable"),
    FFMPEG_UNAVAILABLE("ffmpeg-unavailable"),
    REMOTE_UNAVAILABLE("remote-unavailable"),
    TRIM_OUT_OF_RANGE("trim-out-of-range"),
    STICKER_TOO_LARGE("sticker-too-large"),
    PACKAGE_INVALID("package-invalid"),
    EXPORT_UNSUPPORTED("export-unsupported"),
    MICROPHONE_DENIED("microphone-denied"),
    MICROPHONE_UNAVAILABLE("microphone-unavailable"),
    CAMERA_DENIED("camera-denied"),
    CAMERA_UNAVAILABLE("camera-unavailable");

    companion object {
        fun fromWire(code: String?): StikSoundErrorCode =
            entries.firstOrNull { it.wire == code?.trim() } ?: ENCODE_FAILED
    }
}

class StikSoundException(
    val code: StikSoundErrorCode,
    override val message: String,
    val detail: String? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {
    companion object {
        fun fromPrefixedMessage(raw: String?, fallback: StikSoundErrorCode = StikSoundErrorCode.ENCODE_FAILED): StikSoundException {
            val text = raw?.trim().orEmpty()
            val idx = text.indexOf(':')
            if (idx > 0) {
                val maybeCode = text.substring(0, idx).trim()
                val matched = StikSoundErrorCode.entries.firstOrNull { it.wire == maybeCode }
                if (matched != null) {
                    return StikSoundException(matched, text.substring(idx + 1).trim(), text)
                }
            }
            return StikSoundException(fallback, text.ifEmpty { fallback.wire }, text)
        }
    }
}
