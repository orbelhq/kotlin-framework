package com.orbelhq.orbel.check

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readLines
import kotlin.streams.asSequence

private const val SETTINGS = ".editorconfig"

/** What an editor needs. Any other key could change what ktlint refuses. */
private val allowed =
    setOf("root", "charset", "end_of_line", "insert_final_newline", "trim_trailing_whitespace", "indent_style", "indent_size", "tab_width")

private val comment = Regex("""\s*([#;\[].*)?""")

/** ktlint reads the `.editorconfig` files around the sources: they say how an editor writes, and turn no rule off. */
internal fun loosenedStyle(project: Project): List<Finding> =
    project.folders
        .flatMap { around(it.path) + inside(it.path) }
        .distinct()
        .flatMap(::loosened)

private fun around(folder: Path): List<Path> =
    generateSequence(folder.parent) { it.parent }.map { it.resolve(SETTINGS) }.filter(Path::exists).toList()

private fun inside(folder: Path): List<Path> =
    if (folder.exists()) Files.walk(folder).use { files -> files.asSequence().filter { it.endsWith(SETTINGS) }.toList() } else emptyList()

private fun loosened(settings: Path): List<Finding> =
    settings.readLines().withIndex().filter { loosens(it.value) }.map {
        Finding(settings, it.index + 1, "the style is that of Orbel: remove this setting.")
    }

private fun loosens(line: String): Boolean {
    val (key, value) = "$line=".split('=').map { it.trim().lowercase() }
    return !comment.matches(line) && (key !in allowed || value == "unset")
}
