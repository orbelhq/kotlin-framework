package com.orbelhq.orbel.database

import kotlinx.coroutines.sync.Mutex
import java.sql.Connection
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** The connection that a coroutine and its children hold. One query at a time runs on it. */
internal class Held(
    key: CoroutineContext.Key<Held>,
    val connection: Connection,
    val isTransaction: Boolean,
) : AbstractCoroutineContextElement(key) {
    val turn = Mutex()

    @Volatile
    private var isCut = false

    /**
     * A part of the work is missing: a query was stopped in the middle, or a library rolled back. What the databases keep of
     * the transaction differs, so none commits it.
     */
    fun cut() {
        isCut = isTransaction
    }

    fun requireWhole(): Unit = check(!isCut) { "A query of this transaction was stopped or rolled back: nothing of it is stored." }
}
