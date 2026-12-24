package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.ServerConfig
import com.orbelhq.orbel.log.Logger
import com.orbelhq.orbel.throttle.networkOf
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** The part of the connections that one client may take. */
private const val PART_OF_A_CLIENT = 4

/** The part of the memory that the bodies may take: reading one needs up to three times its size. */
private const val PART_OF_THE_BODIES = 8

/** A flood writes a line for this many refusals, not one for each. */
private const val REFUSALS_IN_A_LINE = 1_000

/**
 * What the clients together may take of the process: the connections, and the memory of the bodies. A flood is refused
 * before it fills them, as a process without memory never answers again.
 */
internal class Room(
    private val config: ServerConfig,
    private val logger: Logger,
    memory: Long = Runtime.getRuntime().maxMemory(),
) {
    private val mostOfAClient = maxOf(1, config.maxConnections / PART_OF_A_CLIENT)
    private val mostBytes = memory / PART_OF_THE_BODIES
    private val connections = AtomicLong()
    private val bytes = AtomicLong()
    private val refusals = AtomicLong()
    private val byClient = ConcurrentHashMap<String, Int>()

    /** Takes the place of a connection, unless there is none. A trusted proxy speaks for many clients. */
    fun enter(address: String): Boolean {
        val client = networkOf(address)
        val held = byClient.merge(client, 1, Int::plus) ?: 1
        val isAlone = held > mostOfAClient && !config.trustedProxies.isTrusted(address)
        val isIn = connections.incrementAndGet() <= config.maxConnections && !isAlone
        if (!isIn) refuse(address, held)
        return isIn
    }

    fun leave(address: String) {
        connections.decrementAndGet()
        byClient.computeIfPresent(networkOf(address)) { _, held -> (held - 1).takeIf { it > 0 } }
    }

    private fun refuse(
        address: String,
        held: Int,
    ) {
        leave(address)
        if (refusals.getAndIncrement() % REFUSALS_IN_A_LINE == 0L) {
            logger.warn("connection refused: MAX_CONNECTIONS", "address" to address, "held" to held, "most" to mostOfAClient)
        }
    }

    /** Takes the memory of a part of a body, unless there is none. */
    fun take(size: Int): Boolean {
        val isIn = bytes.addAndGet(size.toLong()) <= mostBytes
        if (!isIn) give(size.toLong())
        return isIn
    }

    fun give(size: Long) {
        bytes.addAndGet(-size)
    }
}
