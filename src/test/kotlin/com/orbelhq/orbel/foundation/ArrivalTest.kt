package com.orbelhq.orbel.foundation

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.ServerConfig
import com.orbelhq.orbel.routing.Call
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.Wire
import com.orbelhq.orbel.testing.apiOf
import com.orbelhq.orbel.testing.serving
import kotlin.test.Test
import kotlin.test.assertEquals

class ArrivalTest {
    private fun configOf(vararg hosts: String) = Config(server = ServerConfig(port = 0, hosts = hosts.toList()), logger = Journal())

    private fun api(config: Config = configOf()) = apiOf(config) { get("/hello") { handle { _: Call -> "hello" } } }

    @Test
    fun `refuses what is no request of this API`() {
        val refused =
            mapOf(
                "NOT HTTP\n\n" to 400,
                "GET /${"a".repeat(5000)} HTTP/1.1\nHost: a\n\n" to 414,
                "GET / HTTP/1.1\nHost: a\nX: ${"a".repeat(9000)}\n\n" to 431,
                "GET / HTTP/1.1\nHost: a\nHost: b\n\n" to 400,
                "GET / HTTP/1.1\nHost: a b\n\n" to 400,
                "GET / HTTP/1.1\n\n" to 400,
                "GET / HTTP/1.1\nHost: a\nX: \u0085\n\n" to 400,
                "TRACE / HTTP/1.1\nHost: a\n\n" to 501,
                "GET /v1/%2e%2E/hello HTTP/1.1\nHost: a\n\n" to 404,
                "OPTIONS * HTTP/1.1\nHost: a\n\n" to 204,
                "GET http://localhost/v1/hello HTTP/1.1\nHost: a\n\n" to 200,
                "GET http://localhost?a=b HTTP/1.1\nHost: a\n\n" to 404,
            )
        serving(api()) { port, _ ->
            refused.forEach { (sent, status) -> Wire(port).use { assertEquals(status, it.send(sent).status(), sent.take(40)) } }
        }
    }

    @Test
    fun `answers the hosts of the settings alone, and those of this computer in debug`() {
        val config = configOf("API.example.com:443")
        val statuses = { host: String -> "GET /v1/hello HTTP/1.1\nHost: $host\n\n" }
        listOf(config, config.copy(debug = true)).forEach { settings ->
            serving(api(settings)) { port, _ ->
                mapOf("api.example.com" to 200, "[::1]:$port" to 200, "evil.example" to 421).forEach { (host, status) ->
                    Wire(port).use { assertEquals(status, it.send(statuses(host)).status(), host) }
                }
                Wire(port).use { assertEquals(200, it.send("GET /health HTTP/1.1\nHost: 10.0.0.1\n\n").status()) }
            }
        }
    }
}
