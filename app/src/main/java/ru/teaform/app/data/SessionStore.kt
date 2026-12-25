package ru.teaform.app.data

import androidx.room.withTransaction
import kotlinx.serialization.SerializationException
import java.io.File
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.UUID

class SessionStore(private val db: TeaDatabase) {
    private val dao = db.tea()
    fun sessions(owner: String) = dao.observeSessions(owner)
    fun status(owner: String) = dao.observeState(owner)
    fun photos(owner: String, sessionId: String) = dao.observePhotos(owner, sessionId)
    fun suggestions(owner: String) = dao.observeSuggestions(owner)
    fun publicFeed() = dao.observePublicFeed()
    fun voiceNotes(owner: String, sessionId: String) = dao.observeVoiceNotes(owner, sessionId)

    suspend fun row(owner: String, id: String) = dao.session(owner, id)
    suspend fun state(owner: String) = dao.state(owner) ?: SyncState(owner)
    suspend fun sessionPhotos(owner: String, sessionId: String) = dao.sessionPhotos(owner, sessionId)
    suspend fun pendingPhotos(owner: String) = dao.pendingPhotos(owner)
    suspend fun pendingSuggestions(owner: String) = dao.pendingSuggestions(owner)
    suspend fun pendingVoiceUploads(owner: String) = dao.pendingVoiceUploads(owner)
    suspend fun publicTasting(sessionId: String) = dao.publicTasting(sessionId)

    suspend fun save(owner: String, id: String, content: SessionContent?, editing: SessionRow? = null) = db.withTransaction {
        val saved = dao.session(owner, id)
        val prior = dao.operation(owner, id)
        val now = System.currentTimeMillis()
        val current = saved ?: SessionRow(owner, id, null, localCreatedAt = now)
        val next = (prior ?: OutboxRow(owner, id, generation = 0)).let {
            it.copy(generation = it.generation + 1, error = null)
        }
        val changedOnSite = prior == null && editing != null &&
            (saved?.revision != editing.revision || saved.payload != editing.payload)
        val payload = content?.let(::encodeContent)
        if (changedOnSite && content == null && saved?.payload == null) return@withTransaction
        val nextPublic = content?.publicAccess ?: current.publicAccess
        val nextPhotosJson = content?.photos?.let { format.encodeToString(it) } ?: current.photosJson
        dao.put(current.copy(
            payload = payload,
            updatedAt = now,
            publicAccess = nextPublic,
            photosJson = nextPhotosJson,
        ))
        if (changedOnSite) {
            val site = saved?.let {
                val siteContent = it.content()
                RemoteSession(id, it.sequence, it.revision, siteContent == null,
                    siteContent?.header ?: SessionContent().header, siteContent?.brewings.orEmpty(),
                    it.serverCreatedAt?.let { time -> Instant.ofEpochMilli(time).toString() },
                    it.serverUpdatedAt?.let { time -> Instant.ofEpochMilli(time).toString() },
                    publicAccess = it.publicAccess, blocked = it.blocked, slug = it.slug, photos = it.photos())
            }
            dao.put(next.copy(conflict = format.encodeToString(site), conflictRevision = site?.revision ?: 0))
        } else {
            dao.put(next)
        }
    }

    suspend fun stagePhoto(owner: String, sessionId: String, kind: String, localPath: String) = db.withTransaction {
        val existing = dao.sessionPhotos(owner, sessionId).firstOrNull { it.kind == kind }
        dao.putPhoto(SessionPhotoRow(
            owner = owner,
            sessionId = sessionId,
            kind = kind,
            localPath = localPath,
            remoteUrl = existing?.remoteUrl,
            thumbUrl = existing?.thumbUrl,
            status = PhotoSyncStatus.PENDING_UPLOAD,
            updatedAt = System.currentTimeMillis(),
        ))
    }

    suspend fun markPhotoRemoved(owner: String, sessionId: String, kind: String) = db.withTransaction {
        val existing = dao.sessionPhotos(owner, sessionId).firstOrNull { it.kind == kind }
        existing?.localPath?.let { File(it).delete() }
        if (existing?.remoteUrl != null) {
            dao.putPhoto(existing.copy(localPath = null, status = PhotoSyncStatus.PENDING_DELETE, updatedAt = System.currentTimeMillis()))
        } else {
            dao.removePhoto(owner, sessionId, kind)
        }
        val session = dao.session(owner, sessionId)
        val content = session?.content()
        if (session != null && content != null) {
            val remaining = (content.photos ?: session.photos()).filterNot { it.kind == kind }
            save(owner, sessionId, content.copy(photos = remaining))
        }
    }

