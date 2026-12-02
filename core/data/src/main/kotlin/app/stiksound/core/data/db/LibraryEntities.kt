package app.stiksound.core.data.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Junction
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(
    tableName = "library_entries",
    indices = [Index(value = ["contentHash"], unique = true)],
)
data class LibraryEntryEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val format: String,
    val sourceName: String,
    val byteLength: Long,
    val width: Int?,
    val height: Int?,
    val durationMs: Int?,
    val animated: Boolean,
    val favorite: Boolean,
    val contentHash: String,
    val createdAt: String,
    val lastUsedAt: String,
    val fileName: String,
    val thumbFileName: String?,
)

@Entity(tableName = "collections")
data class CollectionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: String,
    val updatedAt: String,
)

@Entity(
    tableName = "entry_collections",
    primaryKeys = ["entryId", "collectionId"],
    foreignKeys = [
        ForeignKey(
            entity = LibraryEntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = CollectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["collectionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("collectionId")],
)
data class EntryCollectionCrossRef(
    val entryId: String,
    val collectionId: String,
)

data class LibraryEntryWithCollections(
    @Embedded val entry: LibraryEntryEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(
            value = EntryCollectionCrossRef::class,
            parentColumn = "entryId",
            entityColumn = "collectionId",
        ),
    )
    val collections: List<CollectionEntity>,
)

@Entity(tableName = "whatsapp_packs")
data class WhatsAppPackEntity(
    @PrimaryKey val packId: String,
    val name: String,
    val publisher: String,
    val animated: Boolean,
    val trayIconFile: String,
    val createdAt: String,
    val updatedAt: String,
)

@Entity(
    tableName = "whatsapp_pack_stickers",
    foreignKeys = [
        ForeignKey(
            entity = WhatsAppPackEntity::class,
            parentColumns = ["packId"],
            childColumns = ["packId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("packId")],
)
data class WhatsAppPackStickerEntity(
    @PrimaryKey val id: String,
    val packId: String,
    val fileName: String,
    val emojis: String,
    val sortOrder: Int,
    val byteSize: Int,
    val isAnimated: Boolean,
)

data class WhatsAppPackWithStickers(
    @Embedded val pack: WhatsAppPackEntity,
    @Relation(
        parentColumn = "packId",
        entityColumn = "packId",
    )
    val stickers: List<WhatsAppPackStickerEntity>,
)
