package com.orbelhq.orbel.config

import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readLines

private val assignment = Regex("""\s*([A-Za-z_]\w*)=(?:"([^"]*)"|'([^']*)'|([^#"']*?))\s*(#.*)?""")

/**
 * The variables of a `.env` file, that a person writes for development: `NAME=value` on each line, with quotes around a
 * value that holds a `#`. A file that does not exist has none. No line runs anything, and no value names another one.
 */
public fun readEnvFile(file: Path): Map<String, String> {
    val lines = if (file.exists()) file.readLines() else emptyList()
    val written = lines.withIndex().filter { (_, line) -> line.isNotBlank() && !line.trimStart().startsWith('#') }
    return written.associate { (index, line) ->
        val parts = assignment.matchEntire(line)?.groupValues
        // The line itself may hold a password: the error does not show it.
        requireNotNull(parts) { "The line ${index + 1} of ${file.fileName} is not written as NAME=value." }
        parts[1] to parts.subList(2, 5).joinToString("")
    }
}
