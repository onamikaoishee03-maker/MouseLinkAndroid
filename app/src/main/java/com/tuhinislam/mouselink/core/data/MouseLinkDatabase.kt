package com.tuhinislam.mouselink.core.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey val uuid: String,
    val name: String,
    @ColumnInfo(name = "public_key_pem") val publicKeyPem: String = "",
    val fingerprint: String = "",
    @ColumnInfo(name = "ip_address") val ipAddress: String,
    val port: Int = 45356,
    @ColumnInfo(name = "file_port") val filePort: Int = 45357,
    @ColumnInfo(name = "os_info") val osInfo: String = "Windows",
    @ColumnInfo(name = "is_trusted") val isTrusted: Boolean = false,
    @ColumnInfo(name = "is_blocked") val isBlocked: Boolean = false,
    @ColumnInfo(name = "auto_accept_files") val autoAcceptFiles: Boolean = false,
    @ColumnInfo(name = "last_seen") val lastSeenEpoch: Long = 0L,
    @ColumnInfo(name = "created_at") val createdAtEpoch: Long = 0L
)

@Entity(tableName = "transfer_history")
data class TransferHistoryEntity(
    @PrimaryKey @ColumnInfo(name = "transfer_id") val transferId: String,
    @ColumnInfo(name = "device_uuid") val deviceUuid: String,
    @ColumnInfo(name = "device_name") val deviceName: String = "",
    val filename: String,
    @ColumnInfo(name = "file_size") val fileSize: Long,
    @ColumnInfo(name = "bytes_transferred") val bytesTransferred: Long,
    val direction: String, // "outgoing" or "incoming"
    val status: String, // pending, waiting approval, transferring, paused, completed, failed, cancelled
    @ColumnInfo(name = "sha256_hash") val sha256Hash: String? = null,
    @ColumnInfo(name = "local_path") val localPath: String? = null,
    @ColumnInfo(name = "content_uri") val contentUri: String? = null,
    @ColumnInfo(name = "error_message") val errorMessage: String? = null,
    @ColumnInfo(name = "created_at") val createdAtEpoch: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "completed_at") val completedAtEpoch: Long? = null
)

@Entity(tableName = "resume_metadata")
data class ResumeMetadataEntity(
    @PrimaryKey @ColumnInfo(name = "transfer_id") val transferId: String,
    @ColumnInfo(name = "file_path") val filePath: String,
    @ColumnInfo(name = "file_size") val fileSize: Long,
    @ColumnInfo(name = "completed_bytes") val completedBytes: Long,
    @ColumnInfo(name = "chunk_size") val chunkSize: Int,
    @ColumnInfo(name = "sha256_expected") val sha256Expected: String? = null,
    @ColumnInfo(name = "updated_at") val updatedAtEpoch: Long = System.currentTimeMillis()
)

@Entity(tableName = "clipboard_history")
data class ClipboardHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "content_type") val contentType: String, // "text" or "image"
    @ColumnInfo(name = "text_content") val textContent: String? = null,
    val preview: String,
    @ColumnInfo(name = "source_device_uuid") val sourceDeviceUuid: String,
    @ColumnInfo(name = "source_device_name") val sourceDeviceName: String,
    @ColumnInfo(name = "image_path") val imagePath: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "settings")
data class SettingEntity(
    @PrimaryKey val key: String,
    val value: String
)

@Dao
interface DeviceDao {
    @Query("SELECT * FROM devices ORDER BY last_seen DESC")
    suspend fun getAll(): List<DeviceEntity>

    @Query("SELECT * FROM devices ORDER BY last_seen DESC")
    fun observeAll(): Flow<List<DeviceEntity>>

    @Query("SELECT * FROM devices WHERE uuid = :uuid LIMIT 1")
    suspend fun getByUuid(uuid: String): DeviceEntity?

    @Query("SELECT * FROM devices WHERE is_trusted = 1 AND is_blocked = 0")
    suspend fun getTrusted(): List<DeviceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: DeviceEntity)

    @Query("UPDATE devices SET is_trusted = :trusted WHERE uuid = :uuid")
    suspend fun setTrusted(uuid: String, trusted: Boolean)

    @Query("UPDATE devices SET auto_accept_files = :autoAccept WHERE uuid = :uuid")
    suspend fun setAutoAcceptFiles(uuid: String, autoAccept: Boolean)

    @Query("UPDATE devices SET is_blocked = :blocked WHERE uuid = :uuid")
    suspend fun setBlocked(uuid: String, blocked: Boolean)

    @Query("DELETE FROM devices WHERE uuid = :uuid")
    suspend fun deleteByUuid(uuid: String)
}

@Dao
interface TransferHistoryDao {
    @Query("SELECT * FROM transfer_history ORDER BY created_at DESC LIMIT :limit")
    fun observeHistory(limit: Int = 200): Flow<List<TransferHistoryEntity>>

    @Query("SELECT * FROM transfer_history WHERE transfer_id = :transferId LIMIT 1")
    suspend fun getById(transferId: String): TransferHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: TransferHistoryEntity)

    @Query("UPDATE transfer_history SET status = :status, bytes_transferred = :bytesTransferred, error_message = :errorMessage, completed_at = COALESCE(:completedAt, completed_at) WHERE transfer_id = :transferId")
    suspend fun updateStatus(
        transferId: String,
        status: String,
        bytesTransferred: Long,
        errorMessage: String? = null,
        completedAt: Long? = null
    )

    @Query("DELETE FROM transfer_history WHERE transfer_id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM transfer_history")
    suspend fun deleteAll()
}

@Dao
interface ResumeMetadataDao {
    @Query("SELECT * FROM resume_metadata WHERE transfer_id = :transferId LIMIT 1")
    suspend fun getById(transferId: String): ResumeMetadataEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ResumeMetadataEntity)

    @Query("DELETE FROM resume_metadata WHERE transfer_id = :transferId")
    suspend fun deleteById(transferId: String)

    @Query("DELETE FROM resume_metadata WHERE transfer_id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)
}

@Dao
interface ClipboardHistoryDao {
    @Query("SELECT * FROM clipboard_history ORDER BY id DESC LIMIT :limit")
    fun observeHistory(limit: Int = 100): Flow<List<ClipboardHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: ClipboardHistoryEntity): Long

    @Query("DELETE FROM clipboard_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM clipboard_history")
    suspend fun clearAll()
}

@Dao
interface SettingDao {
    @Query("SELECT value FROM settings WHERE key = :key LIMIT 1")
    suspend fun getValue(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setValue(entity: SettingEntity)
}

@Database(
    entities = [
        DeviceEntity::class,
        TransferHistoryEntity::class,
        ResumeMetadataEntity::class,
        ClipboardHistoryEntity::class,
        SettingEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class MouseLinkDatabase : RoomDatabase() {
    abstract fun deviceDao(): DeviceDao
    abstract fun transferHistoryDao(): TransferHistoryDao
    abstract fun resumeMetadataDao(): ResumeMetadataDao
    abstract fun clipboardHistoryDao(): ClipboardHistoryDao
    abstract fun settingDao(): SettingDao

    companion object {
        @Volatile
        private var INSTANCE: MouseLinkDatabase? = null

        fun getInstance(context: Context): MouseLinkDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MouseLinkDatabase::class.java,
                    "mouselink.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
