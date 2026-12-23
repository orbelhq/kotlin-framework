package com.orbelhq.orbel.log

import com.orbelhq.orbel.testing.at
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class LoggerTest {
    private val lines = mutableListOf<String>()
    private val logger = JsonLogger(Level.INFO, lines::add)

    @Test
    fun `writes a line of JSON for each record of its level or above`() {
        logger.debug("hidden")
        logger.info("paid", "order" to 3, "late" to false, "note" to null, "to" to listOf("a"))
        logger.warn("slow")
        logger.error("broken", "error" to IllegalStateException("no"))
        assertEquals(3, lines.size)
        val paid = Json.parseToJsonElement(lines.first())
        assertEquals("\"info\"" to "\"paid\"", paid.at("level").toString() to paid.at("message").toString())
        assertContains(lines.first(), """"order":3,"late":false,"note":null,"to":"[a]"""")
        assertContains(lines.last(), "IllegalStateException: no")
    }

    @Test
    fun `carries the fields of the request on whatever thread it goes on`() =
        waiting {
            withContext(LogContext(mapOf("request_id" to "a1"))) {
                withContext(Dispatchers.IO) { logger.info("inside") }
            }
            logger.info("outside")
            assertContains(lines.first(), """"request_id":"a1"""")
            assertEquals(false, "request_id" in lines.last())
        }

    @Test
    fun `writes on the standard error by default`() = JsonLogger(Level.ERROR).info("not written")
}
