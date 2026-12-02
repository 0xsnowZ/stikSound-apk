package app.stiksound.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.annotation.VisibleForTesting
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Local-first background removal and transparency detector for classic stickers/photos:
 * 1. Uses Play Services Subject Segmentation when cached or quickly available (people, pets, objects).
 * 2. Uses bundled offline ML Kit Selfie Segmentation for zero-network portrait cutouts.
 * 3. Falls back to edge-seeded flood-fill + feathered matting for studio/solid-backdrop assets.
 */
@Singleton
class BackgroundRemovalEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val selfieSegmenter by lazy {
        Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .enableRawSizeMask()
                .build(),
        )
    }

    private val subjectSegmenter by lazy {
        SubjectSegmentation.getClient(
            SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .build(),
        )
    }

    fun warmup() {
        runCatching {
            if (!isPlayServicesReady()) return
            ModuleInstall.getClient(context).deferredInstall(subjectSegmenter)
        }
    }

    suspend fun hasTransparentPixels(bytes: ByteArray, animatedHint: Boolean = false): Boolean = withContext(Dispatchers.Default) {
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return@withContext false
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return@withContext animatedHint
        }
        val maxEdge = max(bounds.outWidth, bounds.outHeight)
        var sampleSize = 1
        while (maxEdge / sampleSize > 512) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return@withContext animatedHint
        try {
            if (!bmp.hasAlpha()) return@withContext false
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            for (px in pixels) {
                if ((px ushr 24) < 248) {
                    return@withContext true
                }
            }
            false
        } finally {
            bmp.recycle()
        }
    }

    suspend fun removeBackground(sourceBytes: ByteArray): ByteArray = withContext(Dispatchers.Default) {
        val workBmp = decodeScaledBitmap(sourceBytes, MAX_WORK_EDGE)
            ?: throw StikSoundException(StikSoundErrorCode.UNSUPPORTED_IMAGE, "Could not decode image for background removal.")
        try {
            val width = workBmp.width
            val height = workBmp.height
            val inputImage = runCatching { InputImage.fromBitmap(workBmp, 0) }
                .onFailure { err -> Log.w("BackgroundRemoval", "InputImage.fromBitmap failed: ${err.message}", err) }
                .getOrNull()

            var maskPair: ConfidenceMaskResult? = null
            var attemptedSubject = false

            // Tier 1: If Play Services universal Subject Segmentation is already downloaded, prefer it first.
            if (inputImage != null && isPlayServicesReady() && isSubjectModuleAvailable()) {
                attemptedSubject = true
                maskPair = trySubjectSegmentation(inputImage, width, height)
            }

            // Tier 2: Always-offline bundled ML Kit Selfie Segmentation (~150ms, works with zero Play Services).
            if (inputImage != null && maskPair == null) {
                maskPair = trySelfieSegmentation(inputImage)
            }

            // Tier 3: If Selfie didn't find a person and Subject wasn't tried yet, try quick on-demand download.
            if (inputImage != null && maskPair == null && !attemptedSubject && isPlayServicesReady() && tryInstallSubjectModuleQuick()) {
                maskPair = trySubjectSegmentation(inputImage, width, height)
            }

            // Tier 4: Offline deterministic border-seeded flood-fill cutout for products, memes, logos, studio backgrounds.
            if (maskPair == null) {
                val pixels = IntArray(width * height)
                workBmp.getPixels(pixels, 0, width, 0, 0, width, height)
                extractBorderConnectedMask(pixels, width, height)?.let { borderMask ->
                    maskPair = ConfidenceMaskResult(borderMask, width, height)
                }
            }

            val resolved = maskPair
                ?: throw StikSoundException(
                    StikSoundErrorCode.ENCODE_FAILED,
                    "Could not detect a clear subject to separate from the background.",
                )

            val outBmp = applyConfidenceMaskToBitmap(workBmp, resolved.mask, resolved.width, resolved.height)
            try {
                ByteArrayOutputStream().use { out ->
                    if (!outBmp.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        throw StikSoundException(StikSoundErrorCode.ENCODE_FAILED, "Could not encode cutout PNG.")
                    }
                    out.toByteArray()
                }
            } finally {
                outBmp.recycle()
            }
        } finally {
            workBmp.recycle()
        }
    }

    private fun isPlayServicesReady(): Boolean = runCatching {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
    }.getOrDefault(false)

    private suspend fun isSubjectModuleAvailable(): Boolean = runCatching {
        val resp = withTimeoutOrNull(1_500L) {
            ModuleInstall.getClient(context).areModulesAvailable(subjectSegmenter).awaitResult()
        }
        resp?.areModulesAvailable() == true
    }.getOrDefault(false)

    private suspend fun tryInstallSubjectModuleQuick(): Boolean = runCatching {
        val req = ModuleInstallRequest.newBuilder().addApi(subjectSegmenter).build()
        val resp = withTimeoutOrNull(4_500L) {
            ModuleInstall.getClient(context).installModules(req).awaitResult()
        } ?: return@runCatching false
        if (resp.areModulesAlreadyInstalled()) return@runCatching true
        isSubjectModuleAvailable()
    }.getOrDefault(false)

    private suspend fun trySubjectSegmentation(
        inputImage: InputImage,
        width: Int,
        height: Int,
    ): ConfidenceMaskResult? = runCatching {
        val result = subjectSegmenter.process(inputImage).awaitResult()
        val buf = result.foregroundConfidenceMask ?: return null
        val dup = buf.duplicate()
        dup.rewind()
        val expected = width * height
        if (dup.remaining() < expected) return null
        val arr = FloatArray(expected)
        dup.get(arr)
        if (!hasMeaningfulCoverage(arr, minFraction = 0.02f, maxFraction = 0.96f)) {
            return null
        }
        Log.i("BackgroundRemoval", "SubjectSegmentation succeeded (${width}x$height)")
        ConfidenceMaskResult(arr, width, height)
    }.onFailure { err ->
        Log.d("BackgroundRemoval", "SubjectSegmentation unavailable: ${err.message}")
    }.getOrNull()

    private suspend fun trySelfieSegmentation(inputImage: InputImage): ConfidenceMaskResult? = runCatching {
        val mask = selfieSegmenter.process(inputImage).awaitResult()
        val raw = mask.buffer
        val dup = raw.duplicate().order(raw.order())
        dup.rewind()
        val floats = dup.asFloatBuffer()
        val w = mask.width
        val h = mask.height
        if (w <= 0 || h <= 0 || floats.remaining() < w * h) return null
        val arr = FloatArray(w * h)
        floats.get(arr)
        if (!hasMeaningfulCoverage(arr, minFraction = 0.03f, maxFraction = 0.96f)) {
            return null
        }
        Log.i("BackgroundRemoval", "SelfieSegmentation succeeded (${w}x$h)")
        ConfidenceMaskResult(arr, w, h)
    }.onFailure { err ->
        Log.w("BackgroundRemoval", "SelfieSegmentation failed: ${err.message}")
    }.getOrNull()

    private fun decodeScaledBitmap(bytes: ByteArray, maxEdgePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val maxDim = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxDim / sample > maxEdgePx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val w = decoded.width
        val h = decoded.height
        val curMax = max(w, h)
        if (curMax <= maxEdgePx) return decoded
        val scale = maxEdgePx.toFloat() / curMax.toFloat()
        val targetW = max(1, (w * scale).roundToInt())
        val targetH = max(1, (h * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { res ->
            if (cont.isActive) cont.resume(res)
        }
        addOnFailureListener { err ->
            if (cont.isActive) cont.resumeWithException(err)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }

    data class ConfidenceMaskResult(
        val mask: FloatArray,
        val width: Int,
        val height: Int,
    )

    companion object {
        private const val MAX_WORK_EDGE = 1024

        @VisibleForTesting
        internal fun hasMeaningfulCoverage(mask: FloatArray, minFraction: Float, maxFraction: Float): Boolean {
            if (mask.isEmpty()) return false
            var fg = 0
            for (v in mask) {
                if (v >= 0.5f) fg++
            }
            val ratio = fg.toFloat() / mask.size.toFloat()
            return ratio in minFraction..maxFraction
        }

        @VisibleForTesting
        internal fun extractBorderConnectedMask(pixels: IntArray, width: Int, height: Int): FloatArray? {
            if (width < 4 || height < 4 || pixels.size < width * height) return null

            // Collect border pixels and quantize to 4-bit-per-channel clusters to find coherent backdrop color(s).
            val borderCount = width * 2 + height * 2 - 4
            val borderPixels = IntArray(borderCount)
            var bi = 0
            for (x in 0 until width) {
                borderPixels[bi++] = pixels[x]
                borderPixels[bi++] = pixels[(height - 1) * width + x]
            }
            for (y in 1 until height - 1) {
                borderPixels[bi++] = pixels[y * width]
                borderPixels[bi++] = pixels[y * width + (width - 1)]
            }

            val buckets = HashMap<Int, IntArray>(64)
            for (px in borderPixels) {
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                val key = ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
                val acc = buckets.getOrPut(key) { IntArray(4) }
                acc[0]++
                acc[1] += r
                acc[2] += g
                acc[3] += b
            }

            val topClusters = buckets.values
                .sortedByDescending { it[0] }
                .take(3)
                .map { acc ->
                    intArrayOf(
                        acc[1] / acc[0],
                        acc[2] / acc[0],
                        acc[3] / acc[0],
                    )
                }
            if (topClusters.isEmpty()) return null

            fun minClusterDist(px: Int): Float {
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                var bestSq = Int.MAX_VALUE
                for (c in topClusters) {
                    val dr = r - c[0]
                    val dg = g - c[1]
                    val db = b - c[2]
                    val sq = dr * dr + dg * dg + db * db
                    if (sq < bestSq) bestSq = sq
                }
                return sqrt(bestSq.toFloat())
            }

            var coherentBorder = 0
            for (px in borderPixels) {
                if (minClusterDist(px) <= 44f) coherentBorder++
            }
            if (coherentBorder.toFloat() / borderCount.toFloat() < 0.35f) {
                return null
            }

            val total = width * height
            val visited = BooleanArray(total)
            val exteriorDist = FloatArray(total) { -1f }
            val queue = IntArray(total)
            var head = 0
            var tail = 0

            fun tryEnqueue(idx: Int, prevPx: Int?) {
                if (visited[idx]) return
                val px = pixels[idx]
                val dCluster = minClusterDist(px)
                if (dCluster > 58f) return
                if (prevPx != null) {
                    val pr = (prevPx ushr 16) and 0xFF
                    val pg = (prevPx ushr 8) and 0xFF
                    val pb = prevPx and 0xFF
                    val nr = (px ushr 16) and 0xFF
                    val ng = (px ushr 8) and 0xFF
                    val nb = px and 0xFF
                    val step = abs(pr - nr) + abs(pg - ng) + abs(pb - nb)
                    if (step > 90 && dCluster > 38f) return
                }
                visited[idx] = true
                exteriorDist[idx] = dCluster
                queue[tail++] = idx
            }

            for (x in 0 until width) {
                tryEnqueue(x, null)
                tryEnqueue((height - 1) * width + x, null)
            }
            for (y in 1 until height - 1) {
                tryEnqueue(y * width, null)
                tryEnqueue(y * width + (width - 1), null)
            }

            while (head < tail) {
                val idx = queue[head++]
                val x = idx % width
                val y = idx / width
                val curPx = pixels[idx]
                if (x > 0) tryEnqueue(idx - 1, curPx)
                if (x + 1 < width) tryEnqueue(idx + 1, curPx)
                if (y > 0) tryEnqueue(idx - width, curPx)
                if (y + 1 < height) tryEnqueue(idx + width, curPx)
            }

            val mask = FloatArray(total) { 1f }
            for (i in 0 until total) {
                if (visited[i]) {
                    val d = exteriorDist[i]
                    mask[i] = when {
                        d <= 30f -> 0f
                        d >= 58f -> 0.45f
                        else -> smoothstep(30f, 58f, d) * 0.45f
                    }
                }
            }
            return if (hasMeaningfulCoverage(mask, minFraction = 0.04f, maxFraction = 0.95f)) mask else null
        }

        @VisibleForTesting
        internal fun applyConfidenceMaskToBitmap(
            src: Bitmap,
            mask: FloatArray,
            maskW: Int,
            maskH: Int,
        ): Bitmap {
            val w = src.width
            val h = src.height
            val srcPixels = IntArray(w * h)
            src.getPixels(srcPixels, 0, w, 0, 0, w, h)

            // Upsample confidence mask bilinearly to match source bitmap dimensions.
            val upsampled = if (maskW == w && maskH == h) {
                mask.copyOf()
            } else {
                FloatArray(w * h).also { dst ->
                    val scaleX = maskW.toFloat() / w.toFloat()
                    val scaleY = maskH.toFloat() / h.toFloat()
                    for (y in 0 until h) {
                        val fy = ((y + 0.5f) * scaleY - 0.5f).coerceIn(0f, (maskH - 1).toFloat())
                        val y0 = fy.toInt()
                        val y1 = (y0 + 1).coerceAtMost(maskH - 1)
                        val wy = fy - y0
                        val row0 = y0 * maskW
                        val row1 = y1 * maskW
                        for (x in 0 until w) {
                            val fx = ((x + 0.5f) * scaleX - 0.5f).coerceIn(0f, (maskW - 1).toFloat())
                            val x0 = fx.toInt()
                            val x1 = (x0 + 1).coerceAtMost(maskW - 1)
                            val wx = fx - x0
                            val c00 = mask[row0 + x0]
                            val c10 = mask[row0 + x1]
                            val c01 = mask[row1 + x0]
                            val c11 = mask[row1 + x1]
                            val top = c00 + (c10 - c00) * wx
                            val bot = c01 + (c11 - c01) * wx
                            dst[y * w + x] = top + (bot - top) * wy
                        }
                    }
                }
            }

            // Separable 1-2-1 smooth pass avoids jagged alpha transitions on hair and edges.
            val horiz = FloatArray(w * h)
            for (y in 0 until h) {
                val base = y * w
                for (x in 0 until w) {
                    val left = upsampled[base + (x - 1).coerceAtLeast(0)]
                    val mid = upsampled[base + x]
                    val right = upsampled[base + (x + 1).coerceAtMost(w - 1)]
                    horiz[base + x] = (left + 2f * mid + right) * 0.25f
                }
            }

            val outPixels = IntArray(w * h)
            for (y in 0 until h) {
                val ym = (y - 1).coerceAtLeast(0) * w
                val yc = y * w
                val yp = (y + 1).coerceAtMost(h - 1) * w
                for (x in 0 until w) {
                    val v = (horiz[ym + x] + 2f * horiz[yc + x] + horiz[yp + x]) * 0.25f
                    val alphaF = smoothstep(0.22f, 0.70f, v)
                    val a = (alphaF * 255f + 0.5f).toInt().coerceIn(0, 255)
                    outPixels[yc + x] = if (a == 0) {
                        0
                    } else {
                        (a shl 24) or (srcPixels[yc + x] and 0x00FFFFFF)
                    }
                }
            }

            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                setHasAlpha(true)
                setPixels(outPixels, 0, w, 0, 0, w, h)
            }
        }

        private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
            val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
    }
}
