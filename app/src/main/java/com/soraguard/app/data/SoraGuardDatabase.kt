package com.soraguard.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "filter_subscriptions")
data class FilterSubscriptionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val category: String,
    val url: String,
    val assetFileName: String?,
    val enabled: Boolean,
    val isBuiltIn: Boolean,
    val ruleCount: Int = 0,
    val lastUpdatedMs: Long = 0L,
    val etag: String? = null,
    val versionTag: String? = null
)

@Entity(tableName = "daily_stats")
data class DailyStatsEntity(
    @PrimaryKey val dateIso: String,
    val queries: Long = 0L,
    val blocked: Long = 0L,
    val cnameBlocked: Long = 0L,
    val paramsStripped: Long = 0L,
    val cosmeticInjected: Long = 0L,
    val savedBytes: Long = 0L
)

@Entity(
    tableName = "domain_block_stats",
    primaryKeys = ["dateIso", "domain"]
)
data class DomainBlockStatEntity(
    val dateIso: String,
    val domain: String,
    val filterName: String,
    val blockedCount: Long
)

@Entity(
    tableName = "app_traffic_stats",
    primaryKeys = ["dateIso", "packageName"]
)
data class AppTrafficStatEntity(
    val dateIso: String,
    val packageName: String,
    val appName: String,
    val totalCount: Long,
    val blockedCount: Long
)

data class TopTrackerRow(
    val domain: String,
    val filterName: String,
    val totalBlocked: Long
)

data class TopAppRow(
    val packageName: String,
    val appName: String,
    val totalQueries: Long,
    val totalBlocked: Long
)

@Dao
interface FilterSubscriptionDao {
    @Query("SELECT * FROM filter_subscriptions ORDER BY isBuiltIn DESC, category ASC, name ASC")
    fun observeAll(): Flow<List<FilterSubscriptionEntity>>

    @Query("SELECT * FROM filter_subscriptions ORDER BY isBuiltIn DESC, category ASC, name ASC")
    suspend fun getAll(): List<FilterSubscriptionEntity>