    suspend fun markPhotoUploaded(owner: String, row: SessionPhotoRow, uploaded: UploadedPhoto) = db.withTransaction {
        dao.putPhoto(row.copy(
            remoteUrl = uploaded.url,
            thumbUrl = uploaded.thumb,
            status = PhotoSyncStatus.SYNCED,
            updatedAt = System.currentTimeMillis(),
        ))
        val session = dao.session(owner, row.sessionId)
        val content = session?.content() ?: return@withTransaction
        val updated = (content.photos ?: session.photos()).filterNot { it.kind == row.kind } +
            TeaPhoto(url = uploaded.url, kind = row.kind, thumb = uploaded.thumb)
        val prior = dao.operation(owner, row.sessionId)
        val next = (prior ?: OutboxRow(owner, row.sessionId, generation = 0)).let {
            it.copy(generation = it.generation + 1, body = null, frozenGeneration = null, error = null)
        }
        val nextContent = content.copy(photos = updated)
        dao.put(session.copy(
            payload = encodeContent(nextContent),
            photosJson = format.encodeToString(updated),
            updatedAt = System.currentTimeMillis(),
        ))
        dao.put(next)
    }

    suspend fun finalizePhotoRemoval(owner: String, sessionId: String, kind: String) {
        dao.removePhoto(owner, sessionId, kind)
    }

    suspend fun queueSuggestion(owner: String, text: String): PendingSuggestionRow {
        val row = PendingSuggestionRow(id = UUID.randomUUID().toString(), owner = owner, text = text.trim())
        dao.putSuggestion(row)
        return row
    }

    suspend fun removeSuggestion(id: String) = dao.removeSuggestion(id)

    suspend fun markSuggestionError(row: PendingSuggestionRow, error: String) =
        dao.putSuggestion(row.copy(error = error))

    suspend fun cachePublicFeed(rows: List<PublicTastingRow>) = db.withTransaction {
        rows.forEach { incoming ->
            val existing = dao.publicTasting(incoming.sessionId)
            dao.putPublicTasting(incoming.copy(detailPayload = existing?.detailPayload))
        }
    }

    suspend fun cachePublicDetail(sessionId: String, content: SessionContent) = db.withTransaction {
        val existing = dao.publicTasting(sessionId) ?: return@withTransaction
        dao.putPublicTasting(existing.copy(detailPayload = encodeContent(content), fetchedAt = System.currentTimeMillis()))
    }

    suspend fun saveVoiceNote(row: VoiceNoteRow) = dao.putVoiceNote(row)

    suspend fun deleteVoiceNote(row: VoiceNoteRow) {
        File(row.audioPath).delete()
        dao.removeVoiceNote(row.id)
    }

    data class Pending(val id: String, val body: String)

    suspend fun next(owner: String): Pending? = db.withTransaction {
        val edit = dao.nextOperation(owner) ?: return@withTransaction null
        val body = edit.body ?: run {
            val session = checkNotNull(dao.session(owner, edit.id))
            val encoded = encodePut(PutBody(session.revision, UUID.randomUUID().toString(), session.content()))
            dao.put(edit.copy(body = encoded, frozenGeneration = edit.generation))
            encoded
        }
        Pending(edit.id, body)
    }

    suspend fun finish(owner: String, pending: Pending, result: PushResult) = db.withTransaction {
        val edit = dao.operation(owner, pending.id) ?: return@withTransaction
        if (edit.body != pending.body) return@withTransaction
        val session = checkNotNull(dao.session(owner, pending.id))
        when (result) {
            is Acknowledgement -> {
                val erased = format.decodeFromString<PutBody>(pending.body).session == null
                val successor = edit.generation != edit.frozenGeneration && (!erased || session.payload != null)
                // An acknowledged deletion retains the revision as a local
                // tombstone, but a subsequent recreation must start at base 0.
                dao.put(session.copy(revision = if (erased && successor) 0 else result.revision))
                if (successor) dao.put(edit.copy(body = null, frozenGeneration = null))
                else dao.clearOperation(owner, pending.id)
            }
            is Rejected -> {
                if (session.payload == null && result.current?.deleted != false) {
                    retainSite(owner, pending.id, result.current)
                } else {
                    if (result.current?.deleted == false) dao.put(session.withServerMetadata(result.current))
                    dao.put(edit.copy(
                        body = null, frozenGeneration = null,
                        conflict = format.encodeToString(result.current), conflictRevision = result.revision,
                    ))
                }
            }
        }
    }

    suspend fun reject(owner: String, pending: Pending, reason: String) = db.withTransaction {
        val edit = dao.operation(owner, pending.id) ?: return@withTransaction
        if (edit.body == pending.body) {
            dao.put(edit.copy(
                body = null, frozenGeneration = null,
                error = reason.takeIf { edit.generation == edit.frozenGeneration },
            ))
        }
    }

    suspend fun resolve(owner: String, id: String, keepMine: Boolean) = db.withTransaction {
        val edit = dao.operation(owner, id) ?: return@withTransaction
        val conflict = edit.conflict ?: return@withTransaction
        val site = format.decodeFromString<RemoteSession?>(conflict)
        val session = checkNotNull(dao.session(owner, id))
        if (!keepMine || (session.payload == null && site?.deleted != false)) {
            retainSite(owner, id, site)
        } else {
            dao.put(session.copy(revision = if (site?.deleted == false) edit.conflictRevision else 0))
            dao.put(OutboxRow(owner, id))
        }
    }

