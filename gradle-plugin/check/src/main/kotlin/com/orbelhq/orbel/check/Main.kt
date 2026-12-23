package com.orbelhq.orbel.check

import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * `<root package> <folder>...`, where a folder is written `<kind>:<package>:<path>`, such as
 * `main:database.seeds:database/seeds`. Writes what it finds, and ends with 1 when there is something.
 */
public fun main(arguments: Array<String>) {
    val findings = check(projectOf(arguments.toList()))
    findings.forEach(System.err::println)
    if (findings.isNotEmpty()) exitProcess(1)
}

internal fun projectOf(arguments: List<String>): Project = Project(arguments.first(), arguments.drop(1).map(::folderOf))

private fun folderOf(written: String): Folder {
    val (kind, prefix, path) = written.split(':', limit = 3)
    return Folder(Path.of(path).toAbsolutePath(), prefix, isTest = kind == "test")
}
