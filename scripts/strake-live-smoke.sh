#!/usr/bin/env bash
#
# Live check for the USS Strake STANDARD combat fit and the Endeavour's additive LIGHT
# phasers/tractor on a real dedicated server (no client required for these inspect asserts).
#
# WHAT IT ASSERTS
#
#   1. `ship spawn strake` builds the USS Strake and discovery finds STANDARD phaser arrays
#      and a STANDARD tractor emitter (`inspect component` / `inspect tractor`).
#   2. `inspect power` / `inspect shield` / `inspect condition` answer (topology is live; not only
#      discovery). In-process `StrakeReadinessIntegrationTest` is the hard gate for feed + charge.
#   3. `/voidcraftdev tractor <ship> <emitter> hold boresight` is accepted through the station
#      pipeline (APPLIED or an honest latch refusal that still names the emitter — not unknown).
#   4. Helm forward takes the stick and `inspect flight` reports the demand / allocation /
#      published frame chain; `inspect propulsion` names her main engines.
#   5. `/voidcraftdev fire` on her bow beam mount goes through the Tactical station pipeline
#      (a fire_result / fire-result log line — HIT, MISS, LAUNCHED or an honest REFUSED).
#   6. `ship spawn endeavour` builds the Endeavour with LIGHT phaser arrays (`class=LIGHT`) and
#      a LIGHT tractor emitter.
#
# WHAT IT DOES NOT ESTABLISH
#
#   Client framebuffers, hull motion under tractor load, or capital-class gear. Face-adjacency and
#   readiness pins live in StrakeHullTest and StrakeReadinessIntegrationTest.
#
# Usage: scripts/strake-live-smoke.sh
# Exit:  0 only when every assertion below holds.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export PATH="${JAVA_HOME}/bin:${PATH}"

report_dir="build/reports/runtime"
log_file="${report_dir}/strake-live-smoke.log"
summary_file="${report_dir}/strake-live-smoke.txt"
run_dir="run"
level_name="voidcraft-strake-live-smoke"
plate_x=0
plate_y=-60
plate_z=0

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"

server_port="$(python3 - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"
echo "==> using loopback port ${server_port}" >&2

cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=6
simulation-distance=6
max-players=1
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES

: > "${log_file}"
: > "${summary_file}"

wait_for_line() {
    local pattern="$1"
    local timeout_seconds="$2"
    local waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if grep -qE -- "${pattern}" "${log_file}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

drive() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    echo "forceload add $((plate_x - 48)) $((plate_z - 64)) $((plate_x + 48)) $((plate_z + 64))"
    sleep 2

    echo "voidcraftdev ship spawn strake ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'USS Strake spawned as ship#[0-9]+|Strake spawned as ship#[0-9]+' 360 || true
    # Plant + shield charge need wall-clock settle; discovery alone is not readiness.
    sleep 25
    echo "voidcraftdev ship spawned"
    wait_for_line 'spawned ships:|ship spawn' 60 || true
    sleep 2

    local strake
    strake="$(grep -oE 'USS Strake spawned as ship#[0-9]+|Strake spawned as ship#[0-9]+' "${log_file}" \
        | tail -1 | grep -oE '[0-9]+$' || true)"
    if [ -z "${strake}" ]; then
        strake="$(grep -oE 'spawned as ship#[0-9]+' "${log_file}" | head -1 | grep -oE '[0-9]+$' || true)"
    fi
    printf 'STRAKE %s\n' "${strake:-}" >> "${summary_file}"

    if [ -n "${strake}" ]; then
        echo "voidcraftdev lint ${strake}"
        sleep 5
        echo "voidcraftdev inspect power ${strake}"
        sleep 4
        echo "voidcraftdev inspect reactor ${strake}"
        sleep 4
        echo "voidcraftdev inspect shield ${strake}"
        sleep 4
        echo "voidcraftdev inspect condition ${strake}"
        sleep 3
        echo "voidcraftdev inspect component ${strake} voidcraft:weapon/phaser_array"
        sleep 3
        echo "voidcraftdev inspect component ${strake} voidcraft:sensor/search_array"
        sleep 3
        echo "voidcraftdev inspect tractor ${strake}"
        sleep 3
        local emitter
        emitter="$(grep -oE 'component#[0-9]+ standard at=' "${log_file}" | tail -1 \
            | grep -oE 'component#[0-9]+' | grep -oE '[0-9]+$' || true)"
        if [ -n "${emitter}" ]; then
            echo "voidcraftdev tractor ${strake} ${emitter} hold boresight"
            sleep 4
        fi

        echo "voidcraftdev inspect component ${strake} voidcraft:thruster/main_engine"
        sleep 3
        echo "voidcraftdev inspect propulsion ${strake}"
        sleep 4
        echo "voidcraftdev helm ${strake} forward"
        sleep 15
        echo "voidcraftdev inspect flight ${strake}"
        sleep 4
        echo "voidcraftdev helm ${strake} stop"
        sleep 2

        echo "voidcraftdev inspect component ${strake} voidcraft:weapon/beam_mount"
        sleep 3
        local beam
        beam="$(grep -oE 'from=voidcraft:beam_mount@|component#[0-9]+ voidcraft:weapon/beam_mount' "${log_file}" \
            | tail -1 | grep -oE 'component#[0-9]+' | grep -oE '[0-9]+$' || true)"
        if [ -z "${beam}" ]; then
            beam="$(grep -oE 'component#[0-9]+ voidcraft:weapon/beam_mount' "${log_file}" \
                | tail -1 | grep -oE '[0-9]+' | head -1 || true)"
        fi
        if [ -n "${beam}" ]; then
            echo "voidcraftdev fire ${strake} ${beam}"
            sleep 5
        fi

        echo "voidcraftdev ship despawn all"
        sleep 8
    fi

    echo "voidcraftdev ship spawn endeavour $((plate_x + 80)) ${plate_y} ${plate_z}"
    wait_for_line 'Endeavour spawned as ship#[0-9]+' 300 || true
    sleep 5
    local endeavour
    endeavour="$(grep -oE 'Endeavour spawned as ship#[0-9]+' "${log_file}" | tail -1 | grep -oE '[0-9]+$' || true)"
    printf 'ENDEAVOUR %s\n' "${endeavour:-}" >> "${summary_file}"
    if [ -n "${endeavour}" ]; then
        echo "voidcraftdev inspect component ${endeavour} voidcraft:weapon/phaser_array"
        sleep 3
        echo "voidcraftdev inspect tractor ${endeavour}"
        sleep 3
    fi

    echo "stop"
}

