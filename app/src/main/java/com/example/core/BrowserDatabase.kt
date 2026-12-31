package com.example.core

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "bookmarks",
    indices = [Index(value = ["url"]), Index(value = ["folder"])]
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    val folder: String = "General",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "history",
    indices = [Index(value = ["visitedAt"]), Index(value = ["url"])]
)
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    val visitedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "downloads",
    indices = [Index(value = ["createdAt"]), Index(value = ["status"])]
)
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fileName: String,
    val url: String,
    val localPath: String,
    val mimeType: String,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val status: String = "QUEUED", // QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELLED
    val sha256: String = "",
    val errorMessage: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "custom_rules")
data class CustomFilterRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val rule: String,
    val enabled: Boolean = true,
    val source: String = "USER",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "filter_subscriptions")
data class FilterSubscriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val lastUpdatedAt: Long = 0L,
    val ruleCount: Int = 0
)

@Entity(tableName = "site_settings")
data class SiteSettingEntity(
    @PrimaryKey val host: String,
    val shieldsEnabled: Boolean = true,
    val javascriptAllowed: Boolean = true,
    val desktopMode: Boolean = false
)

@Entity(
    tableName = "site_permissions",
    indices = [Index(value = ["host"]), Index(value = ["updatedAt"])]
)
data class SitePermissionEntity(
    @PrimaryKey val origin: String,
    val host: String,
    val camera: String? = null,
    val microphone: String? = null,
    val location: String? = null,
    val notifications: String? = null,
    val clipboard: String? = null,
    val popups: String? = null,
    val autoDownload: String? = null,
    val autoplay: String? = null,
    val javascript: String? = null,
    val cookies: String? = null,
    val siteStorage: String? = null,
    val fileAccess: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toSnapshot(): SitePermissionSnapshot = SitePermissionSnapshot(
        origin = origin,
        host = host,
        camera = PermissionState.fromCode(camera),
        microphone = PermissionState.fromCode(microphone),
        location = PermissionState.fromCode(location),
        notifications = PermissionState.fromCode(notifications),
        clipboard = PermissionState.fromCode(clipboard),
        popups = PermissionState.fromCode(popups),
        autoDownload = PermissionState.fromCode(autoDownload),
        autoplay = PermissionState.fromCode(autoplay),
        javascript = PermissionState.fromCode(javascript),
        cookies = PermissionState.fromCode(cookies),
        siteStorage = PermissionState.fromCode(siteStorage),
        fileAccess = PermissionState.fromCode(fileAccess),
        updatedAt = updatedAt
    )

    companion object {
        fun fromSnapshot(snap: SitePermissionSnapshot): SitePermissionEntity = SitePermissionEntity(
            origin = snap.origin,
            host = snap.host,
            camera = snap.camera?.code,
            microphone = snap.microphone?.code,
            location = snap.location?.code,
            notifications = snap.notifications?.code,
            clipboard = snap.clipboard?.code,
            popups = snap.popups?.code,
            autoDownload = snap.autoDownload?.code,
            autoplay = snap.autoplay?.code,
            javascript = snap.javascript?.code,
            cookies = snap.cookies?.code,
            siteStorage = snap.siteStorage?.code,
            fileAccess = snap.fileAccess?.code,
            updatedAt = snap.updatedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
        )
    }
}

@Entity(tableName = "saved_tabs")
data class SavedTabEntity(
    @PrimaryKey val id: Long,
    val url: String,
    val title: String,
    val isPinned: Boolean,
    val groupName: String,
    val desktopMode: Boolean,
    val lastActiveAt: Long,
    val isActive: Boolean
)

@Entity(tableName = "kv_settings")
data class KvSettingEntity(
    @PrimaryKey val key: String,
    val value: String
)

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY folder ASC, createdAt DESC")
    fun observeAll(): Flow<List<BookmarkEntity>>

    @Query("SELECT DISTINCT folder FROM bookmarks ORDER BY folder ASC")
    fun observeFolders(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT COUNT(*) FROM bookmarks WHERE url = :url AND folder != 'Reading List'")
    suspend fun countByUrlExcludingReadingList(url: String): Int

    @Query("SELECT COUNT(*) FROM bookmarks WHERE url = :url AND folder = :folder")
    suspend fun countByUrlInFolder(url: String, folder: String): Int

    @Query("SELECT COUNT(*) FROM bookmarks")
    suspend fun countAll(): Int
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY visitedAt DESC LIMIT 300")
    fun observeRecent(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE title LIKE '%' || :q || '%' OR url LIKE '%' || :q || '%' ORDER BY visitedAt DESC LIMIT 12")
    suspend fun search(q: String): List<HistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: HistoryEntity)

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM history")
    suspend fun clearAll()

    @Query("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY visitedAt DESC, id DESC LIMIT :maxRows)")
    suspend fun pruneToLatest(maxRows: Int)

    @Query("SELECT COUNT(*) FROM history")
    suspend fun countAll(): Int
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DownloadEntity): Long

    @Query("UPDATE downloads SET downloadedBytes = :downloaded, totalBytes = :total, status = :status, sha256 = :sha, errorMessage = :err WHERE id = :id")
    suspend fun updateProgress(
        id: Long,
        downloaded: Long,
        total: Long,
        status: String,
        sha: String = "",
        err: String = ""
    )

    @Query("UPDATE downloads SET localPath = :localPath WHERE id = :id")
    suspend fun updateLocalPath(id: Long, localPath: String)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM downloads WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearFinished()
}

@Dao
interface FilterDao {
    @Query("SELECT * FROM custom_rules ORDER BY createdAt DESC")
    fun observeCustomRules(): Flow<List<CustomFilterRuleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRule(entity: CustomFilterRuleEntity)

