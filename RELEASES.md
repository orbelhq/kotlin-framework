# Releases

The core (`com.orbelhq:orbel`, `com.orbelhq:orbel-check` and the Gradle plugin `com.orbelhq.orbel`, on Maven Central) and
the skeleton (`orbelhq/kotlin`) share the same major and minor numbers. They follow [Semantic Versioning](https://semver.org);
before 1.0, a minor version may break the API.

## Release a version

1. In a pull request, move the `Unreleased` section of `CHANGELOG.md` under the new version and its date, and set
   `version` in `gradle.properties`.
2. Once it is merged and its CI is green, publish a GitHub release with a new tag `vX.Y.Z` on the merged commit. Mark a
   version such as `0.2.0-beta.1` as a pre-release.
3. The workflow "Release" copies the section of `CHANGELOG.md` into the release, builds and signs the packages, and sends
   them. Maven Central checks them, then publishes all of them or none: read the result in
   [its list of deployments](https://central.sonatype.com/publishing/deployments).
4. Release the skeleton once its `build.gradle.kts` names the new version.

## Before the first release

An owner of the organization does this once:

- on [Maven Central](https://central.sonatype.com), claim the namespace `com.orbelhq` with the DNS record that it asks for
  on `orbelhq.com`;
- in the settings of this repository, create the environment `release`, open to the tags `v*` only, with the secrets
  `CENTRAL_TOKEN` (`user:password` of a user token of Maven Central, in Base64), `SIGNING_KEY` (a private PGP key, in
  text) and `SIGNING_PASSWORD`. The public key goes on `keyserver.ubuntu.com`.

`sh scripts/bundle.sh <folder>` writes the packages on a laptop, without a signature. A project uses them with
`ORBEL_BUNDLE=<folder> ./gradlew --init-script <core>/scripts/bundle.init.gradle.kts orbelCheck`.
