package app.stiksound.feature.whatsapp

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.stiksound.core.data.db.WhatsAppPackDao
import app.stiksound.core.data.db.WhatsAppPackWithStickers
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException

/**
 * Official WhatsApp Sticker Tray ContentProvider implementation.
 */
class StickerContentProvider : ContentProvider() {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ProviderEntryPoint {
        fun whatsAppPackDao(): WhatsAppPackDao
    }

    private val matcher = UriMatcher(UriMatcher.NO_MATCH)
    private lateinit var authority: String

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        authority = "${ctx.packageName}.stickercontentprovider"
        matcher.addURI(authority, "metadata", CODE_METADATA)
        matcher.addURI(authority, "metadata/*", CODE_METADATA_ITEM)
        matcher.addURI(authority, "stickers/*", CODE_STICKERS)
        matcher.addURI(authority, "stickers_asset/*/*", CODE_STICKER_ASSET)
        return true
    }

    private fun dao(): WhatsAppPackDao {
        val ctx = requireNotNull(context?.applicationContext)
        return EntryPointAccessors.fromApplication(ctx, ProviderEntryPoint::class.java).whatsAppPackDao()
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        return when (matcher.match(uri)) {
            CODE_METADATA -> {
                val packs = runBlocking { dao().listPacks() }
                buildPacksCursor(packs)
            }
            CODE_METADATA_ITEM -> {
                val packId = uri.lastPathSegment ?: return null
                if (!isSafeId(packId)) return null
                val pack = runBlocking { dao().getPack(packId) } ?: return null
                buildPacksCursor(listOf(pack))
            }
            CODE_STICKERS -> {
                val packId = uri.lastPathSegment ?: return null
                if (!isSafeId(packId)) return null
                val pack = runBlocking { dao().getPack(packId) } ?: return null
                buildStickersCursor(pack)
            }
            else -> null
        }
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
        if (matcher.match(uri) != CODE_STICKER_ASSET) return null
        val segments = uri.pathSegments
        if (segments.size != 3) return null
        val packId = segments[1]
        val fileName = segments[2]
        if (!isSafeId(packId) || !isSafeFileName(fileName)) {
            throw SecurityException("Unsafe sticker asset URI: $uri")
        }
        val ctx = context ?: throw FileNotFoundException("Missing context")
        val file = File(File(File(ctx.filesDir, "whatsapp-packs"), packId), fileName)
        if (!file.exists()) {
            throw FileNotFoundException("Missing sticker asset: $fileName")
        }
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    override fun getType(uri: Uri): String = when (matcher.match(uri)) {
        CODE_METADATA -> "vnd.android.cursor.dir/vnd.$authority.metadata"
        CODE_METADATA_ITEM -> "vnd.android.cursor.item/vnd.$authority.metadata"
        CODE_STICKERS -> "vnd.android.cursor.dir/vnd.$authority.stickers"
        CODE_STICKER_ASSET -> if (uri.lastPathSegment?.endsWith(".png") == true) "image/png" else "image/webp"
        else -> throw IllegalArgumentException("Unsupported URI: $uri")
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private fun buildPacksCursor(packs: List<WhatsAppPackWithStickers>): Cursor {
        val cursor = MatrixCursor(PACK_COLUMNS)
        for (item in packs) {
            val p = item.pack
            val version = ((p.updatedAt.hashCode().toLong() and 0x7FFFFFFFL) + item.stickers.size.toLong())
                .coerceAtLeast(1L)
                .toString()
            cursor.addRow(
                arrayOf<Any?>(
                    p.packId,
                    p.name,
                    p.publisher,
                    p.trayIconFile,
                    "",
                    "",
                    version,
                    1,
                    if (p.animated) 1 else 0,
                    "",
                    "",
                    "",
                    "",
                ),
            )
        }
        return cursor
    }

    private fun buildStickersCursor(pack: WhatsAppPackWithStickers): Cursor {
        val cursor = MatrixCursor(STICKER_COLUMNS)
        for (s in pack.stickers.sortedBy { it.sortOrder }) {
            cursor.addRow(arrayOf<Any?>(s.fileName, s.emojis))
        }
        return cursor
    }

    private fun isSafeId(id: String): Boolean =
        id.length in 1..64 && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }

    private fun isSafeFileName(name: String): Boolean =
        name.length in 1..96 && !name.startsWith('.') && !name.contains("..") &&
            name.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }

    private companion object {
        const val CODE_METADATA = 1
        const val CODE_METADATA_ITEM = 2
        const val CODE_STICKERS = 3
        const val CODE_STICKER_ASSET = 4

        val PACK_COLUMNS = arrayOf(
            "sticker_pack_identifier",
            "sticker_pack_name",
            "sticker_pack_publisher",
            "sticker_pack_icon",
            "android_play_store_link",
            "ios_app_download_link",
            "image_data_version",
            "avoid_cache",
            "animated_sticker_pack",
            "publisher_email",
            "publisher_website",
            "privacy_policy_website",
            "license_agreement_website",
        )
        val STICKER_COLUMNS = arrayOf("sticker_file_name", "sticker_emoji")
    }
}
