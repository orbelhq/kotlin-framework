plugins {
    alias(libs.plugins.kotlin)
    `maven-publish`
}

kotlin {
    jvmToolchain(21)
    explicitApi()
    compilerOptions.allWarningsAsErrors = true
}

dependencies {
    implementation(libs.detekt.parser)
    implementation(libs.detekt.psi)

    testImplementation(libs.kotlin.test)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("check") {
            from(components["java"])
        }
    }
}

apply(from = "../../gradle/publishing.gradle.kts")
