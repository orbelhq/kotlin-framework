package com.orbelhq.orbel.console

import com.orbelhq.orbel.foundation.OrbelApi
import com.orbelhq.orbel.foundation.Server
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

internal val serve =
    Command("serve", "Serve the API at HOST and PORT, until it is asked to stop") { call ->
        serve(call.workspace.app().build(), atExit)
    }

/** SIGTERM and Ctrl+C end the process once this work is done. */
internal val atExit: (() -> Unit) -> Unit = { Runtime.getRuntime().addShutdownHook(Thread(it)) }

/** Serves an API until the process is asked to stop, and answers the requests in flight before it ends. */
internal suspend fun serve(
    api: OrbelApi,
    whenAsked: (stop: () -> Unit) -> Unit,
): Output {
    val server = Server(api)
    val stopped = CompletableDeferred<Unit>()
    try {
        server.start()
        whenAsked {
            runBlocking { server.stop() }
            stopped.complete(Unit)
        }
        stopped.await()
        return Output("Stopped.")
    } catch (error: Exception) {
        // The port is taken, the database does not answer, or the caller is cancelled: no thread stays.
        withContext(NonCancellable) { server.stop() }
        throw error
    }
}
