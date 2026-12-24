package com.orbelhq.orbel.http

import com.orbelhq.orbel.testing.assertProblem
import com.orbelhq.orbel.testing.at
import com.orbelhq.orbel.testing.bodyOf
import com.orbelhq.orbel.testing.json
import com.orbelhq.orbel.testing.waiting
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class HeadersTest {
    @Test
    fun `finds a header whatever its case, and lists its values`() {
        val headers = Headers("Vary" to "Origin").adding("vary", "Accept")
        assertEquals("Origin, Accept", headers["VARY"])
        assertEquals(listOf("A"), headers.with("Vary", "A").all("vary"))
        assertNull(headers["Allow"])
        assertEquals("Headers(Vary, vary)", headers.toString())
        assertEquals(Headers("A" to "1"), Headers("A" to "1"))
        assertEquals(Headers("A" to "1").hashCode(), Headers("A" to "1").hashCode())
        assertNotEquals<Any>("A", Headers("A" to "1"))
    }

    @Test
    fun `refuses a value that would write another header`() {
        assertFailsWith<IllegalArgumentException> { Headers("Location" to "/a\r\nSet-Cookie: b") }
        assertFailsWith<IllegalArgumentException> { Headers().with("Bad name", "a") }
        assertFailsWith<IllegalArgumentException> { Headers().adding("A", "\u0000") }
    }
}

class HttpProblemTest {
    @Test
    fun `writes the document of RFC 9457, without an extension that replaces a member`() {
        val problem =
            object : HttpProblem(ProblemType(409, "Closed", "https://example.com/closed"), "It is closed.") {
                override val extensions = mapOf("status" to kotlinx.serialization.json.JsonPrimitive(1))
            }
        assertEquals(
            """{"status":409,"type":"https://example.com/closed","title":"Closed","detail":"It is closed.",""" +
                """"instance":"urn:orbel:request:a1"}""",
            problemResponse(problem, "a1").text(),
        )
        assertEquals("""{"type":"about:blank","title":"Error","status":499}""", problemResponse(HttpProblem(499, "")).text())
    }

    @Test
    fun `refuses a 401 without a challenge, a 405 without its methods, and a status of a success`() {
        assertFailsWith<IllegalArgumentException> { HttpProblem(401, "Who are you?") }
        assertFailsWith<IllegalArgumentException> { HttpProblem(405, "No.") }
        assertFailsWith<IllegalArgumentException> { ProblemType(200) }
        assertEquals("Bearer", HttpProblem(401, "", "WWW-Authenticate" to "Bearer").headers["www-authenticate"])
    }

    @Test
    fun `refuses a body that HTTP does not send`() {
        assertFailsWith<IllegalArgumentException> { Response(204, body = byteArrayOf(1)) }
        assertFailsWith<IllegalArgumentException> { Response(99) }
    }
}

class PreconditionTest {
    private fun precondition(vararg headers: Pair<String, String>) = Precondition(Headers(*headers))

    @Test
    fun `compares the version strongly with If-Match, and weakly with If-None-Match`() {
        precondition("If-Match" to "\"a,b\", \"3\"").version(3)
        precondition("If-Match" to "\"3-gzip\"").version(3)
        precondition("If-Match" to "*").version(3)
        precondition().version(3)
        listOf(
            "If-Match" to "W/\"3\"",
            "If-Match" to "3",
            "If-Match" to "\"a, \"3\", b\"",
            "If-None-Match" to "W/\"3\"",
            "If-None-Match" to "*",
        ).forEach { header -> assertFailsWith<PreconditionFailed>("$header") { precondition(header).version(3) } }
    }

    @Test
    fun `reads as many tags as the headers hold, and refuses a list that is broken`() {
        val many = "\"a\",".repeat(2_000)
        precondition("If-Match" to "$many \"3\" ").version(3)
        listOf(many, "$many 3", "\"3\" \"4\"", ",\"3\"").forEach { list ->
            assertFailsWith<PreconditionFailed>(list) { precondition("If-Match" to list).version(3) }
        }
    }

