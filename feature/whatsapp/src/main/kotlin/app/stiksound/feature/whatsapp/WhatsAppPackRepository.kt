package app.stiksound.feature.whatsapp

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.stiksound.core.data.db.WhatsAppPackDao
import app.stiksound.core.data.db.WhatsAppPackEntity
import app.stiksound.core.data.db.WhatsAppPackStickerEntity
import app.stiksound.core.data.db.WhatsAppPackWithStickers
import app.stiksound.core.domain.Limits
import app.stiksound.core.domain.StikSoundErrorCode
import app.stiksound.core.domain.StikSoundException
import app.stiksound.core.rustbridge.RustMediaBridge
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WhatsAppPackRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: WhatsAppPackDao,
) {
    private val packsDir: File get() = File(context.filesDir, "whatsapp-packs")

    val packsFlow: Flow<List<WhatsAppPackWithStickers>> = dao.observePacks()

    suspend fun createPack(name: String, publisher: String, animated: Boolean): WhatsAppPackEntity =
        withContext(Dispatchers.IO) {
            val cleanName = name.trim().take(128).ifEmpty { "StikSound Pack" }
            val cleanPublisher = publisher.trim().take(128).ifEmpty { "StikSound" }
            val packId = "pack_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val now = Instant.now().toString()
            val dir = File(packsDir, packId).apply { mkdirs() }
            // Placeholder 96x96 tray icon until first sticker is added
            val trayName = "tray.png"
            val placeholder = Bitmap.createBitmap(Limits.WHATSAPP_TRAY_ICON_PX, Limits.WHATSAPP_TRAY_ICON_PX, Bitmap.Config.ARGB_8888)
            placeholder.eraseColor(0xFF25D366.toInt())
            File(dir, trayName).outputStream().use { placeholder.compress(Bitmap.CompressFormat.PNG, 100, it) }
            placeholder.recycle()

            val entity = WhatsAppPackEntity(
                packId = packId,
                name = cleanName,
                publisher = cleanPublisher,
                animated = animated,
                trayIconFile = trayName,
                createdAt = now,
                updatedAt = now,
            )
            dao.upsertPack(entity)
            entity
        }

    suspend fun addStickerToPack(
        packId: String,
        webpBytes: ByteArray,
        emojis: String = "🎵,😄",
    ) = withContext(Dispatchers.IO) {
        val withStickers = dao.getPack(packId)
            ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Sticker pack not found.")
        if (withStickers.stickers.size >= Limits.MAX_WHATSAPP_PACK_STICKERS) {
            throw StikSoundException(StikSoundErrorCode.STICKER_TOO_LARGE, "WhatsApp packs allow at most 30 stickers.")
        }

        val info = RustMediaBridge.validateWhatsappWebp(webpBytes, requireAnimated = withStickers.pack.animated)
        if (info.animated != withStickers.pack.animated) {
            throw StikSoundException(
                StikSoundErrorCode.PACKAGE_INVALID,
                "Cannot mix static and animated stickers in the same WhatsApp pack.",
            )
        }

        val packDir = File(packsDir, packId).apply { mkdirs() }
        val stickerId = "stk_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val fileName = "$stickerId.webp"
        File(packDir, fileName).writeBytes(webpBytes)

        val nextOrder = (withStickers.stickers.maxOfOrNull { it.sortOrder } ?: -1) + 1
        dao.insertSticker(
            WhatsAppPackStickerEntity(
                id = stickerId,
                packId = packId,
                fileName = fileName,
                emojis = emojis.ifBlank { "🎵" },
                sortOrder = nextOrder,
                byteSize = webpBytes.size,
                isAnimated = info.animated,
            ),
        )

        // Auto-generate 96x96 PNG tray icon from first sticker
        if (withStickers.stickers.isEmpty()) {
            val trayBytes = renderTrayIcon96Png(webpBytes)
            if (trayBytes != null && trayBytes.size <= Limits.MAX_WHATSAPP_TRAY_ICON_BYTES) {
                File(packDir, withStickers.pack.trayIconFile).writeBytes(trayBytes)
            }
        }
        dao.touchPack(packId, Instant.now().toString())
    }

    suspend fun quickInstallPackForSticker(
        webpBytes: ByteArray,
        isAnimated: Boolean,
    ): WhatsAppPackWithStickers {
        val existing = dao.listPacks().firstOrNull {
            it.pack.animated == isAnimated &&
                it.pack.name == QUICK_PACK_NAME &&
                it.stickers.size < Limits.MAX_WHATSAPP_PACK_STICKERS
        }?.pack ?: createPack(QUICK_PACK_NAME, "StikSound", animated = isAnimated)

        addStickerToPack(existing.packId, webpBytes)
        return padPackToMinimum(existing.packId, fallbackBytes = webpBytes)
    }

    suspend fun padPackToMinimum(
        packId: String,
        fallbackBytes: ByteArray? = null,
    ): WhatsAppPackWithStickers {
        val current = dao.getPack(packId)
            ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Sticker pack not found.")
        val fillBytes = fallbackBytes ?: run {
            val lastSticker = current.stickers.maxByOrNull { it.sortOrder }
                ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Add a sticker before installing.")
            val file = File(File(packsDir, packId), lastSticker.fileName)
            if (!file.exists()) {
                throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Sticker file missing in pack.")
            }
            file.readBytes()
        }
        val missing = (Limits.MIN_WHATSAPP_PACK_STICKERS - current.stickers.size).coerceAtLeast(0)
        repeat(missing) {
            addStickerToPack(packId, fillBytes)
        }
        return dao.getPack(packId)
            ?: throw StikSoundException(StikSoundErrorCode.PACKAGE_INVALID, "Sticker pack not found.")
    }

    suspend fun removeSticker(packId: String, stickerId: String) = withContext(Dispatchers.IO) {
        val pack = dao.getPack(packId) ?: return@withContext
        val target = pack.stickers.firstOrNull { it.id == stickerId }
        if (target != null) {
            File(File(packsDir, packId), target.fileName).delete()
        }
        dao.deleteSticker(stickerId)
        dao.touchPack(packId, Instant.now().toString())
    }

    suspend fun deletePack(packId: String) = withContext(Dispatchers.IO) {
        File(packsDir, packId).deleteRecursively()
        dao.deletePack(packId)
    }

    fun getPackDir(packId: String): File = File(packsDir, packId)

    fun buildInstallIntent(pack: WhatsAppPackWithStickers): Intent? {
        if (pack.stickers.size < Limits.MIN_WHATSAPP_PACK_STICKERS) {
            throw StikSoundException(
                StikSoundErrorCode.PACKAGE_INVALID,
                "WhatsApp requires at least 3 stickers per pack.",
            )
        }
        val authority = "${context.packageName}.stickercontentprovider"
        val baseIntent = Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK").apply {
            putExtra("sticker_pack_id", pack.pack.packId)
            putExtra("sticker_pack_authority", authority)
            putExtra("sticker_pack_name", pack.pack.name)
        }
        val pm = context.packageManager
        val targets = listOf("com.whatsapp", "com.whatsapp.w4b")
        for (pkg in targets) {
            val candidate = Intent(baseIntent).setPackage(pkg)
            val resolved = pm.resolveActivity(candidate, PackageManager.MATCH_DEFAULT_ONLY)
            if (resolved != null) return candidate
        }
        return if (pm.resolveActivity(baseIntent, PackageManager.MATCH_DEFAULT_ONLY) != null) baseIntent else null
    }

    private fun renderTrayIcon96Png(webpBytes: ByteArray): ByteArray? = runCatching {
        val frame = RustMediaBridge.renderCroppedStickerRgba(
            bytes = webpBytes,
            cropX = 0.5f,
            cropY = 0.5f,
            cropZoom = 1.0f,
            forceExact512 = true,
            matteHex = null,
        )
        val bmp = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(frame.rgba))
        val scaled = Bitmap.createScaledBitmap(
            bmp,
            Limits.WHATSAPP_TRAY_ICON_PX,
            Limits.WHATSAPP_TRAY_ICON_PX,
            true,
        )
        bmp.recycle()
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
        scaled.recycle()
        out.toByteArray()
    }.getOrNull()

    private companion object {
        const val QUICK_PACK_NAME = "StikSound Quick"
    }
}