    suspend fun applyChanges(owner: String, page: Changes) = db.withTransaction {
        page.changes.forEach { applyRemote(owner, it) }
        dao.put(state(owner).copy(cursor = page.cursor))
    }

    suspend fun applyBootstrap(owner: String, cursor: String, sessions: Collection<RemoteSession>) = db.withTransaction {
        val present = sessions.mapTo(HashSet()) { it.sessionId }
        dao.all(owner).filter { it.id !in present }.forEach { old ->
            val pending = dao.operation(owner, old.id)
            when {
                pending == null -> {
                    dao.remove(owner, old.id)
                    dao.removeSessionPhotos(owner, old.id)
                }
                pending.conflict != null && old.payload == null -> {
                    dao.remove(owner, old.id)
                    dao.removeSessionPhotos(owner, old.id)
                }
                pending.conflict != null -> dao.put(pending.copy(conflict = "null", conflictRevision = 0))
            }
        }
        sessions.forEach { applyRemote(owner, it, bootstrap = true) }
        dao.put(state(owner).copy(cursor = cursor))
    }

    private suspend fun applyRemote(owner: String, remote: RemoteSession, bootstrap: Boolean = false) {
        val id = remote.sessionId
        val old = dao.session(owner, id)
        val pending = dao.operation(owner, id)
        if (pending == null) {
            if (bootstrap || old == null || remote.revision >= old.revision) retainSite(owner, id, remote)
        } else {
            if (old != null && !remote.deleted && (bootstrap || remote.revision >= maxOf(old.revision, pending.conflictRevision))) {
                dao.put(old.withServerMetadata(remote))
            }
            if (pending.conflict != null && (bootstrap || remote.revision >= pending.conflictRevision)) {
                if (remote.deleted && old?.payload == null) retainSite(owner, id, remote)
                else dao.put(pending.copy(conflict = format.encodeToString(remote), conflictRevision = remote.revision))
            }
        }
    }

    private suspend fun retainSite(owner: String, id: String, site: RemoteSession?) {
        dao.clearOperation(owner, id)
        if (site == null) {
            dao.remove(owner, id)
            dao.removeSessionPhotos(owner, id)
        } else {
            val old = dao.session(owner, id)
            val row = old ?: SessionRow(owner, id, null, updatedAt = 0)
            dao.put(row.copy(payload = site.content()?.let(::encodeContent), revision = site.revision, sequence = site.seq)
                .withServerMetadata(site))
            syncPhotoRows(owner, id, site.photos)
        }
    }

    private suspend fun syncPhotoRows(owner: String, sessionId: String, remote: List<TeaPhoto>) {
        val local = dao.sessionPhotos(owner, sessionId).associateBy { it.kind }
        val remoteByKind = remote.associateBy { it.kind }
        remote.forEach { photo ->
            val current = local[photo.kind]
            if (current == null || current.status == PhotoSyncStatus.SYNCED) {
                dao.putPhoto(SessionPhotoRow(
                    owner = owner,
                    sessionId = sessionId,
                    kind = photo.kind,
                    localPath = current?.localPath,
                    remoteUrl = photo.url,
                    thumbUrl = photo.thumb,
                    status = PhotoSyncStatus.SYNCED,
                ))
            }
        }
        local.values.filter { it.status == PhotoSyncStatus.SYNCED && it.kind !in remoteByKind }.forEach { stale ->
            dao.removePhoto(owner, sessionId, stale.kind)
        }
    }

    private fun SessionRow.withServerMetadata(site: RemoteSession) = copy(
        serverCreatedAt = site.createdAt?.let(::parseTimestamp),
        serverUpdatedAt = site.updatedAt?.let(::parseTimestamp),
        publicAccess = site.publicAccess,
        blocked = site.blocked,
        slug = site.slug ?: slug,
        photosJson = format.encodeToString(site.photos),
    )

    private fun parseTimestamp(value: String): Long = try {
        Instant.parse(value).toEpochMilli()
    } catch (error: DateTimeParseException) {
        throw SerializationException("Invalid sync timestamp", error)
    }

    suspend fun report(owner: String, error: String?) = db.withTransaction {
        val state = state(owner)
        dao.put(state.copy(
            error = error ?: dao.firstError(owner),
            lastSync = if (error == null) System.currentTimeMillis() else state.lastSync,
        ))
    }

    suspend fun erase(owner: String) = db.withTransaction {
        dao.eraseSessions(owner)
        dao.eraseState(owner)
        dao.erasePhotos(owner)
        dao.eraseSuggestions(owner)
        dao.eraseVoiceNotes(owner)
    }
}
