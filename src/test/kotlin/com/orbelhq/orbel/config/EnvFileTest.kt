package com.orbelhq.orbel.config

import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class EnvFileTest {
    private val file = Files.createTempDirectory("orbel").resolve(".env")

    @Test
    fun `reads the variables, and has none without a file`() {
        assertEquals(emptyMap(), readEnvFile(file))
        file.writeText(
            """
            # A comment
            APP_NAME="Orbel API"   # its title

              PORT=9000 # after a value
            DATABASE_URL=postgres://a:b=c@localhost/shop?x=1&y=2
            EMPTY=
            LITERAL='a "b" #c'
            """.trimIndent(),
        )
        val expected =
            mapOf(
                "APP_NAME" to "Orbel API",
                "PORT" to "9000",
                "DATABASE_URL" to "postgres://a:b=c@localhost/shop?x=1&y=2",
                "EMPTY" to "",
                "LITERAL" to "a \"b\" #c",
            )
        assertEquals(expected, readEnvFile(file))
    }

    @Test
    fun `names the line that it cannot read, without what it holds`() {
        file.writeText("A=1\nPASSWORD \"secret\"\n")
        val error = assertFailsWith<IllegalArgumentException> { readEnvFile(file) }
        assertEquals("The line 2 of .env is not written as NAME=value.", error.message)
    }
}
