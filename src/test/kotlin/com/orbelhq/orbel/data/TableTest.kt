package com.orbelhq.orbel.data

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.database.Outage
import com.orbelhq.orbel.database.Sqlite
import com.orbelhq.orbel.domain.MissingRow
import com.orbelhq.orbel.domain.Refusal
import com.orbelhq.orbel.domain.TakenValue
import com.orbelhq.orbel.domain.WriteConflict
import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.foundation.WrongApp
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.emptyFile
import com.orbelhq.orbel.testing.onEach
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@JvmInline
@Serializable
value class BookId(
    val value: Long,
)

@Serializable
enum class Shelf { FICTION, SCIENCE }

@Serializable
data class Book(
    val title: String,
    val shelf: Shelf = Shelf.FICTION,
    val unitPrice: Double = 1.5,
    val isRead: Boolean = false,
    val tags: List<String> = emptyList(),
    val soldAt: Instant? = null,
    val isbn: String? = null,
    val version: Long = 1,
    val id: BookId = BookId(0),
)

@Serializable
data class Note(
    val id: Uuid,
    val body: String,
)

@Serializable
data class Nameless(
    val name: String,
)

private suspend fun booksOf(database: Database): Table<Book, BookId> {
    val dialect = database.dialect
    database.execute(
        "CREATE TABLE books (id ${dialect.idType()}, title VARCHAR(90) NOT NULL, shelf VARCHAR(9) NOT NULL, " +
            "unit_price DECIMAL(9, 2) NOT NULL, is_read BOOLEAN NOT NULL, tags ${dialect.longTextType()} NOT NULL, " +
            "sold_at ${dialect.timeType()}, isbn VARCHAR(20) UNIQUE, version INTEGER NOT NULL, forgotten INTEGER)",
    )
    return appOf(database).table("books", Book::isbn)
}

private fun appOf(database: Database) = OrbelApp(Config(database = database.config, logger = Journal()))

class TableTest {
    private val dune = Book("Dune", Shelf.SCIENCE, 12.25, true, listOf("a", "é"), Instant.parse("2026-12-31T20:00:00.123Z"), "1")

    @TestFactory
    fun `gives back the row that it stored, with its number`() =
        onEach { database ->
            val books = booksOf(database)
            val stored = books.create(dune)
            assertEquals(dune.copy(id = BookId(1)), stored)
            assertEquals(stored, books.find(BookId(1)))
            assertEquals(Book("Emma", id = BookId(2)), books.create(Book("Emma")))
            assertEquals(mapOf(BookId(1) to stored), books.findMany(listOf(BookId(1), BookId(1), BookId(9))))
            assertEquals(emptyMap(), books.findMany(emptyList()))
            assertEquals("Nothing in books has the id 9.", assertFailsWith<MissingRow> { books.find(BookId(9)) }.message)
        }

    @OptIn(ExperimentalUuidApi::class)
    @TestFactory
    fun `keeps the text that a domain gives as an id`() =
        onEach { database ->
            database.execute("CREATE TABLE notes (id VARCHAR(36) PRIMARY KEY, body TEXT NOT NULL)")
            val notes = appOf(database).table<Note, Uuid>("notes")
            val note = Note(Uuid.random(), "One")
            assertEquals(note, notes.create(note))
            assertEquals("The id field is already taken.", assertFailsWith<TakenValue> { notes.create(note) }.message)
            assertEquals("Two", notes.update(note.id) { it.copy(body = "Two") }.body)
            notes.delete(note.id)
            assertFailsWith<MissingRow> { notes.delete(note.id) }
        }

    @TestFactory
    fun `reads one page of the rows that a selection keeps`() =
        onEach { database ->
            val books = booksOf(database)
            listOf("C", "A", "B", "A").forEach { books.create(Book(it, soldAt = dune.soldAt.takeIf { _ -> it == "B" })) }
            val first = books.paginate(PageRequest(1, 3)) { sort("title") }
            assertEquals(listOf("A", "A", "B") to 4L, first.rows.map { it.title } to first.meta.total)
            assertEquals(listOf(2L, 4L), first.rows.take(2).map { it.id.value })
            assertEquals(listOf("C"), books.paginate(PageRequest(2, 3)) { sort("title") }.rows.map { it.title })
            val past = books.paginate(PageRequest(3, 3))
            assertEquals(emptyList<Book>() to 4L, past.rows to past.meta.total)
            assertEquals("C", books.first { sort("-title") }?.title)
            assertEquals(4, books.paginate(PageRequest()).rows.size)
            assertFailsWith<IllegalArgumentException> { books.paginate(PageRequest()) { sort("secret") } }
        }

    @TestFactory
    fun `keeps the rows whose fields hold a value`() =
        onEach { database ->
            val books = booksOf(database)
            books.create(dune)
            books.create(Book("Emma"))

            suspend fun titles(select: Selection<Book>.() -> Unit) = books.paginate(PageRequest(), select).rows.map { it.title }
            assertEquals(listOf("Dune"), titles { Book::shelf eq Shelf.SCIENCE })
            assertEquals(listOf("Dune"), titles { Book::soldAt eq dune.soldAt })
            assertEquals(listOf("Emma"), titles { Book::isbn eq null })
            assertEquals(listOf("Emma"), titles { Book::isRead eq false })
            assertEquals(listOf("Emma"), titles { Book::id eqIfSent BookId(2) })
            assertEquals(listOf("Dune", "Emma"), titles { Book::isbn eqIfSent null })
            assertNull(books.first { Book::title eq "None" })
        }

