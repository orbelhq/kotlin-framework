package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.codec.httpDateOf
import com.orbelhq.orbel.http.Headers
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Request
import com.orbelhq.orbel.http.RequestBody
import com.orbelhq.orbel.http.Response
import com.orbelhq.orbel.http.isBodiless
import io.netty.buffer.Unpooled
import io.netty.handler.codec.http.DefaultFullHttpResponse
import io.netty.handler.codec.http.FullHttpResponse
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpObject
import io.netty.handler.codec.http.HttpRequest
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpUtil
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http.TooLongHttpHeaderException
import io.netty.handler.codec.http.TooLongHttpLineException
import kotlin.time.Clock

/**
 * The request of Orbel: the types of Netty stay in this package. Netty lets control characters of Latin-1 through in a
 * header, which no header holds.
 */
internal fun requestOf(
    head: HttpRequest,
    body: RequestBody,
): Request {
    val sent =
        head
            .headers()
            .iteratorAsString()
            .asSequence()
            .map { it.key to it.value }
    val headers =
        try {
            Headers(*sent.toList().toTypedArray())
        } catch (_: IllegalArgumentException) {
            throw HttpProblem(400, "A header of the request holds a character that no header has.")
        }
    return Request(head.method().name(), head.uri(), headers, body)
}

/** Whether a request has a body: the one that a `GET` sends is ignored (RFC 9110 §9.3.1). */
internal fun announcesBody(head: HttpRequest): Boolean = HttpUtil.isTransferEncodingChunked(head) || HttpUtil.getContentLength(head, 0L) > 0

/** The problem of a message that is not HTTP, `null` for one that is. */
internal fun malformed(message: HttpObject): HttpProblem? {
    val cause = message.decoderResult().cause() ?: return null
    return when (cause) {
        is TooLongHttpLineException -> HttpProblem(414, "The path of the request is too long.")
        is TooLongHttpHeaderException -> HttpProblem(431, "The headers of the request are too large.")
        else -> HttpProblem(400, "The request is not valid HTTP.")
    }
}

/** The bytes of a response, with their date (RFC 9110 §6.6.1). Their size is known: a `HEAD` says the one of its `GET`. */
internal fun messageOf(
    response: Response,
    isKept: Boolean,
): FullHttpResponse {
    val status = HttpResponseStatus.valueOf(response.status)
    val message = DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(response.body))
    message.headers().set(HttpHeaderNames.DATE, httpDateOf(Clock.System.now()))
    response.headers.entries.forEach { (name, value) -> message.headers().add(name, value) }
    if (!isBodiless(response.status) && "Content-Length" !in response.headers) {
        HttpUtil.setContentLength(message, response.body.size.toLong())
    }
    if (!isKept) message.headers().set(HttpHeaderNames.CONNECTION, "close")
    return message
}

/** Tells a client that asked first to send its body. */
internal fun goAhead(): FullHttpResponse = DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.CONTINUE)
