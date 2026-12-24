package com.orbelhq.orbel.log

import com.orbelhq.orbel.testing.at
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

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

    private fun logged(error: Throwable): String {
        logger.error("broken", "error" to error)
        return lines.last()
    }

    @Test
    fun `leaves out the values that a database quotes, and keeps the names of the keys`() {
        val taken = SQLException("Duplicate entry 'ada@b.c' for key 'x' for key 'users.email'", "23000", 1062)
        val line = logged(IllegalStateException(taken))
        assertContains(line, "Duplicate entry '?' for key 'users.email'")
        assertFalse("ada" in line)
        assertContains(
            logged(SQLException("Incorrect string value: 'O'Ada\n' for column 'name' at row 1", "HY000", 1366)),
            "'?' for column 'name' at",
        )
        assertContains(logged(SQLException("invalid input syntax for type uuid: \"ada\"", "22P02")), "uuid: '?'")
        assertContains(logged(SQLException("Table 'shop.users' doesn't exist", "42S02", 1146)), "'shop.users'")
        assertContains(logged(SQLException(null, "22000")), "SQLException")
        assertEquals("java.sql.SQLException: refused '?'", causesOf(SQLException("refused 'ada'", "23505")))
    }

    @Test
    fun `keeps the names of the columns and of the tables in the errors about a value`() {
        val messages =
            listOf(
                "null value in column \"email\" of relation \"users\" violates not-null constraint",
                "Data too long for column 'name' at row 1",
                "Column 'email' cannot be null",
            )
        assertEquals(messages.map { "java.sql.SQLException: $it" }, messages.map { causesOf(SQLException(it, "23502")) })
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
