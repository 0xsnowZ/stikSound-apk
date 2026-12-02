package app.stiksound.core.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryDao {
    @Transaction
    @Query("SELECT * FROM library_entries ORDER BY lastUsedAt DESC")
    fun observeEntriesWithCollections(): Flow<List<LibraryEntryWithCollections>>

    @Transaction
    @Query("SELECT * FROM library_entries ORDER BY lastUsedAt DESC")
    suspend fun listEntriesWithCollections(): List<LibraryEntryWithCollections>

    @Query("SELECT * FROM library_entries WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): LibraryEntryEntity?

    @Query("SELECT * FROM library_entries WHERE contentHash = :hash LIMIT 1")
    suspend fun findByHash(hash: String): LibraryEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEntry(entry: LibraryEntryEntity)

    @Query("UPDATE library_entries SET lastUsedAt = :ts WHERE id = :id")
    suspend fun touchEntry(id: String, ts: String)

    @Query("UPDATE library_entries SET favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE library_entries SET sourceName = :name WHERE id = :id")
    suspend fun renameEntry(id: String, name: String)

    @Query("DELETE FROM library_entries WHERE id = :id")
    suspend fun deleteEntry(id: String)

    @Query("SELECT * FROM collections ORDER BY name COLLATE NOCASE ASC")
    fun observeCollections(): Flow<List<CollectionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCollection(collection: CollectionEntity)

    @Query("UPDATE collections SET name = :name, updatedAt = :updatedAt WHERE id = :id")
    suspend fun renameCollection(id: String, name: String, updatedAt: String)

    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun deleteCollection(id: String)

    @Query("DELETE FROM entry_collections WHERE entryId = :entryId")
    suspend fun clearEntryCollections(entryId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntryCollections(refs: List<EntryCollectionCrossRef>)

    @Transaction
    suspend fun replaceEntryCollections(entryId: String, collectionIds: List<String>) {
        clearEntryCollections(entryId)
        if (collectionIds.isNotEmpty()) {
            insertEntryCollections(collectionIds.distinct().map { EntryCollectionCrossRef(entryId, it) })
        }
    }
}

@Dao
interface WhatsAppPackDao {
    @Transaction
    @Query("SELECT * FROM whatsapp_packs ORDER BY updatedAt DESC")
    fun observePacks(): Flow<List<WhatsAppPackWithStickers>>

    @Transaction
    @Query("SELECT * FROM whatsapp_packs ORDER BY updatedAt DESC")
    suspend fun listPacks(): List<WhatsAppPackWithStickers>

    @Transaction
    @Query("SELECT * FROM whatsapp_packs WHERE packId = :packId LIMIT 1")
    suspend fun getPack(packId: String): WhatsAppPackWithStickers?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPack(pack: WhatsAppPackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSticker(sticker: WhatsAppPackStickerEntity)

    @Query("DELETE FROM whatsapp_pack_stickers WHERE id = :stickerId")
    suspend fun deleteSticker(stickerId: String)

    @Query("DELETE FROM whatsapp_packs WHERE packId = :packId")
    suspend fun deletePack(packId: String)

    @Query("UPDATE whatsapp_packs SET updatedAt = :updatedAt WHERE packId = :packId")
    suspend fun touchPack(packId: String, updatedAt: String)
}

@Database(
    entities = [
        LibraryEntryEntity::class,
        CollectionEntity::class,
        EntryCollectionCrossRef::class,
        WhatsAppPackEntity::class,
        WhatsAppPackStickerEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class StikSoundDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun whatsAppPackDao(): WhatsAppPackDao
}
