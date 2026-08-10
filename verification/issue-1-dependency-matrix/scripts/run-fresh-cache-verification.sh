#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
project_dir="$(cd -- "${script_dir}/.." && pwd)"
label="${1:-linux-x86_64-jdk17}"

if [[ ! "${label}" =~ ^[A-Za-z0-9._-]+$ ]]; then
    echo "Evidence label must contain only letters, digits, dot, underscore, or dash." >&2
    exit 2
fi

: "${JAVA_HOME:?Set JAVA_HOME to an installed JDK 17 before running this script.}"
if [[ ! -x "${JAVA_HOME}/bin/java" || ! -x "${JAVA_HOME}/bin/javac" ]]; then
    echo "JAVA_HOME does not contain executable java and javac binaries: ${JAVA_HOME}" >&2
    exit 2
fi
if [[ "$("${JAVA_HOME}/bin/javac" -version 2>&1)" != javac\ 17.* ]]; then
    echo "Issue #1 verification requires JDK 17 exactly." >&2
    exit 2
fi

scratch="$(mktemp -d -t voidcraft-issue1.XXXXXXXX)"
cleanup() {
    if [[ -d "${scratch}" && "$(basename -- "${scratch}")" == voidcraft-issue1.* ]]; then
        rm -rf -- "${scratch}"
    else
        echo "Refusing to remove unexpected scratch path: ${scratch}" >&2
    fi
}
trap cleanup EXIT

export GRADLE_USER_HOME="${scratch}/gradle-user-home"
project_cache="${scratch}/project-cache"
stage="${scratch}/evidence"
evidence_dir="${project_dir}/evidence/${label}"
mkdir -p -- "${project_cache}" "${stage}" "${evidence_dir}"

run_gradle() {
    "${project_dir}/gradlew" \
        --no-daemon \
        --console=plain \
        --project-cache-dir "${project_cache}" \
        "$@"
}

{
    echo "issue=CrazyMan28/voidcraft-prime#1"
    echo "evidence_label=${label}"
    echo "gradle_user_home_started_empty=true"
    echo "project_cache_started_empty=true"
    echo "java_home=${JAVA_HOME}"
    "${JAVA_HOME}/bin/java" -version 2>&1
    "${JAVA_HOME}/bin/javac" -version 2>&1
    uname -a
    if [[ -r /etc/os-release ]]; then
        sed -n '1,24p' /etc/os-release
    fi
    ldd --version 2>&1 | sed -n '1,2p'
    lscpu | sed -n '1,22p'
    free -h
} > "${stage}/environment.txt"

run_gradle verifyMatrix 2>&1 | tee "${stage}/fresh-cache-build.txt"
run_gradle verifyMatrix --offline --rerun-tasks 2>&1 | tee "${stage}/offline-replay-build.txt"

profiles=(conservative candidate)
configurations=(modImplementation compileClasspath runtimeClasspath clientRuntimeClasspath)
for profile in "${profiles[@]}"; do
    for configuration in "${configurations[@]}"; do
        run_gradle ":${profile}:dependencies" --configuration "${configuration}" \
            > "${stage}/${profile}-${configuration}-dependencies.txt" 2>&1
    done

    for dependency in \
        net.fabricmc:fabric-loader \
        net.fabricmc.fabric-api:fabric-api \
        org.valkyrienskies:valkyrienskies-120-fabric \
        org.valkyrienskies.core:api \
        io.github.llamalad7:mixinextras-fabric; do
        safe_name="${dependency//[:.]/-}"
        run_gradle ":${profile}:dependencyInsight" \
            --configuration modImplementation \
            --dependency "${dependency}" \
            > "${stage}/${profile}-${safe_name}-insight.txt" 2>&1
    done

    for report in "${project_dir}/${profile}/build/reports/dependency-matrix/"*.csv; do
        cp -- "${report}" "${stage}/${profile}-$(basename -- "${report}")"
    done
done

(
    cd -- "${project_dir}"
    sha256sum \
        README.md \
        build.gradle \
        settings.gradle \
        gradle.properties \
        gradlew \
        gradlew.bat \
        gradle/wrapper/gradle-wrapper.jar \
        gradle/wrapper/gradle-wrapper.properties \
        gradle/verification-metadata.xml \
        conservative/build.gradle \
        conservative/gradle.lockfile \
        candidate/build.gradle \
        candidate/gradle.lockfile \
        scripts/run-fresh-cache-verification.sh \
        src/probe/clientJava/dev/voidcraft/verification/issue1/ClientVsApiProbe.java \
        src/probe/java/dev/voidcraft/verification/issue1/StableVsMinecraftFacadeProbe.java \
        src/probe/kotlin/dev/voidcraft/verification/issue1/AdapterBoundaryVsApiProbe.kt \
        src/probe/kotlin/dev/voidcraft/verification/issue1/StableVsApiProbe.kt
) > "${stage}/verification-inputs.sha256"

for report in "${stage}/"*; do
    install -m 0644 -- "${report}" "${evidence_dir}/$(basename -- "${report}")"
done

echo "Archived fresh-cache verification under ${evidence_dir}"
