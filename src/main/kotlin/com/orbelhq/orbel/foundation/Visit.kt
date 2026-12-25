package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.database.Weight
import io.netty.handler.codec.http.HttpRequest
import io.netty.handler.codec.http.HttpUtil
import kotlinx.coroutines.Job
import java.util.concurrent.Future

/** Whether a request changes nothing. */
internal fun isRead(head: HttpRequest): Boolean = head.method().name() in setOf("GET", "HEAD")

/** Whom an answer goes to, and what follows it. */
internal class Visit(
    val head: HttpRequest,
    val body: Incoming?,
    /** What the request reads of the database, and its answer, which waits in memory for a client that reads slowly. */
    val weight: Weight,
) {
    /** What the log says of the request: a query may hold a secret. */
    val path: String = head.uri().substringBefore('?')

    var job: Job? = null

    /** What cuts the answer that comes too late. */
    var alarm: Future<*>? = null

    /** Whether another request may follow: the rest of a body that nothing read would be in its way. */
    fun isKept(): Boolean = HttpUtil.isKeepAlive(head) && body?.isWhole ?: !announcesBody(head)
}
