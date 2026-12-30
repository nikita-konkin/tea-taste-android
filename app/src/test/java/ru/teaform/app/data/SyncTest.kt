package ru.teaform.app.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ru.teaform.app.ui.visibleSessions
import java.io.IOException
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SyncTest {
    private lateinit var db: TeaDatabase
    private lateinit var store: SessionStore
    private lateinit var api: TestSyncApi
    private val owner = "alice"
    private val id = "session"

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), TeaDatabase::class.java).build()
        store = SessionStore(db)
        api = TestSyncApi()
    }

    @After fun close() = db.close()

    @Test fun `An offline edit is saved with its pending operation`() = runBlocking {
        withTimeout(30_000) {
            store.save(owner, id, tea("Jasmine"))
            assertEquals(tea("Jasmine"), store.next(owner)?.let { format.decodeFromString<PutBody>(it.body).session })
        }
    }

    @Test fun `The tasting list follows creation dates across bootstrap and changes`() = runBlocking {
        withTimeout(30_000) {
            val bootstrap = format.decodeFromString<Bootstrap>("""
                {"cursor":"first","sessions":[{"sessionId":"newer","seq":1,"revision":1,
                  "createdAt":"2020-06-02T00:00:00.000Z","updatedAt":"2020-06-02T00:00:00.000Z"}]}
            """.trimIndent())
            val changes = format.decodeFromString<Changes>("""
                {"cursor":"next","changes":[{"sessionId":"older","seq":2,"revision":1,
                  "createdAt":"2020-06-01T00:00:00.000Z","updatedAt":"2020-06-03T00:00:00.000Z"}]}
            """.trimIndent())
            store.applyBootstrap(owner, bootstrap.cursor, bootstrap.sessions)
            store.applyChanges(owner, changes)
            store.save(owner, id, tea("Offline"))
            val items = visibleSessions(store.sessions(owner).first(), "", newestFirst = true)
            assertEquals(
                listOf(listOf(id, "newer", "older"), Instant.parse("2020-06-03T00:00:00.000Z").toEpochMilli()),
                listOf(items.map { it.id }, store.row(owner, "older")?.serverUpdatedAt),
            )
        }
    }

    @Test fun `A retry sends the same body before uploading a newer edit`() = runBlocking {
        withTimeout(30_000) {
            store.save(owner, id, tea("Pear"))
            api.push = { throw IOException("offline") }
            SyncEngine(store, api).run(owner)
            store.save(owner, id, tea("Plum"))
            api.push = { Acknowledgement(api.bodies.size.toLong()) }
            SyncEngine(store, api).run(owner)
            val bodies = api.bodies
            assertEquals(listOf(true, 2L, tea("Plum")), listOf(
                bodies[0] == bodies[1], format.decodeFromString<PutBody>(bodies[2]).baseRevision,
                format.decodeFromString<PutBody>(bodies[2]).session,
            ))
        }
    }

    @Test fun `A pull cannot replace a local edit`() = runBlocking {
        withTimeout(30_000) {
            store.save(owner, id, tea("Plum"))
            store.applyChanges(owner, Changes(listOf(remote(2)), "cursor"))
            assertEquals(tea("Plum"), store.row(owner, id)?.content())
        }
    }

    @Test fun `An expired cursor bootstraps again and prunes missing clean sessions`() = runBlocking {
        withTimeout(30_000) {
            store.applyChanges(owner, Changes(listOf(remote(2)), "old"))
            api.pull = { cursor -> if (cursor == "old") throw HttpFailure(410, "reset", "bootstrap_required") else Changes(emptyList(), cursor) }
            SyncEngine(store, api).run(owner)
            assertEquals(null, store.row(owner, id))
        }
    }

    @Test fun `Keeping my edit against a live session uses its revision`() = conflictCase(
        local = tea("Mine"), current = remote(3), keepMine = true,
        expected = 3L to tea("Mine"),
    )

    @Test fun `Keeping the site edit sends nothing`() = conflictCase(
        local = tea("Mine"), current = remote(3), keepMine = false,
        expected = null,
    )

    @Test fun `Keeping my edit against a tombstone starts at base zero`() = conflictCase(
        local = tea("Mine"), current = remote(8, deleted = true), keepMine = true,
        expected = 0L to tea("Mine"),
    )

    @Test fun `Keeping a site tombstone drops my copy`() = conflictCase(
        local = tea("Mine"), current = remote(8, deleted = true), keepMine = false,
        expected = null,
    )

    @Test fun `Keeping my edit against an unknown session starts at base zero`() = conflictCase(
        local = tea("Mine"), current = null, keepMine = true,
        expected = 0L to tea("Mine"),
    )

    @Test fun `Keeping an unknown site version drops my copy`() = conflictCase(
        local = tea("Mine"), current = null, keepMine = false,
        expected = null,
    )

    @Test fun `A local deletion against a tombstone needs no choice`() = conflictCase(
        local = null, current = remote(8, deleted = true), keepMine = true,
        expected = null,
    )

    @Test fun `A local deletion against an unknown session needs no choice`() = conflictCase(
        local = null, current = null, keepMine = true,
        expected = null,
    )

    @Test fun `Keeping my deletion against a live session sends null at its revision`() = conflictCase(
        local = null, current = remote(3), keepMine = true,
        expected = 3L to null,
    )

    @Test fun `Keeping the site edit undoes my local deletion`() = conflictCase(
        local = null, current = remote(3), keepMine = false,
        expected = null,
    )

    @Test fun `A site tombstone deletes a clean local session`() = runBlocking {
        withTimeout(30_000) {
            store.applyChanges(owner, Changes(listOf(remote(2), remote(3, deleted = true)), "next"))
            assertEquals(null, store.row(owner, id)?.content())
        }
    }

    @Test fun `A rejected cookie pauses sync and retains the draft`() = runBlocking {
        withTimeout(30_000) {
            store.save(owner, id, tea("Pear"))
            api.push = { throw HttpFailure(401, "Sign in") }
            val result = SyncEngine(store, api).run(owner)
            assertEquals(SyncResult.AUTH_REQUIRED to tea("Pear"), result to store.row(owner, id)?.content())
        }
    }

    @Test fun `A refused app version stops sync with the server message and retains the draft`() = runBlocking {
        withTimeout(30_000) {
            store.save(owner, id, tea("Pear"))
            api.push = { throw HttpFailure(426, "Update the app", "update_required") }
            val result = SyncEngine(store, api).run(owner)
            assertEquals(listOf(SyncResult.ERROR, "Update the app", tea("Pear")),
                listOf(result, store.state(owner).error, store.next(owner)?.let { format.decodeFromString<PutBody>(it.body).session }))
        }
    }

    @Test fun `Sync cannot send another account's edits`() = runBlocking {
        withTimeout(30_000) {
            store.save(owner, id, tea("Pear"))
            SyncEngine(store, api).run("bob")
            assertEquals(emptyList<String>(), api.bodies)
        }
    }

    @Test fun `An account cannot see a different account's tastings`() = runBlocking {
        withTimeout(30_000) {
            store.save(owner, id, tea("Pear"))
            store.save("bob", id, tea("Roasted rice"))
            assertEquals(listOf(tea("Roasted rice")), store.sessions("bob").first().map { it.content() })
        }
    }

    @Test fun `Recreating a session while a deletion is in flight uses base zero`() = runBlocking {
        withTimeout(30_000) {
            store.applyChanges(owner, Changes(listOf(remote(2)), "old"))
            store.save(owner, id, null)
            api.push = {
                if (api.bodies.size == 1) store.save(owner, id, tea("Sencha"))
                Acknowledgement(api.bodies.size + 2L)
            }
            SyncEngine(store, api).run(owner)
            assertEquals(0L to tea("Sencha"), format.decodeFromString<PutBody>(api.bodies.last()).let {
                it.baseRevision to it.session
            })
        }
    }

    @Test fun `An older feed entry cannot undo a newer tombstone`() = runBlocking {
        withTimeout(30_000) {
            store.applyChanges(owner, Changes(listOf(remote(3, deleted = true)), "later"))
            store.applyChanges(owner, Changes(listOf(remote(2)), "earlier"))
            assertEquals(null, store.row(owner, id)?.content())
        }
    }

    @Test fun `Erasing an account removes its pending operations`() = runBlocking {
        withTimeout(30_000) {
            store.save(owner, id, tea("Pear"))
            store.erase(owner)
            assertEquals(null, store.next(owner))
        }
    }

    private fun conflictCase(local: SessionContent?, current: RemoteSession?, keepMine: Boolean, expected: Pair<Long, SessionContent?>?) = runBlocking {
        withTimeout(30_000) {
            store.applyChanges(owner, Changes(listOf(remote(1)), "start"))
            store.save(owner, id, local)
            api.push = { Rejected(current?.revision ?: 0, current) }
            SyncEngine(store, api).run(owner)
            val pendingChoice = local != null || current?.deleted == false
            val marked = db.tea().operation(owner, id)?.conflict != null
            store.resolve(owner, id, keepMine)
            val next = store.next(owner)?.let { format.decodeFromString<PutBody>(it.body) }
            val content = if (expected != null) local else if (!keepMine && current?.deleted == false) tea("Site") else null
            assertEquals(Triple(expected, content, pendingChoice), Triple(
                next?.let { it.baseRevision to it.session }, store.row(owner, id)?.content(), marked,
            ))
        }
    }

    private fun remote(revision: Long, deleted: Boolean = false) =
        RemoteSession(id, revision, revision, deleted, tea("Site").header)
}

internal fun tea(name: String) = SessionContent(buildJsonObject { put("nameRU", name) })

private class TestSyncApi : SyncApi {
    val bodies = mutableListOf<String>()
    var push: suspend (String) -> PushResult = { Acknowledgement(1) }
    var pull: (String) -> Changes = { Changes(emptyList(), it) }
    override suspend fun put(id: String, body: String): PushResult {
        bodies += body
        return push(body)
    }
    override suspend fun bootstrap(page: String?) = Bootstrap(emptyList(), "fresh")
    override suspend fun changes(cursor: String) = pull(cursor)
}
