// Lets a project use the packages that `scripts/bundle.sh` wrote, before Maven Central has them:
// ORBEL_BUNDLE=<folder> ./gradlew --init-script <this file> orbelCheck
val bundle = uri(File(System.getenv("ORBEL_BUNDLE")))

beforeSettings {
    pluginManagement.repositories.maven { url = bundle }
    dependencyResolutionManagement.repositories.maven { url = bundle }
}
