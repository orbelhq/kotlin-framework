plugins {
    alias(libs.plugins.kotlin)
    `java-gradle-plugin`
    `maven-publish`
}

val released = providers.fileContents(layout.projectDirectory.file("../gradle.properties")).asText.map { settings ->
    settings.lineSequence().first { it.startsWith("version=") }.substringAfter('=')
}

allprojects {
    group = "com.orbelhq"
    version = released.get()
}

kotlin {
    jvmToolchain(21)
    explicitApi()
    compilerOptions.allWarningsAsErrors = true
}

dependencies {
    implementation(libs.kotlin.gradle)
    implementation(libs.kotlin.serialization.gradle)

    testImplementation(libs.kotlin.test)
    testRuntimeOnly(libs.junit.launcher)
}

// The plugin adds tools and Orbel itself in the versions that it was built with.
val versions = tasks.register<WriteProperties>("versions") {
    destinationFile = layout.buildDirectory.file("versions/com/orbelhq/orbel/gradle/versions.properties")
    property("orbel", released)
    property("detekt", libs.versions.detekt)
    property("ktlint", libs.versions.ktlint)
    property("slf4j", libs.versions.slf4j)
    property("junit", libs.versions.junit)
    property("kotlin", libs.versions.kotlin)
}

sourceSets.main {
    resources.srcDir(versions.map { layout.buildDirectory.dir("versions") })
}

// The cases of the domains are those of the core.
sourceSets.test {
    resources.srcDir("../src/test/resources")
}

gradlePlugin {
    plugins {
        create("check") {
            id = "com.orbelhq.orbel.check"
            implementationClass = "com.orbelhq.orbel.gradle.CheckPlugin"
        }
        create("orbel") {
            id = "com.orbelhq.orbel"
            implementationClass = "com.orbelhq.orbel.gradle.OrbelPlugin"
        }
    }
}

tasks.test {
    useJUnitPlatform()
}

apply(from = "../gradle/publishing.gradle.kts")
