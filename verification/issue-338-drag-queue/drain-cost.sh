#!/usr/bin/env bash
#
# Issue #338: what turning a capital hull's Valkyrien Skies drag controller back on, to empty the block-change queue
# it keeps while it is off, costs the physics thread. Compiles DrainCost.java.txt against the pinned core jars and the
# project's own classes, and runs it. No server, no client, one thread; phase C alone takes minutes.
#
# Usage: verification/issue-338-drag-queue/drain-cost.sh [velocity-m/s (default 10)]
# Needs: JDK 17, the Gradle cache of a build (the jars below are read from it), and the project compiled:
#   ./gradlew --offline classes
# HEAVY_LOCK=<file>: hold that lock file for the run, for a machine shared with other measurements
# (HEAVY_LOCK=/tmp/claude-0/heavy.lock on this one).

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
classpath="${classpath}:$(jar it.unimi.dsi/fastutil 'fastutil-8.5.9.jar')"

work="$(mktemp -d)"
trap 'rm -rf "${work}"' EXIT
cp "${repository_root}/verification/issue-338-drag-queue/DrainCost.java.txt" "${work}/DrainCost.java"
javac -cp "${classpath}" -d "${work}" "${work}/DrainCost.java"
java -Xmx2G -cp "${work}:${classpath}" DrainCost "${1:-10}" 2>&1 | grep -v 'JAVA_TOOL\|StatusLogger'
