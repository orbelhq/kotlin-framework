package com.orbelhq.orbel.gradle

import java.io.File

/** `UserRoutes`, `OrderModuleV2`: the entry of a domain, its kind, and what it says of its version, written well or not. */
private val entryName = Regex("""\w*?(V\d+)?(Routes|Module)([Vv]?\d\w*|[Vv])?""")

private val controllerName = Regex("""\w*Controller(?:V\d+)?""")

/** A file whose name says that it gives the routes of its domain. */
internal class FoundEntry(
    val file: String,
    said: MatchResult,
) {
    val kind: String = said.groupValues[2]

    /** The version from which it answers, `null` when its name writes none well: `UserRoutesV1`, `UserV2Routes`. */
    val version: Int? =
        when (val written = said.groupValues[1] + "/" + said.groupValues[3]) {
            "/" -> 1
            else -> written.removePrefix("/V").toIntOrNull()?.takeIf { it > 1 && "/V$it" == written }
        }

    /** The function that the file declares: `userRoutes`. */
    val function: String = file.replaceFirstChar(Char::lowercase)
}

/** The entries that the files say by their names: nothing is read in them. */
internal fun entriesOf(files: List<File>): List<FoundEntry> =
    namesOf(files).mapNotNull { file -> entryName.matchEntire(file)?.let { FoundEntry(file, it) } }

private fun namesOf(files: List<File>) = files.filter { it.extension == "kt" }.map { it.nameWithoutExtension }.sorted()

/** The folder of a domain, or its two folders when one of them repeats the package of the project. */
internal class FoundDomain(
    val name: String,
    private val folders: List<File>,
) {
    private val files = folders.flatMap { it.listFiles().orEmpty().toList() }
    private val found = entriesOf(files)

    /** The entry of each version, in order: its module, or else its routes. */
    val entries: Map<Int, FoundEntry> =
        found
            .sortedByDescending { it.kind }
            .mapNotNull { entry -> entry.version?.let { it to entry } }
            .toMap()
            .toSortedMap()

    /** What would leave an entry, or the whole domain, out of the API without a word. */
    fun mistakes(): List<String> {
        val unread = found.filter { it.version == null }.map { "$name/${it.file}.kt names no version: $VERSIONS" }
        val twins = found.groupBy { it.kind to it.version }.filter { (said, same) -> said.second != null && same.size > 1 }
        val twice =
            twins.values.map { same ->
                "${same.joinToString(" and ") { "$name/${it.file}.kt" }} answer in the same version: keep one."
            }
        return unread + twice + listOfNotNull("$name/ has a controller and answers nobody: $ENTRY".takeIf { isSilent() })
    }

    /** Webhooks have no version: `bootstrap/App.kt` serves them. */
    private fun isSilent(): Boolean =
        found.isEmpty() && namesOf(files).none { it.endsWith("Webhooks") } &&
            namesOf(folders.flatMap { it.walkTopDown() }).any(controllerName::matches)

    private companion object {
        const val VERSIONS = "write UserRoutes.kt for version 1, UserRoutesV2.kt for version 2."
        const val ENTRY = "write its routes in UserRoutes.kt or its module in OrderModule.kt, right in this folder."
    }
}
