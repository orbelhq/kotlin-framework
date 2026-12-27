package com.orbelhq.orbel.database

import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** The part of the memory that what is read of the databases may take: an answer takes several times the size of its rows. */
private const val PART_OF_THE_ROWS = 8

/** A part of the memory that many share. */
internal class Share(
    private val most: Long,
) {
    private val held = AtomicLong()

    /** Takes the memory, unless there is none. */
    fun take(size: Long): Boolean {
        val before = held.getAndUpdate { if (it + size <= most) it + size else it }
        return before + size <= most
    }

    fun give(size: Long) {
        held.addAndGet(-size)
    }
}

/** What the requests in flight may read of the databases together. */
internal fun shareOfTheRows(memory: Long = Runtime.getRuntime().maxMemory()): Share = Share(memory / PART_OF_THE_ROWS)

/** No room is left for what a query reads. It may have written too. */
internal class TooMuchToRead :
    IOException("The requests in flight read more than their part of the memory: read less at once, or give more.")

/** Whether an error comes from the memory that ran out. */
internal fun isFull(error: Throwable): Boolean = generateSequence(error) { it.cause }.any { it is TooMuchToRead }

/** What the query of a thread received, while it runs. */
private val received = ThreadLocal<Weight?>()

/** Counts what the network gave to the query of this thread. A commit, a stop or a new connection is no query. */
internal fun countReceived(size: Int) {
    received.get()?.take(size.toLong())
}

/** What a request holds of the share, from its first query until its answer is sent. */
internal class Weight(
    private val share: Share,
) : AbstractCoroutineContextElement(Weight) {
    private val held = AtomicLong()

    fun take(size: Long) {
        if (!share.take(size)) throw TooMuchToRead()
        held.addAndGet(size)
    }

    /** Whether an answer of this size has room. It is made of the rows, which are counted already. */
    fun holds(size: Long): Boolean {
        val more = maxOf(0, size - held.get())
        return share.take(more).also { isIn -> if (isIn) held.addAndGet(more) }
    }

    /** Runs a query. The driver keeps what it receives until the end of it, beside the rows that are made of it. */
    fun <R> receiving(work: () -> R): R {
        val buffer = Weight(share)
        try {
            return buffer.keeping(work)
        } finally {
            buffer.free()
        }
    }

    /** Runs the queries of a library, whose rows nobody else counts: what the driver receives stands for them. */
    fun <R> keeping(work: () -> R): R {
        received.set(this)
        try {
            return work()
        } finally {
            received.remove()
        }
    }

    fun free() {
        share.give(held.getAndSet(0))
    }

    companion object Key : CoroutineContext.Key<Weight> {
        /** For what must answer when the memory is full. */
        fun unbounded(): Weight = Weight(Share(Long.MAX_VALUE))
    }
}
