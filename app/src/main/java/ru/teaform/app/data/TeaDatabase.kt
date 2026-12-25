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
    val publicAccess: Boolean = false,
    val blocked: Boolean = false,
    val slug: String? = null,
    val photosJson: String = "[]",
) {
    fun content() = payload?.let { format.decodeFromString<SessionContent>(it) }
    fun photos(): List<TeaPhoto> = runCatching { format.decodeFromString<List<TeaPhoto>>(photosJson) }.getOrDefault(emptyList())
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

object PhotoSyncStatus {
    const val SYNCED = "SYNCED"
    const val PENDING_UPLOAD = "PENDING_UPLOAD"
    const val PENDING_DELETE = "PENDING_DELETE"
}

@Entity(tableName = "session_photos", primaryKeys = ["owner", "sessionId", "kind"])
data class SessionPhotoRow(
    val owner: String,
    val sessionId: String,
    val kind: String,
    val localPath: String? = null,
    val remoteUrl: String? = null,
    val thumbUrl: String? = null,
    val status: String = PhotoSyncStatus.PENDING_UPLOAD,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "pending_suggestions", primaryKeys = ["id"])
data class PendingSuggestionRow(
    val id: String,
    val owner: String,
    val text: String,
    val createdAt: Long = System.currentTimeMillis(),
    val error: String? = null,
)

@Entity(tableName = "public_cache", primaryKeys = ["sessionId"])
data class PublicTastingRow(
    val sessionId: String,
    val slug: String? = null,
    val title: String,
    val teaType: String? = null,
    val author: String? = null,
    val averageRating: Double? = null,
    val createdAt: Long? = null,
    val thumbUrl: String? = null,
    val payload: String,
    val detailPayload: String? = null,
    val fetchedAt: Long = System.currentTimeMillis(),
)

object VoiceNoteStatus {
    const val RECORDED = "RECORDED"
    const val TRANSCRIBED = "TRANSCRIBED"
    const val EXTRACTED = "EXTRACTED"
    const val PENDING_UPLOAD = "PENDING_UPLOAD"
    const val UPLOADED = "UPLOADED"
    const val ERROR = "ERROR"
}

@Entity(tableName = "voice_notes", primaryKeys = ["id"])
data class VoiceNoteRow(
    val id: String,
    val owner: String,
    val sessionId: String,
    val brewingNumber: Int,
    val whole: Boolean = false,
    val audioPath: String,
    val durationSec: Int = 0,
    val transcript: String? = null,
    val status: String = VoiceNoteStatus.RECORDED,
    val engine: String? = null,
    val remoteUrl: String? = null,
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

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
    val publicAccess: Boolean = false,
    val blocked: Boolean = false,
    val slug: String? = null,
    val photosJson: String = "[]",
) {
    val createdAt get() = serverCreatedAt ?: localCreatedAt

    fun content() = payload?.let { format.decodeFromString<SessionContent>(it) }
    fun siteVersion() = conflict?.let { format.decodeFromString<RemoteSession?>(it) }?.content()
    fun photos(): List<TeaPhoto> = runCatching { format.decodeFromString<List<TeaPhoto>>(photosJson) }.getOrDefault(emptyList())
}

@Dao
interface TeaDao {
    @Query("""
        SELECT s.id, s.payload, o.id IS NOT NULL AS queued, o.conflict, o.error,
            s.localCreatedAt, s.sequence, s.serverCreatedAt, s.publicAccess, s.blocked, s.slug, s.photosJson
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

    // Photos
    @Query("SELECT * FROM session_photos WHERE owner = :owner AND sessionId = :sessionId AND status != 'PENDING_DELETE'")
    fun observePhotos(owner: String, sessionId: String): Flow<List<SessionPhotoRow>>

    @Query("SELECT * FROM session_photos WHERE owner = :owner AND sessionId = :sessionId")
    suspend fun sessionPhotos(owner: String, sessionId: String): List<SessionPhotoRow>

    @Query("SELECT * FROM session_photos WHERE owner = :owner AND status != 'SYNCED' ORDER BY updatedAt ASC")
    suspend fun pendingPhotos(owner: String): List<SessionPhotoRow>

    @Upsert suspend fun putPhoto(row: SessionPhotoRow)

    @Query("DELETE FROM session_photos WHERE owner = :owner AND sessionId = :sessionId AND kind = :kind")
    suspend fun removePhoto(owner: String, sessionId: String, kind: String)

    @Query("DELETE FROM session_photos WHERE owner = :owner AND sessionId = :sessionId")
    suspend fun removeSessionPhotos(owner: String, sessionId: String)

    @Query("DELETE FROM session_photos WHERE owner = :owner")
    suspend fun erasePhotos(owner: String)

    // Suggestions
    @Query("SELECT * FROM pending_suggestions WHERE owner = :owner ORDER BY createdAt ASC")
    fun observeSuggestions(owner: String): Flow<List<PendingSuggestionRow>>

    @Query("SELECT * FROM pending_suggestions WHERE owner = :owner ORDER BY createdAt ASC")
    suspend fun pendingSuggestions(owner: String): List<PendingSuggestionRow>

    @Upsert suspend fun putSuggestion(row: PendingSuggestionRow)

    @Query("DELETE FROM pending_suggestions WHERE id = :id")
    suspend fun removeSuggestion(id: String)

    @Query("DELETE FROM pending_suggestions WHERE owner = :owner")
    suspend fun eraseSuggestions(owner: String)

    // Public feed cache
    @Query("SELECT * FROM public_cache ORDER BY createdAt DESC, fetchedAt DESC")
    fun observePublicFeed(): Flow<List<PublicTastingRow>>

    @Query("SELECT * FROM public_cache WHERE sessionId = :sessionId")
    suspend fun publicTasting(sessionId: String): PublicTastingRow?

    @Upsert suspend fun putPublicTastings(rows: List<PublicTastingRow>)

    @Upsert suspend fun putPublicTasting(row: PublicTastingRow)

    @Query("DELETE FROM public_cache WHERE fetchedAt < :before")
    suspend fun prunePublicCache(before: Long)

    // Voice notes
    @Query("SELECT * FROM voice_notes WHERE owner = :owner AND sessionId = :sessionId ORDER BY createdAt ASC")
    fun observeVoiceNotes(owner: String, sessionId: String): Flow<List<VoiceNoteRow>>

    @Query("SELECT * FROM voice_notes WHERE owner = :owner AND sessionId = :sessionId ORDER BY createdAt ASC")
    suspend fun voiceNotes(owner: String, sessionId: String): List<VoiceNoteRow>

    @Query("SELECT * FROM voice_notes WHERE owner = :owner AND status = 'PENDING_UPLOAD' ORDER BY createdAt ASC")
    suspend fun pendingVoiceUploads(owner: String): List<VoiceNoteRow>

    @Upsert suspend fun putVoiceNote(row: VoiceNoteRow)

    @Query("DELETE FROM voice_notes WHERE id = :id")
    suspend fun removeVoiceNote(id: String)

    @Query("DELETE FROM voice_notes WHERE owner = :owner")
    suspend fun eraseVoiceNotes(owner: String)
}

@Database(
    entities = [
        SessionRow::class,
        OutboxRow::class,
        SyncState::class,
        SessionPhotoRow::class,
        PendingSuggestionRow::class,
        PublicTastingRow::class,
        VoiceNoteRow::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class TeaDatabase : RoomDatabase() {
    abstract fun tea(): TeaDao

    companion object {
        private val migration1to2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN localCreatedAt INTEGER")
                db.execSQL("ALTER TABLE sessions ADD COLUMN serverCreatedAt INTEGER")
                db.execSQL("ALTER TABLE sessions ADD COLUMN serverUpdatedAt INTEGER")
                db.execSQL("UPDATE sessions SET localCreatedAt = updatedAt WHERE revision = 0 AND updatedAt > 0")
                db.execSQL("UPDATE sync_state SET cursor = NULL")
            }
        }

        private val migration2to3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN publicAccess INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sessions ADD COLUMN blocked INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sessions ADD COLUMN slug TEXT")
                db.execSQL("ALTER TABLE sessions ADD COLUMN photosJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS session_photos (
                        owner TEXT NOT NULL,
                        sessionId TEXT NOT NULL,
                        kind TEXT NOT NULL,
                        localPath TEXT,
                        remoteUrl TEXT,
                        thumbUrl TEXT,
                        status TEXT NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(owner, sessionId, kind)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS pending_suggestions (
                        id TEXT NOT NULL,
                        owner TEXT NOT NULL,
                        text TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        error TEXT,
                        PRIMARY KEY(id)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS public_cache (
                        sessionId TEXT NOT NULL,
                        slug TEXT,
                        title TEXT NOT NULL,
                        teaType TEXT,
                        author TEXT,
                        averageRating REAL,
                        createdAt INTEGER,
                        thumbUrl TEXT,
                        payload TEXT NOT NULL,
                        detailPayload TEXT,
                        fetchedAt INTEGER NOT NULL,
                        PRIMARY KEY(sessionId)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS voice_notes (
                        id TEXT NOT NULL,
                        owner TEXT NOT NULL,
                        sessionId TEXT NOT NULL,
                        brewingNumber INTEGER NOT NULL,
                        whole INTEGER NOT NULL,
                        audioPath TEXT NOT NULL,
                        durationSec INTEGER NOT NULL,
                        transcript TEXT,
                        status TEXT NOT NULL,
                        engine TEXT,
                        remoteUrl TEXT,
                        error TEXT,
                        createdAt INTEGER NOT NULL,
                        PRIMARY KEY(id)
                    )
                    """.trimIndent(),
                )
                db.execSQL("UPDATE sync_state SET cursor = NULL")
            }
        }

        fun open(context: Context, name: String = "teaform.db"): TeaDatabase =
            Room.databaseBuilder(context, TeaDatabase::class.java, name)
                .addMigrations(migration1to2, migration2to3)
                .build()
    }
}
