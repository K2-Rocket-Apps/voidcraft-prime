#!/usr/bin/env bash
#
# Issue #599's live reproduction harness: hulls flown into the ground on a real dedicated server, with the
# physics-step flight recorder on (-Dvoidcraft.flightTrace=true, VsFlightRecorder).
#
# For each hull in LAUNCH_SHIPS (default "endeavour strake") the server builds her on a superflat overworld with
# `ship spawn`, and the Helm flies a fixed programme through `/voidcraftdev helm` (the production FlightController,
# allocator and P10 under a server grant):
#
#   climb    up for LAUNCH_CLIMB_S seconds, then All Stop (hover holds her)
#   cruise   forward for 4 s, All Stop
#   descend  down until she is on the ground, held down for LAUNCH_GROUND_S seconds (sustained ground contact)
#   scrape   forward while still holding down (moving ground contact)
#   tilt     pitch down then forward into the ground (edge/corner contact)
#   drop     up again, then `idle` from height: support off, she falls and strikes the ground
#
# Every phase is marked in the log (`say LAUNCH <ship> <phase>`) and followed by `inspect flight`. The recorder writes
# a FLIGHTTRACE INCIDENT block for any physics step whose velocity change nothing Voidcraft applied (nor gravity)
# explains by more than LAUNCH_RESIDUAL m/s, or when she passes LAUNCH_SPEED m/s. `scripts/ship-launch-judge.py`
# then reads the log.
#
# Environment:
#   LAUNCH_SHIPS        hulls to fly (endeavour, strake, tempest, drone, halcyon)
#   LAUNCH_RESIDUAL     recorder residual threshold, m/s per step (default 2)
#   LAUNCH_SPEED        recorder speed threshold, m/s (default 60)
#   LAUNCH_CLIMB_S      seconds of climb (default 6)
#   LAUNCH_GROUND_S     seconds held down on the ground (default 10)
#   LAUNCH_EXTRA_JVM    extra -D flags for the server (e.g. a fix's off switch)
#   LAUNCH_TAG          name for the log (default "run")
#   LAUNCH_MODE         "programme" (default, the fixed programme above) or "soak" (see soak below)
#   LAUNCH_SOAK_MIN     soak length in minutes (default 15); LAUNCH_SEED the maneuver seed (default 599);
#                       LAUNCH_SOAK_GAP metres between spawned hulls (default 90)
#
# Usage: scripts/ship-launch-repro.sh
# Exit:  the judge's.

set -uo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export PATH="${JAVA_HOME}/bin:${PATH}"

tag="${LAUNCH_TAG:-run}"
report_dir="build/reports/runtime/ship-launch"
log_file="${report_dir}/${tag}.log"
run_dir="run"
level_name="voidcraft-ship-launch-${tag}"
ships="${LAUNCH_SHIPS:-endeavour strake}"
climb_s="${LAUNCH_CLIMB_S:-6}"
ground_s="${LAUNCH_GROUND_S:-10}"
base_x=4000
base_y=-60
base_z=4000

max_tick_time=60000
heap="3G"
case " ${ships} " in
    *" tempest "*) max_tick_time=-1; heap="6G" ;;
esac

mkdir -p "${report_dir}" "${run_dir}"
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${log_file}"

server_port="$(python3 - <<'PY'
import socket
with socket.socket() as probe:
    probe.bind(("127.0.0.1", 0))
    print(probe.getsockname()[1])
PY
)"

cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=10
simulation-distance=6
max-players=2
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
max-tick-time=${max_tick_time}
PROPERTIES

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

mark() {
    echo "say LAUNCH $1 $2"
    sleep 1
    echo "voidcraftdev inspect flight $3"
    sleep 1
}

# The latest `9 pose:` line's height for the ship whose inspect block ends the log.
last_height() {
    grep -oE '9 pose: at \([-0-9.]+, [-0-9.]+, [-0-9.]+\)' "${log_file}" | tail -1 \
        | sed -E 's/.* at \(//; s/\)$//; s/,//g' | awk '{print $2}'
}

