package com.orbelhq.orbel.gradle

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.distribution.DistributionContainer
import org.gradle.api.plugins.ApplicationPlugin
import org.gradle.api.plugins.JavaApplication
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

/**
 * A project of Orbel: its folders, the domains that it serves, Orbel itself in the version of the plugin, and the program
 * that `./orbel` runs. The `group` of the project is the package that all its sources share.
 */
public class OrbelPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.pluginManager.apply(CheckPlugin::class.java)
        project.pluginManager.apply(ApplicationPlugin::class.java)
        layOut(project)
        serveDomains(project)
        addLibraries(project)
        nameProgram(project)
    }

    private fun layOut(project: Project) {
        project.extensions.configure(KotlinJvmProjectExtension::class.java) { kotlin ->
            kotlin.sourceSets
                .getByName("main")
                .kotlin
                .srcDirs(folders.keys)
            kotlin.sourceSets
                .getByName("test")
                .kotlin
                .setSrcDirs(listOf("tests/unit", "tests/feature"))
        }
        project.extensions.configure(CheckExtension::class.java) { it.packages.set(folders) }
    }

    /** The function `api` of the project is written in `build/`: no source lists the domains. */
    private fun serveDomains(project: Project) {
        val layout = project.layout
        val list =
            project.tasks.register("orbelDomains", ListDomains::class.java) { task ->
                task.description = "Writes the function that serves the domains of src/main/kotlin."
                task.root.set(project.provider { project.group.toString() })
                task.sources.set(layout.projectDirectory.dir("src/main/kotlin"))
                task.generated.set(layout.buildDirectory.dir("generated/orbel"))
            }
        project.extensions.configure(KotlinJvmProjectExtension::class.java) { kotlin ->
            kotlin.sourceSets
                .getByName("main")
                .kotlin
                .srcDir(list)
        }
    }

    private fun addLibraries(project: Project) {
        val versions = Versions()
        listOf(
            "implementation" to "com.orbelhq:orbel:${versions.orbel}",
            "runtimeOnly" to "org.slf4j:slf4j-nop:${versions.slf4j}",
            "testImplementation" to "org.jetbrains.kotlin:kotlin-test-junit5:${versions.kotlin}",
            "testRuntimeOnly" to "org.junit.platform:junit-platform-launcher:${versions.junit}",
        ).forEach { (configuration, library) -> project.dependencies.add(configuration, library) }
    }

    /** `installDist` writes it in `build/install/orbel/bin/orbel`, whatever the name of the project. */
    private fun nameProgram(project: Project) {
        project.extensions.configure(JavaApplication::class.java) { program ->
            program.applicationName = "orbel"
            program.mainClass.set(project.provider { "${project.group}.MainKt" })
            program.applicationDefaultJvmArgs =
                // A process without memory never answers again: it stops, and what runs it starts another one.
                listOf("--enable-native-access=ALL-UNNAMED", "-XX:+ExitOnOutOfMemoryError")
        }
        project.extensions.configure(DistributionContainer::class.java) { distributions ->
            distributions.named("main") { it.distributionBaseName.set("orbel") }
        }
    }

    private companion object {
        /** The folders beside `src/`, and the package of each one after that of the project. */
        val folders = mapOf("bootstrap" to "bootstrap", "database/seeds" to "database.seeds")
    }
}
