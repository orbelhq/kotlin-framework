package com.orbelhq.orbel.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/** Writes the function `api` of a project, which serves the domains that its folders hold, before the compilation. */
@CacheableTask
internal abstract class ListDomains : DefaultTask() {
    /** The package that all the sources share. */
    @get:Input
    abstract val root: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: DirectoryProperty

    @get:OutputDirectory
    abstract val generated: DirectoryProperty

    @TaskAction
    fun write() {
        val homes = homesIn(sources.get().asFile, root.get())
        val domains = domainsIn(homes)
        val mistakes = straysIn(homes) + domains.flatMap { it.mistakes() }
        if (mistakes.isNotEmpty()) throw GradleException(mistakes.joinToString("\n"))
        generated
            .get()
            .file("Api.kt")
            .asFile
            .writeText(apiOf(root.get(), domains))
    }
}

/** Where the domains are: the sources, and the folder there that repeats the package of the project, `src/main/kotlin/com/acme/shop`. */
private fun homesIn(
    sources: File,
    root: String,
): List<File> = listOf(sources, sources.resolve(root.replace('.', '/')))

/** The domains, in the order of their names. */
private fun domainsIn(homes: List<File>): List<FoundDomain> =
    homes
        .flatMap { it.listFiles(File::isDirectory).orEmpty().toList() }
        .filterNot { folder -> homes.last().startsWith(folder) }
        .groupBy { it.name }
        .toSortedMap()
        .map { (name, folders) -> FoundDomain(name, folders) }

/** The entries that are in no domain. */
private fun straysIn(homes: List<File>): List<String> =
    entriesOf(homes.flatMap { it.listFiles().orEmpty().toList() }).map { "${it.file}.kt is in no domain: move it to a folder of its own." }

/** The code of `api`. Each entry has the name of its domain too: two domains may give theirs the same one. */
internal fun apiOf(
    root: String,
    domains: List<FoundDomain>,
): String {
    val served = domains.filter { it.entries.isNotEmpty() }
    val imports =
        served.flatMap { domain ->
            domain.entries.values.map { "import $root.${domain.name}.${it.function} as ${domain.name}_${it.function}" }
        }
    return """
        |package $root.bootstrap
        |
        |${(imports + libraries).joinToString("\n")}
        |
        |/** The API: what `configure` of bootstrap/App.kt adds, then the domains. The build writes this file. */
        |fun api(config: Config): OrbelApp {
        |    val app = OrbelApp(config)
        |    configure(app)
        |    app.domains(${served.joinToString("") { "\n        ${codeOf(it)}," }}
        |    )
        |    return app
        |}
        |
        """.trimMargin()
}

private val libraries =
    listOf("config.Config", "foundation.Domain", "foundation.Entry", "foundation.OrbelApp").map {
        "import com.orbelhq.orbel.$it"
    }

private fun codeOf(domain: FoundDomain): String {
    val name = domain.name
    val entries = domain.entries.map { (version, entry) -> "Entry($version, \"$name.${entry.function}\", ::${name}_${entry.function})" }
    return "Domain(${entries.joinToString()})"
}