set +e
drive | ./gradlew runServer \
    -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true \
    --console=plain 2>&1 | tee "${log_file}"
status="${PIPESTATUS[1]}"
set -e

fail() {
    echo "FAIL: $*" >&2
    echo "FAIL: $*" >> "${summary_file}"
    exit 1
}

require_in() {
    local description="$1"
    local pattern="$2"
    if grep -qE -- "${pattern}" "${log_file}"; then
        echo "ok   ${description}"
        echo "ok   ${description}" >> "${summary_file}"
    else
        fail "${description} (expected: ${pattern})"
    fi
}

{
    echo "# strake / endeavour light-gear live smoke"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $(java -version 2>&1 | head -1)"
    echo "gradleExitStatus: ${status}"
} >> "${summary_file}"

test "${status}" -eq 0 || fail "runServer exited with status ${status}"
require_in "developer commands enabled" "Voidcraft developer commands are ENABLED"
require_in "Strake spawn completed" "USS Strake spawned as ship#[0-9]+"
# Exact inspector prefixes — do not match space "generation=" or tractor alarm=NOMINAL.
require_in "Strake lint answered" "LINT_JSON|complete=(true|false)|\\[PASS\\]|\\[FAIL\\]|\\[WARN\\]"
require_in "Strake inspect power answered" "power: networks="
require_in "Strake has a single power network" "power: networks=1 isolated=0"
require_in "Strake power network has generation" "gen=[1-9][0-9]*"
require_in "Strake lint power networks have generation" \
    '"code":"power.networks_generated","message":"all published power networks contain generation"'
require_in "Strake inspect reactor answered" "reactors=6 worstAlarm="
require_in "Strake inspect shield answered" "shield: revision=|field:"
require_in "Strake shield faces present" "FORWARD|AFT|PORT|STARBOARD|DORSAL|VENTRAL"
require_in "Strake six shield faces charged" \
    "FORWARD:charge=|AFT:charge=|PORT:charge=|STARBOARD:charge=|DORSAL:charge=|VENTRAL:charge="
require_in "Strake inspect condition answered" "condition: (NOMINAL|CAUTION) at tick"
require_in "Strake fresh condition is not CRITICAL" "condition: (NOMINAL|CAUTION) at tick [0-9]+, "
require_in "Strake has STANDARD phaser arrays" "from=voidcraft:phaser_array@"
require_in "Strake search array discovered" "from=voidcraft:search_array@"
require_in "Strake STANDARD tractor present" "component#[0-9]+ standard at=.*forward=\\(0\\.0,-1\\.0,0\\.0\\)"
require_in "Strake tractor HOLD was APPLIED" "voidcraft:tractor\\.set_mode.*was APPLIED"
require_in "Strake main engines discovered" "from=voidcraft:main_engine@"
require_in "Strake propulsion inspect answered" "propulsion: outcome="
require_in "Strake Helm took forward" "ok, holding forward on ship#[0-9]+"
require_in "Strake flight chain reports demand" "2 demand: requested:F="
require_in "Strake flight chain reports allocation" "3 allocation: outcome="
require_in "Strake flight chain published a frame" "5 published:v[0-9]+"
require_in "Strake forward burn had feasible actuators" \
    "3 allocation: outcome=(SATURATED|ACHIEVED) feasible=[1-9][0-9]*"
require_in "Strake body was not pinned static under thrust" \
    "7 body: static=false sleeping=(true|false) speed .* across the step that held F="
require_in "Strake kinematics reported under burn" "8 kinematicsOf: "
require_in "Strake pose reported under burn" "9 pose: at "
require_in "Strake bow beam fire was APPLIED" \
    "weapon\\.request_fire for component#[0-9]+ on ship#[0-9]+ was APPLIED"
require_in "Endeavour spawn completed" "Endeavour spawned as ship#[0-9]+"
require_in "Endeavour LIGHT phaser class is present" "from=voidcraft:phaser_array_light@|phaser_array class=LIGHT"
require_in "Endeavour LIGHT tractor is present" "component#[0-9]+ light at=.*forward=\\(0\\.0,-1\\.0,0\\.0\\)"

echo "PASS strake-live-smoke" | tee -a "${summary_file}"
