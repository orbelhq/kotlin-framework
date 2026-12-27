package com.orbelhq.orbel.session

import com.orbelhq.orbel.cache.Cache
import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.SessionConfig
import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.foundation.WrongApp
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.testing.Hand
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.assertProblem
import com.orbelhq.orbel.testing.data
import com.orbelhq.orbel.testing.onEach
import com.orbelhq.orbel.testing.waiting
import kotlinx.serialization.Serializable
import org.junit.jupiter.api.TestFactory
import java.nio.file.Files
import kotlin.io.path.listDirectoryEntries
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

@Serializable
data class Account(
    val name: String,
)

class SessionsTest {
    private val folder = Files.createTempDirectory("orbel")
    private val config = Config(cachePath = "$folder", logger = Journal(), session = SessionConfig(cookie = true))
    private val app = OrbelApp(config)
    private val sessions = app.sessions<Account>()
    private val ada = Account("Ada")
    private val client =
        TestClient(
            app
                .apply {
                    routes(
                        routes {
                            requireSession(sessions)
                            get("/me") { handle { session: Session<Account> -> session.values.name } }
                            post("/me") { handle { session: Session<Account> -> session.account } }
                        },
                    )
                }.build(),
        )

    @Test
    fun `opens the routes to the token of a session alone`() =
        waiting {
            val session = sessions.start("7", ada)
            assertEquals("Ada", client.get("/me", "Authorization" to "Bearer ${session.token}").data())
            val absent = client.get("/me")
            assertProblem(401, "A bearer token is required.", absent)
            assertEquals("Bearer", absent.headers["WWW-Authenticate"])
            val wrong = client.get("/me", "Authorization" to "Bearer nope")
            assertProblem(401, "The token is invalid or expired.", wrong)
            val challenge = "Bearer error=\"invalid_token\", error_description=\"The token is invalid or expired.\""
            assertEquals(challenge, wrong.headers["WWW-Authenticate"])
            assertEquals("Session(7)", "$session")
        }

    @Test
    fun `asks a browser for the token of the page on what changes something`() =
        waiting {
            val session = sessions.start("7", ada)
            val cookie = "Cookie" to sessions.cookie(session).substringBefore(';')
            assertEquals("Ada", client.get("/me", cookie).data())
            val detail = "The X-CSRF-Token header is missing or does not match the session."
            assertProblem(403, detail, client.post("/me", "{}", cookie))
            assertProblem(403, detail, client.post("/me", "{}", cookie, "X-CSRF-Token" to "x"))
            assertEquals("7", client.post("/me", "{}", cookie, "X-CSRF-Token" to session.csrfToken).data())
            assertEquals("__Host-orbel_session=; Path=/; Max-Age=0; HttpOnly; Secure; SameSite=Lax", sessions.expiredCookie())
        }

    @Test
    fun `ends one session, or all those of an account`() =
        waiting {
            val (first, second) = List(2) { sessions.start("7", ada) }
            val other = sessions.start("8", ada)
            sessions.end(first)
            assertNull(sessions.find(first.token))
            assertNotNull(sessions.find(second.token))
            sessions.endAll("7")
            assertNull(sessions.find(second.token))
            assertNotNull(sessions.find(other.token))
            assertNotNull(sessions.find(sessions.start("7", ada).token))
        }

    @Test
    fun `gives a session one other token at most`() =
        waiting {
            val session = sessions.start("7", ada)
            val rotated = sessions.rotate(session)
            assertNotEquals(session.token, rotated.token)
            assertEquals(ada, sessions.find(rotated.token)?.values)
            assertNull(sessions.find(session.token))
            assertFailsWith<HttpProblem> { sessions.rotate(session) }
        }

    private fun sessionsIn(store: SessionStore) = OrbelApp(config).apply { sessionStore(store) }.sessions<Account>()

    @Test
    fun `refuses a second store, and one that comes after the sessions`() {
        val twice = OrbelApp(config)
        repeat(2) { twice.sessionStore(CachedSessions(Cache(folder))) }
        assertEquals("app.sessionStore: the store is named twice.", assertFailsWith<WrongApp> { twice.build() }.message)
        app.sessionStore(CachedSessions(Cache(folder)))
        val message = "app.sessionStore: name the store before app.sessions, which reads it."
        assertEquals(message, assertFailsWith<WrongApp> { app.build() }.message)
    }

    @Test
    fun `removes the expired sessions of a store of its own`() =
        waiting {
            val clock = Hand()
            val kept = Files.createTempDirectory("sessions")
            val app = OrbelApp(config).apply { sessionStore(CachedSessions(Cache(kept, clock))) }
            app.sessions<Account>().start("7", ada)
            clock.ahead = 9_000.hours
            app.build().prune()
            assertEquals(emptyList(), kept.listDirectoryEntries())
        }

    @Test
    fun `gives a 401 when another request takes the token during a rotation`() =
        waiting {
            val kept = CachedSessions(Cache(folder))
            val raced =
                object : SessionStore by kept {
                    override suspend fun delete(key: String) = kept.delete(key).let { false }
                }
            val slow = sessionsIn(raced)
            val session = slow.start("7", ada)
            assertEquals(401, assertFailsWith<HttpProblem> { slow.rotate(session) }.kind.status)
        }

    @Test
    fun `leaves the client its token when the store fails during a rotation`() =
        waiting {
            val kept = CachedSessions(Cache(folder))
            val failing =
                object : SessionStore by kept {
                    override suspend fun delete(key: String): Boolean = error("down")
                }
            val session = sessions.start("7", ada)
            assertFailsWith<IllegalStateException> { sessionsIn(failing).rotate(session) }
            assertEquals(ada, sessions.find(session.token)?.values)
        }

    @Test
    fun `forgets a session whose class has changed`() =
        waiting {
            val session = app.sessions<Int>().start("7", 1)
            assertNull(sessions.find(session.token))
            app.build().prune()
        }

    @TestFactory
    fun `keeps the sessions in a table that machines share`() =
        onEach { database ->
            val clock = Hand()
            database.execute("CREATE TABLE sessions (id VARCHAR(64) PRIMARY KEY, content TEXT NOT NULL, expires_at BIGINT NOT NULL)")
            val store = DatabaseSessions(database, clock)
            store.write("a", "1", 1.minutes)
            store.write("a", "2", 1.minutes)
            store.write("b", "3", 2.hours)
            assertEquals("2", store.read("a"))
            clock.ahead = 1.hours
            assertNull(store.read("a"))
            assertFalse(store.delete("a"))
            store.prune()
            assertEquals(1L, database.query("SELECT COUNT(*) AS n FROM sessions") { it.long("n") }.single())
            assertEquals(true, store.delete("b"))
        }

    @TestFactory
    fun `removes more expired sessions than one statement takes, and none of the others`() =
        onEach { database ->
            val clock = Hand()
            database.execute("CREATE TABLE sessions (id VARCHAR(64) PRIMARY KEY, content TEXT NOT NULL, expires_at BIGINT NOT NULL)")
            val store = DatabaseSessions(database, clock)
            database.transaction { repeat(2_500) { store.write("old $it", "1", 1.minutes) } }
            store.write("new", "1", 2.hours)
            clock.ahead = 1.hours
            store.prune()
            assertEquals("1", store.read("new"))
            assertEquals(1L, database.query("SELECT COUNT(*) AS n FROM sessions") { it.long("n") }.single())
        }
}
