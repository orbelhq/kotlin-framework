package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.database.Access
import com.orbelhq.orbel.log.Level
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.emptyFile
import com.orbelhq.orbel.testing.waiting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

class StorageTest {
    private val journal = Journal()

    @Test
    fun `leaves the connections to a former primary, and says each change once`() =
        waiting {
            val storage = Storage(Config(database = emptyFile(maxConnections = 1), logger = journal))
            val database = storage.database
            database.execute("CREATE TABLE people (id TEXT)")
            // The connection only reads from now on, and the next one writes: as to a former primary, then to the new one.
            database.execute("PRAGMA query_only = ON")
            assertFails { database.execute("INSERT INTO people (id) VALUES ('ada')") }
            repeat(2) { storage.watch(Access.READ_ONLY) }
            assertEquals(1, database.execute("INSERT INTO people (id) VALUES ('ada')"))
            repeat(2) { storage.watch(Access.READ_WRITE) }
            val said = journal.lines.filter { it.level == Level.WARN }.map { it.fields["database"] }
            assertEquals(listOf<Any?>("read_only", "read_write"), said)
            storage.close()
        }
}
