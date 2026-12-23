#!/bin/sh
# Writes the artifacts of a release in a folder laid out as a Maven repository: sh scripts/bundle.sh <folder>
set -eu

mkdir -p "$1"
bundle=$(cd "$1" && pwd)
./gradlew --console=plain -Pbundle="$bundle" publishAllPublicationsToBundleRepository
./gradlew --console=plain -p gradle-plugin -Pbundle="$bundle" publishAllPublicationsToBundleRepository
# Maven Central writes these files itself.
find "$bundle" -name 'maven-metadata.xml*' -delete