    @Query("UPDATE custom_rules SET enabled = :enabled WHERE id = :id")
    suspend fun setRuleEnabled(id: Long, enabled: Boolean)

    @Query("DELETE FROM custom_rules WHERE id = :id")
    suspend fun deleteRule(id: Long)

    @Query("SELECT * FROM filter_subscriptions ORDER BY id ASC")
    fun observeSubscriptions(): Flow<List<FilterSubscriptionEntity>>

    @Query("SELECT * FROM filter_subscriptions ORDER BY id ASC")
    suspend fun getSubscriptionsOnce(): List<FilterSubscriptionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubscription(entity: FilterSubscriptionEntity): Long

    @Query("UPDATE filter_subscriptions SET enabled = :enabled WHERE id = :id")
    suspend fun setSubscriptionEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE filter_subscriptions SET lastUpdatedAt = :updatedAt, ruleCount = :ruleCount WHERE id = :id")
    suspend fun updateSubscriptionMeta(id: Long, updatedAt: Long, ruleCount: Int)

    @Query("DELETE FROM filter_subscriptions WHERE id = :id")
    suspend fun deleteSubscription(id: Long)
}

@Dao
interface SiteSettingDao {
    @Query("SELECT * FROM site_settings ORDER BY host ASC")
    fun observeAll(): Flow<List<SiteSettingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SiteSettingEntity)

    @Query("DELETE FROM site_settings WHERE host = :host")
    suspend fun delete(host: String)
}

@Dao
interface SitePermissionDao {
    @Query("SELECT * FROM site_permissions ORDER BY updatedAt DESC, origin ASC")
    fun observeAll(): Flow<List<SitePermissionEntity>>

    @Query("SELECT * FROM site_permissions WHERE origin = :origin LIMIT 1")
    suspend fun getByOrigin(origin: String): SitePermissionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SitePermissionEntity)

    @Query("DELETE FROM site_permissions WHERE origin = :origin")
    suspend fun deleteByOrigin(origin: String)

    @Query("DELETE FROM site_permissions WHERE host = :host")
    suspend fun deleteByHost(host: String)

    @Query("DELETE FROM site_permissions")
    suspend fun clearAll()
}

@Dao
interface SavedTabDao {
    @Query("SELECT * FROM saved_tabs ORDER BY isPinned DESC, lastActiveAt DESC")
    suspend fun getAll(): List<SavedTabEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(tabs: List<SavedTabEntity>)

    @Query("DELETE FROM saved_tabs")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM saved_tabs")
    suspend fun countAll(): Int
}

@Dao
interface KvSettingDao {
    @Query("SELECT * FROM kv_settings")
    suspend fun getAll(): List<KvSettingEntity>

    @Query("SELECT value FROM kv_settings WHERE key = :key LIMIT 1")
    suspend fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: KvSettingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAll(entries: List<KvSettingEntity>)

    @Query("SELECT COUNT(*) FROM kv_settings")
    suspend fun countAll(): Int
}

@Database(
    entities = [
        BookmarkEntity::class,
        HistoryEntity::class,
        DownloadEntity::class,
        CustomFilterRuleEntity::class,
        FilterSubscriptionEntity::class,
        SiteSettingEntity::class,
        SitePermissionEntity::class,
        SavedTabEntity::class,
        KvSettingEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class BrowserDatabase : RoomDatabase() {
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun historyDao(): HistoryDao
    abstract fun downloadDao(): DownloadDao
    abstract fun filterDao(): FilterDao
    abstract fun siteSettingDao(): SiteSettingDao
    abstract fun sitePermissionDao(): SitePermissionDao
    abstract fun savedTabDao(): SavedTabDao
    abstract fun kvSettingDao(): KvSettingDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_bookmarks_url ON bookmarks (url)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_bookmarks_folder ON bookmarks (folder)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_history_visitedAt ON history (visitedAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_history_url ON history (url)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_downloads_createdAt ON downloads (createdAt)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_downloads_status ON downloads (status)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_conversations` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `modeCode` TEXT NOT NULL,
                        `modelId` TEXT NOT NULL,
                        `pageUrl` TEXT NOT NULL,
                        `pageTitle` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_conversations_updatedAt` ON `ai_conversations` (`updatedAt`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_messages` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `conversationId` INTEGER NOT NULL,
                        `role` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `groundingStatusCode` TEXT NOT NULL,
                        `sourcesJson` TEXT NOT NULL,
                        `followupsJson` TEXT NOT NULL,
                        `isError` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        FOREIGN KEY(`conversationId`) REFERENCES `ai_conversations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_messages_conversationId_createdAt` ON `ai_messages` (`conversationId`, `createdAt`)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `ai_messages`")
                db.execSQL("DROP TABLE IF EXISTS `ai_conversations`")
                db.execSQL(
                    "DELETE FROM `kv_settings` WHERE `key` LIKE 'ai_%' OR `key` IN ('aiModelId', 'aiSearchGroundingEnabled', 'aiSaveHistoryEnabled')"
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `site_permissions` (
                        `origin` TEXT NOT NULL PRIMARY KEY,
                        `host` TEXT NOT NULL,
                        `camera` TEXT,
                        `microphone` TEXT,
                        `location` TEXT,
                        `notifications` TEXT,
                        `clipboard` TEXT,
                        `popups` TEXT,
                        `autoDownload` TEXT,
                        `autoplay` TEXT,
                        `javascript` TEXT,
                        `cookies` TEXT,
                        `siteStorage` TEXT,
                        `fileAccess` TEXT,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_site_permissions_host` ON `site_permissions` (`host`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_site_permissions_updatedAt` ON `site_permissions` (`updatedAt`)")
            }
        }
    }
}
