#!/usr/bin/env bash
#
# Launches the Fabric development client with the Voidcraft Prime baseline
# installed, waits for it to finish its startup resource reload, holds it open,
# and shuts it down.
#
# What this proves: the client entry point runs, a window and OpenGL context are
# created, the startup resource reload completes and builds its texture atlases,
# the pinned Valkyrien Skies version loads, no client-only class fails to load,
# and the process is still healthy after an observation window.
#
# What this does not prove: that a human saw the title screen. This host has no
# framebuffer capture tool and, by the convention Issue #1 set, these scripts do
# not install system packages. The run happens under a virtual framebuffer with
# software rendering, so it also says nothing about a real GPU driver. Read the
# assertions below as exactly what they are.
#
# Usage: scripts/client-smoke.sh [seconds-to-observe-after-startup]
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

observe_seconds="${1:-45}"
startup_timeout_seconds="${CLIENT_SMOKE_TIMEOUT:-900}"
require_audio="${CLIENT_SMOKE_REQUIRE_AUDIO:-0}"

vs_version="$(awk -F= '/^vs_version=/ { print $2 }' gradle.properties)"
test -n "${vs_version}" || {
    echo "could not read vs_version from gradle.properties" >&2
    exit 1
}

report_dir="build/reports/runtime"
log_file="${report_dir}/client-smoke.log"
summary_file="${report_dir}/client-smoke.txt"

mkdir -p "${report_dir}"
: > "${log_file}"

command -v xvfb-run >/dev/null 2>&1 || {
    echo "FAIL: xvfb-run is required to run the client headlessly" >&2
    exit 1
}

echo "==> launching development client under Xvfb"
# Own process group: Minecraft outlives a plain kill of the Gradle process, so
# the whole group has to be signalled to stop it reliably.
setsid xvfb-run -a --server-args="-screen 0 1280x720x24" \
    ./gradlew runClient --no-daemon --console=plain > "${log_file}" 2>&1 &
launcher_pid=$!
process_group="$(ps -o pgid= -p "${launcher_pid}" 2>/dev/null | tr -d ' ' || echo "")"

stop_client() {
    if [ -n "${process_group}" ]; then
        kill -TERM "-${process_group}" 2>/dev/null || true
        local deadline=$(( SECONDS + 60 ))
        while kill -0 "${launcher_pid}" 2>/dev/null && (( SECONDS < deadline )); do
            sleep 2
        done
        kill -KILL "-${process_group}" 2>/dev/null || true
    fi
    wait "${launcher_pid}" 2>/dev/null || true
}
trap stop_client EXIT

wait_for() {
    local description="$1"
    local pattern="$2"
    local deadline=$(( SECONDS + startup_timeout_seconds ))
    while (( SECONDS < deadline )); do
        if grep -qF -- "${pattern}" "${log_file}"; then
            echo "ok   ${description}"
            return 0
        fi
        if ! kill -0 "${launcher_pid}" 2>/dev/null; then
            echo "FAIL: the client exited before ${description}" >&2
            tail -40 "${log_file}" >&2
            return 1
        fi
        sleep 5
    done
    echo "FAIL: timed out after ${startup_timeout_seconds}s waiting for ${description}" >&2
    tail -40 "${log_file}" >&2
    return 1
}

wait_for "client entry point ran" "Voidcraft Prime baseline initialised on the client entry point"
wait_for "window and OpenGL context created" "Backend library: LWJGL"
wait_for "startup resource reload built its texture atlases" "minecraft:textures/atlas"

echo "==> client reached the end of startup; observing for ${observe_seconds}s"
sleep "${observe_seconds}"

kill -0 "${launcher_pid}" 2>/dev/null || {
    echo "FAIL: the client exited on its own during the observation window" >&2
    tail -40 "${log_file}" >&2
    exit 1
}
echo "==> client still alive after the observation window; stopping it"
stop_client
trap - EXIT

