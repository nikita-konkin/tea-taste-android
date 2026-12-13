package ru.teaform.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "sessions", primaryKeys = ["owner", "id"])
data class SessionRow(
    val owner: String,
    val id: String,
    val payload: String?,
    val revision: Long = 0,
    val updatedAt: Long = System.currentTimeMillis(),
    val sequence: Long = 0,
    val localCreatedAt: Long? = null,
    val serverCreatedAt: Long? = null,
    val serverUpdatedAt: Long? = null,
) {
    fun content() = payload?.let { format.decodeFromString<SessionContent>(it) }
}

@Entity(
    tableName = "outbox",
    primaryKeys = ["owner", "id"],
    foreignKeys = [ForeignKey(
        entity = SessionRow::class, parentColumns = ["owner", "id"],
        childColumns = ["owner", "id"], onDelete = ForeignKey.CASCADE,
    )],
)
data class OutboxRow(
    val owner: String,
    val id: String,
    val generation: Long = 1,
    val frozenGeneration: Long? = null,
    val body: String? = null,
    // SQL null means no conflict. The JSON string "null" means an unknown site version.
    val conflict: String? = null,
    val conflictRevision: Long = 0,
    val error: String? = null,
)

@Entity(tableName = "sync_state", primaryKeys = ["owner"])
data class SyncState(val owner: String, val cursor: String? = null, val lastSync: Long? = null, val error: String? = null)

/** Projects a local tasting and its sync state for the tasting list. */
data class SessionItem(
    val id: String,
    val payload: String?,
    val queued: Boolean,
    val conflict: String?,
    val error: String?,
    val localCreatedAt: Long? = null,
    val sequence: Long = 0,
    val serverCreatedAt: Long? = null,
) {
    val createdAt get() = serverCreatedAt ?: localCreatedAt

    fun content() = payload?.let { format.decodeFromString<SessionContent>(it) }
    fun siteVersion() = conflict?.let { format.decodeFromString<RemoteSession?>(it) }?.content()
}

@Dao
interface TeaDao {
    @Query("""
        SELECT s.id, s.payload, o.id IS NOT NULL AS queued, o.conflict, o.error,
            s.localCreatedAt, s.sequence, s.serverCreatedAt
        FROM sessions s LEFT JOIN outbox o ON s.owner = o.owner AND s.id = o.id
        WHERE s.owner = :owner AND (s.payload IS NOT NULL OR o.id IS NOT NULL)
        ORDER BY (o.id IS NOT NULL) DESC,
            CASE WHEN o.id IS NOT NULL THEN s.updatedAt ELSE s.sequence END DESC, s.updatedAt DESC, s.id
    """)
    fun observeSessions(owner: String): Flow<List<SessionItem>>

    @Query("SELECT * FROM sessions WHERE owner = :owner AND id = :id")
    suspend fun session(owner: String, id: String): SessionRow?

    @Query("SELECT * FROM outbox WHERE owner = :owner AND id = :id")
    suspend fun operation(owner: String, id: String): OutboxRow?

    @Query("""
        SELECT * FROM outbox WHERE owner = :owner AND conflict IS NULL AND error IS NULL
        ORDER BY body IS NULL, id LIMIT 1
    """)
    suspend fun nextOperation(owner: String): OutboxRow?

    @Query("SELECT error FROM outbox WHERE owner = :owner AND error IS NOT NULL ORDER BY id LIMIT 1")
    suspend fun firstError(owner: String): String?

    @Query("SELECT * FROM sessions WHERE owner = :owner")
    suspend fun all(owner: String): List<SessionRow>

    @Query("SELECT * FROM sync_state WHERE owner = :owner")
    suspend fun state(owner: String): SyncState?

    @Query("SELECT * FROM sync_state WHERE owner = :owner")
    fun observeState(owner: String): Flow<SyncState?>

    @Upsert suspend fun put(row: SessionRow)
    @Upsert suspend fun put(row: OutboxRow)
    @Upsert suspend fun put(row: SyncState)

    @Query("DELETE FROM outbox WHERE owner = :owner AND id = :id")
    suspend fun clearOperation(owner: String, id: String)

    @Query("DELETE FROM sessions WHERE owner = :owner AND id = :id")
    suspend fun remove(owner: String, id: String)

    @Query("DELETE FROM sessions WHERE owner = :owner")
    suspend fun eraseSessions(owner: String)

    @Query("DELETE FROM sync_state WHERE owner = :owner")
    suspend fun eraseState(owner: String)
}

@Database(entities = [SessionRow::class, OutboxRow::class, SyncState::class], version = 2, exportSchema = true)
abstract class TeaDatabase : RoomDatabase() {
    abstract fun tea(): TeaDao

    companion object {
        private val migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN localCreatedAt INTEGER")
                db.execSQL("ALTER TABLE sessions ADD COLUMN serverCreatedAt INTEGER")
                db.execSQL("ALTER TABLE sessions ADD COLUMN serverUpdatedAt INTEGER")
                db.execSQL("UPDATE sessions SET localCreatedAt = updatedAt WHERE revision = 0 AND updatedAt > 0")
                db.execSQL("UPDATE sync_state SET cursor = NULL")
            }
        }

        fun open(context: Context, name: String = "teaform.db"): TeaDatabase =
            Room.databaseBuilder(context, TeaDatabase::class.java, name).addMigrations(migration).build()
    }
}
