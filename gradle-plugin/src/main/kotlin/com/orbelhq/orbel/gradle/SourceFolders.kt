package com.orbelhq.orbel.gradle

import org.gradle.api.Project
import org.gradle.api.file.FileTree
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import java.io.File

/** The folders whose code a person writes, those of the tests too. */
internal class SourceFolders(
    private val project: Project,
    private val extension: CheckExtension,
) {
    private val sets = project.extensions.getByType(KotlinJvmProjectExtension::class.java).sourceSets

    fun files(): FileTree =
        project.files(all().map { it.first }).asFileTree.matching { it.include("**/*.kt", "**/*.java", "**/.editorconfig") }

    fun existing(): List<File> = all().map { it.first }.filter(File::exists)

    /** As the check of the rules reads them: `main:database.seeds:/shop/database/seeds`. */
    fun written(): List<String> =
        all().map { (folder, kind) ->
            val prefix = extension.packages.get()[folder.relativeTo(project.projectDir).invariantSeparatorsPath]
            "$kind:${prefix.orEmpty()}:$folder"
        }

    private fun all(): List<Pair<File, String>> = own() + others()

    /** Kotlin compiles `src/main/java` too: what is there is checked as the rest. */
    private fun own() =
        sets.flatMap { set ->
            val kind = if (set.name == "main") "main" else "test"
            set.kotlin.srcDirs
                .filterNot(::isBuilt)
                .map { it to kind }
        }

    private fun others() = extension.others.get().map { project.file(it) to if ("src/test" in it) "test" else "main" }

    private fun isBuilt(folder: File): Boolean =
        folder.startsWith(
            project.layout.buildDirectory
                .get()
                .asFile,
        )
}
