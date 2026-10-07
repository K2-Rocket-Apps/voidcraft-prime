#!/usr/bin/env bash
#
# Issue #414, Phase A: the throwaway template experiment. Compiles VesselTemplateExperiment.java.txt into a
# scratch directory against the repository's compiled classes (run `./gradlew classes` first, JDK 17) and runs
# it. Nothing here is built by Gradle or copied into modules/. The output of the last run is committed as
# experiment-output.txt.
#
# Gson is needed only because the repository's StrictJson reads with it; the jar comes from the Gradle
# distribution already on the machine and is not a project dependency.

set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "${here}/../.." && pwd)"
export JAVA_HOME="${JAVA_HOME:-/home/kihi2024/.local/jdks}"
export PATH="${JAVA_HOME}/bin:${PATH}"
gson="$(find "${HOME}/.gradle/wrapper/dists" -name 'gson-2*.jar' | sort | head -1)"
slf4j="$(find "${HOME}/.gradle/wrapper/dists" -name 'slf4j-api-1*.jar' | sort | head -1)"
scratch="$(mktemp -d)"
trap 'rm -rf "${scratch}"' EXIT

classpath="${root}/build/classes/java/main"
for module in model contract domain application; do
    classpath="${classpath}:${root}/build/subprojects/voidcraft-${module}/classes/java/main"
done
classpath="${classpath}:${gson}:${slf4j}"

mkdir -p "${scratch}/src/dev/voidcraft/bootstrap/space" "${scratch}/out"
cp "${here}/VesselTemplateExperiment.java.txt" \
    "${scratch}/src/dev/voidcraft/bootstrap/space/VesselTemplateExperiment.java"
javac --release 17 -cp "${classpath}" -d "${scratch}/out" \
    "${scratch}/src/dev/voidcraft/bootstrap/space/VesselTemplateExperiment.java"
java -cp "${scratch}/out:${classpath}" dev.voidcraft.bootstrap.space.VesselTemplateExperiment \
    "${here}/survey_skiff.json"
