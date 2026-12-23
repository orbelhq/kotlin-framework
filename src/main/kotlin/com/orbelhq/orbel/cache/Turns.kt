package com.orbelhq.orbel.cache

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** One turn at a time for each name. Nothing is left of a name that nobody waits for. */
internal class Turns {
    private class Queue {
        val mutex = Mutex()
        var users = 0
    }

    private val queues = ConcurrentHashMap<String, Queue>()

    suspend fun <R> wait(
        name: String,
        work: suspend () -> R,
    ): R {
        val queue = queues.compute(name) { _, held -> (held ?: Queue()).also { it.users += 1 } } ?: Queue()
        try {
            return queue.mutex.withLock { work() }
        } finally {
            queues.computeIfPresent(name) { _, held -> held.also { it.users -= 1 }.takeIf { it.users > 0 } }
        }
    }
}
