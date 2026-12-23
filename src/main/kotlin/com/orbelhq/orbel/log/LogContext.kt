package com.orbelhq.orbel.log

import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The fields that every line of a request carries, kept in its coroutine: whatever thread the request goes on, a line
 * has the id of its own request and never the one of another.
 */
public class LogContext(
    private val fields: Map<String, String>,
) : AbstractCoroutineContextElement(LogContext),
    ThreadContextElement<Map<String, String>> {
    override fun updateThreadContext(context: CoroutineContext): Map<String, String> = current().also { written.set(fields) }

    override fun restoreThreadContext(
        context: CoroutineContext,
        oldState: Map<String, String>,
    ): Unit = written.set(oldState)

    public companion object Key : CoroutineContext.Key<LogContext> {
        private val written = ThreadLocal.withInitial { emptyMap<String, String>() }

        /** The fields of the request that this thread is answering, none out of a request. */
        public fun current(): Map<String, String> = written.get()
    }
}
