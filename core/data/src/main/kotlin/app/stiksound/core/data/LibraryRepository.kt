package app.stiksound.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.stiksound.core.data.db.CollectionEntity
import app.stiksound.core.data.db.LibraryDao
import app.stiksound.core.data.db.LibraryEntryEntity
import app.stiksound.core.data.db.LibraryEntryWithCollections
import app.stiksound.core.domain.LibraryConsent
import app.stiksound.core.domain.LibraryKind
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import app.stiksound.core.rustbridge.RustMediaBridge
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class LibraryEntryUi(
    val id: String,
    val kind: LibraryKind,
    val format: String,
    val sourceName: String,
    val byteLength: Long,
    val width: Int?,
    val height: Int?,
    val durationMs: Int?,
    val animated: Boolean,
    val favorite: Boolean,
    val collectionIds: List<String>,
    val contentHash: String,
    val createdAt: String,
    val lastUsedAt: String,
    val assetFile: File,
    val thumbFile: File?,
    val missing: Boolean,
)

@Singleton
class LibraryRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: LibraryDao,
    private val settings: SettingsDataStore,
) {
    private val libraryRootDir: File get() = File(context.filesDir, "library")
    private val assetsDir: File get() = File(libraryRootDir, "assets")
    private val thumbsDir: File get() = File(libraryRootDir, "thumbs")

    val consentFlow: Flow<LibraryConsent> = settings.consentFlow
    val autoSaveFlow: Flow<Boolean> = settings.autoSaveFlow
    val collectionsFlow: Flow<List<CollectionEntity>> = dao.observeCollections()

    val entriesFlow: Flow<List<LibraryEntryUi>> = dao.observeEntriesWithCollections().map { rows ->
        rows.map { it.toUi() }
    }

    suspend fun acceptConsent() {
        withContext(Dispatchers.IO) {
            assetsDir.mkdirs()
            thumbsDir.mkdirs()
        }
        settings.setConsent(LibraryConsent.ACCEPTED)
    }

    suspend fun declineConsent() {
        settings.setConsent(LibraryConsent.DECLINED)
    }

    suspend fun setAutoSave(enabled: Boolean) {
        settings.setAutoSave(enabled)
    }

    suspend fun putBytesIfAccepted(
        bytes: ByteArray,
        sourceName: String,
        kind: LibraryKind,
        format: String,
        width: Int? = null,
        height: Int? = null,
        durationMs: Int? = null,
        animated: Boolean = false,
        thumbBytes: ByteArray? = null,
        explicitAutoSaveOnly: Boolean = true,
    ): LibraryEntryUi? = withContext(Dispatchers.IO) {
        if (settings.getConsent() != LibraryConsent.ACCEPTED) return@withContext null
        if (explicitAutoSaveOnly && !settings.isAutoSaveEnabled()) return@withContext null

        assetsDir.mkdirs()
        thumbsDir.mkdirs()

        val hash = RustMediaBridge.sha256(bytes)
        val now = Instant.now().toString()
        val existing = dao.findByHash(hash)
        if (existing != null && File(assetsDir, existing.fileName).exists()) {
            dao.touchEntry(existing.id, now)
            return@withContext dao.listEntriesWithCollections().firstOrNull { it.entry.id == existing.id }?.toUi()
        }

        val id = existing?.id ?: "lib_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val cleanExt = format.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { "bin" }
        val fileName = "$id.$cleanExt"
        val destFile = File(assetsDir, fileName)
        destFile.writeBytes(bytes)

        val thumbName = writeThumbnail(id, kind, bytes, thumbBytes)
        val entity = LibraryEntryEntity(
            id = id,
            kind = kind.wire,
            format = cleanExt,
            sourceName = sourceName.take(255).ifBlank { fileName },
            byteLength = bytes.size.toLong(),
            width = width,
            height = height,
            durationMs = durationMs,
            animated = animated,
            favorite = existing?.favorite ?: false,
            contentHash = hash,
            createdAt = existing?.createdAt ?: now,
            lastUsedAt = now,
            fileName = fileName,
            thumbFileName = thumbName,
        )
        dao.upsertEntry(entity)
        LibraryEntryWithCollections(entity, emptyList()).toUi()
    }

    suspend fun putFileFromDiskIfAccepted(
        sourceFile: File,
        sourceName: String,
        kind: LibraryKind,
        format: String,
        width: Int? = null,
        height: Int? = null,
        durationMs: Int? = null,
        animated: Boolean = false,
        thumbBytes: ByteArray? = null,
        explicitAutoSaveOnly: Boolean = true,
    ): LibraryEntryUi? = withContext(Dispatchers.IO) {
        if (!sourceFile.exists() || settings.getConsent() != LibraryConsent.ACCEPTED) return@withContext null
        if (explicitAutoSaveOnly && !settings.isAutoSaveEnabled()) return@withContext null

        assetsDir.mkdirs()
        thumbsDir.mkdirs()

        val hash = sha256File(sourceFile)
        val now = Instant.now().toString()
        val existing = dao.findByHash(hash)
        if (existing != null && File(assetsDir, existing.fileName).exists()) {
            dao.touchEntry(existing.id, now)
            return@withContext dao.listEntriesWithCollections().firstOrNull { it.entry.id == existing.id }?.toUi()
        }

        val id = existing?.id ?: "lib_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val cleanExt = format.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { "mp4" }
        val fileName = "$id.$cleanExt"
        val destFile = File(assetsDir, fileName)
        sourceFile.copyTo(destFile, overwrite = true)

        val thumbName = if (thumbBytes != null) {
            val tName = "$id.jpg"
            File(thumbsDir, tName).writeBytes(thumbBytes)
            tName
        } else {
            null
        }

        val entity = LibraryEntryEntity(
            id = id,
            kind = kind.wire,
            format = cleanExt,
            sourceName = sourceName.take(255).ifBlank { fileName },
            byteLength = sourceFile.length(),
            width = width,
            height = height,
            durationMs = durationMs,
            animated = animated,
            favorite = existing?.favorite ?: false,
            contentHash = hash,
            createdAt = existing?.createdAt ?: now,
            lastUsedAt = now,
            fileName = fileName,
            thumbFileName = thumbName,
        )
        dao.upsertEntry(entity)
        LibraryEntryWithCollections(entity, emptyList()).toUi()
    }

    suspend fun getBytes(id: String): ByteArray? = withContext(Dispatchers.IO) {
        val entry = dao.findById(id) ?: return@withContext null
        val file = File(assetsDir, entry.fileName)
        if (!file.exists()) return@withContext null
        dao.touchEntry(id, Instant.now().toString())
        file.readBytes()
    }

    suspend fun getFile(id: String): File? = withContext(Dispatchers.IO) {
        val entry = dao.findById(id) ?: return@withContext null
        val file = File(assetsDir, entry.fileName)
        if (!file.exists()) return@withContext null
        dao.touchEntry(id, Instant.now().toString())
        file
    }

    suspend fun deleteEntry(id: String) = withContext(Dispatchers.IO) {
        val entry = dao.findById(id)
        if (entry != null) {
            File(assetsDir, entry.fileName).delete()
            entry.thumbFileName?.let { File(thumbsDir, it).delete() }
        }
        dao.deleteEntry(id)
    }

    suspend fun toggleFavorite(id: String, favorite: Boolean) {
        dao.setFavorite(id, favorite)
    }

    suspend fun renameEntry(id: String, newName: String) {
        val clean = newName.trim().take(255)
        if (clean.isNotEmpty()) {
            dao.renameEntry(id, clean)
        }
    }

    suspend fun createCollection(name: String): CollectionEntity {
        val clean = name.trim().take(60)
        if (clean.isEmpty()) {
            throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Collection name cannot be empty.")
        }
        val now = Instant.now().toString()
        val col = CollectionEntity(
            id = "col_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            name = clean,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertCollection(col)
        return col
    }

    suspend fun renameCollection(id: String, name: String) {
        val clean = name.trim().take(60)
        if (clean.isNotEmpty()) {
            dao.renameCollection(id, clean, Instant.now().toString())
        }
    }

    suspend fun deleteCollection(id: String) {
        dao.deleteCollection(id)
    }

    suspend fun setEntryCollections(entryId: String, collectionIds: List<String>) {
        dao.replaceEntryCollections(entryId, collectionIds)
    }

    private fun writeThumbnail(id: String, kind: LibraryKind, bytes: ByteArray, explicitThumb: ByteArray?): String? {
        if (explicitThumb != null && explicitThumb.isNotEmpty()) {
            val tName = "$id.jpg"
            File(thumbsDir, tName).writeBytes(explicitThumb)
            return tName
        }
        if (kind == LibraryKind.AUDIO || kind == LibraryKind.VIDEO) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            val sample = (maxDim / 256).coerceAtLeast(1)
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching null
            val scale = (256f / maxOf(bmp.width, bmp.height).coerceAtLeast(1)).coerceAtMost(1f)
            val targetW = (bmp.width * scale).toInt().coerceAtLeast(1)
            val targetH = (bmp.height * scale).toInt().coerceAtLeast(1)
            val scaled = if (targetW != bmp.width || targetH != bmp.height) {
                Bitmap.createScaledBitmap(bmp, targetW, targetH, true).also { bmp.recycle() }
            } else {
                bmp
            }
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.WEBP, 82, out)
            scaled.recycle()
            val tName = "$id.webp"
            File(thumbsDir, tName).writeBytes(out.toByteArray())
            tName
        }.getOrNull()
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun LibraryEntryWithCollections.toUi(): LibraryEntryUi {
        val assetFile = File(assetsDir, entry.fileName)
        val thumbFile = entry.thumbFileName?.let { File(thumbsDir, it) }?.takeIf { it.exists() }
        return LibraryEntryUi(
            id = entry.id,
            kind = LibraryKind.fromWire(entry.kind),
            format = entry.format,
            sourceName = entry.sourceName,
            byteLength = entry.byteLength,
            width = entry.width,
            height = entry.height,
            durationMs = entry.durationMs,
            animated = entry.animated,
            favorite = entry.favorite,
            collectionIds = collections.map { it.id },
            contentHash = entry.contentHash,
            createdAt = entry.createdAt,
            lastUsedAt = entry.lastUsedAt,
            assetFile = assetFile,
            thumbFile = thumbFile,
            missing = !assetFile.exists(),
        )
    }
}
