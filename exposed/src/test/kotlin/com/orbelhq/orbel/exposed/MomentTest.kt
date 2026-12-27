package com.orbelhq.orbel.exposed

import com.orbelhq.orbel.database.Mysql
import com.orbelhq.orbel.database.Postgres
import com.orbelhq.orbel.database.Sqlite
import com.orbelhq.orbel.testing.onEachApp
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.max
import org.jetbrains.exposed.v1.core.vendors.MariaDBDialect
import org.jetbrains.exposed.v1.core.vendors.MysqlDialect
import org.jetbrains.exposed.v1.core.vendors.PostgreSQLDialect
import org.jetbrains.exposed.v1.core.vendors.SQLiteDialect
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

class MomentTest {
    private val at = Instant.parse("2026-12-27T10:20:30.123Z")

    @TestFactory
    fun `stores a moment as Orbel does, whatever the hour of the machine`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            exposed.write {
                Marks.insert {
                    it[name] = "exposed"
                    it[madeAt] = Instant.parse("2026-12-27T10:20:30.123999Z")
                }
            }
            app.database.execute("INSERT INTO marks (name, hits, made_at) VALUES (?, 0, ?)", "orbel", app.database.dialect.time(at))
            exposed.write { Marks.insert { it[name] = "never" } }
            assertEquals(listOf(at, at, null), exposed.read { Marks.selectAll().orderBy(Marks.id).map { it[Marks.madeAt] } })
            val stored = app.database.query("SELECT made_at FROM marks WHERE made_at IS NOT NULL") { it.instant("made_at") }
            assertEquals(listOf(at, at), stored)
        }

    @TestFactory
    fun `keeps the order of a moment on the second`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            val second = Instant.parse("2026-12-27T10:20:30Z")
            exposed.write {
                listOf(second + 500.milliseconds, second).forEach { moment ->
                    Marks.insert {
                        it[name] = "$moment"
                        it[madeAt] = moment
                    }
                }
            }
            val sorted = exposed.read { Marks.selectAll().orderBy(Marks.madeAt).map { it[Marks.madeAt] } }
            assertEquals(listOf<Instant?>(second, second + 500.milliseconds), sorted)
        }

    @TestFactory
    fun `compares moments`() =
        onEachApp { app ->
            val exposed = app.withMarks()
            exposed.write {
                Marks.insert {
                    it[name] = "early"
                    it[madeAt] = at
                }
                Marks.insert {
                    it[name] = "late"
                    it[madeAt] = at + 1.hours
                }
            }

            suspend fun after(moment: Instant) =
                exposed.read { Marks.selectAll().where { Marks.madeAt greater moment }.map { it[Marks.name] } }
            assertEquals(listOf("late"), after(at))
            assertEquals(at + 1.hours, exposed.read { Marks.select(Marks.madeAt.max()).single()[Marks.madeAt.max()] })
            assertEquals("'${app.database.dialect.time(at)}'", exposed.read { Marks.madeAt.columnType.valueToString(at) })
            assertEquals(app.database.dialect.timeType(), exposed.read { Marks.madeAt.columnType.sqlType() })
        }

    @Test
    fun `knows the database of a dialect`() {
        val theirs = listOf(SQLiteDialect(), PostgreSQLDialect(), MysqlDialect(), MariaDBDialect())
        assertEquals(listOf(Sqlite, Postgres, Mysql, Mysql), theirs.map(::dialectOf))
    }
}
