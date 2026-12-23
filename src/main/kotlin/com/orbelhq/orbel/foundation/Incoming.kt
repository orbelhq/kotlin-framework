package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.RequestBody
import io.netty.handler.codec.http.HttpContent
import io.netty.handler.codec.http.LastHttpContent
import kotlinx.coroutines.channels.Channel
import java.io.ByteArrayOutputStream

/** The body of a request on its way: each part is asked for once the one before is read, so memory holds one. */
internal class Incoming(
    /** Tells the client to send, and asks for the first part. */
    private val begin: () -> Unit,
    /** Asks for the next part, once a part was read. The connection knows whether there is one. */
    private val ask: () -> Unit,
) : RequestBody {
    private val parts = Channel<ByteArray>(Channel.UNLIMITED)

    /**
     * Whether the client sent the whole body. The rest of a body would hold the next request of the connection, whose
     * thread alone reads and writes this.
     */
    var isWhole: Boolean = false
        private set

    /** Takes a part, on the thread of the connection. */
    fun receive(content: HttpContent) {
        val problem = malformed(content)
        val bytes = ByteArray(content.content().readableBytes()).also(content.content()::readBytes)
        isWhole = content is LastHttpContent && problem == null
        parts.trySend(bytes)
        if (isWhole || problem != null) end(problem)
    }

    fun end(problem: HttpProblem?) {
        parts.close(problem)
    }

    override suspend fun read(limit: Int): ByteArray {
        val whole = ByteArrayOutputStream()
        begin()
        for (part in parts) {
            whole.write(part)
            if (whole.size() > limit) throw HttpProblem(413, "The request body is larger than $limit bytes.")
            ask()
        }
        return whole.toByteArray()
    }
}
