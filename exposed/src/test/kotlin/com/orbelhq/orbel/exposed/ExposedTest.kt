package com.orbelhq.orbel.exposed

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.data.PageRequest
import com.orbelhq.orbel.database.Mysql
import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.testing.emptyFile
import com.orbelhq.orbel.testing.onEachApp
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.sql.SQLException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

private fun add(name: String): Long = Marks.insert { it[Marks.name] = name }[Marks.id]

private suspend fun Exposed.names(): List<String> = read { Marks.selectAll().orderBy(Marks.id).map { it[Marks.name] } }

class ExposedTest {
    @TestFactory
    fun `writes and reads the rows of a table`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            assertEquals(1, exposed.write { add("first") })
            exposed.write { Marks.update({ Marks.id eq 1 }) { it[hits] = 3 } }
            assertEquals(3, exposed.read { Marks.selectAll().single()[Marks.hits] })
            assertEquals(listOf("first"), exposed.replica { Marks.selectAll().map { it[Marks.name] } })
        }

    @TestFactory
    fun `keeps several writes together, or none`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            val other = Exposed(app)
            exposed.transaction {
                exposed.write { add("first") }
                other.write { add("second") }
                app.database.execute("UPDATE marks SET hits = 1")
                assertEquals(listOf("first", "second"), exposed.names())
            }
            assertFailsWith<IllegalStateException> {
                exposed.transaction {
                    exposed.write { add("third") }
                    other.write<Unit> { error("no") }
                }
            }
            assertFailsWith<IllegalStateException> { exposed.write { add("fourth").also { error("no") } } }
            assertEquals(listOf("first", "second"), exposed.names())
        }

    @TestFactory
    fun `refuses to write in a read`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            assertFailsWith<IllegalStateException> { exposed.read { add("first") } }
            assertFailsWith<IllegalStateException> { exposed.replica { add("first") } }
            assertEquals(emptyList(), exposed.names())
        }

    @TestFactory
    fun `loses no write of a row that a transaction holds`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            exposed.write { add("first") }
            List(10) {
                async {
                    exposed.write {
                        val hits = Marks.selectAll().forUpdate().single()[Marks.hits]
                        Marks.update { it[Marks.hits] = hits + 1 }
                    }
                }
            }.awaitAll()
            assertEquals(10, exposed.read { Marks.selectAll().single()[Marks.hits] })
        }

    @TestFactory
    fun `leaves to Orbel the errors of the database`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            exposed.write { add("first") }
            val taken = assertIs<SQLException>(assertFailsWith<SQLException> { exposed.write { add("first") } }.cause)
            assertEquals(true, app.database.dialect.isConflict(taken))
        }

    @TestFactory
    fun `goes on after a read that failed in a transaction`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            exposed.transaction {
                assertFailsWith<NoSuchElementException> { exposed.read { Marks.selectAll().single() } }
                exposed.write { add("first") }
            }
            assertEquals(listOf("first"), exposed.names())
        }

    @TestFactory
    fun `writes a row over the one that has its value`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            // MySQL and MariaDB find the row by themselves, with any of its unique values.
            val keys = if (app.database.dialect == Mysql) emptyArray() else arrayOf<Column<*>>(Marks.name)
            listOf(1, 2).forEach { hits ->
                exposed.write {
                    Marks.upsert(*keys) {
                        it[name] = "first"
                        it[Marks.hits] = hits
                    }
                }
            }
            assertEquals(2, exposed.read { Marks.selectAll().single()[Marks.hits] })
        }

    @TestFactory
    fun `counts the groups of a query, whose limit is the page's`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            exposed.write { listOf("a", "b", "c").forEach(::add) }
            val groups = exposed.read { Marks.select(Marks.hits).groupBy(Marks.hits).page(PageRequest(1, 3)) }
            assertEquals(1, groups.meta.total)
            assertFailsWith<IllegalArgumentException> { exposed.read { Marks.selectAll().limit(2).page(PageRequest(1, 3)) } }
        }

    @TestFactory
    fun `gives a page of a query`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            exposed.write { ('a'..'e').forEach { add("$it") } }

            suspend fun page(number: Int) =
                exposed.read {
                    val query = Marks.selectAll().where { Marks.name greater "a" }.orderBy(Marks.name, SortOrder.DESC)
                    query.page(PageRequest(number, 3)).map { it[Marks.name] }
                }
            assertEquals(listOf("e", "d", "c"), page(1).rows)
            assertEquals(listOf("b"), page(2).rows)
            assertEquals(4, page(2).meta.total)
            assertEquals(2, page(2).meta.lastPage)
            assertEquals(emptyList(), page(3).rows)
        }

    @Test
    fun `says where to call Exposed`() =
        waiting {
            val app = OrbelApp(Config(database = emptyFile()))
            app.database.use {
                app.withMarks().names()
                val error = assertFailsWith<IllegalStateException> { transaction { Marks.selectAll().toList() } }
                assertEquals("Call Exposed inside exposed.read, exposed.write or exposed.replica.", error.message)
            }
        }
}
