#!/usr/bin/env bash
#
# Issue #38 slice 4: compiles the benchmark harness in this directory (the *.java.txt files) into a scratch directory
# against the classes `./gradlew classes` built (JDK 17), and runs one section or all of them:
#
#   verification/issue-38-space-content/pr4/bench/run-bench.sh [state|activation|interest|churn|all]
#
# Nothing here is built by Gradle or copied into modules/. The JVM is the one on the path with a fixed 2 GiB heap and the
# throughput collector, so two runs on one machine are comparable; stop anything heavy first, because these are timings.
# The output of the last run is committed beside this file as bench-<section>.txt.

set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "${here}/../../../.." && pwd)"
export JAVA_HOME="${JAVA_HOME:-/home/kihi2024/.local/jdks}"
export PATH="${JAVA_HOME}/bin:${PATH}"
gson="$(find "${HOME}/.gradle/wrapper/dists" -name 'gson-2*.jar' | sort | head -1)"
slf4j="$(find "${HOME}/.gradle/wrapper/dists" -name 'slf4j-api-1*.jar' | sort | head -1)"
scratch="$(mktemp -d)"
trap 'rm -rf "${scratch}"' EXIT

# The classes measured must be the sources': a stale build is refused, not timed.
for module in model contract domain application persistence replication bootstrap; do
    newest_in="${root}/modules/voidcraft-${module}/src/main"
    built="${root}/build/subprojects/voidcraft-${module}/classes/java/main"
    [ "${module}" = bootstrap ] && built="${root}/build/classes/java/main"
    [ -d "${newest_in}" ] || continue
    newest_class="$(find "${built}" -name '*.class' -printf '%T@\n' 2>/dev/null | sort -nr | sed -n 1p)"
    [ -n "${newest_class}" ] || { echo "no classes in ${built}: run ./gradlew classes first" >&2; exit 2; }
    if [ -n "$(find "${newest_in}" -name '*.java' -newermt "@${newest_class%.*}" -print 2>/dev/null | sed -n 1p)" ]; then
        echo "stale: ${newest_in} has sources newer than ${built}: run ./gradlew classes first" >&2
        exit 2
    fi
done

classpath="${root}/build/classes/java/main:${root}/build/resources/main"
for module in model contract domain application persistence replication; do
    classpath="${classpath}:${root}/build/subprojects/voidcraft-${module}/classes/java/main"
done
classpath="${classpath}:${gson}:${slf4j}"

mkdir -p "${scratch}/src/dev/voidcraft/bench" "${scratch}/out"
for file in "${here}"/*.java.txt; do
    name="$(basename "${file}" .java.txt)"
    cp "${file}" "${scratch}/src/dev/voidcraft/bench/${name}.java"
done
javac --release 17 -cp "${classpath}" -d "${scratch}/out" "${scratch}"/src/dev/voidcraft/bench/*.java
java -Xms2g -Xmx2g -XX:+UseParallelGC -cp "${scratch}/out:${classpath}" dev.voidcraft.bench.Main "${1:-all}"
