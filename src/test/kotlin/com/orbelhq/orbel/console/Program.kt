package com.orbelhq.orbel.console

import com.orbelhq.orbel.foundation.OrbelApp
import kotlin.system.exitProcess

/** The `Main.kt` of a project, for the test that runs it in a process of its own. */
suspend fun main(arguments: Array<String>): Unit = exitProcess(orbel(arguments, ::OrbelApp))
