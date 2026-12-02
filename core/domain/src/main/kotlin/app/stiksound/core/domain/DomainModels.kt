package app.stiksound.core.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class StickerFormat(val ext: String) {
    @SerialName("png") PNG("png"),
    @SerialName("jpeg") JPEG("jpeg"),
    @SerialName("webp") WEBP("webp"),
    @SerialName("gif") GIF("gif"),
    @SerialName("mp4") MP4("mp4"),
    @SerialName("mov") MOV("mov"),
    @SerialName("webm") WEBM("webm");

    val isVideo: Boolean
        get() = this == MP4 || this == MOV || this == WEBM

    val mimeType: String
        get() = when (this) {
            WEBM -> "video/webm"
            MP4, MOV -> "video/mp4"
            PNG -> "image/png"
            JPEG -> "image/jpeg"
            WEBP -> "image/webp"
            GIF -> "image/gif"
        }

    companion object {
        fun fromWire(value: String): StickerFormat? =
            entries.firstOrNull { it.ext.equals(value.trim(), ignoreCase = true) }
    }
}

@Serializable
enum class AudioFormat(val ext: String, val mimeType: String) {
    @SerialName("mp3") MP3("mp3", "audio/mpeg"),
    @SerialName("wav") WAV("wav", "audio/wav"),
    @SerialName("ogg") OGG("ogg", "audio/ogg"),
    @SerialName("m4a") M4A("m4a", "audio/mp4"),
    @SerialName("aac") AAC("aac", "audio/aac");

    companion object {
        fun fromWire(value: String): AudioFormat? =
            entries.firstOrNull { it.ext.equals(value.trim(), ignoreCase = true) }
    }
}

@Serializable
enum class AudioMode(val wire: String) {
    @SerialName("original") ORIGINAL("original"),
    @SerialName("replaced") REPLACED("replaced"),
    @SerialName("none") NONE("none");
}

@Serializable
enum class SocialPlatform(val wire: String) {
    @SerialName("instagram") INSTAGRAM("instagram"),
    @SerialName("tiktok") TIKTOK("tiktok"),
    @SerialName("local") LOCAL("local");
}

@Serializable
enum class ExportProfileId(
    val wire: String,
    val enabled: Boolean,
    val requiresAudio: Boolean,
    val maxAudioMs: Int,
    val extension: String,
    val mimeType: String,
) {
    @SerialName("video-mp4")
    VIDEO_MP4("video-mp4", true, true, Limits.DEFAULT_VIDEO_MAX_AUDIO_MS, "mp4", "video/mp4"),

    @SerialName("video-webm-alpha")
    VIDEO_WEBM_ALPHA("video-webm-alpha", true, true, Limits.DEFAULT_VIDEO_MAX_AUDIO_MS, "webm", "video/webm"),

    @SerialName("sound-bundle")
    SOUND_BUNDLE("sound-bundle", true, true, Limits.DEFAULT_BUNDLE_MAX_AUDIO_MS, "zip", "application/zip"),

    @SerialName("standard-webp")
    STANDARD_WEBP("standard-webp", true, false, Limits.DEFAULT_VIDEO_MAX_AUDIO_MS, "webp", "image/webp"),

    @SerialName("animated-webp")
    ANIMATED_WEBP("animated-webp", true, false, Limits.DEFAULT_VIDEO_MAX_AUDIO_MS, "webp", "image/webp"),

    @SerialName("native-sound-sticker")
    NATIVE_SOUND_STICKER("native-sound-sticker", false, true, Limits.DEFAULT_VIDEO_MAX_AUDIO_MS, "webp", "application/octet-stream");
}

@Serializable
data class SocialSourceProvenance(
    val platform: SocialPlatform,
    val canonical_url: String? = null,
    val video_id: String? = null,
    val author: String? = null,
    val title: String? = null,
)

@Serializable
data class StickerEdit(
    val fit: String = "contain",
    val offset_x: Float = 0f,
    val offset_y: Float = 0f,
    val scale: Float = 1f,
    val stroke: String = "none",
    val matte_color: String? = Limits.DEFAULT_MATTE_COLOR,
    val crop_x: Float? = 0.5f,
    val crop_y: Float? = 0.5f,
    val crop_zoom: Float? = 1.0f,
    val video_start_ms: Int? = null,
    val video_end_ms: Int? = null,
)

@Serializable
data class StickerAsset(
    val id: String,
    val file: String,
    val source_name: String,
    val format: StickerFormat,
    val width: Int,
    val height: Int,
    val has_alpha: Boolean,
    val animated: Boolean,
    val duration_ms: Int? = null,
    val audio_mode: AudioMode? = null,
    val has_original_audio: Boolean? = null,
    val social_source: SocialSourceProvenance? = null,
    val edit: StickerEdit = StickerEdit(),
)

