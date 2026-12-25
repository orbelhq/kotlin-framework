package com.orbelhq.orbel.console

import com.orbelhq.orbel.config.Config
import com.orbelhq.orbel.config.ServerConfig
import com.orbelhq.orbel.foundation.OrbelApp
import com.orbelhq.orbel.log.Level
import com.orbelhq.orbel.testing.Journal
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ServeTest {
    private val journal = Journal()

    private fun configOf(port: Int) = Config(server = ServerConfig(port = port), logger = journal)

    private fun apiOf(port: Int) = OrbelApp(configOf(port)).build()

    @Test
    fun `serves until it is asked to stop`() =
        waiting {
            serve(apiOf(0)) { stop -> Thread(stop).start() }
            assertEquals(listOf("serving", "shutting down"), journal.messages(Level.INFO))
        }

    @Test
    fun `ends the process on SIGTERM`() {
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val command = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "com.orbelhq.orbel.console.ProgramKt")
        command.environment() += mapOf("PORT" to "0", "DATABASE_URL" to "sqlite:${Files.createTempDirectory("orbel")}/test.sqlite")
        val process = command.start()
        try {
            assertTrue(process.errorReader().lineSequence().any { "serving" in it }, "The process does not serve.")
            process.destroy()
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "The process goes on.")
        } finally {
            process.destroyForcibly()
        }
    }

    @Test
    fun `leaves nothing behind when it cannot start`() =
        waiting {
            // On the address of the API: macOS shares a port between one address and all of them.
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { taken ->
                assertFailsWith<BindException> { serve(apiOf(taken.localPort)) {} }
            }
            assertEquals(listOf("shutting down"), journal.messages(Level.INFO))
        }

    @Test
    fun `is what a project does without a word`() =
        waiting {
            val workspace = Workspace(Files.createTempDirectory("orbel"), { configOf(0) }, ::OrbelApp)
            val console = Console(workspace, commands, Terminal({}, {}))
            val served = launch(Dispatchers.Default) { console.run(emptyList()) }
            while (journal.messages(Level.INFO).isEmpty()) delay(10)
            served.cancelAndJoin()
            assertEquals(listOf("serving", "shutting down"), journal.messages(Level.INFO).take(2))
        }

    @Test
    fun `gives the exit code of a line`() =
        waiting {
            assertEquals(0, orbel(arrayOf("list"), ::OrbelApp))
            assertEquals(2, orbel(arrayOf("fly"), ::OrbelApp))
            assertEquals(0, orbel(arrayOf("about"), ::OrbelApp))
        }
}