    @Test
    fun `gives the version that If-Match names`() {
        assertEquals(3, precondition("If-Match" to "\"3\"").expectedVersion())
        assertNull(precondition("If-Match" to "*").expectedVersion())
        assertNull(precondition().expectedVersion())
        listOf("\"03\"", "W/\"3\"", "\"x\"", "3").forEach {
            assertFailsWith<PreconditionFailed>(it) { precondition("If-Match" to it).expectedVersion() }
        }
        assertFailsWith<PreconditionFailed> { precondition("If-None-Match" to "*").expectedVersion() }
        val twice = assertFailsWith<HttpProblem> { precondition("If-Match" to "\"1\", \"2\"").expectedVersion() }
        val broken = assertFailsWith<HttpProblem> { precondition("If-None-Match" to "3").version(3) }
        assertEquals(400 to 400, twice.kind.status to broken.kind.status)
    }

    @Test
    fun `refuses a version that no tag holds`() {
        listOf("a b", "a\"b", "", "1-gzip").forEach { assertFailsWith<IllegalArgumentException>(it) { versionTag(it) } }
    }
}

class ExchangeTest {
    private val trace = "4bf92f3577b34da6a3ce929d0e0e4736"

    private fun exchange(vararg headers: Pair<String, String>) = Exchange(Request("GET", "/", Headers(*headers)), "127.0.0.1")

    @Test
    fun `keeps the id of a client when it is safe`() {
        assertEquals("a-1.b", exchange("X-Request-Id" to "a-1.b").id)
        assertEquals(36, exchange("X-Request-Id" to "a b").id.length)
    }

    @Test
    fun `reads a valid traceparent alone`() {
        assertEquals(trace, exchange("traceparent" to "00-$trace-00f067aa0ba902b7-01").trace)
        assertEquals(trace, exchange("traceparent" to "01-$trace-00f067aa0ba902b7-01-more").trace)
        listOf("00-$trace-00f067aa0ba902b7-01-more", "ff-$trace-00f067aa0ba902b7-01", "00-${"0".repeat(32)}-00f067aa0ba902b7-01")
            .forEach { assertNull(exchange("traceparent" to it).trace, it) }
    }
}

class JsonBodyTest {
    private fun request(
        body: String,
        vararg headers: Pair<String, String>,
    ) = Request("PATCH", "/", Headers(*headers), bodyOf(body.encodeToByteArray()))

    private suspend fun refusal(request: Request) = assertFailsWith<HttpProblem> { readJson(request) }

    @Test
    fun `reads JSON and the formats built on it`() =
        waiting {
            listOf("application/json; charset=UTF-8", "Application/Vnd.Api+Json", "application/json;charset=\"utf-8\"").forEach {
                assertEquals("[1]", readJson(request("[1]", "Content-Type" to it)).toString())
            }
            assertEquals("{}", readJson(request("")).toString())
        }

    @Test
    fun `refuses another type with a 415 that names the one it takes`() =
        waiting {
            val patch = "application/json-patch+json"
            listOf("text/plain", patch, "application/merge-patch+json", "multipart/form-data").forEach {
                val problem = refusal(request("[]", "Content-Type" to it))
                assertEquals(415 to "application/json", problem.kind.status to problem.headers["Accept-Patch"])
            }
            assertEquals(415, refusal(request("[]")).kind.status)
            assertFalse("Accept-Patch" in refusal(request("[]").copy(method = "POST")).headers)
        }

    @Test
    fun `refuses a compressed body and another charset with a 415`() =
        waiting {
            val json = "Content-Type" to "application/json"
            val problem = refusal(request("[]", json, "Content-Encoding" to "gzip"))
            assertEquals(415 to "identity", problem.kind.status to problem.headers["Accept-Encoding"])
            assertEquals(415, refusal(request("[]", "Content-Type" to "application/json; charset=latin1")).kind.status)
            assertEquals("[]", readJson(request("[]", json, "Content-Encoding" to "identity")).toString())
        }

    @Test
    fun `refuses a body that is too large or no JSON`() =
        waiting {
            val json = "Content-Type" to "application/json"
            assertEquals(413, refusal(request("[${" ".repeat(LARGEST_BODY)}]", json)).kind.status)
            assertEquals(400, refusal(request("{", json)).kind.status)
        }

    @Test
    fun `reads a body twice when the route asks for it`() =
        waiting {
            var reads = 0
            val once = Request("POST", "/", body = { byteArrayOf(1).also { reads += 1 } })
            val request = rereadable(once)
            assertContentEquals(request.body.read(9), request.body.read(9))
            assertEquals(1, reads)
            assertEquals(413, assertFailsWith<HttpProblem> { request.body.read(0) }.kind.status)
        }
}

class CompressionTest {
    private val large = jsonResponse(200, "\"${"a".repeat(2000)}\"", Headers("ETag" to "\"a\""))

