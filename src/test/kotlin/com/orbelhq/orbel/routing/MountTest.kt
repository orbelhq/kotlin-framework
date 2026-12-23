package com.orbelhq.orbel.routing

import com.orbelhq.orbel.data.PageRequest
import com.orbelhq.orbel.foundation.WrongApp
import com.orbelhq.orbel.http.Authenticator
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Identity
import com.orbelhq.orbel.http.Middleware
import com.orbelhq.orbel.http.Precondition
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.apiOf
import com.orbelhq.orbel.testing.data
import com.orbelhq.orbel.testing.refusal
import com.orbelhq.orbel.testing.waiting
import com.orbelhq.orbel.validation.Email
import com.orbelhq.orbel.validation.Shape2
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlin.reflect.typeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

class User(
    override val account: String,
) : Identity

class Admin(
    override val account: String,
) : Identity

object Users : Authenticator<User> {
    override val type = typeOf<User>()

    override suspend fun authenticate(request: Request): User =
        User(request.headers["X-User"] ?: throw HttpProblem(401, "Who are you?", "WWW-Authenticate" to "Bearer"))
}

class Plain

@Serializable
data class Misused(
    @Email val age: Int,
)

@Serializable
data class Period(
    val start: Int,
    val end: Int,
) {
    init {
        require(start < end) { "The end comes after the start." }
    }
}

@JvmInline
@Serializable
value class Even(
    val value: Long,
) {
    init {
        require(value % 2 == 0L)
    }
}

@OptIn(ExperimentalUuidApi::class)
private suspend fun motto(): String {
    delay(1.milliseconds)
    return "simple"
}

@Serializable
data class Drawing(
    val shape: Shape2,
)

class MountTest {
    private fun tag(name: String) = Middleware { _, next -> next().let { it.with(it.headers.adding("X-Order", name)) } }

    private fun mistakes(declare: RouteList.() -> Unit) = assertFailsWith<WrongApp> { apiOf(declare = declare) }.mistakes

    private fun assertRefused(
        reason: String,
        declare: RouteList.() -> Unit,
    ) = assertEquals(listOf(reason), mistakes(declare))

    @Test
    fun `names every mistake at once`() {
        val found =
            mistakes {
                get("/a") {}
                get("users/") { handle { _: Call -> post } }
                get("/b/{id:int}/{id}") { handle { _: Call -> post } }
            }
        assertEquals(
            listOf(
                "GET /v1/a: no handle(...) answers it.",
                "GET /v1users/: the path is not written as /users/{id:int}, with int, uuid or no type.",
                "GET /v1/b/{id:int}/{id}: the path names a parameter twice.",
            ),
            found,
        )
    }

    @Test
    fun `refuses a route that is there twice, or that no request could tell from another`() {
        assertRefused("GET /v1/a: the route is declared twice.") {
            repeat(2) { get("/a") { handle { _: Call -> post } } }
        }
        assertRefused("GET /v1/a/{name}: a parameter has another name or another type at the same place of another path.") {
            get("/a/{id:int}") { handle { _: Call -> post } }
            get("/a/{name}") { handle { _: Call -> post } }
        }
        assertRefused("GET /v1/a: handle(...) is there twice.") {
            get("/a") { repeat(2) { handle { _: Call -> post } } }
        }
    }

    @Test
    fun `refuses a parameter that the handler does not read as it is`() {
        assertRefused("GET /v1/a/{id:int}: its path and its handler do not have as many parameters: 1 and 0.") {
            get("/a/{id:int}") { handle { _: PageRequest -> post } }
        }
        assertRefused("GET /v1/a/{id:int}: String does not read {id:int}.") {
            get("/a/{id:int}") { handle { _: String -> post } }
        }
        assertRefused("GET /v1/a/{id}: Long does not read {id}.") {
            get("/a/{id}") { handle { _: Long -> post } }
        }
        assertRefused("GET /v1/a/{id:int}/b/{b:int}: two parameters are Long: give each one a value class.") {
            get("/a/{id:int}/b/{b:int}") { handle { _: Long, _: Long -> post } }
        }
    }

    @Test
    fun `refuses an input that nothing reads`() {
        assertRefused("POST /v1/a: its handler takes Plain, that nothing reads: give the class @Serializable.") {
            post("/a") { handle { _: Plain -> post } }
        }
        assertRefused("GET /v1/a: its handler returns Plain, that nothing writes: give the class @Serializable.") {
            get("/a") { handle { _: Call -> Plain() } }
        }
        assertRefused("POST /v1/a: its handler takes two inputs, CreatePost and UpdatePost.") {
            post("/a") { handle { _: CreatePost, _: UpdatePost -> post } }
        }
        assertRefused("POST /v1/a: Misused.age: @Email does not check a field of this type.") {
            post("/a") { handle { _: Misused -> post } }
        }
    }

