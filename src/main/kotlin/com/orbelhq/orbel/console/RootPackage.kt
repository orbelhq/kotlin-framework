package com.orbelhq.orbel.console

import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText
import kotlin.io.path.writeText

private const val BUILD_FILE = "build.gradle.kts"

private val groupLine = Regex("""^group = "(.+)"$""", RegexOption.MULTILINE)
private val packageOf = Regex("""^package (\S+)""", RegexOption.MULTILINE)
private val importOf = Regex("""^import (\S+)""", RegexOption.MULTILINE)
private val importBlock = Regex("""(?:^import .+\n)+""", RegexOption.MULTILINE)

/** A text or a character of Kotlin. */
private const val LITERAL = "\"\"\"[\\s\\S]*?\"\"\"|\"(?:[^\"\\\\\\n]++|\\\\.)*+\"|'(?:[^'\\\\]|\\\\.)'"

private val packageName = Regex("""[a-z][a-z0-9]*(\.[a-z][a-z0-9]*)*""")

/** The words that Kotlin keeps for itself: a package that has one needs backticks everywhere. */
private val reserved =
    (
        "as break class continue do else false for fun if in interface is null object package return super this throw true try " +
            "typealias typeof val var when while"
    ).split(' ').toSet()

/** The packages of the languages and of Orbel: the compiler, or the check, would take the project for them. */
private val foreign = listOf("kotlin", "java", "javax", "com.orbelhq")

internal val renamePackage =
    Command("package <name>", "Rename the package of the project: package com.acme.shop") {
        if (it.words.size != 1) throw WrongUsage("Name one package: package com.acme.shop.")
        rename(it.workspace.root, checked(it.words.single()))
    }

private fun checked(name: String): String {
    if (!packageName.matches(name) || name.split('.').any(reserved::contains)) {
        throw WrongUsage("\"$name\" is no name of a package: write it as com.acme.shop, without a word that Kotlin reserves.")
    }
    foreign.find { name.isIn(it) }?.let { throw WrongUsage("The package $it is not one of your project: write yours as com.acme.shop.") }
    return name
}

private fun String.isIn(parent: String) = this == parent || startsWith("$parent.")

/** A Kotlin file of the project, those of `examples/` too: they are copied over it. */
private class Source(
    val path: Path,
    val code: String,
) {
    val home: String =
        packageOf
            .find(code)
            ?.groupValues
            ?.get(1)
            .orEmpty()
    val imports: List<String> = importOf.findAll(code).map { it.groupValues[1] }.toList()
    val name: String = path.invariantSeparatorsPathString

    /** Whether its folder says its whole package, that of the project too: `src/main/kotlin/app/users`. */
    val isRepeated: Boolean = "/${name.substringBeforeLast('/', "")}".endsWith("/${home.replace('.', '/')}")
}

/** The package that all the sources of the project share. */
internal fun groupOf(root: Path): String = groupIn(root.resolve(BUILD_FILE).readText()).groupValues[1]

private fun groupIn(build: String): MatchResult =
    groupLine.find(build) ?: error("$BUILD_FILE has no line group = \"app\": nothing was written.")

private fun rename(
    root: Path,
    name: String,
): Output {
    val build = root.resolve(BUILD_FILE).readText()
    val group = groupIn(build)
    val renaming = Renaming(group.groupValues[1], name, sourcesOf(root))
    renaming.refusal()?.let { error("$it: nothing was written.") }
    val changed = mapOf(Path.of(BUILD_FILE) to build.replaceRange(group.range, "group = \"$name\"")) + renaming.changed()
    changed.forEach { (path, code) -> root.resolve(path).writeText(code) }
    return Written(emptyList(), changed.keys.map { it.invariantSeparatorsPathString }, "Check the project: ./orbel check").output()
}

private fun sourcesOf(root: Path): List<Source> {
    val folder = root.toFile()
    val ignored = folder.resolve("build")
    return folder
        .walkTopDown()
        .onEnter { it == folder || !(it == ignored || it.name.startsWith('.')) }
        .filter { it.isFile && it.extension == "kt" }
        .map { Source(root.relativize(it.toPath()), it.readText()) }
        .sortedBy { it.path }
        .toList()
}

/** The package `old` of the sources, that becomes `new`. */
private class Renaming(
    private val old: String,
    private val new: String,
    private val sources: List<Source>,
) {
    private val inner = sources.map { it.home }.filter { it.startsWith("$old.") }.toSet()

    /** What keeps the sources from having the new name, or null. */
    fun refusal(): String? {
        val repeated = sources.find { it.home.isIn(old) && it.isRepeated }
        val imported = sources.flatMap { it.imports }.find { it.isIn(new) && !it.isIn(old) }
        return when {
            old == new -> "The package is $new already"
            inner.isEmpty() -> "No source is in the package $old, the group of $BUILD_FILE"
            repeated != null -> "The folder of ${repeated.name} repeats the package $old, move its files out first"
            else -> taken(imported)
        }
    }

    private fun taken(imported: String?): String? =
        when {
            imported != null -> "The project imports $imported, that is not its own: the package $new would hold it"
            inner.any { it.isIn("$old.$new") } -> "$new is a domain of the project, which needs another name"
            else -> null
        }

    /** The sources that change, and their code. */
    fun changed(): Map<Path, String> =
        sources
            .map { it to renamed(it.code) }
            .filter { (source, code) -> code != source.code }
            .associate { (source, code) -> source.path to code }

    /**
     * `app` is also the variable of the API: beside the lines of the package and of the imports, it is the package only
     * before one of its own, as in `app.orders.orderModule`. A text stays as it is: it may be the name of something else.
     */
    private fun renamed(code: String): String {
        val name = Regex.escape(old)
        val owned = inner.joinToString("|") { Regex.escape(it.removePrefix(old)) }
        val places = Regex("""$LITERAL|(?<=^package |^import )$name(?![\w`])|(?<![\w.$`])$name(?=(?:$owned)\.\w)""", RegexOption.MULTILINE)
        return places.replace(code) { if (it.value == old) new else it.value }.replace(importBlock) { ordered(it.value) }
    }

    /** The imports in the order that the check asks for, which the new name changes. */
    private fun ordered(imports: String): String {
        val lines = imports.trimEnd('\n').lines()
        val isOurs = lines.any { it.startsWith("import $new.") }
        return if (isOurs) lines.sortedWith(importOrder).joinToString("\n", postfix = "\n") else imports
    }
}
