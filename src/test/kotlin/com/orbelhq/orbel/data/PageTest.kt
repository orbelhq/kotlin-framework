package com.orbelhq.orbel.data

import com.orbelhq.orbel.codec.OrbelJson
import com.orbelhq.orbel.routing.Accepted
import com.orbelhq.orbel.routing.Created
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PageTest {
    @Test
    fun `counts its pages, and has one when it is empty`() {
        val page = Page(listOf(1, 2), PageRequest(1, 2), 3).map { "$it" }
        assertEquals("[\"1\",\"2\"]", OrbelJson.encodeToString(page))
        assertEquals("""{"page":1,"per_page":2,"total":3,"last_page":2}""", page.metaJson().toString())
        assertEquals(1, Page(emptyList<Int>(), PageRequest(1, 2), 0).meta.lastPage)
    }

    @Test
    fun `is written alone, as an answer is`() {
        assertFailsWith<SerializationException> { OrbelJson.decodeFromString<Page<Int>>("[]") }
        assertFailsWith<SerializationException> { OrbelJson.decodeFromString<Created<Int>>("1") }
        assertFailsWith<SerializationException> { OrbelJson.decodeFromString<Accepted<Int>>("1") }
    }
}
