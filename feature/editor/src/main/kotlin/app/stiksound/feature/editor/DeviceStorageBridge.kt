package app.stiksound.feature.editor

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import app.stiksound.core.domain.ExportArtifact
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DeviceStorageBridge @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    suspend fun readUriBounded(uri: Uri, maxBytes: Long): Pair<String, ByteArray> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val name = queryDisplayName(resolver, uri) ?: "import"
        val out = ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        var total = 0L
        resolver.openInputStream(uri)?.use { stream ->
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) {
                    throw StikSoundException(StikSoundErrorCode.FILE_TOO_LARGE, "Selected file exceeds $maxBytes byte limit.")
                }
                out.write(buf, 0, n)
            }
        } ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Could not open selected file.")
        name to out.toByteArray()
    }

    suspend fun copyUriToFileBounded(uri: Uri, destFile: File, maxBytes: Long): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val name = queryDisplayName(resolver, uri) ?: destFile.name
        val buf = ByteArray(64 * 1024)
        var total = 0L
        resolver.openInputStream(uri)?.use { input ->
            destFile.outputStream().use { output ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) {
                        destFile.delete()
                        throw StikSoundException(StikSoundErrorCode.FILE_TOO_LARGE, "Selected video exceeds $maxBytes byte limit.")
                    }
                    output.write(buf, 0, n)
                }
            }
        } ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_VIDEO, "Could not read video URI.")
        name
    }

    fun getDisplayName(uri: Uri): String =
        queryDisplayName(context.contentResolver, uri) ?: "import"

    fun resolveMimeType(uri: Uri): String? = context.contentResolver.getType(uri)

    suspend fun saveArtifactToDevice(artifact: ExportArtifact): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val (collection, relativePath) = when {
            artifact.mimeType.startsWith("video/") -> {
                val col = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }
                col to "${Environment.DIRECTORY_MOVIES}/StikSound"
            }
            artifact.mimeType.startsWith("image/") -> {
                val col = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                col to "${Environment.DIRECTORY_PICTURES}/StikSound"
            }
            else -> {
                val col = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    null
                }
                col to "${Environment.DIRECTORY_DOWNLOADS}/StikSound"
            }
        }

        if (collection != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, artifact.fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, artifact.mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values)
                ?: throw StikSoundException(StikSoundErrorCode.ENCODE_FAILED, "Could not create MediaStore entry.")
            resolver.openOutputStream(uri)?.use { it.write(artifact.bytes) }
                ?: throw StikSoundException(StikSoundErrorCode.ENCODE_FAILED, "Could not write MediaStore file.")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return@withContext "$relativePath/${artifact.fileName}"
        }

        val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "StikSound").apply { mkdirs() }
        val target = File(fallbackDir, artifact.fileName)
        target.writeBytes(artifact.bytes)
        target.absolutePath
    }

    suspend fun writeBytesToDocumentUri(uri: Uri, bytes: ByteArray) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Could not write document.")
    }

    suspend fun buildShareIntent(artifact: ExportArtifact): Intent = withContext(Dispatchers.IO) {
        val sharedDir = File(context.cacheDir, "shared").apply {
            mkdirs()
            listFiles()?.forEach { old ->
                if (System.currentTimeMillis() - old.lastModified() > 3600_000L) old.delete()
            }
        }
        val outFile = File(sharedDir, artifact.fileName)
        outFile.writeBytes(artifact.bytes)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        Intent(Intent.ACTION_SEND).apply {
            type = artifact.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()
}
