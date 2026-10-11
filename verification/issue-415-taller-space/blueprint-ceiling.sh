#!/usr/bin/env bash
#
# Issue #415: what a block-built object costs at radius 128, 200 and 320 (the proposed generation 2 ceiling), measured
# on the classes already built in a tree that has Issue #38's slice 2 (it needs Blueprints, which slice 1 lacks) and
# in which ContentType.MAX_RADIUS_METRES is 320. BlueprintCeiling.java.txt is compiled in a scratch directory, so
# nothing enters the source tree.
#
# Usage: verification/issue-415-taller-space/blueprint-ceiling.sh <tree>      (JDK 17; the tree has run ./gradlew compileJava)
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
tree="$(cd "${1:?usage: blueprint-ceiling.sh <tree>}" && pwd)"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17 installation}"
classes="${tree}/build/subprojects/voidcraft-model/classes/java/main:${tree}/build/subprojects/voidcraft-domain/classes/java/main"
scratch="$(mktemp -d)"
trap 'rm -rf "${scratch}"' EXIT
cp "${here}/BlueprintCeiling.java.txt" "${scratch}/BlueprintCeiling.java"
"${JAVA_HOME}/bin/javac" -d "${scratch}/out" -cp "${classes}" "${scratch}/BlueprintCeiling.java"
"${JAVA_HOME}/bin/java" -Xmx2g -cp "${scratch}/out:${classes}" BlueprintCeiling