    @Test
    fun `refuses a session that the route does not ask for, or another one`() {
        assertRefused("GET /v1/a: its handler takes User: add requireSession(...).") {
            get("/a") { handle { _: User -> post } }
        }
        assertRefused("GET /v1/a: its handler takes Admin, and its session is another one.") {
            requireSession(Users)
            get("/a") { handle { _: Admin -> post } }
        }
    }

    @Test
    fun `refuses what contradicts HTTP`() {
        assertRefused("GET /v1/a: only a write checks If-Match.") { get("/a") { handle { _: Precondition -> post } } }
        assertRefused("PUT /v1/a: only a POST or a PATCH is idempotent by a key: HTTP says so of the others.") {
            put("/a") {
                idempotent()
                handle { _: Call -> post }
            }
        }
        assertRefused("PATCH /v1/a: only the answer of a GET is kept by its client.") {
            patch("/a") {
                cache(1.seconds)
                handle { _: Call -> post }
            }
        }
    }

    @Test
    fun `refuses a size and a time that are too small`() {
        assertRefused("GET /v1/a: an answer is kept for one second or more.") {
            get("/a") {
                cache(0.seconds)
                handle { _: Call -> post }
            }
        }
        val found =
            mistakes {
                post("/a") {
                    idempotent(5.milliseconds)
                    maxBody = 0
                    handle { _: Call -> post }
                }
            }
        val reasons = listOf("maxBody is a number of bytes from 1.", "the lease of an idempotent route is one second or more.")
        assertEquals(reasons.map { "POST /v1/a: $it" }, found)
    }

    private val grouped =
        routes {
            use(tag("list"))
            group("/admin") {
                use(tag("group"))
                requireSession(Users)
                get("/me") {
                    summary = "Shows who asks"
                    use(tag("route"))
                    handle { user: User, call: Call -> "${user.account} ${call.identity?.account} ${call.params}" }
                }
            }
            get("/open") { handle { _: Call -> post } }
            delete("/mine") {
                requireSession(Users)
                precondition()
                handle { call: Call -> call.precondition.version(1) }
            }
        }

    @Test
    fun `gives a group its prefix, its session and its middlewares, the first one outermost`() =
        waiting {
            val client = TestClient(apiOf(grouped))
            val mine = client.get("/v1/admin/me", "X-User" to "7")
            assertEquals("7 7 {}" to "route, group, list", mine.data<String>() to mine.headers["X-Order"])
            assertEquals("no-store" to 401, client.get("/v1/admin/me").let { it.headers["Cache-Control"] to it.status })
            assertEquals(200, client.get("/v1/open").status)
            assertEquals(204, client.delete("/v1/mine", "X-User" to "7", "If-Match" to "\"1\"").status)
        }

    private val typed =
        routes {
            get("/even/{id:int}") { handle { id: Even -> "${id.value}" } }
            get("/key/{key:uuid}/{name}") { handle { key: Uuid, name: String -> "$key $name" } }
            get("/small/{id:int}") { handle { id: Int -> "$id" } }
            get("/period") { handle { period: Period -> "${period.end - period.start}" } }
            get("/motto") { handle(::motto) }
            post("/shapes") { handle { shape: Drawing -> "${shape.shape}" } }
            post("/bytes") {
                maxBody = minOf(maxBody, 9)
                handle { period: Period -> "$period" }
            }
        }

    @Test
    fun `reads the types of a path and of an input that refuse their own values`() =
        waiting {
            val key = "8e03978e-40d5-43e8-bc93-6894a57f9324"
            val client = TestClient(apiOf(typed))
            assertEquals(200 to 404, client.get("/v1/even/2").status to client.get("/v1/even/3").status)
            assertEquals("$key a+b é", client.get("/v1/key/$key/a+b%20%C3%A9").data())
            assertEquals(404, client.get("/v1/key/$key/a%2Fb").status)
            assertEquals(404, client.get("/v1/small/99999999999").status)
            assertEquals("simple", client.get("/v1/motto").data())
            assertEquals(422, client.post("/v1/shapes", """{"shape": {"type": "Star"}}""").status)
            assertEquals("The end comes after the start.", refusal(client.get("/v1/period?start=2&end=1")))
            assertEquals(413, client.post("/v1/bytes", """{"start": 1, "end": 2}""").status)
            assertEquals("The request body must be an object.", refusal(client.post("/v1/bytes", "[]")))
        }
}
