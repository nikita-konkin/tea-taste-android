package ru.teaform.app.data

import androidx.room.withTransaction
import kotlinx.serialization.SerializationException
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.UUID

class SessionStore(private val db: TeaDatabase) {
    private val dao = db.tea()
    fun sessions(owner: String) = dao.observeSessions(owner)
    fun status(owner: String) = dao.observeState(owner)
    suspend fun row(owner: String, id: String) = dao.session(owner, id)
    suspend fun state(owner: String) = dao.state(owner) ?: SyncState(owner)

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
        dao.put(current.copy(payload = payload, updatedAt = now))
        if (changedOnSite) {
            val site = saved?.let {
                val siteContent = it.content()
                RemoteSession(id, it.sequence, it.revision, siteContent == null,
                    siteContent?.header ?: SessionContent().header, siteContent?.brewings.orEmpty(),
                    it.serverCreatedAt?.let { time -> Instant.ofEpochMilli(time).toString() },
                    it.serverUpdatedAt?.let { time -> Instant.ofEpochMilli(time).toString() })
            }
            dao.put(next.copy(conflict = format.encodeToString(site), conflictRevision = site?.revision ?: 0))
        } else {
            dao.put(next)
        }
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
                    if (result.current?.deleted == false) dao.put(session.withServerDates(result.current))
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
                pending == null -> dao.remove(owner, old.id)
                pending.conflict != null && old.payload == null -> dao.remove(owner, old.id)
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
                dao.put(old.withServerDates(remote))
            }
            if (pending.conflict != null && (bootstrap || remote.revision >= pending.conflictRevision)) {
                if (remote.deleted && old?.payload == null) retainSite(owner, id, remote)
                else dao.put(pending.copy(conflict = format.encodeToString(remote), conflictRevision = remote.revision))
            }
        }
    }

    private suspend fun retainSite(owner: String, id: String, site: RemoteSession?) {
        dao.clearOperation(owner, id)
        if (site == null) dao.remove(owner, id)
        else {
            val old = dao.session(owner, id)
            val row = old ?: SessionRow(owner, id, null, updatedAt = 0)
            dao.put(row.copy(payload = site.content()?.let(::encodeContent), revision = site.revision, sequence = site.seq)
                .withServerDates(site))
        }
    }

    private fun SessionRow.withServerDates(site: RemoteSession) = copy(
        serverCreatedAt = site.createdAt?.let(::parseTimestamp),
        serverUpdatedAt = site.updatedAt?.let(::parseTimestamp),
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
    }
}

