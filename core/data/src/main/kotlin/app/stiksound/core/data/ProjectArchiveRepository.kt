package app.stiksound.core.data

import app.stiksound.core.domain.AudioFormat
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.ProjectManifest
import app.stiksound.core.domain.SchemaValidator
import app.stiksound.core.domain.StickerFormat
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import app.stiksound.core.rustbridge.RustMediaBridge
import app.stiksound.core.rustbridge.ZipEntryData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

data class LoadedProjectArchive(
    val manifest: ProjectManifest,
    val assets: Map<String, ByteArray>,
)

@Singleton
class ProjectArchiveRepository @Inject constructor() {
    suspend fun saveProjectZip(
        manifest: ProjectManifest,
        assets: Map<String, ByteArray>,
    ): ByteArray = withContext(Dispatchers.Default) {
        SchemaValidator.validateManifest(manifest)
        val entries = ArrayList<ZipEntryData>()
        val manifestBytes = SchemaValidator.manifestJson.encodeToString(manifest).toByteArray(StandardCharsets.UTF_8)
        entries.add(ZipEntryData("manifest.json", manifestBytes))

        for (sticker in manifest.stickers) {
            val bytes = assets[sticker.file]
                ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Missing sticker asset: ${sticker.file}")
            entries.add(ZipEntryData(sticker.file, bytes))
        }
        for (audio in manifest.audios) {
            val bytes = assets[audio.file]
                ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Missing audio asset: ${audio.file}")
            entries.add(ZipEntryData(audio.file, bytes))
        }
        RustMediaBridge.writeZipEntries(entries)
    }

    suspend fun openProjectZip(zipBytes: ByteArray): LoadedProjectArchive = withContext(Dispatchers.Default) {
        val entries = RustMediaBridge.readZipEntries(zipBytes)
        if (entries.size > Limits.MAX_PACKAGE_FILES) {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Package exceeds 32 files.")
        }
        var totalBytes = 0L
        val byPath = HashMap<String, ByteArray>(entries.size)
        for (entry in entries) {
            SchemaValidator.assertSafeZipEntryPath(entry.path)
            totalBytes += entry.bytes.size
            if (totalBytes > Limits.MAX_PACKAGE_BYTES) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Package exceeds 100 MB uncompressed limit.")
            }
            byPath[entry.path] = entry.bytes
        }

        val manifestRaw = byPath["manifest.json"]
            ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Missing manifest.json.")
        val manifest = try {
            SchemaValidator.manifestJson.decodeFromString<ProjectManifest>(
                manifestRaw.toString(StandardCharsets.UTF_8),
            )
        } catch (e: Exception) {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Invalid manifest.json.", cause = e)
        }
        SchemaValidator.validateManifest(manifest)

        val assets = HashMap<String, ByteArray>()
        val bundle = manifest.bundle
        val bundleSticker = bundle?.let { byPath[it.files.sticker] }
        val bundleAudio = bundle?.let { byPath[it.files.audio] }
        if (bundle != null) {
            if (bundleSticker != null) assets[bundle.files.sticker] = bundleSticker
            if (bundleAudio != null) assets[bundle.files.audio] = bundleAudio
        }

        val normalizedStickers = manifest.stickers.map { sticker ->
            val raw = byPath[sticker.file]
            if (raw != null) {
                assets[sticker.file] = raw
                sticker
            } else if (bundleSticker != null) {
                assets[sticker.file] = bundleSticker
                sticker.copy(
                    format = StickerFormat.WEBP,
                    width = Limits.STICKER_DIMENSION_PX,
                    height = Limits.STICKER_DIMENSION_PX,
                )
            } else {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Missing sticker bytes: ${sticker.file}")
            }
        }
        val normalizedAudios = manifest.audios.map { audio ->
            val raw = byPath[audio.file]
            if (raw != null) {
                assets[audio.file] = raw
                audio
            } else if (bundleAudio != null) {
                assets[audio.file] = bundleAudio
                audio.copy(format = AudioFormat.OGG)
            } else {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Missing audio bytes: ${audio.file}")
            }
        }

        LoadedProjectArchive(
            manifest = manifest.copy(stickers = normalizedStickers, audios = normalizedAudios),
            assets = assets,
        )
    }

    suspend fun buildSoundBundleZip(
        manifest: ProjectManifest,
        webpBytes: ByteArray,
        oggOpusBytes: ByteArray,
    ): ByteArray = withContext(Dispatchers.Default) {
        SchemaValidator.validateManifest(manifest)
        val manifestBytes = SchemaValidator.manifestJson.encodeToString(manifest).toByteArray(StandardCharsets.UTF_8)
        RustMediaBridge.writeZipEntries(
            listOf(
                ZipEntryData("manifest.json", manifestBytes),
                ZipEntryData("sticker.webp", webpBytes),
                ZipEntryData("sound.ogg", oggOpusBytes),
            ),
        )
    }
}
