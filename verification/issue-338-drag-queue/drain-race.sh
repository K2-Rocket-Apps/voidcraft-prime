#!/usr/bin/env bash
#
# Issue #338: does the server thread's drain race the engine's own physics step? Compiles DrainRace.java.txt against
# the pinned core jars and the project's own classes and runs it, once for each "trials preload pause" triple given
# (default: the three sets in evidence/drain-race.txt). Prints, for each, the trials that threw a
# NullPointerException in the real controller's physTick with the first design's drain (UNGATED) and with
# VsCapitalDragState as shipped (GATED). GATED must be 0 in every line; UNGATED is not zero, which is what shows the
# harness can see the race.
#
# Usage: verification/issue-338-drag-queue/drain-race.sh ["200 20000 50000" ["100 20000 50000000" ...]]
# Needs: JDK 17, the Gradle cache of a build (the jars are read from it), and the project compiled:
#   ./gradlew --offline classes
# HEAVY_LOCK=<file>: hold that lock file (flock) for the run, for a machine shared with other measurements; unset,
# the script takes no lock.

set -euo pipefail

if [ -n "${HEAVY_LOCK:-}" ]; then
    exec 9>"${HEAVY_LOCK}"
    flock 9
fi

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cache="${GRADLE_USER_HOME:-${HOME}/.gradle}/caches/modules-2/files-2.1"
core_version="$(sed -n 's/^vs_core_version=//p' "${repository_root}/gradle.properties")"
[ -n "${core_version}" ] || { echo "no vs_core_version in gradle.properties" >&2; exit 2; }

jar() {
    local found
    found="$(find "${cache}/$1" -name "$2" ! -name '*-sources.jar' 2>/dev/null | head -1)"
    [ -n "${found}" ] || { echo "not in the Gradle cache: $1 $2 (run a build first)" >&2; exit 2; }
    echo "${found}"
}

classpath="${repository_root}/build/classes/java/main"
for module in model contract domain application persistence replication diagnostics adapter-fake; do
    classpath="${classpath}:${repository_root}/build/subprojects/voidcraft-${module}/classes/java/main"
done
for module in impl internal api util; do
    classpath="${classpath}:$(jar "org.valkyrienskies.core/${module}/${core_version}" "${module}-*.jar")"
done
classpath="${classpath}:$(jar org.joml/joml 'joml-1.10.5.jar')"
classpath="${classpath}:$(jar org.joml/joml-primitives 'joml-primitives-1.10.0.jar')"
classpath="${classpath}:$(jar org.jetbrains.kotlin/kotlin-stdlib 'kotlin-stdlib-2.1.0.jar')"
classpath="${classpath}:$(jar org.apache.logging.log4j/log4j-api 'log4j-api-2.19.0.jar')"
classpath="${classpath}:$(jar org.slf4j/slf4j-api 'slf4j-api-2.0.1.jar')"
classpath="${classpath}:$(jar it.unimi.dsi/fastutil 'fastutil-8.5.9.jar')"

work="$(mktemp -d)"
trap 'rm -rf "${work}"' EXIT
mkdir -p "${work}/src/dev/voidcraft/adapter/vs"
cp "${repository_root}/verification/issue-338-drag-queue/DrainRace.java.txt" \
    "${work}/src/dev/voidcraft/adapter/vs/DrainRace.java"
javac -cp "${classpath}" -d "${work}" "${work}/src/dev/voidcraft/adapter/vs/DrainRace.java"

if [ "$#" -eq 0 ]; then
    set -- "200 20000 50000" "100 20000 50000000" "200 50000 50000"
fi
for arguments in "$@"; do
    # shellcheck disable=SC2086 # the triple is three arguments
    java -cp "${work}:${classpath}" dev.voidcraft.adapter.vs.DrainRace ${arguments} 2>&1 \
        | grep -v 'JAVA_TOOL\|StatusLogger\|SLF4J'
done