    private fun request(vararg headers: Pair<String, String>) = Request("GET", "/", Headers(*headers))

    @Test
    fun `compresses a large text for a client that accepts it, under a tag of its own`() {
        listOf("gzip", "br, GZIP;q=0.5", "*").forEach {
            val sent = compressed(request("Accept-Encoding" to it), large)
            assertEquals("gzip" to "\"a-gzip\"", sent.headers["Content-Encoding"] to sent.headers["ETag"])
        }
        listOf("br", "gzip;q=0", "*;q=0.0", "gzip;q=0, *").forEach {
            val sent = compressed(request("Accept-Encoding" to it), large)
            assertNull(sent.headers["Content-Encoding"], it)
            assertEquals("Accept-Encoding", sent.headers["Vary"])
        }
        val untagged = compressed(request("Accept-Encoding" to "gzip"), large.with(large.headers.without("ETag")))
        assertNull(untagged.headers["ETag"])
    }

    @Test
    fun `leaves what is small, encoded or no text`() {
        val accepts = request("Accept-Encoding" to "gzip")
        assertNull(compressed(accepts, jsonResponse(200, "[]")).headers["Content-Encoding"])
        val picture = Response(200, Headers("Content-Type" to "image/png"), ByteArray(2000))
        assertNull(compressed(accepts, picture).headers["Vary"])
        assertEquals("br", compressed(accepts, large.with("Content-Encoding" to "br")).headers["Content-Encoding"])
    }

    @Test
    fun `names in a 304 the tag that the client holds`() {
        val same = Response(304, Headers("ETag" to "\"a\""))
        assertEquals("\"a-gzip\"", compressed(request("If-None-Match" to "\"a-gzip\""), same).headers["ETag"])
        assertEquals("\"a\"", compressed(request("If-None-Match" to "\"a\""), same).headers["ETag"])
    }
}

class IdentityTest {
    @Test
    fun `finds the token of the header, then that of the cookie when the API takes it`() {
        val cookie = "Cookie" to "a=b; __Host-orbel_session=t2"
        val both = Headers("Authorization" to "bearer t1", cookie)
        assertEquals(Credential("t1", isCookie = false), credentialOf(both, acceptsCookie = true))
        assertEquals(Credential("t2", isCookie = true), credentialOf(Headers(cookie), acceptsCookie = true))
        assertEquals("", credentialOf(Headers(cookie), acceptsCookie = false).token)
        assertEquals("Credential(isCookie=false)", credentialOf(both, acceptsCookie = false).toString())
        assertEquals("", credentialOf(Headers("Authorization" to "Basic a"), acceptsCookie = false).token)
    }
}

class DeprecationTest {
    private val since = Instant.parse("2026-12-20T00:00:00Z")
    private val exchange = Exchange(Request("GET", "/"), "127.0.0.1")

    @Test
    fun `announces the end of a version beside the links of the response`() =
        waiting {
            val end = Deprecation(since, Instant.parse("2027-07-01T00:00:00Z"), "https://example.com/v2")
            val response = end.answer(exchange) { Response(204, Headers("Link" to "</a>; rel=\"next\"")) }
            assertEquals("@1797724800" to "Thu, 01 Jul 2027 00:00:00 GMT", response.headers["Deprecation"] to response.headers["Sunset"])
            assertEquals("</a>; rel=\"next\", <https://example.com/v2>; rel=\"deprecation sunset\"", response.headers["Link"])
            val short = Deprecation(since, link = "https://example.com/v2").answer(exchange) { Response(204) }
            assertEquals("<https://example.com/v2>; rel=\"deprecation\"", short.headers["Link"])
            assertNull(Deprecation(since).answer(exchange) { Response(204) }.headers["Link"])
        }

    @Test
    fun `refuses an end before the start, and a link that is none`() {
        assertFailsWith<IllegalArgumentException> { Deprecation(since, Instant.parse("2020-01-01T00:00:00Z")) }
        assertFailsWith<IllegalArgumentException> { Deprecation(since, link = "example.com") }
    }

    @Test
    fun `writes a problem for a person too`() =
        assertProblem(422, "The request is invalid.", problemResponse(InvalidInput(mapOf("a" to listOf("b")))))
            .also { assertEquals("[\"b\"]", problemResponse(InvalidInput(mapOf("a" to listOf("b")))).json().at("errors.a").toString()) }
}
