package com.orbelhq.orbel.console

import java.nio.file.Path
import kotlin.io.path.readText

internal const val ROUTES_FILE = "bootstrap/Routes.kt"

private val packageLine = Regex("""^package (.+)\.bootstrap$""", RegexOption.MULTILINE)

/** `app.version(1, userRoutes(app))` on one line, or with a domain on each line. */
private val versionCall =
    Regex("""^( *)app\.version\((?:(\d+)(?:, (.+))?|\n +(\d+),\n((?: +.+,\n)*?) *)\)$""", RegexOption.MULTILINE)

/** The comma after a domain, and none of its arguments. */
private val betweenDomains = Regex(""", (?![^()]*\))|,\n""")

private const val EXAMPLE = "app.version(1, userRoutes(app))"

/** A version that the file declares, and its domains. */
private class Declared(
    call: MatchResult,
) {
    private val written = call.groupValues

    val place: IntRange = call.range
    val indent: String = written[1]
    val number: Int = (written[2] + written[4]).toInt()
    val domains: List<String> =
        (written[3] + written[5])
            .split(betweenDomains)
            .map(String::trim)
            .filter(String::isNotEmpty)
}

/** `bootstrap/Routes.kt`, where each version lists its domains. */
internal class RoutesFile(
    private val code: String,
) {
    /** The package that all the sources of the project share. */
    val root: String = packageLine.find(code)?.groupValues?.get(1) ?: throw unknown("package app.bootstrap")

    private val last = versionsOf(code).maxByOrNull { it.number } ?: throw unknown(EXAMPLE)

    /** The last version of the API: a new domain enters there. */
    val version: Int = last.number

    /** The file with one more domain in its last version. */
    fun with(
        folder: String,
        function: String,
    ): String {
        val arguments = listOf("$version") + last.domains + "$function(app)"
        val lines = arguments.joinToString("") { "${last.indent}    $it,\n" }
        val call = "${last.indent}app.version(\n$lines${last.indent})"
        return withImport("import $root.$folder.$function", code.replaceRange(last.place, call))
    }

    /** Throws when a version is written in a way that this does not read: the domain would enter another one. */
    private fun versionsOf(code: String): List<Declared> {
        val versions = versionCall.findAll(code).map(::Declared).toList()
        return if (versions.size == code.split("app.version(").size - 1) versions else throw unknown(EXAMPLE)
    }

    private fun withImport(
        line: String,
        code: String,
    ): String {
        val lines = code.lines()
        val imports = lines.filter { it.startsWith("import ") }
        val start = lines.indexOf(imports.first())
        return (lines.take(start) + (imports + line).sortedWith(importOrder) + lines.drop(start + imports.size)).joinToString("\n")
    }

    private fun unknown(expected: String) = IllegalStateException("$ROUTES_FILE has no line $expected: nothing was written.")

    companion object {
        fun read(root: Path): RoutesFile = RoutesFile(root.resolve(ROUTES_FILE).readText())
    }
}
