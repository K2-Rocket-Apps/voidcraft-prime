#!/usr/bin/env bash
#
# Proves, against a real dedicated server, that `/voidcraftdev ship spawnfixture`
# creates a genuine Valkyrien Skies ship and that Voidcraft then discovers it
# through the ordinary adapter lifecycle.
#
# This exists because the interesting claim in that command is not testable in a
# unit test. `VsTestShipPlanTest` pins the placement arithmetic in a plain JVM,
# but "driving the `valkyrienskies:ship_assembler` item through Minecraft's own
# `Item#useOn` with a synthetic context actually assembles a ship on 2.4.11" is a
# statement about a third-party mod's runtime behaviour, and the only honest way
# to check it is to run it.
#
# What the assertions establish, in order:
#
#   1. the developer command suite is off until the flag is set, and the flag
#      actually reaches the forked game JVM;
#   2. a fresh world genuinely starts with no ships (`no active ships`) — so the
#      ship seen later cannot have come from anywhere else;
#   3. the command reports an assembled Valkyrien Skies ship;
#   4. `ship list` then reports an ACTIVE Voidcraft ship. This is the one that
#      matters: nothing in the spawn path registers anything with Voidcraft, so a
#      ship can only appear in that list by having been found by
#      `VsShipAdapter.reconcileLifecycle()` through `getLoadedShips()` and promoted
#      past the DISCOVERED -> ACTIVE gate, exactly like a hand-assembled ship.
#
# Usage: scripts/dev-ship-spawn-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime"
log_file="${report_dir}/dev-ship-spawn-smoke.log"
summary_file="${report_dir}/dev-ship-spawn-smoke.txt"
run_dir="run"

# The plate's centre. Chunk 0,0 is inside the always-loaded spawn radius, and the
# 7x7 footprint spans blocks 5..11 on both axes, so the whole plate is in it. On
# the classic flat preset bedrock is at y=-64 and grass at y=-61, so a plate at
# y=-60 is built in air and comes to rest on the ground it was built over.
plate_x=8
plate_y=-60
plate_z=8

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir}/voidcraft-spawn-smoke" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"

server_port="$(python3 - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"
echo "==> using loopback port ${server_port}"

cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=voidcraft-spawn-smoke
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=4
simulation-distance=4
max-players=1
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

: > "${log_file}"

# Waits for a line to appear in the log the server is still writing. The console
# driver below cannot simply sleep a fixed time: a cold start on a loaded host
# takes far longer than a warm one, and a fixed sleep would either flake or make
# every run pay for the worst case.
wait_for_line() {
    local pattern="$1"
    local timeout_seconds="$2"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qF -- "${pattern}" "${log_file}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

# Everything this run types at the console, in order, with the waits that make
# each step meaningful.
drive_console() {
    wait_for_line 'For help, type' 300 || {
        echo "stop"
        return 0
    }
    # The fresh-world baseline, before anything has been created.
    echo "voidcraftdev ship list"
    sleep 2
    echo "voidcraftdev ship spawnfixture ${plate_x} ${plate_y} ${plate_z}"
    # Valkyrien Skies has to load the new shipyard chunks before the ship appears
    # in getLoadedShips(); ADR-0005 measured roughly two seconds of connectivity
    # events for a 49-block plate. Wait for the adapter to have seen it rather
    # than guessing, then fall through to the list either way so a failure is
    # visible in the log rather than hidden behind a timeout.
    wait_for_line 'Voidcraft developer test ship assembled' 60 || true
    sleep 20
    echo "voidcraftdev ship list"
    sleep 5
    # An ordinary assembled fixture has no preset bay or commissioning grant.
    local ship
    ship="$(sed -nE 's/.*active ships: ship#([0-9]+).*/\1/p' "${log_file}" | tail -1)"
    if [[ -n "${ship}" ]]; then
        echo "voidcraftdev drones ${ship}"
        wait_for_line "No commissioned fleet on ship#${ship}" 15 || true
    fi
    echo "stop"
}

echo "==> booting dedicated server with -Dvoidcraft.devCommands=true"
set +e
drive_console | ./gradlew runServer --no-daemon --console=plain \
    -Dvoidcraft.devCommands=true 2>&1 | tee -a "${log_file}"
gradle_status="${PIPESTATUS[1]}"
set -e

fail() {
    echo "FAIL: $*" >&2
    echo "FAIL: $*" >> "${summary_file}"
    exit 1
}

require_line() {
    local description="$1"
    local pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "ok   ${description}"
        echo "ok   ${description}" >> "${summary_file}"
    else
        fail "${description} (expected to match: ${pattern})"
    fi
}

reject_line() {
    local description="$1"
    local pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "FAIL ${description}" >&2
        grep -nE -- "${pattern}" "${log_file}" | head -20 >&2
        fail "${description}"
    fi
    echo "ok   ${description}"
    echo "ok   ${description}" >> "${summary_file}"
}

: > "${summary_file}"
{
    echo "# /voidcraftdev ship spawnfixture runtime smoke"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $("${JAVA_HOME:-/usr}/bin/java" -version 2>&1 | head -1)"
    echo "plate: ${plate_x} ${plate_y} ${plate_z}"
    echo "serverPort: ${server_port}"
    echo "gradleExitStatus: ${gradle_status}"
    echo
} >> "${summary_file}"

test "${gradle_status}" -eq 0 || fail "runServer exited with status ${gradle_status}"

require_line "the generic ship received no drone grant" "No commissioned fleet on ship#[0-9]+"
require_line "server finished starting" "For help, type"
require_line "the developer command flag reached the game JVM" \
    "Voidcraft developer commands are ENABLED"
require_line "the fresh world started with no ships" "no active ships"
require_line "the command assembled a Valkyrien Skies ship" \
    "Voidcraft developer test ship assembled: Valkyrien Skies ship [0-9]+"
require_line "the reply named the plate and its block count" \
    "assembled Valkyrien Skies ship [0-9]+ from a 7x7 stone plate \(49 blocks\) at ${plate_x} ${plate_y} ${plate_z}"
# The assertion this script exists for: an ACTIVE Voidcraft ship the spawn path
# never registered, so it can only have arrived through ordinary discovery.
require_line "Voidcraft discovered the new ship through the normal adapter lifecycle" \
    "active ships: ship#[0-9]+"
require_line "server stopped on the console command" "Stopping server"
require_line "world saved during shutdown" "Saving worlds"

reject_line "the spawn command did not report a failure" \
    "(Valkyrien Skies did not create a ship|the Valkyrien Skies ship assembler failed|no item is registered as)"
reject_line "no unexpected error escaped a dev command executor" \
    "(unexpected error:|unexpected failure in a devcommand executor)"
reject_line "no Voidcraft class failed to load" \
    "dev[./]voidcraft.*(NoClassDefFoundError|ClassNotFoundException|NoSuchMethodError)"
reject_line "no crash report" \
    "(Failed to start the minecraft server|A fatal error|Minecraft ran into a problem)"
reject_line "no server initialisation failure" \
    "(Failed to initialize server|Exception in server tick loop)"

if compgen -G "${run_dir}/crash-reports/*.txt" > /dev/null; then
    for crash in "${run_dir}"/crash-reports/*.txt; do
        cp "${crash}" "${report_dir}/"
    done
    fail "the server wrote a crash report"
fi
echo "ok   no crash report file was written" >> "${summary_file}"

echo "PASS: spawnfixture created a real ship and Voidcraft discovered it" | tee -a "${summary_file}"
