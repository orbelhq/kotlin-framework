package com.orbelhq.orbel.data

import com.orbelhq.orbel.database.Database
import com.orbelhq.orbel.domain.MissingRow
import com.orbelhq.orbel.domain.TakenValue
import com.orbelhq.orbel.domain.WriteConflict
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The rows of a table, each one an immutable class with an `id`: a number that the table gives, for which a new row
 * says 0, or a text that its domain gives, such as a UUID.
 */
public class Table<T : Any, I : Any> internal constructor(
    database: Database,
    private val model: Model<T, I>,
    unique: List<String>,
) {
    private val rows = Rows(database, model)

    /** What no request could make right, for `app.build()`. */
    internal val mistakes: List<String> = model.mistakes.map { "app.table: ${model.table}: $it." }

    private val taken = (listOf("id") + unique).map { if (mistakes.isEmpty()) model.columnOf(it) else it }

    /** One page of the rows that the selection keeps. */
    public suspend fun paginate(
        page: PageRequest,
        select: Selection<T>.() -> Unit = {},
    ): Page<T> {
        val selection = Selection<T>().apply(select)
        val total = rows.count(selection)
        val isPastTheEnd = page.number > 1 && page.offset >= total
        return Page(if (isPastTheEnd) emptyList() else rows.select(selection, page).map { it.second }, page, total)
    }

    /** The first row that the selection keeps, `null` when there is none. */
    public suspend fun first(select: Selection<T>.() -> Unit): T? =
        rows.select(Selection<T>().apply(select), PageRequest(1, 1)).firstOrNull()?.second

    /** The row of the id. Throws a [MissingRow] when there is none. */
    public suspend fun find(id: I): T = findOrNull(id) ?: throw missing(id)

    public suspend fun findOrNull(id: I): T? = rows.find(listOf(id)).values.firstOrNull()

    /** The rows of the ids that exist, by id, in one read: the authors of a page of books. */
    public suspend fun findMany(ids: Collection<I>): Map<I, T> = rows.find(ids.toSet())

    /** Stores a new row, and gives it as it is stored. Throws a [TakenValue] when another row has a unique value of it. */
    public suspend fun create(row: T): T =
        retried {
            val fields = model.fieldsOf(row)
            checkFree(fields, null)
            stored(rows.insert(fields))
        }

    /**
     * Changes a row in one step, once `check` accepts it, such as the precondition of a request. Of two requests at
     * once, the second gets what the first stored: `users.update(id, { precondition.version(it.version) }) { it.copy(name = name) }`.
     */
    public suspend fun update(
        id: I,
        check: (T) -> Unit = {},
        change: (T) -> T,
    ): T =
        when (val changed = change<Nothing>(id, check) { Changed.To(change(it)) }) {
            is Changed.To -> changed.row
            else -> throw missing(id)
        }

    /**
     * Applies a rule that may say no as one step, and gives its decision: the row as it is stored, the error of the
     * rule, or that no row has the id. Neither `check` nor `rule` runs a query: each one says yes, no, or throws.
     */
    public suspend fun <E> change(
        id: I,
        check: (T) -> Unit = {},
        rule: (T) -> Changed<T, E>,
    ): Changed<T, E> =
        retried {
            val row = rows.hold(id)
            row?.let(check)
            val decision = row?.let(rule) ?: Changed.Missing
            if (row != null && decision is Changed.To) Changed.To(replace(row, decision.row, id)) else decision
        }

    /** Removes the row of the id, once `check` accepts it. Throws a [MissingRow] when there is none. */
    public suspend fun delete(
        id: I,
        check: (T) -> Unit = {},
    ): Unit =
        rows.write {
            check(rows.hold(id) ?: throw missing(id))
            rows.delete(id)
        }

    private suspend fun replace(
        row: T,
        next: T,
        id: I,
    ): T {
        val before = model.fieldsOf(row)
        val changed = model.fieldsOf(next).filter { (column, value) -> before[column] != value }
        require("id" !in changed) { "A row of ${model.table} keeps its id." }
        checkFree(changed, id)
        rows.update(id, changed)
        // MySQL gives to a plain read the rows of the start of the transaction: the one that is held may be newer.
        return rows.hold(id) ?: throw missing(id)
    }

    private suspend fun stored(id: JsonElement): T = rows.find(listOf(model.readId(id))).values.single()

    private suspend fun checkFree(
        fields: Fields,
        own: I?,
    ) {
        val given = fields.filter { (column, value) -> column in taken && value != JsonNull && !isNumbered(column, value) }
        val held = given.entries.firstOrNull { (column, value) -> isTaken(Selection.of(column, value), own) }
        if (held != null) throw TakenValue(held.key)
    }

    private suspend fun isTaken(
        selection: Selection<T>,
        own: I?,
    ): Boolean = rows.select(selection, PageRequest(1, 2)).any { (id, _) -> id != own }

    /**
     * Two requests that take a unique value at once both pass the check, and the database refuses the second, which
     * stored nothing. Run again, its check finds the value and names the field; another conflict is refused again. A
     * transaction that several changes share cannot go on after a refusal in PostgreSQL: its caller runs it again.
     */
    private suspend fun <R> retried(work: suspend () -> R): R =
        try {
            rows.write(work)
        } catch (error: WriteConflict) {
            if (rows.areShared()) throw error
            rows.write(work)
        }

    private fun missing(id: I) = MissingRow(model.table, model.idOf(id).jsonPrimitive.content)
}
