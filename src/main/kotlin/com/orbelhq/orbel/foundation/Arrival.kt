package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.http.HttpProblem
import com.orbelhq.orbel.http.Request

/** The Host header is a name or an address, with a port: anything else could name another resource. */
private val hostPattern = Regex("""([\w.-]+|\[[\da-fA-F:.]+\])(:\d{1,5})?""")

/** A client may name the whole URL, as for a proxy: its host then counts, and not the header (RFC 9112 §3.2.2). */
private val absoluteTarget = Regex("""^https?://([^/?]*)""", RegexOption.IGNORE_CASE)

/** A part `.` or `..`, encoded or not, and a `\`: a proxy would have checked another path than the one served. */
private val ambiguousPath = Regex("""[^?]*(\\|/(\.|%2e){1,2}([/?]|$)).*""", RegexOption.IGNORE_CASE)

/** What a load balancer calls by the address of the instance. */
private val probes = setOf(OrbelApi.HEALTH, OrbelApi.READY)

private val port = Regex("""(?<=[^:]):\d+$""")

private val loopback = Regex("""localhost|127(\.\d{1,3}){3}|::1""")

/** Whether a host is this computer: `localhost` or a loopback address. */
internal fun isLoopback(host: String): Boolean = loopback.matches(nameOf(host))

/** `[::1]:8000` and `API.example.com:80` as the settings write them: `::1`, `api.example.com`. */
private fun nameOf(host: String): String = host.replace(port, "").trim('[', ']').lowercase()

/** What a request says of the server that it wants, before any route. */
internal class Arrival(
    private val config: Config,
) {
    private val hosts = config.server.hosts.map(::nameOf)

    /** The request with its path alone as its target. Throws the problem of one that no route may see. */
    fun admit(received: Request): Request {
        val request = received.copy(target = pathOf(received.target))
        refusalOf(received, request)?.let { throw it }
        return request
    }

    private fun refusalOf(
        received: Request,
        request: Request,
    ): HttpProblem? {
        val host = hostOf(received)
        val isValid = host != null && request.target.startsWith('/')
        return when {
            received.method == "TRACE" -> HttpProblem(501, "The API does not answer TRACE.")
            !isValid -> HttpProblem(400, "The Host header or the path is not valid.")
            ambiguousPath.matches(request.target) -> HttpProblem(404, "No route matches \"${request.path}\".")
            !answers(request, host) -> HttpProblem(421, "This API does not answer this host.")
            else -> null
        }
    }

    /** Every request names one host: of two, a proxy could have checked one and the API read the other (RFC 9112 §3.2). */
    private fun hostOf(request: Request): String? {
        val named = absoluteTarget.find(request.target)?.groupValues?.get(1)
        val sent = request.headers.all("Host")
        val host = named ?: sent.firstOrNull()
        return host?.takeIf { sent.size < 2 && hostPattern.matches(it) }
    }

    /** A page whose DNS name was rebound to this computer could read an API in debug: the host is always checked there. */
    private fun answers(
        request: Request,
        host: String?,
    ): Boolean {
        val name = nameOf(host.orEmpty())
        val isOpen = !config.debug && hosts.isEmpty()
        return isOpen || request.path.removeSuffix("/") in probes || isLoopback(name) || name in hosts
    }
}

/** `http://localhost/users` as `/users`, and `http://localhost?a=b` as `/?a=b`. */
private fun pathOf(target: String): String {
    val path = target.replace(absoluteTarget, "")
    return if (path != target && !path.startsWith('/')) "/$path" else path
}