fly_one() {
    local kind="$1"
    local offset="$2"
    local leg="$3"
    local x=$((base_x + offset))
    echo "forceload add $((x - 160)) $((base_z - 160)) $((x + 160)) $((base_z + 160))"
    sleep 3
    echo "voidcraftdev ship spawn ${kind} ${x} ${base_y} ${base_z}"
    local spawned=""
    local waited=0
    while [ "${waited}" -lt 900 ] && [ -z "${spawned}" ]; do
        sleep 2
        waited=$((waited + 2))
        spawned="$(grep -oE "spawned as ship#[0-9]+" "${log_file}" | sed -n "${leg}p" | grep -oE '[0-9]+$' || true)"
    done
    if [ -z "${spawned}" ]; then
        echo "say LAUNCH ${kind} NOSPAWN"
        return
    fi
    echo "say LAUNCH ${kind} SHIP ${spawned}"
    sleep 15
    mark "${kind}" rest "${spawned}"

    echo "voidcraftdev helm ${spawned} up"; sleep "${climb_s}"
    mark "${kind}" climbed "${spawned}"
    echo "voidcraftdev helm ${spawned} stop"; sleep 8
    mark "${kind}" hover "${spawned}"

    echo "voidcraftdev helm ${spawned} forward"; sleep 4
    echo "voidcraftdev helm ${spawned} stop"; sleep 6
    mark "${kind}" cruised "${spawned}"

    echo "voidcraftdev helm ${spawned} down"
    mark "${kind}" descending "${spawned}"
    sleep "${ground_s}"
    mark "${kind}" grounded "${spawned}"
    sleep "${ground_s}"
    mark "${kind}" grounded2 "${spawned}"

    echo "voidcraftdev helm ${spawned} forward"; sleep 1
    echo "voidcraftdev helm ${spawned} down"; sleep 1
    echo "voidcraftdev helm ${spawned} forward"; sleep 4
    mark "${kind}" scraped "${spawned}"
    echo "voidcraftdev helm ${spawned} stop"; sleep 6
    mark "${kind}" settled "${spawned}"

    echo "voidcraftdev helm ${spawned} up"; sleep 4
    echo "voidcraftdev helm ${spawned} stop"; sleep 4
    echo "voidcraftdev helm ${spawned} pitchdown"; sleep 3
    echo "voidcraftdev helm ${spawned} forward"; sleep 5
    mark "${kind}" tilted "${spawned}"
    echo "voidcraftdev helm ${spawned} down"; sleep 6
    mark "${kind}" tiltground "${spawned}"
    echo "voidcraftdev helm ${spawned} stop"; sleep 8
    mark "${kind}" tiltsettled "${spawned}"

    echo "voidcraftdev helm ${spawned} up"; sleep "$((climb_s + 4))"
    echo "voidcraftdev helm ${spawned} stop"; sleep 6
    mark "${kind}" dropheight "${spawned}"
    echo "voidcraftdev helm ${spawned} idle"; sleep 12
    mark "${kind}" dropped "${spawned}"
    sleep 8
    mark "${kind}" droppedlate "${spawned}"
    echo "say LAUNCH ${kind} DONE"
    echo "voidcraftdev ship despawn all"
    sleep 10
}

