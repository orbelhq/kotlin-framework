package com.orbelhq.orbel.routing

import com.orbelhq.orbel.http.jsonResponse
import com.orbelhq.orbel.testing.clientOf
import com.orbelhq.orbel.testing.data
import com.orbelhq.orbel.testing.waiting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AnswersTest {
    private val client =
        clientOf {
            post("/exports") { handle { _: Call -> Accepted(post, "/v1/exports/9", 5.seconds) } }
            post("/imports") { handle { _: Call -> Accepted(post) } }
            post("/slugs") { handle { _: Call -> Created(post, "/v1/slugs/hello") } }
            post("/elsewhere") { handle { _: Call -> Created(post, "https://example.com/7") } }
            get("/slugs/{slug}") { handle { slug: String -> post.copy(title = slug) } }
            post("/nameless") { handle { _: Call -> Created(ListPosts()) } }
            post("/sign-out") { handle { _: Call -> Reply(Unit, "Set-Cookie" to "a=b") } }
            get("/own") { handle { _: Call -> Reply(post, "ETag" to "\"mine\"", "Cache-Control" to "no-store") } }
            get("/raw") { handle { _: Call -> jsonResponse(200, "[]") } }
            get("/none") { handle { _: Call -> null as PostResponse? } }
            get("/rates") {
                cache(5.minutes)
                handle { _: Call -> post }
            }
            delete("/posts") { handle { _: Call -> post } }
            get("/late") { handle { call: Call -> call.params.toString() + call.identity + call.exchange.address } }
        }

    @Test
    fun `answers 202 with where to follow the work`() =
        waiting {
            val accepted = client.post("/v1/exports", "")
            assertEquals(
                Triple(202, "/v1/exports/9", "5"),
                Triple(accepted.status, accepted.headers["Location"], accepted.headers["Retry-After"]),
            )
            assertFalse("ETag" in accepted.headers)
            assertFalse("Location" in client.post("/v1/imports", "").headers)
        }

    @Test
    fun `answers 201 with a place of its own`() =
        waiting {
            val created = client.post("/v1/slugs", "")
            assertEquals("/v1/slugs/hello", created.headers["Location"])
            assertEquals(true, "ETag" in created.headers)
            assertFalse("ETag" in client.post("/v1/elsewhere", "").headers)
            assertEquals(500, client.post("/v1/nameless", "").status)
        }

    @Test
    fun `keeps what the handler says itself`() =
        waiting {
            val out = client.post("/v1/sign-out", "")
            assertEquals(listOf<Any?>(204, "a=b", "no-store"), listOf(out.status, out.headers["Set-Cookie"], out.headers["Cache-Control"]))
            val own = client.get("/v1/own")
            assertEquals("\"mine\"" to "no-store", own.headers["ETag"] to own.headers["Cache-Control"])
            assertEquals("[]", client.get("/v1/raw").text())
            assertEquals("""{"data":null}""", client.get("/v1/none").text())
            assertFalse("ETag" in client.delete("/v1/posts").headers)
            assertEquals("{}null127.0.0.1", client.get("/v1/late").data())
        }

    @Test
    fun `says how long a client keeps an answer, on the 304 too`() =
        waiting {
            val read = client.get("/v1/rates")
            assertEquals("max-age=300", read.headers["Cache-Control"])
            val held = client.get("/v1/rates", "If-None-Match" to read.headers["ETag"].orEmpty(), "Authorization" to "Bearer a")
            assertEquals(304 to "private, max-age=300", held.status to held.headers["Cache-Control"])
        }
}
