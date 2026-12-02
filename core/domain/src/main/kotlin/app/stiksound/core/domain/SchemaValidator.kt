package app.stiksound.core.domain

import kotlinx.serialization.json.Json

object SchemaValidator {
    private val assetPathRegex = Regex("^assets/[A-Za-z0-9._-]+$")
    private val hexColorRegex = Regex("^#[0-9A-Fa-f]{6}$")
    private val allowedAudioSources = setOf("local", "myinstants", "video-track")

    val manifestJson: Json = Json {
        ignoreUnknownKeys = false
        prettyPrint = true
        encodeDefaults = true
    }

    fun assertSafeAssetPath(filePath: String) {
        if (filePath.isEmpty()) {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Asset path is empty.")
        }
        if (filePath.contains("..") || filePath.contains('\\') || filePath.startsWith("/")) {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Unsafe asset path: $filePath")
        }
        if (filePath.length >= 2 && filePath[0].isLetter() && filePath[1] == ':') {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Drive letter in asset path: $filePath")
        }
        if (!assetPathRegex.matches(filePath) || filePath == "assets/.") {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid asset path: $filePath")
        }
    }

    fun assertSafeZipEntryPath(entryPath: String) {
        if (entryPath.isEmpty() || entryPath.contains('\\') || entryPath.startsWith("/")) {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Illegal zip entry path: $entryPath")
        }
        if (entryPath.length >= 2 && entryPath[0].isLetter() && entryPath[1] == ':') {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Drive letter in zip entry: $entryPath")
        }
        val segments = entryPath.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Path traversal in zip entry: $entryPath")
        }
        if (entryPath == "manifest.json" || entryPath == "sticker.webp" || entryPath == "sound.ogg") {
            return
        }
        if (segments.size == 2 && segments[0] == "assets" && assetPathRegex.matches(entryPath)) {
            return
        }
        throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Disallowed zip entry path: $entryPath")
    }

    fun validateManifest(manifest: ProjectManifest): ProjectManifest {
        if (manifest.schema_version != "1.0" && manifest.schema_version != "2.0") {
            throw StikSoundException(
                StikSoundErrorCode.PACKAGE_INVALID,
                "Unsupported schema_version: ${manifest.schema_version}",
            )
        }
        if (manifest.project.id.length !in 4..64) {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid project.id.")
        }
        if (manifest.project.name.length !in 1..80) {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid project.name.")
        }
        if (manifest.stickers.size > 30 || manifest.audios.size > 30 || manifest.associations.size > 30) {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Manifest arrays exceed maximum size.")
        }

        val stickerIds = HashSet<String>()
        for (s in manifest.stickers) {
            if (s.id.length !in 4..64) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid sticker.id.")
            }
            assertSafeAssetPath(s.file)
            if (s.source_name.length > 255) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid sticker.source_name.")
            }
            val maxEdge = if (s.format.isVideo) Limits.MAX_VIDEO_DIMENSION else Limits.MAX_IMAGE_DIMENSION
            if (s.width !in 1..maxEdge || s.height !in 1..maxEdge) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid sticker dimensions.")
            }
            if (s.duration_ms != null && s.duration_ms !in 0..Limits.MAX_SOURCE_VIDEO_DURATION_MS) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid sticker.duration_ms.")
            }
            if (s.edit.fit != "contain") {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid sticker.edit.fit.")
            }
            s.edit.matte_color?.let {
                if (!hexColorRegex.matches(it)) {
                    throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid matte_color.")
                }
            }
            s.edit.crop_x?.let {
                if (!it.isFinite() || it !in 0f..1f) {
                    throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid crop_x.")
                }
            }
            s.edit.crop_y?.let {
                if (!it.isFinite() || it !in 0f..1f) {
                    throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid crop_y.")
                }
            }
            s.edit.crop_zoom?.let {
                if (!it.isFinite() || it !in Limits.MIN_CROP_ZOOM..Limits.MAX_CROP_ZOOM) {
                    throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid crop_zoom.")
                }
            }
            s.edit.video_start_ms?.let {
                if (it !in 0..Limits.MAX_SOURCE_VIDEO_DURATION_MS) {
                    throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid video_start_ms.")
                }
            }
            s.edit.video_end_ms?.let { vEnd ->
                val vStart = s.edit.video_start_ms ?: 0
                if (vEnd <= vStart || vEnd > Limits.MAX_SOURCE_VIDEO_DURATION_MS) {
                    throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid video_end_ms.")
                }
                val span = vEnd - vStart
                if (span < Limits.MIN_TRIM_DURATION_MS || span > Limits.MAX_STICKER_CLIP_MS) {
                    throw StikSoundException(
                        StikSoundErrorCode.PACKAGE_INVALID,
                        "Video clip span ${span}ms exceeds ${Limits.MAX_STICKER_CLIP_MS}ms.",
                    )
                }
            }
            stickerIds.add(s.id)
        }

        val audioIds = HashSet<String>()
        for (a in manifest.audios) {
            if (a.id.length !in 4..64) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid audio.id.")
            }
            assertSafeAssetPath(a.file)
            if (a.source_name.length > 255) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid audio.source_name.")
            }
            if (a.duration_ms !in Limits.MIN_AUDIO_DURATION_MS..Limits.MAX_AUDIO_DURATION_MS) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid audio.duration_ms.")
            }
            if (a.sample_rate !in 8000..192000 || a.channels !in 1..8) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid audio metadata.")
            }
            if (a.source.type !in allowedAudioSources) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid audio.source.type.")
            }
            if (a.source.type == "myinstants" && a.source.media_url.isNullOrBlank()) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "MyInstants source requires media_url.")
            }
            audioIds.add(a.id)
        }

        for (asc in manifest.associations) {
            if (asc.id.length !in 4..64) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid association.id.")
            }
            if (asc.sticker_id !in stickerIds || asc.audio_id !in audioIds) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Association references missing asset.")
            }
            if (asc.start_ms < 0 || asc.end_ms <= asc.start_ms) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid association trim range.")
            }
            if (!asc.volume.isFinite() || asc.volume !in 0f..1f) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid association volume.")
            }
            if (asc.fade_in_ms < 0 || asc.fade_out_ms < 0 || asc.fade_in_ms + asc.fade_out_ms > (asc.end_ms - asc.start_ms)) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid association fade durations.")
            }
            asc.audio_offset_ms?.let {
                if (it !in 0..Limits.MAX_AUDIO_TRIM_MS) {
                    throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid audio_offset_ms.")
                }
            }
        }

        if (manifest.export.target != "whatsapp") {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid export.target.")
        }
        manifest.bundle?.let {
            if (it.whatsapp_native) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "bundle.whatsapp_native must be false.")
            }
        }
        return manifest
    }
}
