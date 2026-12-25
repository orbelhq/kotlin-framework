package com.orbelhq.orbel.database

import com.mysql.cj.conf.PropertySet
import com.mysql.cj.protocol.StandardSocketFactory
import java.io.FilterInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

/** Counts what a query receives: a driver keeps all of its rows before it gives the first one. */
private class CountedStream(
    source: InputStream,
) : FilterInputStream(source) {
    override fun read(): Int = super.read().also { byte -> if (byte >= 0) countReceived(1) }

    override fun read(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ): Int = super.read(bytes, offset, length).also { size -> if (size > 0) countReceived(size) }
}

private class CountedSocket : Socket() {
    override fun getInputStream(): InputStream = CountedStream(super.getInputStream())
}

/** The sockets of PostgreSQL, whose driver makes this class from its name. */
internal class PostgresSockets : SocketFactory() {
    override fun createSocket(): Socket = CountedSocket()

    override fun createSocket(
        host: String,
        port: Int,
    ): Socket = connected(InetSocketAddress(host, port), null)

    override fun createSocket(
        host: String,
        port: Int,
        localHost: InetAddress,
        localPort: Int,
    ): Socket = connected(InetSocketAddress(host, port), InetSocketAddress(localHost, localPort))

    override fun createSocket(
        host: InetAddress,
        port: Int,
    ): Socket = connected(InetSocketAddress(host, port), null)

    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int,
    ): Socket = connected(InetSocketAddress(address, port), InetSocketAddress(localAddress, localPort))

    private fun connected(
        server: InetSocketAddress,
        local: InetSocketAddress?,
    ): Socket =
        CountedSocket().apply {
            bind(local)
            connect(server)
        }
}

/** The name of [MysqlSockets]: the class itself needs the driver, that a project may lack. */
internal const val MYSQL_SOCKETS: String = "com.orbelhq.orbel.database.MysqlSockets"

/** The sockets of MySQL, whose driver makes this class from its name. */
internal class MysqlSockets : StandardSocketFactory() {
    override fun createSocket(properties: PropertySet): Socket = CountedSocket()
}
