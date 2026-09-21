#!/bin/bash
# SessionStart hook for Claude Code on the web.
#
# Voidcraft Prime is a Fabric/Loom Minecraft mod (see CONTRIBUTING.md). It needs
# exactly JDK 17 (Loom 1.10.5 requires a Java 17 build JVM; the container image
# ships JDK 21 only) plus network access to Maven Central, the Fabric Maven, and
# the Valkyrien Skies Maven to resolve Minecraft, mappings, Fabric API, and VS.
#
# This script only runs in Claude Code on the web (see the $CLAUDE_CODE_REMOTE
# guard below) and never touches a contributor's own machine or CI, which
# already installs JDK 17 itself (.github/workflows/ci.yml, actions/setup-java).
set -euo pipefail

if [ "${CLAUDE_CODE_REMOTE:-}" != "true" ]; then
  exit 0
fi

cd "${CLAUDE_PROJECT_DIR}"

# --- JDK 17 (ADR-0001 / CONTRIBUTING.md "Prerequisites") --------------------
JDK17_HOME="/usr/lib/jvm/java-17-openjdk-amd64"

if [ ! -x "${JDK17_HOME}/bin/java" ]; then
  echo "Installing OpenJDK 17 (headless)..."
  apt-get update -qq
  DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openjdk-17-jdk-headless
fi

echo "export JAVA_HOME=${JDK17_HOME}" >> "${CLAUDE_ENV_FILE}"
echo "export PATH=${JDK17_HOME}/bin:\$PATH" >> "${CLAUDE_ENV_FILE}"

export JAVA_HOME="${JDK17_HOME}"
export PATH="${JDK17_HOME}/bin:${PATH}"

java -version

# --- Wrapper sanity (CONTRIBUTING.md troubleshooting table) -----------------
chmod +x ./gradlew
if head -c 2048 ./gradlew | grep -q $'\r'; then
  echo "gradlew has CRLF line endings; normalizing." >&2
  sed -i 's/\r$//' ./gradlew
fi

# --- Resolve and build ------------------------------------------------------
# `./gradlew build` is the repository's single documented gate (README.md,
# CONTRIBUTING.md): it compiles every module, runs the unit tests, and runs
# the format/architecture/pin/evidence checks. Running it here, once, resolves
# and caches Minecraft, mappings, Fabric API, and Valkyrien Skies into
# ~/.gradle so that later `./gradlew ...` commands in this session — and in
# future sessions, since container state persists across the cache this hook
# populates — do not re-download several hundred MiB of dependencies.
./gradlew build --no-daemon --console=plain --stacktrace
