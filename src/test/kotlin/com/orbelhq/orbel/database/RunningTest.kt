package com.orbelhq.orbel.database

import java.sql.DriverManager
import java.sql.SQLException
import java.sql.Statement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RunningTest {
    private fun onStatement(test: (Statement) -> Unit) =
        DriverManager.getConnection("jdbc:sqlite::memory:").use { it.createStatement().use(test) }

    @Test
    fun `never runs the query of a request that is over`() =
        onStatement { statement ->
            val running = Running()
            running.stop()
            assertFailsWith<SQLException> { running.run(statement) { error("It ran.") } }
        }

    @Test
    fun `leaves to its own time the query of a server that cannot be reached to stop it`() =
        onStatement { statement ->
            val running = Running()
            val unreachable =
                object : Statement by statement {
                    override fun cancel() = throw SQLException("The connection attempt failed.")
                }
            val answer =
                running.run(unreachable) {
                    running.stop()
                    "answer"
                }
            assertEquals("answer", answer)
        }
}
