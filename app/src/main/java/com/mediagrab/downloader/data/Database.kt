package com.mediagrab.downloader.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import com.mediagrab.downloader.model.DownloadStatus
import com.mediagrab.downloader.model.MediaType
import com.mediagrab.downloader.model.Platform
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "downloads",
    indices = [Index(value = ["dedupKey"], unique = true)],
)
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dedupKey: String,
    val sourceUrl: String,
    val platform: String,
    val mediaType: String,
    val title: String,
    val author: String,
    val thumbnailUrl: String?,
    val mediaUrl: String,
    val extension: String,
    val status: String,
    val bytesDownloaded: Long = 0,
    val totalBytes: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0,
    val fps: Float = 0f,
    val watermarked: Boolean = false,
    val audioOnly: Boolean = false,
    val fileName: String? = null,
    val fileUri: String? = null,
    val relativePath: String? = null,
    val fileSize: Long = 0,
    val message: String? = null,
    val retryCount: Int = 0,
    val favorite: Boolean = false,
    val tags: String = "",
    val collectionId: Long? = null,
    val inHistory: Boolean = true,
    val createdAt: Long,
    val completedAt: Long = 0,
)

@Entity(tableName = "collections")
data class CollectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
)

val DownloadEntity.statusEnum: DownloadStatus get() = DownloadStatus.from(status)
val DownloadEntity.platformEnum: Platform get() = Platform.from(platform)
val DownloadEntity.mediaTypeEnum: MediaType get() = MediaType.from(mediaType)
val DownloadEntity.tagList: List<String> get() = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun get(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE id IN (:ids)")
    suspend fun getAll(ids: List<Long>): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE dedupKey = :key LIMIT 1")
    suspend fun getByKey(key: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE status = :status ORDER BY createdAt ASC, id ASC")
    suspend fun byStatus(status: String): List<DownloadEntity>

    @Query("SELECT COUNT(*) FROM downloads WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    @Query("SELECT COALESCE(SUM(fileSize), 0) FROM downloads WHERE status = 'COMPLETED'")
    suspend fun completedBytes(): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: DownloadEntity): Long

    @Update
    suspend fun update(entity: DownloadEntity)

    @Query("UPDATE downloads SET status = :status, message = :message WHERE id = :id")
    suspend fun setStatus(id: Long, status: String, message: String?)

    @Query("UPDATE downloads SET bytesDownloaded = :bytes, totalBytes = :total WHERE id = :id")
    suspend fun setProgress(id: Long, bytes: Long, total: Long)

    @Query("UPDATE downloads SET retryCount = :count, message = :message WHERE id = :id")
    suspend fun setRetry(id: Long, count: Int, message: String?)

    @Query("UPDATE downloads SET mediaUrl = :url WHERE id = :id")
    suspend fun setMediaUrl(id: Long, url: String)

    @Query("UPDATE downloads SET favorite = :favorite WHERE id IN (:ids)")
    suspend fun setFavorite(ids: List<Long>, favorite: Boolean)

    @Query("UPDATE downloads SET tags = :tags WHERE id IN (:ids)")
    suspend fun setTags(ids: List<Long>, tags: String)

    @Query("UPDATE downloads SET collectionId = :collectionId WHERE id IN (:ids)")
    suspend fun setCollection(ids: List<Long>, collectionId: Long?)

    @Query("UPDATE downloads SET fileName = :name, fileUri = :uri, relativePath = :path WHERE id = :id")
    suspend fun setFile(id: Long, name: String, uri: String, path: String?)

    @Query("UPDATE downloads SET status = 'QUEUED', message = NULL WHERE status IN ('DOWNLOADING', 'PROCESSING')")
    suspend fun resetInterrupted()

    @Query("UPDATE downloads SET inHistory = 0 WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun hideFinishedFromHistory()

    @Query("UPDATE downloads SET inHistory = :visible WHERE id IN (:ids)")
    suspend fun setInHistory(ids: List<Long>, visible: Boolean)

    @Query("DELETE FROM downloads WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM downloads WHERE status IN ('FAILED', 'CANCELLED')")
    suspend fun deleteFailedAndCancelled()

    @Query("SELECT * FROM downloads WHERE status = 'COMPLETED' AND favorite = 0 AND completedAt > 0 AND completedAt < :before")
    suspend fun completedOlderThan(before: Long): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE status = 'COMPLETED' ORDER BY completedAt DESC")
    suspend fun allCompleted(): List<DownloadEntity>
}

@Dao
interface CollectionDao {
    @Query("SELECT * FROM collections ORDER BY name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<CollectionEntity>>

    @Insert
    suspend fun insert(entity: CollectionEntity): Long

    @Query("UPDATE collections SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM collections WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE downloads SET collectionId = NULL WHERE collectionId = :id")
    suspend fun clearFromDownloads(id: Long)
}

@Database(
    entities = [DownloadEntity::class, CollectionEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao
    abstract fun collectionDao(): CollectionDao
}