# Soak (LAUNCH_MODE=soak): every hull in LAUNCH_SHIPS spawned close together, then LAUNCH_SOAK_MIN minutes of
# seeded random Helm maneuvers on each (ground contacts and ship-to-ship contacts included), ENGAGE ALL weapons
# free on every hull for part of it so they fire on each other, and a save-all every five minutes. The issue is
# random in time, so this is the run that can catch it; the recorder writes whatever it catches.
soak() {
    local ids=()
    local leg=0
    local offset=0
    local kind
    echo "forceload add $((base_x - 120)) $((base_z - 120)) $((base_x + 360)) $((base_z + 200))"
    sleep 3
    for kind in ${ships}; do
        leg=$((leg + 1))
        echo "voidcraftdev ship spawn ${kind} $((base_x + offset)) ${base_y} ${base_z}"
        local spawned=""
        local waited=0
        while [ "${waited}" -lt 900 ] && [ -z "${spawned}" ]; do
            sleep 2
            waited=$((waited + 2))
            spawned="$(grep -oE "spawned as ship#[0-9]+" "${log_file}" | sed -n "${leg}p" | grep -oE '[0-9]+$' || true)"
        done
        [ -z "${spawned}" ] && { echo "say LAUNCH ${kind} NOSPAWN"; continue; }
        echo "say LAUNCH ${kind} SHIP ${spawned}"
        ids+=("${kind}:${spawned}")
        offset=$((offset + ${LAUNCH_SOAK_GAP:-90}))
        sleep 10
    done
    local maneuvers=(up up stop forward back port starboard down down stop yawleft yawright pitchup pitchdown \
        rollleft rollright forward down estop stop idle up)
    local seconds=$(( ${LAUNCH_SOAK_MIN:-15} * 60 ))
    local started=${SECONDS}
    local cycle=0
    RANDOM=${LAUNCH_SEED:-599}
    while [ $((SECONDS - started)) -lt "${seconds}" ]; do
        cycle=$((cycle + 1))
        local entry
        for entry in "${ids[@]}"; do
            local k="${entry%%:*}"
            local id="${entry##*:}"
            local m="${maneuvers[$((RANDOM % ${#maneuvers[@]}))]}"
            echo "voidcraftdev helm ${id} ${m}"
            if [ $((cycle % 6)) -eq 0 ]; then
                mark "${k}" "soak${cycle}" "${id}"
            fi
        done
        if [ $((cycle % 25)) -eq 5 ]; then
            for entry in "${ids[@]}"; do echo "voidcraftdev engage ${entry##*:} on all"; done
            echo "say LAUNCH ALL engage-on"
        fi
        if [ $((cycle % 25)) -eq 15 ]; then
            for entry in "${ids[@]}"; do echo "voidcraftdev engage ${entry##*:} off"; done
            echo "say LAUNCH ALL engage-off"
        fi
        if [ $((cycle % 75)) -eq 0 ]; then
            echo "save-all"
        fi
        sleep $((2 + RANDOM % 4))
    done
    for entry in "${ids[@]}"; do
        echo "voidcraftdev engage ${entry##*:} off"
        mark "${entry%%:*}" soakend "${entry##*:}"
    done
    echo "say LAUNCH ALL DONE"
}

drive() {
    wait_for_line 'For help, type' 400 || { echo "stop"; return 0; }
    sleep 5
    if [ "${LAUNCH_MODE:-programme}" = "soak" ]; then
        soak
        echo "stop"
        return 0
    fi
    local offset=0
    local leg=0
    for kind in ${ships}; do
        leg=$((leg + 1))
        fly_one "${kind}" "${offset}" "${leg}"
        offset=$((offset + 600))
    done
    echo "stop"
}

# shellcheck disable=SC2086
drive | ./gradlew runServer --offline \
    -Dvoidcraft.devCommands=true \
    -Dvoidcraft.flightTrace=true \
    "-Dvoidcraft.flightTrace.residual=${LAUNCH_RESIDUAL:-2}" \
    "-Dvoidcraft.flightTrace.speed=${LAUNCH_SPEED:-60}" \
    ${LAUNCH_EXTRA_JVM:-} \
    "-Dvoidcraft.runHeap=${heap}" \
    --console=plain 2>&1 | tee "${log_file}" > /dev/null
status="${PIPESTATUS[1]}"
echo "runServer exit ${status}" >> "${log_file}"

if [ "${LAUNCH_MODE:-programme}" = "soak" ]; then
    python3 scripts/ship-launch-judge.py --soak "${log_file}" ${ships}
else
    python3 scripts/ship-launch-judge.py "${log_file}" ${ships}
fi
