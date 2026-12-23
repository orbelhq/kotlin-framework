package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Timeouts
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.time.Duration

/** What a connection waits for. */
internal enum class Wait {
    /** The first byte of a request. */
    REQUEST,

    /** The rest of its headers. */
    HEADERS,

    /** Its body. */
    BODY,

    /** Nothing: the handler works. */
    NOTHING,
}

/** The time ran out while the client was sending a request. */
internal data class Late(
    val wait: Wait,
)

/**
 * Bounds what a connection waits for, so that a slow client cannot hold one forever. It reads the bytes before the
 * decoder, which says nothing of a request that is half there.
 */
internal class Clocks(
    private val timeouts: Timeouts,
) : ChannelInboundHandlerAdapter() {
    private var wait = Wait.NOTHING
    private var alarm: Future<*>? = null

    override fun channelActive(context: ChannelHandlerContext) {
        // A client that connects and says nothing has the time of the headers, not the one between two requests.
        start(context, Wait.REQUEST, minOf(timeouts.readHeader, timeouts.idle))
        context.fireChannelActive()
    }

    override fun channelRead(
        context: ChannelHandlerContext,
        message: Any,
    ) {
        if (wait == Wait.REQUEST) start(context, Wait.HEADERS, minOf(timeouts.readHeader, timeouts.read))
        context.fireChannelRead(message)
    }

    fun awaitRequest(context: ChannelHandlerContext): Unit = start(context, Wait.REQUEST, timeouts.idle)

    fun awaitBody(context: ChannelHandlerContext): Unit = start(context, Wait.BODY, timeouts.read)

    fun stop() {
        alarm?.cancel(false)
        wait = Wait.NOTHING
    }

    private fun start(
        context: ChannelHandlerContext,
        next: Wait,
        time: Duration,
    ) {
        stop()
        wait = next
        val own = context.pipeline().context(this)
        val ring = { own.fireUserEventTriggered(Late(next)) }
        alarm = context.executor().schedule(ring, time.inWholeMilliseconds, TimeUnit.MILLISECONDS)
    }
}
