// Persists account context, pending edits, conversation and request state in Room.
package com.hellobutler.app

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** Keeps an accepted context revision alongside an optional separate local intention. */
@Entity(primaryKeys = ["account", "id"])
internal data class LocalContext(
    val account: String,
    val id: String,
    val revision: Int = 0,
    val accepted: String? = null,
    val operation: String? = null,
    val change: String? = null,
    val problem: String? = null,
    @ColumnInfo(defaultValue = "0") val submitted: Boolean = false,
    val followUp: String? = null,
)

/** Stores ordered conversation text independently of short-lived AI context windows. */
@Entity(primaryKeys = ["account", "id"])
internal data class LocalMessage(
    val account: String,
    val id: String,
    val requestId: String,
    val author: String,
    val text: String,
    val timestamp: Long,
)

/** Owns one request identity and enough state to resume interrupted network calls. */
@Entity(primaryKeys = ["account", "id"])
internal data class LocalInteraction(
    val account: String,
    val id: String,
    val text: String?,
    val voicePath: String?,
    val timezone: String,
    val timestamp: Long,
    val status: String = "pending",
    val attempt: Int = 0,
    val error: String? = null,
    val supersedes: String? = null,
)

/** Limits each private query to the current account and provides transactional write primitives. */
@Dao
internal interface ButlerDao {
    @Query("SELECT * FROM LocalContext WHERE account = :account ORDER BY id")
    fun context(account: String): Flow<List<LocalContext>>

    @Query("SELECT * FROM LocalContext WHERE account = :account AND id = :id")
    suspend fun record(account: String, id: String): LocalContext?

    @Query("SELECT * FROM LocalContext WHERE account = :account AND operation IS NOT NULL AND problem IS NULL")
    suspend fun pending(account: String): List<LocalContext>

    @Upsert suspend fun putContext(row: LocalContext)

    @Query("DELETE FROM LocalContext WHERE account = :account AND id = :id")
    suspend fun deleteContext(account: String, id: String)

    @Query("DELETE FROM LocalContext WHERE account = :account")
    suspend fun clearContext(account: String)

    @Query("SELECT * FROM LocalMessage WHERE account = :account ORDER BY timestamp, id")
    fun messages(account: String): Flow<List<LocalMessage>>

    @Upsert suspend fun putMessages(rows: List<LocalMessage>)

    @Query("DELETE FROM LocalMessage WHERE account = :account AND requestId = :request AND id = :request")
    suspend fun deleteProvisionalMessage(account: String, request: String)

    @Query("DELETE FROM LocalMessage WHERE account = :account")
    suspend fun clearMessages(account: String)

    @Query("SELECT * FROM LocalInteraction WHERE account = :account ORDER BY timestamp, id")
    fun interactions(account: String): Flow<List<LocalInteraction>>

    @Query("SELECT * FROM LocalInteraction WHERE account = :account ORDER BY timestamp, id")
    suspend fun requests(account: String): List<LocalInteraction>

    @Query("SELECT * FROM LocalInteraction WHERE account = :account AND id = :id")
    suspend fun request(account: String, id: String): LocalInteraction?

    @Upsert suspend fun putRequest(row: LocalInteraction)

    @Query("DELETE FROM LocalInteraction WHERE account = :account")
    suspend fun clearRequests(account: String)
}

/** Groups atomic local context edits and conversation acceptance in one database. */
@Database(
    entities = [LocalContext::class, LocalMessage::class, LocalInteraction::class],
    version = 2,
    exportSchema = false,
)
internal abstract class ButlerDatabase : RoomDatabase() {
    abstract fun butler(): ButlerDao
}

/** Preserve existing offline edits and replay any operation the previous app may have sent. */
internal val contextOutboxMigration = object : Migration(1, 2) {
    /** Treat existing pending edits as uncertain so they replay under their original IDs. */
    override fun migrate(db: SupportSQLiteDatabase) {
        Diagnostics.info(Diagnostics.ROOM_TAG, "room_migration", "from=1 to=2 phase=start")
        db.execSQL("ALTER TABLE LocalContext ADD COLUMN submitted INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE LocalContext ADD COLUMN followUp TEXT")
        db.execSQL("UPDATE LocalContext SET submitted = 1 WHERE operation IS NOT NULL")
        Diagnostics.info(Diagnostics.ROOM_TAG, "room_migration", "from=1 to=2 phase=end outcome=succeeded")
    }
}
