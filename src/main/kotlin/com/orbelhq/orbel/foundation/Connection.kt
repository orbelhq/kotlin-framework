package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.http.emptyRequestBody
import com.orbelhq.orbel.http.problemResponse
import io.netty.channel.ChannelFutureListener
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import io.netty.handler.codec.http.HttpContent
import io.netty.handler.codec.http.HttpObject
import io.netty.handler.codec.http.HttpRequest
import io.netty.handler.codec.http.HttpUtil
import io.netty.util.ReferenceCountUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit

/** Tells a connection that the server stops: it closes at once, or after its answer. */
internal object Drain

/** What the connections of a server share. */
internal class Service(
    val api: OrbelApi,
    val scope: CoroutineScope,
) {
    val arrival = Arrival(api.config)
    val timeouts = api.config.server.timeouts
    val logger = api.config.logger
    val room = Room(api.config.server, logger)
}

/**
 * One connection: it reads a request, answers it, then reads the next one. Everything runs on its thread, except the
 * handlers, which a client that leaves cancels.
 */
internal class Connection(
    private val service: Service,
    private val clocks: Clocks,
) : ChannelInboundHandlerAdapter() {
    private var visit: Visit? = null

    /** The request that came before the answer of the one before it. */
    private var early: HttpRequest? = null
    private var isDraining = false

    /** Whether a message was asked for, and did not come yet. */
    private var isAsking = false

    override fun channelActive(context: ChannelHandlerContext) {
        ask(context)
    }

    private fun ask(context: ChannelHandlerContext) {
        isAsking = true
        context.read()
    }

    /** What came from the network did not hold a whole message: Netty forgets what was asked, so it is asked again. */
    override fun channelReadComplete(context: ChannelHandlerContext) {
        if (isAsking) context.read()
    }

    override fun channelRead(
        context: ChannelHandlerContext,
        message: Any,
    ) {
        isAsking = false
        try {
            if (message is HttpRequest) receive(context, message)
            if (message is HttpContent) receive(context, message)
        } finally {
            ReferenceCountUtil.release(message)
        }
    }

    private fun receive(
        context: ChannelHandlerContext,
        head: HttpRequest,
    ) {
        if (visit == null) serve(context, head) else early = head
    }

    private fun receive(
        context: ChannelHandlerContext,
        content: HttpContent,
    ) {
        val body = visit?.body
        if (body == null || body.isWhole) return watch(context)
        body.receive(content)
        if (!body.isWhole) return
        clocks.stop()
        watch(context)
    }

    /** Reads on, to know of a client that leaves while its request runs, or for the next request. */
    private fun watch(context: ChannelHandlerContext) {
        if (early == null) ask(context)
    }

    private fun serve(
        context: ChannelHandlerContext,
        head: HttpRequest,
    ) {
        clocks.stop()
        val problem = malformed(head as HttpObject)
        if (problem != null) return refuse(context, problem)
        val hasBody = announcesBody(head) && !isRead(head)
        val body = if (hasBody) incoming(context, head) else null
        val current = Visit(head, body, service.api.weigh())
        visit = current
        current.job = service.scope.launch { answer(context, current) }
        cutLater(context, current)
        if (!announcesBody(head)) ask(context)
    }

    /** The handler reads the body from its own thread, and the connection belongs to this one. */
    private fun incoming(
        context: ChannelHandlerContext,
        head: HttpRequest,
    ): Incoming {
        val thread = context.executor()
        return Incoming(begin = { thread.execute { begin(context, head) } }, ask = { thread.execute { askForBody(context) } }, service.room)
    }

    /** A client that asks first sends nothing before this answer (RFC 9110 §10.1.1). */
    private fun begin(
        context: ChannelHandlerContext,
        head: HttpRequest,
    ) {
        clocks.awaitBody(context)
        if (HttpUtil.is100ContinueExpected(head)) context.writeAndFlush(goAhead())
        ask(context)
    }

    /** One message too many would be the next request, which came with the end of this one. */
    private fun askForBody(context: ChannelHandlerContext) {
        if (visit?.body?.isWhole == false) ask(context)
    }

    private suspend fun answer(
        context: ChannelHandlerContext,
        current: Visit,
    ) {
        val response =
            try {
                respond(context, current)
            } catch (error: CancellationException) {
                service.logger.debug("request cancelled", "path" to current.path)
                throw error
            } catch (error: Throwable) {
                // The API answers its own errors: this one came out of what surrounds them, such as the access log.
                service.logger.error("no answer", "error" to error, "path" to current.path)
                problemResponse(HttpProblem(500, ""))
            }
        context.executor().execute { send(context, current, response) }
    }

    /** `OPTIONS *` is a ping of the server: it reaches neither the routes nor the log. */
    private suspend fun respond(
        context: ChannelHandlerContext,
        current: Visit,
    ): Response {
        if (current.head.method().name() == "OPTIONS" && current.head.uri() == "*") return Response(204)
        val request =
            try {
                service.arrival.admit(requestOf(current.head, current.body ?: emptyRequestBody))
            } catch (problem: HttpProblem) {
                return problemResponse(problem)
            }
        val peer = context.channel().remoteAddress() as? InetSocketAddress
        return service.api.answer(request, peer?.address?.hostAddress.orEmpty(), current.weight)
    }

    /** The answer that comes later than `WRITE_TIMEOUT` is cut, never ended as if it were whole. */
    private fun cutLater(
        context: ChannelHandlerContext,
        current: Visit,
    ) {
        val time = service.timeouts.write.inWholeMilliseconds
        val cut = {
            service.logger.warn("response cut after WRITE_TIMEOUT", "path" to current.path)
            context.close()
        }
        current.alarm = context.executor().schedule(cut, time, TimeUnit.MILLISECONDS)
    }

    private fun send(
        context: ChannelHandlerContext,
        current: Visit,
        response: Response,
    ) {
        // The client left while the answer was on its way here.
        if (visit !== current) return
        val isKept = current.isKept() && !isDraining
        clocks.stop()
        context.writeAndFlush(messageOf(fitting(current, response), isKept)).addListener { sent ->
            leave()
            if (isKept && sent.isSuccess) next(context) else context.close()
        }
    }

    /** The answer, unless the memory has no room for it until the client has read it. */
    private fun fitting(
        current: Visit,
        response: Response,
    ): Response {
        if (current.weight.holds(response.body.size.toLong())) return response
        service.logger.warn("response refused: no memory left", "path" to current.path)
        return problemResponse(full(isRead(current.head)))
    }

    private fun next(context: ChannelHandlerContext) {
        val waiting = early
        early = null
        when {
            waiting != null -> serve(context, waiting)
            isDraining -> context.close()
            else -> clocks.awaitRequest(context)
        }
    }

    private fun refuse(
        context: ChannelHandlerContext,
        problem: HttpProblem,
    ) {
        context.writeAndFlush(messageOf(problemResponse(problem), isKept = false)).addListener(ChannelFutureListener.CLOSE)
    }

    override fun userEventTriggered(
        context: ChannelHandlerContext,
        event: Any,
    ) {
        when (event) {
            is Late -> late(context, event.wait)
            is Drain -> drain(context)
        }
    }

    private fun late(
        context: ChannelHandlerContext,
        wait: Wait,
    ) {
        val problem = HttpProblem(408, "The request took too long to arrive.")
        when (wait) {
            Wait.HEADERS -> refuse(context, problem)
            Wait.BODY -> visit?.body?.end(problem)
            else -> context.close()
        }
    }

    private fun drain(context: ChannelHandlerContext) {
        isDraining = true
        if (visit == null) context.close()
    }

    override fun channelInactive(context: ChannelHandlerContext) {
        clocks.stop()
        visit?.job?.cancel()
        leave()
    }

    private fun leave() {
        val current = visit ?: return
        visit = null
        current.alarm?.cancel(false)
        current.body?.free()
        // The query of a client that left still reads, until it stops.
        current.job?.invokeOnCompletion { current.weight.free() }
    }

    /** The network broke, or the client did not speak HTTP: nobody is there to read an answer. */
    override fun exceptionCaught(
        context: ChannelHandlerContext,
        cause: Throwable,
    ) {
        service.logger.debug("connection closed", "error" to cause)
        context.close()
    }
}
