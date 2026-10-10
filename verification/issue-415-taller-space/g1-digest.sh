#!/usr/bin/env bash
#
# Prints the G1 placement digest from the classes already built from this tree (build/subprojects/*/classes),
# compiling G1PlanDigest.java.txt in a scratch directory so nothing enters the source tree.
#
# It is a pin taken from the pre-change binary: Phase B's regression test asserts these exact lines through the
# new code, so "a G1 world loads with no object moved" is held to what slice 1's classes actually produced.
#
# Usage: verification/issue-415-taller-space/g1-digest.sh      (JDK 17; run `./gradlew compileJava` first)
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "${root}"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17 installation}"
classes="build/subprojects/voidcraft-model/classes/java/main:build/subprojects/voidcraft-domain/classes/java/main"
scratch="$(mktemp -d)"
trap 'rm -rf "${scratch}"' EXIT
cp verification/issue-415-taller-space/G1PlanDigest.java.txt "${scratch}/G1PlanDigest.java"
"${JAVA_HOME}/bin/javac" -d "${scratch}/out" -cp "${classes}" "${scratch}/G1PlanDigest.java"
echo "# G1 placement digest, from the classes in build/subprojects at $(git rev-parse --short HEAD)"
"${JAVA_HOME}/bin/java" -cp "${scratch}/out:${classes}" G1PlanDigest
