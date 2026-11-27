#!/usr/bin/env bash
#
# Real dedicated-server check for the USS Horizon STANDARD cruiser.
# Geometry, grade counts, six-face charging and the generating network are also
# covered by HorizonHullTest and HorizonReadinessIntegrationTest.
# Does not establish client visuals, multiplayer crew movement or every firing arc.
set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export PATH="${JAVA_HOME}/bin:${PATH}"

report_dir="build/reports/runtime"
log_file="${report_dir}/horizon-live-smoke.log"
summary_file="${report_dir}/horizon-live-smoke.txt"
run_dir="run"
level_name="voidcraft-horizon-live-smoke"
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

    echo "voidcraftdev ship spawn horizon ${plate_x} ${plate_y} ${plate_z}"
    wait_for_line 'USS Horizon spawned as ship#[0-9]+' 480 || { echo "stop"; return 0; }
    # Plant + shield charge need wall-clock settle; discovery alone is not readiness.
    sleep 60
    echo "voidcraftdev ship spawned"
    wait_for_line 'spawned ships:|ship spawn' 60 || true
    sleep 2

    local horizon
    horizon="$(grep -oE 'USS Horizon spawned as ship#[0-9]+|Horizon spawned as ship#[0-9]+' "${log_file}" \
        | tail -1 | grep -oE '[0-9]+$' || true)"
    printf 'STRAKE %s\n' "${horizon:-}" >> "${summary_file}"

    if [ -n "${horizon}" ]; then
        echo "voidcraftdev lint ${horizon}"
        sleep 5
        echo "voidcraftdev inspect power ${horizon}"
        sleep 4
        echo "voidcraftdev inspect reactor ${horizon}"
        sleep 4
        echo "voidcraftdev inspect shield ${horizon}"
        sleep 4
        echo "voidcraftdev inspect condition ${horizon}"
        sleep 3
        echo "voidcraftdev inspect component ${horizon} voidcraft:weapon/phaser_array"
        sleep 3
        for family in weapon/nullstar_mount weapon/flak_mount launcher/mount defense/hull_field_emitter; do
            echo "voidcraftdev inspect component ${horizon} voidcraft:${family}"
            sleep 2
        done
        echo "voidcraftdev inspect component ${horizon} voidcraft:sensor/search_array"
        sleep 3
        echo "voidcraftdev inspect tractor ${horizon}"
        sleep 3
        local emitter
        emitter="$(grep -oE 'component#[0-9]+ standard at=' "${log_file}" | tail -1 \
            | grep -oE 'component#[0-9]+' | grep -oE '[0-9]+$' || true)"
        if [ -n "${emitter}" ]; then
            echo "voidcraftdev tractor ${horizon} ${emitter} hold boresight"
            sleep 4
        fi

        echo "voidcraftdev inspect component ${horizon} voidcraft:thruster/main_engine"
        sleep 3
        echo "voidcraftdev inspect propulsion ${horizon}"
        sleep 4
        echo "voidcraftdev helm ${horizon} forward"
        sleep 8
        echo "voidcraftdev inspect flight ${horizon}"
        sleep 4
        echo "voidcraftdev helm ${horizon} stop"
        sleep 2

        echo "voidcraftdev inspect component ${horizon} voidcraft:weapon/beam_mount"
        sleep 3
        local beam
        beam="$(grep -oE 'from=voidcraft:beam_mount@|component#[0-9]+ voidcraft:weapon/beam_mount' "${log_file}" \
            | tail -1 | grep -oE 'component#[0-9]+' | grep -oE '[0-9]+$' || true)"
        if [ -z "${beam}" ]; then
            beam="$(grep -oE 'component#[0-9]+ voidcraft:weapon/beam_mount' "${log_file}" \
                | tail -1 | grep -oE '[0-9]+' | head -1 || true)"
        fi
        if [ -n "${beam}" ]; then
            echo "voidcraftdev fire ${horizon} ${beam}"
            sleep 5
        fi

        echo "voidcraftdev ship despawn all"
        sleep 8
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
    echo "# Horizon Standard cruiser live smoke"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $(java -version 2>&1 | head -1)"
    echo "gradleExitStatus: ${status}"
} >> "${summary_file}"

test "${status}" -eq 0 || fail "runServer exited with status ${status}"
require_in "developer commands enabled" "Voidcraft developer commands are ENABLED"
require_in "Horizon spawn completed" "USS Horizon spawned as ship#[0-9]+"
# Exact inspector prefixes — do not match space "generation=" or tractor alarm=NOMINAL.
require_in "Horizon lint answered" "LINT_JSON|complete=(true|false)|\\[PASS\\]|\\[FAIL\\]|\\[WARN\\]"
require_in "Horizon inspect power answered" "power: networks="
require_in "Horizon has a single power network" "power: networks=1 isolated=0"
require_in "Horizon power network has generation" "gen=[1-9][0-9]*"
require_in "Horizon lint power networks have generation" \
    '"code":"power.networks_generated","message":"all published power networks contain generation"'
require_in "Horizon inspect reactor answered" "reactors=16 worstAlarm="
require_in "Horizon inspect shield answered" "shield: revision=|field:"
for face in FORWARD AFT PORT STARBOARD DORSAL VENTRAL; do
    require_in "Horizon ${face} has positive charge" "${face}:charge=[1-9][0-9]*"
done
require_in "Horizon inspect condition answered" "condition: (NOMINAL|CAUTION) at tick"
require_in "Horizon fresh condition is not CRITICAL" "condition: (NOMINAL|CAUTION) at tick [0-9]+, "
require_in "Horizon has STANDARD phaser arrays" "from=voidcraft:phaser_array@"
require_in "Horizon has STANDARD Nullstar launchers" "from=voidcraft:nullstar_launcher@"
require_in "Horizon has STANDARD flak cannons" "from=voidcraft:flak_cannon@"
require_in "Horizon search array discovered" "from=voidcraft:search_array@"
require_in "Horizon STANDARD tractor present" "component#[0-9]+ standard at=.*forward=\\(0\\.0,-1\\.0,0\\.0\\)"
require_in "Horizon tractor HOLD was APPLIED" "voidcraft:tractor\\.set_mode.*was APPLIED"
require_in "Horizon main engines discovered" "from=voidcraft:main_engine@"
require_in "Horizon propulsion inspect answered" "propulsion: outcome="
require_in "Horizon Helm took forward" "ok, holding forward on ship#[0-9]+"
require_in "Horizon flight chain reports demand" "2 demand: requested:F="
require_in "Horizon flight chain reports allocation" "3 allocation: outcome="
require_in "Horizon flight chain published a frame" "5 published:v[0-9]+"
require_in "Horizon forward burn had feasible actuators" \
    "3 allocation: outcome=(SATURATED|ACHIEVED) feasible=[1-9][0-9]*"
require_in "Horizon body was not pinned static under thrust" \
    "7 body: static=false sleeping=(true|false) speed .* across the step that held F="
require_in "Horizon kinematics reported under burn" "8 kinematicsOf: "
require_in "Horizon pose reported under burn" "9 pose: at "
require_in "Horizon bow beam fire was APPLIED" \
    "weapon\\.request_fire for component#[0-9]+ on ship#[0-9]+ was APPLIED"
echo "PASS horizon-live-smoke" | tee -a "${summary_file}"
