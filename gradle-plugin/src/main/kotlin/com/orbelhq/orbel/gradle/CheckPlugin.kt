package com.orbelhq.orbel.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.file.FileCollection
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinPluginWrapper
import org.jetbrains.kotlinx.serialization.gradle.SerializationGradleSubplugin

/** What `orbelCheck` reads of a project. */
public interface CheckExtension {
    /** The package that all the sources share, the `group` of the project by default. */
    public val root: Property<String>

    /** The folders whose files are not right in the package of the project, with their package: `database/seeds`. */
    public val packages: MapProperty<String, String>

    /** Folders of another build that the same rules hold: `tools/src/main/kotlin`. */
    public val others: ListProperty<String>
}

/**
 * Kotlin on the JVM 21 with its warnings as errors, and `orbelCheck`: ktlint, detekt, the rules of Orbel and every
 * test. The version of each tool is that of the plugin, and no source nor `.editorconfig` changes what they refuse.
 */
public class CheckPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.pluginManager.apply(KotlinPluginWrapper::class.java)
        project.pluginManager.apply(SerializationGradleSubplugin::class.java)
        project.extensions.configure(KotlinJvmProjectExtension::class.java) { kotlin ->
            kotlin.jvmToolchain(JVM)
            kotlin.compilerOptions.allWarningsAsErrors.set(true)
            kotlin.compilerOptions.jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)
        }
        project.tasks.withType(Test::class.java).configureEach { test ->
            test.useJUnitPlatform()
            test.testLogging { it.exceptionFormat = TestExceptionFormat.FULL }
        }
        val extension = project.extensions.create("orbelCheck", CheckExtension::class.java)
        extension.root.convention(project.provider { project.group.toString() })
        addChecks(project, Tools(project, extension))
    }

    private fun addChecks(
        project: Project,
        tools: Tools,
    ) {
        val linters = listOf(tools.ktlint(), tools.detekt(), tools.rules())
        val all =
            project.tasks.register("orbelCheck") { task ->
                task.group = "verification"
                task.description = "Checks the style, the design, the layers and the tests."
                task.dependsOn(linters, "test")
            }
        project.tasks.named("check") { it.dependsOn(all) }
    }

    internal companion object {
        const val JVM = 21
    }
}

/** The programs that check the sources, each with its own dependencies, out of those of the project. */
private class Tools(
    private val project: Project,
    private val extension: CheckExtension,
) {
    private val versions = Versions()

    private val folders = SourceFolders(project, extension)

    fun ktlint(): TaskProvider<JavaExec> {
        val tool = tool("ktlint", "com.pinterest.ktlint:ktlint-cli:${versions.ktlint}")
        listOf("ktlintCheck" to emptyList(), "ktlintFormat" to listOf("--format")).forEach { (name, options) ->
            register(name, tool) { task ->
                task.mainClass.set("com.pinterest.ktlint.Main")
                task.jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
                task.args(options + "--relative" + folders.existing().map { "$it/**/*.kt" })
            }
        }
        return project.tasks.named("ktlintCheck", JavaExec::class.java)
    }

    fun detekt(): TaskProvider<JavaExec> {
        val tool = tool("detekt", "io.gitlab.arturbosch.detekt:detekt-cli:${versions.detekt}")
        return register("detektCheck", tool) { task ->
            task.mainClass.set("io.gitlab.arturbosch.detekt.cli.Main")
            val input = folders.existing().joinToString(",")
            task.args("--build-upon-default-config", "--config-resource", "/com/orbelhq/orbel/check/detekt.yml", "--input", input)
        }
    }

    fun rules(): TaskProvider<JavaExec> =
        register("rulesCheck", tool("orbelRules")) { task ->
            task.mainClass.set("com.orbelhq.orbel.check.MainKt")
            task.args(listOf(extension.root.get()) + folders.written())
        }

    /** The rules of Orbel come with each tool: they hold the settings of detekt. */
    private fun tool(
        name: String,
        vararg notations: String,
    ): Configuration {
        val all = notations.toList() + "com.orbelhq:orbel-check:${versions.orbel}"
        return project.configurations.create(name) { tool ->
            tool.isCanBeConsumed = false
            all.forEach { tool.dependencies.add(project.dependencies.create(it)) }
        }
    }

    private fun register(
        name: String,
        tool: FileCollection,
        configure: (JavaExec) -> Unit,
    ): TaskProvider<JavaExec> =
        project.tasks.register(name, JavaExec::class.java) { task ->
            task.group = "verification"
            task.classpath = tool
            task.inputs.files(folders.files(), project.file(".editorconfig")).withPropertyName("sources")
            task.outputs.file(project.layout.buildDirectory.file("checks/$name"))
            configure(task)
            task.doLast {
                it.outputs.files.singleFile
                    .writeText("passed\n")
            }
        }
}
