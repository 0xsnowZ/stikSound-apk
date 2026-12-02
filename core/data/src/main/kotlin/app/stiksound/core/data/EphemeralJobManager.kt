package app.stiksound.core.data

import android.content.Context
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class EphemeralVideoJobWorkspace(
    val jobId: String,
    val rootDir: File,
    val sourceFile: File,
    val processingDir: File,
)

@Singleton
class EphemeralJobManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val jobsBaseDir: File
        get() = File(context.cacheDir, "ephemeral-jobs")

    suspend fun createJob(extension: String): EphemeralVideoJobWorkspace = withContext(Dispatchers.IO) {
        recoverStaleJobs()
        val currentSize = dirSizeBytes(jobsBaseDir)
        if (currentSize > Limits.EPHEMERAL_CACHE_QUOTA_BYTES) {
            throw StikSoundException(
                StikSoundErrorCode.FILE_TOO_LARGE,
                "Ephemeral video cache quota (500 MiB) exceeded. Clear or cancel active jobs first.",
            )
        }
        val cleanExt = extension.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { "mp4" }
        val jobId = "job_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val rootDir = File(jobsBaseDir, jobId)
        val processingDir = File(rootDir, "processing")
        if (!processingDir.mkdirs()) {
            throw StikSoundException(StikSoundErrorCode.ENCODE_FAILED, "Could not create ephemeral workspace.")
        }
        EphemeralVideoJobWorkspace(
            jobId = jobId,
            rootDir = rootDir,
            sourceFile = File(rootDir, "source.$cleanExt"),
            processingDir = processingDir,
        )
    }

    suspend fun cleanupJob(jobId: String?) = withContext(Dispatchers.IO) {
        if (jobId.isNullOrBlank() || !isSafeJobId(jobId)) return@withContext
        File(jobsBaseDir, jobId).deleteRecursively()
    }

    suspend fun cleanupAllJobs() = withContext(Dispatchers.IO) {
        jobsBaseDir.deleteRecursively()
    }

    suspend fun recoverStaleJobs(nowMs: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val base = jobsBaseDir
        if (!base.exists()) return@withContext
        base.listFiles()?.forEach { child ->
            if (!child.isDirectory || !isSafeJobId(child.name) ||
                (nowMs - child.lastModified()) > Limits.STALE_JOB_TTL_MS
            ) {
                child.deleteRecursively()
            }
        }
    }

    private fun isSafeJobId(id: String): Boolean =
        id.startsWith("job_") && id.length <= 48 && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
