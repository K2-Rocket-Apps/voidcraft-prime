#!/bin/bash
# SessionStart hook for Claude Code on the web.
#
# Voidcraft Prime is a Fabric/Loom Minecraft mod (see CONTRIBUTING.md). It needs
# exactly JDK 17 (Loom 1.10.5 requires a Java 17 build JVM) plus network access
# to Maven Central, the Fabric Maven, and the Valkyrien Skies Maven to resolve
# Minecraft, mappings, Fabric API, and VS.
#
# This script only runs in Claude Code on the web (see the $CLAUDE_CODE_REMOTE
# guard below) and never touches a contributor's own machine or CI, which
# already installs JDK 17 itself (.github/workflows/ci.yml, actions/setup-java).
#
# IMPORTANT — read this before assuming a fresh session will be fast:
# A SessionStart hook (this file) gets NO caching across sessions: every brand
# new cloud session re-runs it from scratch on a clean VM, unlike a cloud
# environment's own "setup script" (configured in the environment dialog at
# claude.ai/code, not in git), whose result IS snapshotted and reused by every
# later session in that environment. The apt-get installs below are cheap and
# idempotent, but the `./gradlew build` at the end genuinely re-downloads
# several hundred MiB of Minecraft/Fabric/Valkyrien Skies on every fresh
# session unless this environment's setup script already warmed ~/.gradle
# (see the JDK/tooling installs this script does — put the same apt-get lines
# in the environment's setup script to make them instant instead of redone
# here every time).
#
# This hook runs asynchronously (see the JSON line below) so a cold, several-
# minute-long first build does not block Claude from responding: Claude can
# start working immediately and check on this script's progress/log instead
# of the whole session stalling until it finishes.
set -euo pipefail

if [ "${CLAUDE_CODE_REMOTE:-}" != "true" ]; then
  exit 0
fi

echo '{"async": true, "asyncTimeout": 900000}'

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

# --- Runtime smoke test tooling (scripts/dedicated-server-smoke.sh, ---------
# --- scripts/client-smoke.sh) -----------------------------------------------
# Neither smoke script is part of `./gradlew build`, but both are baseline
# verification commands (AGENTS.md, CONTRIBUTING.md) and CI's
# dedicated-server-smoke job runs the first one. The server smoke needs only a
# JVM; the client smoke needs an X server and software OpenGL, since a web
# session has no real display or GPU.
missing_pkgs=()
command -v python3 >/dev/null 2>&1 || missing_pkgs+=(python3)
command -v xvfb-run >/dev/null 2>&1 || missing_pkgs+=(xvfb)
[ -e /usr/lib/x86_64-linux-gnu/libGL.so.1 ] || missing_pkgs+=(libgl1 libgl1-mesa-dri libglx-mesa0)

if [ "${#missing_pkgs[@]}" -gt 0 ]; then
  echo "Installing runtime smoke-test tooling: ${missing_pkgs[*]}..."
  apt-get update -qq
  DEBIAN_FRONTEND=noninteractive apt-get install -y -qq "${missing_pkgs[@]}"
fi

# --- Audio asset tooling (scripts/render-combat-sounds.py, docs/combat-audio.md)
# Only needed when regenerating combat sound assets, never by ./gradlew build
# (CONTRIBUTING.md "Module layout"). Best-effort: this is optional tooling, so
# a failure here must not fail the whole session start.
if ! command -v ffmpeg >/dev/null 2>&1; then
  echo "Installing ffmpeg (combat sound asset regeneration)..."
  apt-get update -qq || true
  DEBIAN_FRONTEND=noninteractive apt-get install -y -qq ffmpeg || \
    echo "ffmpeg install failed; scripts/render-combat-sounds.py will be unavailable." >&2
fi
if ! python3 -c "import numpy, soundfile" >/dev/null 2>&1; then
  echo "Installing numpy/soundfile (combat sound asset regeneration)..."
  python3 -m pip install --quiet --break-system-packages numpy soundfile || \
    echo "pip install failed; scripts/render-combat-sounds.py will be unavailable." >&2
fi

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
# Minecraft, mappings, Fabric API, and Valkyrien Skies into ~/.gradle so that
# later `./gradlew ...` commands in *this* session don't re-download them.
./gradlew build --no-daemon --console=plain --stacktrace
