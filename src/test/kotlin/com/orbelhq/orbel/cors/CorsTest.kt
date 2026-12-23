package com.orbelhq.orbel.cors

import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.http.Headers
import com.orbelhq.orbel.http.Middleware
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.routing.routes
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.waiting
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CorsTest {
    private val site = "Origin" to "https://a.example"

    private fun clientOf(cors: Middleware): TestClient {
        val app = OrbelApp()
        app.use(cors)
        app.routes(routes { get("/a") { handle { _: Call -> "a" } } })
        return TestClient(app.build())
    }

    @Test
    fun `lets the pages of the origins listed read the answers, the errors included`() =
        waiting {
            val client = clientOf(cors("https://a.example", credentials = true))
            listOf("/a", "/none").forEach {
                val answer = client.get(it, site)
                assertEquals(
                    "https://a.example" to "true",
                    answer.headers["Access-Control-Allow-Origin"] to answer.headers["Access-Control-Allow-Credentials"],
                )
                assertContains(answer.headers["Access-Control-Expose-Headers"].orEmpty(), "ETag")
                assertContains(answer.headers["Vary"].orEmpty(), "Origin")
            }
            val other = client.get("/a", "Origin" to "https://b.example")
            assertNull(other.headers["Access-Control-Allow-Origin"])
            assertContains(other.headers["Vary"].orEmpty(), "Origin")
        }

    @Test
    fun `answers what a browser asks before a request`() =
        waiting {
            val client = clientOf(cors("*"))
            val method = "Access-Control-Request-Method" to "PATCH"
            val answer = client.send(Request("OPTIONS", "/a", Headers(site, method, "Access-Control-Request-Headers" to "if-match")))
            assertEquals(204 to "PATCH", answer.status to answer.headers["Access-Control-Allow-Methods"])
            assertEquals("if-match" to "*", answer.headers["Access-Control-Allow-Headers"] to answer.headers["Access-Control-Allow-Origin"])
            assertEquals("600", answer.headers["Access-Control-Max-Age"])
            assertNull(client.send(Request("OPTIONS", "/a", Headers(site, method))).headers["Access-Control-Allow-Headers"])
            assertEquals("GET, HEAD, OPTIONS", client.send(Request("OPTIONS", "/a", Headers(site))).headers["Allow"])
            assertEquals("GET, HEAD, OPTIONS", client.send(Request("OPTIONS", "/a", Headers())).headers["Allow"])
        }

    @Test
    fun `refuses cookies from any site`() {
        assertFailsWith<IllegalArgumentException> { cors("*", credentials = true) }
    }
}