    @TestFactory
    fun `changes a row by a rule that may say no`() =
        onEach { database ->
            val books = booksOf(database)
            val id = books.create(dune).id
            val sold = books.change<String>(id) { Changed.To(it.copy(soldAt = null, tags = listOf("b"))) }
            assertEquals(Changed.To(dune.copy(soldAt = null, tags = listOf("b"), id = id)), sold)
            assertEquals(Changed.Refused("closed"), books.change(id) { Changed.Refused("closed") })
            assertIs<Changed.Missing>(books.change<String>(BookId(9)) { Changed.To(it) })
            assertFailsWith<Refusal> { books.change<String>(id, { throw Refusal("no") }) { Changed.To(it.copy(title = "X")) } }
            assertEquals("Dune", books.update(id) { it }.title)
            assertFailsWith<MissingRow> { books.update(BookId(9)) { it } }
            assertFailsWith<IllegalArgumentException> { books.update(id) { it.copy(id = BookId(7)) } }
            assertFailsWith<Refusal> { books.delete(id) { throw Refusal("no") } }
            assertEquals(1, books.paginate(PageRequest()).meta.total)
        }

    @TestFactory
    fun `lets no two changes start from the same row`() =
        onEach { database ->
            val books = booksOf(database)
            val id = books.create(dune).id
            withContext(Dispatchers.Default) {
                List(30) { async { books.update(id) { it.copy(version = it.version + 1) } } }.awaitAll()
            }
            assertEquals(31, books.find(id).version)
        }

    @TestFactory
    fun `names the unique field that another row holds`() =
        onEach { database ->
            val books = booksOf(database)
            books.create(dune)
            val other = books.create(Book("Emma", isbn = "2"))
            assertEquals("isbn", assertFailsWith<TakenValue> { books.create(dune) }.field)
            assertEquals("isbn", assertFailsWith<TakenValue> { books.update(other.id) { it.copy(isbn = "1") } }.field)
            assertEquals("2", books.update(other.id) { it.copy(isbn = "2", title = "Emma 2") }.isbn)
            val results =
                withContext(Dispatchers.Default) {
                    List(20) { async { refusalOf { books.create(Book("New", isbn = "3")) } } }.awaitAll()
                }
            assertEquals(1, results.count { it == null })
        }

    private suspend fun refusalOf(write: suspend () -> Unit): TakenValue? =
        try {
            write()
            null
        } catch (error: TakenValue) {
            error
        }

    @TestFactory
    fun `answers a conflict that no field of the class explains`() =
        onEach { database ->
            val books = booksOf(database)
            books.create(dune)
            val app = appOf(database)
            val unnamed = app.table<Book, BookId>("books")
            assertFailsWith<WriteConflict> { unnamed.create(dune) }
            assertFailsWith<WriteConflict> { app.database.transaction { unnamed.create(dune) } }
            app.database.close()
        }

    @TestFactory
    fun `gives back the row as it is stored after a change that another request made meanwhile`() =
        onEach { database ->
            // Another request cannot write in SQLite during a transaction.
            if (database.dialect == Sqlite) return@onEach
            val id = booksOf(database).create(Book("A")).id
            val app = appOf(database)
            val books = app.table<Book, BookId>("books")

            suspend fun changeAfterAnother() =
                app.database.transaction {
                    books.find(id)
                    database.execute("UPDATE books SET title = 'B' WHERE id = ?", id.value)
                    books.update(id) { it }.title
                }
            if ("MariaDB" in database.query("SELECT VERSION() AS version") { it.text("version") }.single()) {
                // It refuses the change instead: the client sends its request again.
                assertEquals(Outage.BUSY, app.database.outageOf(assertFails { changeAfterAnother() }))
            } else {
                assertEquals("B", changeAfterAnother())
            }
            app.build().close()
        }

    @TestFactory
    fun `reads its rows while a migration adds a column`() =
        onEach { database ->
            val id = booksOf(database).create(Book("A")).id
            val app = appOf(database)
            val books = app.table<Book, BookId>("books")
            // Enough reads for a server to keep the plan of the query.
            repeat(10) { books.update(id) { it } }
            database.execute("ALTER TABLE books ADD COLUMN pages INTEGER")
            assertEquals("A", books.update(id) { it }.title)
            app.build().close()
        }
}

class ModelTest {
    @Test
    fun `refuses at the start a class that no table holds`() {
        val app = OrbelApp(Config(database = emptyFile()))
        app.table<Nameless, Long>("names")
        app.table<Book, String>("books")
        app.table<Page<Int>, Long>("pages")
        assertEquals(
            listOf(
                "app.table: names: its class has no property id.",
                "app.table: books: its id has another type than the one of the table.",
                "app.table: pages: its class has no property id.",
            ),
            assertFailsWith<WrongApp> { app.build() }.mistakes,
        )
    }

    @Test
    fun `says which row does not fit its class`() =
        waiting {
            Database(emptyFile()).use { database ->
                val books = booksOf(database)
                database.execute("INSERT INTO books VALUES (1, 'A', 'NONE', 1, 0, '[]', NULL, NULL, 1, NULL)")
                val error = assertFailsWith<IllegalStateException> { books.find(BookId(1)) }
                assertEquals("The row 1 of books does not fit its class: ", error.message?.take(43))
            }
        }

    @Test
    fun `gives its default to a property whose column is empty`() =
        waiting {
            Database(emptyFile()).use { database ->
                database.execute("CREATE TABLE books (id INTEGER, title TEXT, shelf, unit_price, is_read, tags, sold_at, isbn, version)")
                database.execute("INSERT INTO books (id, title) VALUES (1, 'A')")
                assertEquals(Book("A", id = BookId(1)), appOf(database).table<Book, BookId>("books").find(BookId(1)))
            }
        }
}