@Serializable
data class AudioSource(
    val type: String, // "local" | "myinstants" | "video-track"
    val page_url: String? = null,
    val media_url: String? = null,
    val title: String? = null,
)

@Serializable
data class AudioAsset(
    val id: String,
    val file: String,
    val source_name: String,
    val format: AudioFormat,
    val duration_ms: Int,
    val sample_rate: Int,
    val channels: Int,
    val source: AudioSource = AudioSource(type = "local"),
)

@Serializable
data class Association(
    val id: String,
    val sticker_id: String,
    val audio_id: String,
    val start_ms: Int,
    val end_ms: Int,
    val audio_offset_ms: Int? = null,
    val volume: Float = 1f,
    val fade_in_ms: Int = 0,
    val fade_out_ms: Int = 0,
)

@Serializable
data class BundleFiles(
    val sticker: String = "sticker.webp",
    val audio: String = "sound.ogg",
)

@Serializable
data class BundleAudioEncoding(
    val container: String = "ogg",
    val codec: String = "opus",
    val channels: Int = 1,
    val sample_rate: Int = Limits.OPUS_SAMPLE_RATE,
    val bitrate_bps: Int = Limits.OPUS_BITRATE_BPS,
)

@Serializable
data class BundleLimits(
    val sticker_px: Int = Limits.STICKER_DIMENSION_PX,
    val max_static_bytes: Int = Limits.MAX_STATIC_WEBP_BYTES,
    val max_audio_ms: Int = Limits.DEFAULT_BUNDLE_MAX_AUDIO_MS,
)

@Serializable
data class BundleMetadata(
    val kind: String = "sound-bundle",
    val created_at: String,
    val files: BundleFiles = BundleFiles(),
    val audio_encoding: BundleAudioEncoding = BundleAudioEncoding(),
    val limits: BundleLimits = BundleLimits(),
    val whatsapp_native: Boolean = false,
)

@Serializable
data class ProjectInfo(
    val id: String,
    val name: String,
    val created_at: String,
    val updated_at: String,
)

@Serializable
data class ExportTargetConfig(
    val profile: ExportProfileId = ExportProfileId.VIDEO_MP4,
    val target: String = "whatsapp",
)

@Serializable
data class ProjectManifest(
    val schema_version: String = "2.0",
    val project: ProjectInfo,
    val stickers: List<StickerAsset> = emptyList(),
    val audios: List<AudioAsset> = emptyList(),
    val associations: List<Association> = emptyList(),
    val active_association_id: String? = null,
    val export: ExportTargetConfig = ExportTargetConfig(),
    val bundle: BundleMetadata? = null,
)

data class ImageProbeInfo(
    val format: StickerFormat,
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val animated: Boolean,
    val frameCount: Int,
    val durationMs: Int,
)

data class AudioProbeInfo(
    val format: AudioFormat,
    val durationMs: Int,
    val sampleRate: Int,
    val channels: Int,
)

data class PeakBuckets(
    val buckets: Int,
    val mins: FloatArray,
    val maxs: FloatArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PeakBuckets) return false
        return buckets == other.buckets && mins.contentEquals(other.mins) && maxs.contentEquals(other.maxs)
    }

    override fun hashCode(): Int {
        var result = buckets
        result = 31 * result + mins.contentHashCode()
        result = 31 * result + maxs.contentHashCode()
        return result
    }
}

data class ExportArtifact(
    val profile: ExportProfileId,
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray,
    val durationMs: Int? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is ExportArtifact && profile == other.profile && fileName == other.fileName && bytes.contentEquals(other.bytes))

    override fun hashCode(): Int = 31 * fileName.hashCode() + bytes.contentHashCode()
}

enum class LibraryConsent(val wire: String) {
    UNSET("unset"),
    ACCEPTED("accepted"),
    DECLINED("declined");

    companion object {
        fun fromWire(value: String?): LibraryConsent =
            entries.firstOrNull { it.wire == value } ?: UNSET
    }
}

enum class LibraryKind(val wire: String) {
    IMAGE("image"),
    GIF("gif"),
    VIDEO("video"),
    AUDIO("audio");

    companion object {
        fun fromFormat(format: String): LibraryKind = when (format.lowercase()) {
            "gif" -> GIF
            "mp4", "mov", "m4v", "webm" -> VIDEO
            "mp3", "wav", "ogg", "m4a", "aac" -> AUDIO
            else -> IMAGE
        }

        fun fromWire(value: String): LibraryKind =
            entries.firstOrNull { it.wire == value } ?: IMAGE
    }
}
