package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.log.Logger
import io.netty.bootstrap.ServerBootstrap
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.MultiThreadIoEventLoopGroup
import io.netty.channel.group.DefaultChannelGroup
import io.netty.channel.nio.NioIoHandler
import io.netty.channel.socket.SocketChannel
import io.netty.channel.socket.nio.NioServerSocketChannel
import io.netty.handler.codec.http.HttpServerCodec
import io.netty.handler.flow.FlowControlHandler
import io.netty.util.concurrent.Future
import io.netty.util.concurrent.GlobalEventExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/** The server of an API, over HTTP/1.1. A proxy in front of it speaks TLS and HTTP/2. */
public class Server(
    private val api: OrbelApi,
) {
    private val config = api.config
    private val threads = MultiThreadIoEventLoopGroup(NioIoHandler.newFactory())
    private val connections = DefaultChannelGroup(GlobalEventExecutor.INSTANCE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Checks what the API needs, then listens. Gives the port, which the setting 0 lets the system choose. */
    public suspend fun start(): Int {
        val (host, port) = config.server
        api.open()
        val listening = bootstrap().bind(host, port).also { it.done() }.channel()
        connections.add(listening)
        val address = listening.localAddress() as InetSocketAddress
        config.logger.info("serving", "url" to "http://$host:${address.port}")
        if (config.debug && !isLoopback(host)) {
            config.logger.warn("APP_DEBUG shows /openapi.json and the internal errors to every network: turn it off.")
        }
        scope.launch { pruneEvery(1.hours, config.logger, api::prune) }
        return address.port
    }

    /** Stops listening, lets the requests in flight finish for `SHUTDOWN_TIMEOUT`, then closes the API. */
    public suspend fun stop() {
        config.logger.info("shutting down")
        connections.filterIsInstance<NioServerSocketChannel>().forEach { it.close().done() }
        connections.forEach { it.pipeline().fireUserEventTriggered(Drain) }
        withTimeoutOrNull(config.server.timeouts.shutdown) { connections.newCloseFuture().done() }
        connections.close().done()
        scope.cancel()
        threads.shutdownGracefully(0, 1, TimeUnit.SECONDS).done()
        api.close()
    }

    private fun bootstrap(): ServerBootstrap {
        val service = Service(api, scope)
        return ServerBootstrap()
            .group(threads)
            .channel(NioServerSocketChannel::class.java)
            .childOption(ChannelOption.AUTO_READ, false)
            .childHandler(
                object : ChannelInitializer<SocketChannel>() {
                    override fun initChannel(channel: SocketChannel) {
                        if (!hasRoom(service.room, channel)) return
                        val clocks = Clocks(config.server.timeouts)
                        connections.add(channel)
                        channel.pipeline().addLast(clocks, HttpServerCodec(), FlowControlHandler(), Connection(service, clocks))
                    }
                },
            )
    }
}

/** Keeps a place for a connection until it closes, or closes it at once. */
private fun hasRoom(
    room: Room,
    channel: SocketChannel,
): Boolean {
    // A client that already left has no address.
    val address = channel.remoteAddress()?.address?.hostAddress
    val isIn = address != null && room.enter(address)
    if (isIn) channel.closeFuture().addListener { room.leave(address) } else channel.close()
    return isIn
}

/** Removes what has expired, again and again. A failure is a warning: the API still answers. */
internal suspend fun pruneEvery(
    pause: Duration,
    logger: Logger,
    prune: suspend () -> Unit,
) {
    while (true) {
        delay(pause)
        try {
            prune()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logger.warn("what has expired cannot be removed", "error" to error)
        }
    }
}

/** Waits for Netty without holding a thread. */
private suspend fun Future<*>.done(): Unit =
    suspendCancellableCoroutine { waiting ->
        addListener { if (it.isSuccess) waiting.resume(Unit) else waiting.resumeWithException(it.cause()) }
    }