{
    echo "# development client smoke"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $("${JAVA_HOME:-/usr}/bin/java" -version 2>&1 | head -1)"
    echo "display: Xvfb 1280x720x24, software rendering (llvmpipe)"
    echo "observedSeconds: ${observe_seconds}"
    echo
} > "${summary_file}"

require_line() {
    local description="$1"
    local pattern="$2"
    grep -qF -- "${pattern}" "${log_file}" || {
        echo "FAIL: ${description}" >&2
        exit 1
    }
    echo "ok   ${description}" | tee -a "${summary_file}"
}

reject_line_excluding() {
    local description="$1"
    local pattern="$2"
    local exclusion="$3"
    local ignored_label="$4"

    local matches remaining ignored
    matches="$(grep -nE -- "${pattern}" "${log_file}" || true)"
    remaining="$(printf '%s\n' "${matches}" | grep -vE -- "${exclusion}" | grep -v '^$' || true)"
    ignored="$(printf '%s\n' "${matches}" | grep -cE -- "${exclusion}" || true)"

    if [ -n "${remaining}" ]; then
        echo "FAIL ${description}" >&2
        printf '%s\n' "${remaining}" | head -20 >&2
        exit 1
    fi
    echo "ok   ${description} (${ignored} ${ignored_label} ignored)" | tee -a "${summary_file}"
}

reject_line() {
    local description="$1"
    local pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "FAIL ${description}" >&2
        grep -nE -- "${pattern}" "${log_file}" | head -20 >&2
        exit 1
    fi
    echo "ok   ${description}" | tee -a "${summary_file}"
}

require_line "client entry point ran" "Voidcraft Prime baseline initialised on the client entry point"
require_line "window and OpenGL context created" "Backend library: LWJGL"
require_line "startup resource reload built its texture atlases" "minecraft:textures/atlas"
require_line "the pinned Valkyrien Skies version loaded" "valkyrienskies ${vs_version}"

# Valkyrien Skies ships optional mod-compatibility mixins whose targets are
# absent on a minimal install; Fabric's mixin service logs one warning each.
reject_line_excluding "no class-loading failure" \
    "(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)" \
    "\[main/WARN\] \(FabricLoader/Mixin\)" \
    "Valkyrien Skies optional-compat mixin warnings"
reject_line "no Voidcraft class failed to load" \
    "dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)"
reject_line "no mod resolution failure" \
    "(Could not (execute|find) entrypoint|Mod resolution (failed|encountered an incompatible))"
reject_line "no crash report" \
    "(Minecraft ran into a problem|A fatal error|Failed to create window|EXCEPTION_ACCESS_VIOLATION)"
reject_line "no render thread exception" 'Exception in thread "Render thread"'

# Issue #126: the startup resource reload logs "Missing textures in model
# <id>..." for any block/item model whose texture reference doesn't resolve.
# Valkyrien Skies ships its own test fixtures with expected missing textures
# (they are not part of this mod's content), so this only rejects the pattern
# scoped to the voidcraft: namespace rather than the line generically.
reject_line "no missing-texture warning for a voidcraft: model" \
    "Missing textures in model voidcraft:"

# This VM has no sound card, so Minecraft cannot open an OpenAL device and
# disables audio. That is an environment fact, not a defect in this build, and
# Minecraft handles it by design ("Turning off sounds & music") and continues to
# the title screen. It is reported rather than hidden, and a host that does have
# audio can require it with CLIENT_SMOKE_REQUIRE_AUDIO=1.
if grep -qF "Sound engine started" "${log_file}"; then
    echo "ok   sound engine started" | tee -a "${summary_file}"
elif [ "${require_audio}" = "1" ]; then
    echo "FAIL: sound engine did not start and CLIENT_SMOKE_REQUIRE_AUDIO=1" >&2
    exit 1
else
    echo "note audio unavailable on this host; Minecraft disabled sound and continued" \
        | tee -a "${summary_file}"
fi

echo "PASS: development client started, rendered, and was stopped without errors" \
    | tee -a "${summary_file}"
