// What Maven Central asks of each publication, for this build and for the one of `gradle-plugin/`.
apply(plugin = "signing")

configure<JavaPluginExtension> {
    withSourcesJar()
    withJavadocJar()
}

val publications = the<PublishingExtension>().publications

configure<PublishingExtension> {
    // `scripts/bundle.sh` fills this folder, which the workflow `release.yml` sends to Maven Central.
    repositories.maven {
        name = "bundle"
        url = uri(providers.gradleProperty("bundle").getOrElse("build/bundle"))
    }
    publications.withType<MavenPublication>().configureEach {
        pom {
            name = artifactId
            description = "Orbel for Kotlin: production APIs, domain by domain."
            url = "https://github.com/orbelhq/kotlin-framework"
            licenses {
                license {
                    name = "MIT"
                    url = "https://opensource.org/license/mit"
                }
            }
            developers {
                developer {
                    name = "Orbel contributors"
                    url = "https://github.com/orbelhq"
                }
            }
            scm {
                url = "https://github.com/orbelhq/kotlin-framework"
                connection = "scm:git:https://github.com/orbelhq/kotlin-framework.git"
            }
        }
    }
}

// The key of the release, in the environment of its workflow alone: a build on a laptop signs nothing.
configure<SigningExtension> {
    val key = providers.environmentVariable("SIGNING_KEY").orNull
    if (key != null) {
        useInMemoryPgpKeys(key, providers.environmentVariable("SIGNING_PASSWORD").orNull)
        sign(publications)
    }
}