    @Query("SELECT * FROM filter_subscriptions WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): FilterSubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<FilterSubscriptionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: FilterSubscriptionEntity)

    @Query("UPDATE filter_subscriptions SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("UPDATE filter_subscriptions SET ruleCount = :ruleCount, lastUpdatedMs = :updatedMs, etag = :etag, versionTag = :versionTag WHERE id = :id")
    suspend fun updateMetadata(id: String, ruleCount: Int, updatedMs: Long, etag: String?, versionTag: String?)

    @Query("DELETE FROM filter_subscriptions WHERE id = :id AND isBuiltIn = 0")
    suspend fun deleteCustom(id: String)
}

@Dao
interface StatsDao {
    @Query("SELECT * FROM daily_stats WHERE dateIso >= :sinceDateIso ORDER BY dateIso ASC")
    fun observeDailySince(sinceDateIso: String): Flow<List<DailyStatsEntity>>

    @Query("SELECT * FROM daily_stats WHERE dateIso >= :sinceDateIso ORDER BY dateIso ASC")
    suspend fun getDailySince(sinceDateIso: String): List<DailyStatsEntity>

    @Query("SELECT * FROM daily_stats WHERE dateIso = :dateIso LIMIT 1")
    suspend fun getDaily(dateIso: String): DailyStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDaily(item: DailyStatsEntity)

    @Query(
        """
        SELECT domain, MAX(filterName) AS filterName, SUM(blockedCount) AS totalBlocked
        FROM domain_block_stats
        WHERE dateIso >= :sinceDateIso
        GROUP BY domain
        ORDER BY totalBlocked DESC
        LIMIT :limit
        """
    )
    fun observeTopTrackersSince(sinceDateIso: String, limit: Int = 10): Flow<List<TopTrackerRow>>

    @Query(
        """
        SELECT packageName, MAX(appName) AS appName, SUM(totalCount) AS totalQueries, SUM(blockedCount) AS totalBlocked
        FROM app_traffic_stats
        WHERE dateIso >= :sinceDateIso AND blockedCount > 0
        GROUP BY packageName
        ORDER BY totalBlocked DESC, totalQueries DESC
        LIMIT :limit
        """
    )
    fun observeTopAppsSince(sinceDateIso: String, limit: Int = 10): Flow<List<TopAppRow>>

    @Query("SELECT * FROM domain_block_stats WHERE dateIso = :dateIso AND domain = :domain LIMIT 1")
    suspend fun getDomainStat(dateIso: String, domain: String): DomainBlockStatEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDomainStat(item: DomainBlockStatEntity)

    @Query("SELECT * FROM app_traffic_stats WHERE dateIso = :dateIso AND packageName = :packageName LIMIT 1")
    suspend fun getAppStat(dateIso: String, packageName: String): AppTrafficStatEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAppStat(item: AppTrafficStatEntity)

    @Query("DELETE FROM daily_stats WHERE dateIso < :cutoffIso")
    suspend fun pruneDailyBefore(cutoffIso: String)

    @Query("DELETE FROM domain_block_stats WHERE dateIso < :cutoffIso")
    suspend fun pruneDomainsBefore(cutoffIso: String)

    @Query("DELETE FROM app_traffic_stats WHERE dateIso < :cutoffIso")
    suspend fun pruneAppsBefore(cutoffIso: String)

    @Query("DELETE FROM daily_stats")
    suspend fun clearDaily()

    @Query("DELETE FROM domain_block_stats")
    suspend fun clearDomains()

    @Query("DELETE FROM app_traffic_stats")
    suspend fun clearApps()

    @Transaction
    suspend fun recordBatch(
        dateIso: String,
        queriesDelta: Long,
        blockedDelta: Long,
        cnameDelta: Long,
        paramsDelta: Long,
        cosmeticDelta: Long,
        savedBytesDelta: Long,
        domainDeltas: Map<String, Pair<String, Long>>,
        appDeltas: Map<String, Triple<String, Long, Long>>,
        pruneCutoffIso: String? = null
    ) {
        val existingDay = getDaily(dateIso)
        upsertDaily(
            DailyStatsEntity(
                dateIso = dateIso,
                queries = (existingDay?.queries ?: 0L) + queriesDelta,
                blocked = (existingDay?.blocked ?: 0L) + blockedDelta,
                cnameBlocked = (existingDay?.cnameBlocked ?: 0L) + cnameDelta,
                paramsStripped = (existingDay?.paramsStripped ?: 0L) + paramsDelta,
                cosmeticInjected = (existingDay?.cosmeticInjected ?: 0L) + cosmeticDelta,
                savedBytes = (existingDay?.savedBytes ?: 0L) + savedBytesDelta
            )
        )

        for ((domain, filterAndCount) in domainDeltas) {
            val (filterName, count) = filterAndCount
            if (count <= 0L) continue
            val prev = getDomainStat(dateIso, domain)
            upsertDomainStat(
                DomainBlockStatEntity(
                    dateIso = dateIso,
                    domain = domain,
                    filterName = filterName.ifBlank { prev?.filterName ?: com.soraguard.app.util.tr("Filterliste", "Filter list") },
                    blockedCount = (prev?.blockedCount ?: 0L) + count
                )
            )
        }

        for ((pkg, appAndCounts) in appDeltas) {
            val (appName, totDelta, blkDelta) = appAndCounts
            if (totDelta <= 0L && blkDelta <= 0L) continue
            val prev = getAppStat(dateIso, pkg)
            upsertAppStat(
                AppTrafficStatEntity(
                    dateIso = dateIso,
                    packageName = pkg,
                    appName = appName.ifBlank { prev?.appName ?: pkg },
                    totalCount = (prev?.totalCount ?: 0L) + totDelta,
                    blockedCount = (prev?.blockedCount ?: 0L) + blkDelta
                )
            )
        }

        if (pruneCutoffIso != null) {
            pruneDailyBefore(pruneCutoffIso)
            pruneDomainsBefore(pruneCutoffIso)
            pruneAppsBefore(pruneCutoffIso)
        }
    }

    @Transaction
    suspend fun clearAllStats() {
        clearDaily()
        clearDomains()
        clearApps()
    }
}

@Database(
    entities = [
        FilterSubscriptionEntity::class,
        DailyStatsEntity::class,
        DomainBlockStatEntity::class,
        AppTrafficStatEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class SoraGuardDatabase : RoomDatabase() {
    abstract fun filterDao(): FilterSubscriptionDao
    abstract fun statsDao(): StatsDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `daily_stats` (
                        `dateIso` TEXT NOT NULL,
                        `queries` INTEGER NOT NULL,
                        `blocked` INTEGER NOT NULL,
                        `cnameBlocked` INTEGER NOT NULL,
                        `paramsStripped` INTEGER NOT NULL,
                        `cosmeticInjected` INTEGER NOT NULL,
                        `savedBytes` INTEGER NOT NULL,
                        PRIMARY KEY(`dateIso`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `domain_block_stats` (
                        `dateIso` TEXT NOT NULL,
                        `domain` TEXT NOT NULL,
                        `filterName` TEXT NOT NULL,
                        `blockedCount` INTEGER NOT NULL,
                        PRIMARY KEY(`dateIso`, `domain`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `app_traffic_stats` (
                        `dateIso` TEXT NOT NULL,
                        `packageName` TEXT NOT NULL,
                        `appName` TEXT NOT NULL,
                        `totalCount` INTEGER NOT NULL,
                        `blockedCount` INTEGER NOT NULL,
                        PRIMARY KEY(`dateIso`, `packageName`)
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: SoraGuardDatabase? = null

        fun getInstance(context: Context): SoraGuardDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SoraGuardDatabase::class.java,
                    "soraguard.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
