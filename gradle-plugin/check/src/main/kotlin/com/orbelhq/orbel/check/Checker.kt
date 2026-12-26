package com.orbelhq.orbel.check

import io.github.detekt.parser.KtCompiler
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.streams.asSequence

private val rules = listOf(escapes, assertions, cancellation, layers, renamedLayer, lengths, fileLengths, packages)

/** Checks the sources of a project, and gives what they break, in the order of the files. */
public fun check(project: Project): List<Finding> {
    val sources = read(project)
    val alone = sources.flatMap { source -> rules.flatMap { it.check(source) } }
    val together = cyclesOf(sources) + rolesOf(sources) + loosenedStyle(project)
    return (alone + together + sources.flatMap(::unread) + javaOf(project)).sortedWith(compareBy({ it.file }, { it.line }))
}

private fun read(project: Project): List<Source> {
    val compiler = KtCompiler()
    return project.folders.flatMap { folder ->
        filesOf(folder.path, "kt").map { Source(project, folder, compiler.compile(folder.path, it)) }
    }
}

/** The compiler takes Java beside Kotlin, and no rule reads it. */
private fun javaOf(project: Project): List<Finding> =
    project.folders.flatMap { filesOf(it.path, "java") }.map { Finding(it, 1, "write this file in Kotlin: no check reads Java.") }

private fun filesOf(
    folder: Path,
    language: String,
): List<Path> =
    if (Files.isDirectory(folder)) {
        Files.walk(folder).use { files ->
            files
                .asSequence()
                .filter { it.extension == language }
                .sorted()
                .toList()
        }
    } else {
        emptyList()
    }

/** A part that the parser of the check does not read would pass unseen. */
private fun unread(source: Source): List<Finding> =
    source.all<PsiErrorElement>().map { source.finding(it, "the check does not read this: ${it.errorDescription}") }
