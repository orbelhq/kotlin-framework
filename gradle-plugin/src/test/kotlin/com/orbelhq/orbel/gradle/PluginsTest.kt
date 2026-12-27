package com.orbelhq.orbel.gradle

import org.gradle.api.Project
import org.gradle.api.tasks.JavaExec
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class PluginsTest {
    @TempDir
    lateinit var folder: File

    private fun projectWith(plugin: String): Project {
        val project = ProjectBuilder.builder().withProjectDir(folder.canonicalFile).build()
        project.group = "shop"
        project.pluginManager.apply(plugin)
        return project
    }

    private fun argumentsOf(
        project: Project,
        task: String,
    ): List<String> = (project.tasks.getByName(task) as JavaExec).args.map { it.replace("${project.projectDir}/", "") }

    @Test
    fun `checks every folder of a project, with the package that each one has`() {
        val rules = argumentsOf(projectWith("com.orbelhq.orbel"), "rulesCheck")
        val main = listOf("main::src/main/kotlin", "main::src/main/java")
        val beside = listOf("main:bootstrap:bootstrap", "main:database.seeds:database/seeds")
        assertEquals("shop", rules.first())
        assertEquals((main + beside + listOf("test::tests/unit", "test::tests/feature")).toSet(), rules.drop(1).toSet())
    }

    @Test
    fun `checks the folders that another build compiles`() {
        listOf("src/main/kotlin", "tools/src/test/kotlin").forEach { File(folder, it).mkdirs() }
        val project = projectWith("com.orbelhq.orbel.check")
        project.extensions
            .getByType(CheckExtension::class.java)
            .others
            .set(listOf("tools/src/main/kotlin", "tools/src/test/kotlin"))
        assertEquals(listOf("main::tools/src/main/kotlin", "test::tools/src/test/kotlin"), argumentsOf(project, "rulesCheck").takeLast(2))
        assertEquals("src/main/kotlin,tools/src/test/kotlin", argumentsOf(project, "detektCheck").last())
        assertEquals("tools/src/test/kotlin/**/*.kt", argumentsOf(project, "ktlintCheck").last())
    }

    @Test
    fun `runs every check before the task that ends them`() {
        val project = projectWith("com.orbelhq.orbel")
        val all = project.tasks.getByName("orbelCheck")
        val names = all.taskDependencies.getDependencies(all).map { it.name }
        assertEquals(setOf("ktlintCheck", "detektCheck", "rulesCheck", "test"), names.toSet())
    }

    @Test
    fun `lists the domains before the compilation`() {
        val compilation = projectWith("com.orbelhq.orbel").tasks.getByName("compileKotlin")
        assertContains(compilation.taskDependencies.getDependencies(compilation).map { it.name }, "orbelDomains")
    }

    @Test
    fun `adds Orbel in the version of the plugin`() {
        val added = projectWith("com.orbelhq.orbel").configurations.getByName("implementation").dependencies
        assertContains(added.map { "${it.group}:${it.name}:${it.version}" }, "com.orbelhq:orbel:${Versions().orbel}")
    }
}
