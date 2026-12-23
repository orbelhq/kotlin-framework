package com.orbelhq.orbel.routing

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.data.Page
import com.orbelhq.orbel.data.PageRequest
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.TestClient
import com.orbelhq.orbel.testing.apiOf
import com.orbelhq.orbel.testing.at
import com.orbelhq.orbel.testing.json
import com.orbelhq.orbel.testing.waiting
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class OpenApiTest {
    private val api =
        apiOf(Config(name = "Shop", debug = true, logger = Journal())) {
            get("/posts") {
                summary = "Lists the posts"
                handle { _: ListPosts, page: PageRequest -> Page(listOf(post), page, 1) }
            }
            post("/posts") {
                idempotent()
                header("X-Cost", "What it cost.")
                handle { _: CreatePost -> Created(post) }
            }
            post("/posts/{id:int}/publish") {
                requirePrecondition()
                handle { id: PostId, call: Call -> DraftResponse(id.value, 1).also { call.precondition.version(1) } }
            }
            delete("/posts/{id:int}") {
                requireSession(Users)
                handle { _: PostId -> }
            }
            post("/exports/{key:uuid}/{name}") { handle { _: Call -> Accepted(post) } }
            get("/raw") { handle { _: Call -> Response(200) } }
        }

    private val paths = api.openApi().at("paths")

    private fun operation(
        path: String,
        method: String,
    ) = paths.jsonObject.getValue(path).at(method)

    private fun names(element: kotlinx.serialization.json.JsonElement) = (element as JsonObject).keys

    @Test
    fun `serves the document in debug`() =
        waiting {
            val document = TestClient(api).get("/openapi.json")
            assertEquals("no-store", document.headers["Cache-Control"])
            assertEquals("""{"title":"Shop","version":"1.0.0"}""", document.json().at("info").toString())
            assertEquals(404, TestClient(apiOf { }).get("/openapi.json").status)
        }

    @Test
    fun `describes the query and the page of a list`() {
        val list = operation("/v1/posts", "get")
        assertEquals("\"get_v1_posts\"" to "\"Lists the posts\"", list.at("operationId").toString() to list.at("summary").toString())
        val parameters = list.at("parameters").toString()
        listOf("title", "sort", "tag", "page", "per_page").forEach {
            assertContains(parameters, "\"name\":\"$it\",\"in\":\"query\",\"required\":false")
        }
        val body =
            list
                .at("responses.200.content")
                .jsonObject
                .getValue("application/json")
                .at("schema")
        assertEquals("[\"data\",\"meta\"]" to "\"array\"", body.at("required").toString() to body.at("properties.data.type").toString())
    }

    @Test
    fun `describes the key, the tag and the place of an idempotent creation`() {
        val create = operation("/v1/posts", "post")
        assertContains(create.at("parameters").toString(), "\"name\":\"Idempotency-Key\",\"in\":\"header\",\"required\":true")
        assertEquals(setOf("201", "400", "409", "422", "default"), names(create.at("responses")))
        assertEquals(setOf("ETag", "Idempotent-Replayed", "Location", "X-Cost"), names(create.at("responses.201.headers")))
        assertEquals("true", create.at("requestBody.required").toString())
    }

    @Test
    fun `describes the condition of a write`() {
        val publish = operation("/v1/posts/{id}/publish", "post")
        assertContains(publish.at("parameters").toString(), "\"name\":\"If-Match\",\"in\":\"header\",\"required\":true")
        assertEquals(setOf("200", "404", "412", "428", "default"), names(publish.at("responses")))
        assertEquals(setOf("ETag"), names(publish.at("responses.200.headers")))
    }

    @Test
    fun `describes the session, and an answer without a body`() {
        val remove = operation("/v1/posts/{id}", "delete")
        assertEquals("""[{"Session":[]}]""", remove.at("security").toString())
        assertEquals("""{"description":"Success, without a body"}""", remove.at("responses.204").toString())
        assertEquals(setOf("204", "401", "404", "default"), names(remove.at("responses")))
    }

    @Test
    fun `describes a 202 and a response that a handler makes itself`() {
        val export = operation("/v1/exports/{key}/{name}", "post")
        assertEquals(setOf("Location", "Retry-After"), names(export.at("responses.202.headers")))
        assertContains(export.at("parameters").toString(), "\"format\":\"uuid\"")
        assertEquals("""{"description":"Success"}""", operation("/v1/raw", "get").at("responses.200").toString())
    }
}
