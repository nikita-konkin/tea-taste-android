package ru.teaform.app.data

import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException

interface SyncApi {
    suspend fun put(id: String, body: String): PushResult
    suspend fun bootstrap(page: String?): Bootstrap
    suspend fun changes(cursor: String): Changes
    suspend fun uploadPhoto(file: File): UploadedPhoto = throw UnsupportedOperationException()
    suspend fun deletePhoto(filename: String) {}
    suspend fun uploadVoice(file: File): UploadedVoice = throw UnsupportedOperationException()
    suspend fun submitSuggestion(text: String) {}
}

class HttpFailure(val status: Int, message: String, val code: String? = null) : IOException(message)
enum class SyncResult { DONE, RETRY, AUTH_REQUIRED, ERROR }

class SyncEngine(private val store: SessionStore, private val api: SyncApi) {
    suspend fun run(owner: String): SyncResult {
        return try {
            syncPhotos(owner)
            syncSuggestions(owner)
            syncVoiceUploads(owner)
            while (true) {
                val next = store.next(owner) ?: break
                try {
                    store.finish(owner, next, api.put(next.id, next.body))
                } catch (failure: HttpFailure) {
                    if (failure.status !in setOf(400, 403, 413, 422)) throw failure
                    store.reject(owner, next, failure.message.orEmpty())
                }
            }
            pull(owner)
            store.report(owner, null)
            SyncResult.DONE
        } catch (failure: HttpFailure) {
            store.report(owner, failure.message)
            when {
                failure.status == 401 -> SyncResult.AUTH_REQUIRED
                failure.status == 429 || failure.status >= 500 -> SyncResult.RETRY
                else -> SyncResult.ERROR
            }
        } catch (_: SerializationException) {
            store.report(owner, "invalid_response")
            SyncResult.RETRY
        } catch (_: IOException) {
            store.report(owner, "network_error")
            SyncResult.RETRY
        }
    }

    private suspend fun syncPhotos(owner: String) {
        for (row in store.pendingPhotos(owner)) {
            when (row.status) {
                PhotoSyncStatus.PENDING_UPLOAD -> {
                    val file = row.localPath?.let(::File)?.takeIf(File::isFile) ?: continue
                    val uploaded = api.uploadPhoto(file)
                    store.markPhotoUploaded(owner, row, uploaded)
                }
                PhotoSyncStatus.PENDING_DELETE -> {
                    val filename = row.remoteUrl?.substringAfterLast('/')
                    if (!filename.isNullOrBlank()) {
                        try {
                            api.deletePhoto(filename)
                        } catch (failure: HttpFailure) {
                            if (failure.status !in setOf(403, 404)) throw failure
                        }
                    }
                    store.finalizePhotoRemoval(owner, row.sessionId, row.kind)
                }
            }
        }
    }

    private suspend fun syncSuggestions(owner: String) {
        for (suggestion in store.pendingSuggestions(owner)) {
            try {
                api.submitSuggestion(suggestion.text)
                store.removeSuggestion(suggestion.id)
            } catch (failure: HttpFailure) {
                if (failure.status in setOf(400, 422)) {
                    store.markSuggestionError(suggestion, failure.message.orEmpty())
                } else {
                    throw failure
                }
            }
        }
    }

    private suspend fun syncVoiceUploads(owner: String) {
        for (note in store.pendingVoiceUploads(owner)) {
            val file = File(note.audioPath)
            if (!file.isFile) {
                store.saveVoiceNote(note.copy(status = VoiceNoteStatus.ERROR, error = "Audio file missing"))
                continue
            }
            try {
                val uploaded = api.uploadVoice(file)
                store.saveVoiceNote(note.copy(
                    status = VoiceNoteStatus.UPLOADED,
                    remoteUrl = uploaded.url,
                    engine = "server",
                    error = null,
                ))
            } catch (failure: HttpFailure) {
                if (failure.status in setOf(400, 413, 422)) {
                    store.saveVoiceNote(note.copy(status = VoiceNoteStatus.ERROR, error = failure.message))
                } else {
                    throw failure
                }
            }
        }
    }

    private suspend fun pull(owner: String) {
        // A page token can itself expire during a bootstrap. One fresh attempt
        // here handles a stale cursor without spinning if the server keeps returning 410.
        repeat(2) { attempt ->
            try {
                var cursor = (if (attempt == 0) store.state(owner).cursor else null) ?: bootstrap(owner)
                do {
                    val page = api.changes(cursor)
                    store.applyChanges(owner, page)
                    cursor = page.cursor
                } while (page.hasMore)
                return
            } catch (failure: HttpFailure) {
                if (attempt != 0 || failure.status != 410 || failure.code != "bootstrap_required") throw failure
            }
        }
    }

    private suspend fun bootstrap(owner: String): String {
        val sessions = linkedMapOf<String, RemoteSession>()
        val first = api.bootstrap(null)
        var page = first
        while (true) {
            page.sessions.forEach { session ->
                if (session.revision >= (sessions[session.sessionId]?.revision ?: 0)) sessions[session.sessionId] = session
            }
            page = api.bootstrap(page.nextPage ?: break)
        }
        store.applyBootstrap(owner, first.cursor, sessions.values)
        return first.cursor
    }
}
