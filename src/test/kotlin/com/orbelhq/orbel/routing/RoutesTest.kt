package com.orbelhq.orbel.routing

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.data.Page
import com.orbelhq.orbel.data.PageRequest
import com.orbelhq.orbel.http.Precondition
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.log.Level
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.assertProblem
import com.orbelhq.orbel.testing.at
import com.orbelhq.orbel.testing.clientOf
import com.orbelhq.orbel.testing.data
import com.orbelhq.orbel.testing.json
import com.orbelhq.orbel.testing.waiting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class RoutesTest {
    private val journal = Journal()

    private val client =
        clientOf(Config(logger = journal)) {
            get("/posts") { handle { query: ListPosts, page: PageRequest -> list(query, page) } }
            post("/posts") { handle { body: CreatePost -> Created(post.copy(title = body.title)) } }
            get("/posts/{id:int}") { handle { id: PostId -> post.copy(id = id.value) } }
            patch("/posts/{id:int}") { handle(::update) }
            put("/posts/{id:int}") { handle { id: PostId, body: CreatePost -> PostResponse(id.value, body.title) } }
            delete("/posts/{id:int}") { handle { _: PostId -> } }
            get("/drafts/{id:int}") { handle { id: PostId -> DraftResponse(id.value, 3) } }
            post("/drafts/{id:int}/publish") {
                requirePrecondition()
                handle { id: PostId, precondition: Precondition -> publish(id, precondition) }
            }
        }

    private suspend fun list(
        query: ListPosts,
        page: PageRequest,
    ) = Page(listOf(post.copy(title = "${query.title} ${query.sort} ${query.tag}")), page, 41)

    private suspend fun update(
        id: PostId,
        body: UpdatePost,
        precondition: Precondition,
    ): PostResponse {
        val stored = PostResponse(id.value, "Hello", "old")
        precondition.shown(stored)
        return stored.copy(title = body.title ?: stored.title, note = body.note.or(stored.note))
    }

    private suspend fun publish(
        id: PostId,
        precondition: Precondition,
    ): DraftResponse {
        precondition.version(3)
        return DraftResponse(id.value, 4)
    }

    @Test
    fun `answers a page with its position`() =
        waiting {
            val response = client.get("/v1/posts?title=a+b&tag=x&tag=y&page=2&per_page=10&other=1&sort=")
            assertEquals("a b id [x, y]", response.data<List<PostResponse>>().single().title)
            assertEquals("""{"page":2,"per_page":10,"total":41,"last_page":5}""", response.json().at("meta").toString())
        }

    @Test
    fun `refuses a wrong query, and a wrong page apart`() =
        waiting {
            assertEquals(422, client.get("/v1/posts?sort=name").status)
            assertProblem(400, "The page field must be at least 1.", client.get("/v1/posts?page=0"))
            assertProblem(400, "The query string is not valid.", client.get("/v1/posts?page=%zz"))
        }

    @Test
    fun `answers 201 with the place of the resource and its tag`() =
        waiting {
            val created = client.post("/v1/posts", """{"title": "Hello"}""")
            assertEquals(201, created.status)
            assertEquals("/v1/posts/7", created.headers["Location"])
            assertEquals(client.get("/v1/posts/7").headers["ETag"], created.headers["ETag"])
        }

    @Test
    fun `names every wrong field, and takes an empty text as a value`() =
        waiting {
            val refused = client.post("/v1/posts", """{"title": "", "author_email": ""}""")
            assertEquals(422, refused.status)
            assertEquals(
                """{"title":["The title field is required."],"author_email":["The author_email field must be a valid email address."]}""",
                refused.json().at("errors").toString(),
            )
        }

    @Test
    fun `answers a 304 to a client that holds the resource`() =
        waiting {
            val tag = client.get("/v1/posts/7").headers["ETag"].orEmpty()
            val held = client.get("/v1/posts/7", "If-None-Match" to "\"other,one\", W/$tag")
            assertEquals(304, held.status)
            assertEquals(tag, held.headers["ETag"])
            assertEquals("no-cache", held.headers["Cache-Control"])
            assertEquals("Accept-Encoding", held.headers["Vary"])
            assertNull(held.headers["Content-Type"])
        }

    @Test
    fun `changes the version that the client read, and refuses another one`() =
        waiting {
            val read = PostResponse(7, "Hello", "old")
            val tag = clientOf { get("/a") { handle { _: Call -> read } } }.get("/v1/a").headers["ETag"].orEmpty()
            val changed = client.patch("/v1/posts/7", """{"note": null}""", "If-Match" to tag)
            assertEquals(read.copy(note = null), changed.data())
            assertEquals("old", client.patch("/v1/posts/7", "{}").data<PostResponse>().note)
            assertEquals(412, client.patch("/v1/posts/7", "{}", "If-Match" to "\"other\"").status)
            assertEquals(412, client.patch("/v1/posts/7", "{}", "If-None-Match" to tag).status)
        }

    @Test
    fun `refuses a condition on a write that checks none`() =
        waiting {
            val body = """{"title": "a"}"""
            assertProblem(
                412,
                "This route does not check If-Match: send the request without it.",
                client.put("/v1/posts/7", body, "If-Match" to "\"1\""),
            )
            assertEquals(412, client.post("/v1/posts", body, "If-None-Match" to "*").status)
            assertEquals(412, client.delete("/v1/posts/7", "If-Match" to "*").status)
        }

    @Test
    fun `answers 428 without the condition that a route requires, and tags the action of a version`() =
        waiting {
            assertEquals(428, client.post("/v1/drafts/7/publish", "").status)
            val published = client.post("/v1/drafts/7/publish", "", "If-Match" to "\"3\"")
            assertEquals(200 to "\"4\"", published.status to published.headers["ETag"])
            assertEquals("\"3\"", client.get("/v1/drafts/7").headers["ETag"])
        }

    @Test
    fun `logs a 500 for a precondition that its handler never compared`() =
        waiting {
            val careless = clientOf(Config(logger = journal)) { patch("/a") { handle { _: Precondition -> post } } }
            assertEquals(500, careless.patch("/v1/a", "{}", "If-Match" to "\"1\"").status)
            assertEquals(listOf("internal error"), journal.messages(Level.ERROR))
        }

    @Test
    fun `answers the methods of a path, and 405 to any other`() =
        waiting {
            val options = client.send(Request("OPTIONS", "/v1/posts/7"))
            assertEquals(204, options.status)
            assertEquals("DELETE, GET, HEAD, OPTIONS, PATCH, PUT", options.headers["Allow"])
            assertEquals("application/json", options.headers["Accept-Patch"])
            val refused = client.post("/v1/posts/7", "{}")
            assertProblem(405, "The path does not answer POST.", refused)
            assertEquals("DELETE, GET, HEAD, OPTIONS, PATCH, PUT", refused.headers["Allow"])
            assertEquals("GET, HEAD, OPTIONS", client.post("/health", "").headers["Allow"])
            assertEquals("GET, HEAD, OPTIONS", client.send(Request("OPTIONS", "/ready")).headers["Allow"])
        }

    @Test
    fun `answers a HEAD as its GET, without the body`() =
        waiting {
            val read = client.get("/v1/posts/7")
            val head = client.send(Request("HEAD", "/v1/posts/7"))
            assertEquals(read.headers["ETag"] to 200, head.headers["ETag"] to head.status)
            assertEquals("${read.body.size}" to 0, head.headers["Content-Length"] to head.body.size)
        }

    @Test
    fun `matches a path as it is written`() =
        waiting {
            assertProblem(404, "No route matches \"/v1/posts/007\".", client.get("/v1/posts/007"))
            listOf("/v1/posts/x", "/v1/posts/99999999999999999999", "/v1/posts/%zz", "/v1", "/v1/posts/7/x")
                .forEach { assertEquals(404, client.get(it).status, it) }
            assertEquals(200, client.get("/v1/posts/7/").status)
            assertEquals(200, client.get("/posts/7", "Accept-Version" to "v1").status)
            assertEquals("Accept-Encoding, Accept-Version", client.get("/posts/7", "Accept-Version" to "1").headers["Vary"])
        }

    @Test
    fun `answers no body to a delete`() =
        waiting {
            val deleted = client.delete("/v1/posts/7")
            assertEquals(204 to 0, deleted.status to deleted.body.size)
            assertFalse("ETag" in deleted.headers)
        }
}
