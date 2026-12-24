package com.orbelhq.orbel.config

import java.net.InetAddress
import java.net.UnknownHostException

private const val BYTE = """(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)"""

private val writtenAddress = Regex("""$BYTE(\.$BYTE){3}|[\da-fA-F:.]*:[\da-fA-F:.]*""")

/** A server that listens on IPv6 too sees an IPv4 client as `::ffff:192.0.2.1`. */
private val mappedAddress = Regex("""^::ffff:(?=\d+\.)""", RegexOption.IGNORE_CASE)

/** The proxies in front of the API, the only ones whose `X-Forwarded-For` is believed: `10.0.0.0/8`. */
public class TrustedProxies(
    networks: List<String>,
) {
    private val networks = networks.map(::networkOf)

    /** The address of the client: the last one of `X-Forwarded-For` that is no trusted proxy, or the connection's. */
    public fun clientAddress(
        peer: String,
        forwardedFor: String?,
    ): String {
        val forwarded = forwardedFor.orEmpty().split(',').map(String::trim)
        val hops = (forwarded + peer).map(::unmapped)
        val client = hops.indexOfLast { !isTrusted(it) }.coerceAtLeast(0)
        // A hop that is no address was forged or cut: the proxy that reported it is the closest one known.
        return hops.drop(client).firstOrNull { bytesOf(it) != null }.orEmpty()
    }

    internal fun isTrusted(address: String): Boolean {
        val bytes = bytesOf(address)
        return bytes != null && networks.any { it.holds(bytes) }
    }
}

private fun unmapped(address: String): String = address.replace(mappedAddress, "")

/** The bytes of a written address, `null` for a name: nothing here asks a DNS server. */
private fun bytesOf(address: String): ByteArray? =
    try {
        if (writtenAddress.matches(address)) InetAddress.getByName(address).address else null
    } catch (_: UnknownHostException) {
        null
    }

private class Network(
    private val address: ByteArray,
    private val prefix: Int,
) {
    fun holds(other: ByteArray): Boolean = other.size == address.size && (0 until prefix).all { bit(other, it) == bit(address, it) }

    private fun bit(
        bytes: ByteArray,
        index: Int,
    ): Int = bytes[index / Byte.SIZE_BITS].toInt() shr (Byte.SIZE_BITS - 1 - index % Byte.SIZE_BITS) and 1
}

private fun networkOf(written: String): Network {
    val address = bytesOf(written.substringBefore('/'))
    val widest = (address?.size ?: 0) * Byte.SIZE_BITS
    val prefix = if ('/' in written) written.substringAfter('/').toIntOrNull() else widest
    require(address != null && prefix in 0..widest && prefix != null) {
        "TRUSTED_PROXIES must list IP addresses or networks, not \"$written\"."
    }
    return Network(address, prefix)
}
