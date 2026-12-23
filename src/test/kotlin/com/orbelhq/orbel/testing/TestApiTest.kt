package com.orbelhq.orbel.testing

import com.orbelhq.orbel.foundation.OrbelApp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlin.io.path.Path
import kotlin.io.path.exists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TestApiTest {
    @Test
    fun `finds what is in a document, and null where nothing is`() {
        val document = Json.parseToJsonElement("""{"data": {"tags": ["a"]}}""")
        assertEquals("\"a\"", "${document.at("data.tags.0")}")
        listOf("errors.name.0", "data.tags.1", "data.tags.a", "data.tags.0.b").forEach { assertEquals(JsonNull, document.at(it), it) }
    }

    @Test
    fun `gives an API of its own, and removes what it stored`() {
        val folders = mutableListOf<String>()
        testApi(::OrbelApp) { client -> assertEquals(200, client.get("/ready").status) }
        assertFailsWith<IllegalStateException> {
            testApp(::OrbelApp) { app ->
                folders += app.config.cachePath
                app.database.ping()
                error("no")
            }
        }
        assertEquals(listOf(false), folders.map { Path(it).parent.exists() })
    }
}
