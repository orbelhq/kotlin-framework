package com.orbelhq.orbel.testing

import com.orbelhq.orbel.foundation.OrbelApi
import com.orbelhq.orbel.foundation.Server
import java.net.Socket

/** A connection that writes the bytes of HTTP itself, for what a client library would refuse to send. */
class Wire(
    port: Int,
) : AutoCloseable {
    private val socket = Socket("127.0.0.1", port).apply { soTimeout = 5_000 }
    private val input = socket.getInputStream().buffered()

    fun send(text: String): Wire = apply { socket.getOutputStream().write(text.replace("\n", "\r\n").toByteArray(Charsets.ISO_8859_1)) }

    /** The status line and the headers of the next answer, then its body. */
    fun read(): Pair<String, String> {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val byte = input.read()
            check(byte >= 0) { "The server closed after \"$head\"." }
            head.append(byte.toChar())
        }
        val size =
            Regex("(?i)content-length: (\\d+)")
                .find(head)
                ?.groupValues
                ?.get(1)
                ?.toInt() ?: 0
        return head.toString() to input.readNBytes(size).decodeToString()
    }

    fun status(): Int = read().first.split(' ')[1].toInt()

    fun isClosed(): Boolean = input.read() < 0

    /** Leaves at once, as a client that crashes. */
    fun reset() {
        socket.setSoLinger(true, 0)
        socket.close()
    }

    override fun close(): Unit = socket.close()
}

/** Serves an API on a free port for the time of a test. */
fun serving(
    api: OrbelApi,
    test: suspend (Int, Server) -> Unit,
): Unit =
    waiting {
        val server = Server(api)
        val port = server.start()
        try {
            test(port, server)
        } finally {
            server.stop()
        }
    }
