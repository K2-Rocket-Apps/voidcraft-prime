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
#   LAUNCH_MODE         "programme" (default, the fixed programme above), "soak", "stall", "fire", "ram" or "owner"
#                       (see each below)
#   LAUNCH_STALL_MS     how long each stall holds the server thread (default 3000)
#   LAUNCH_FIRE_S       seconds per phase of the fire programme (default 90)
#   LAUNCH_CLIENT       1 adds a real client under Xvfb (LAUNCH_DISPLAY, default :89) riding the fire target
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

# A real development client under Xvfb (LAUNCH_CLIENT=1): it joins, is put in survival with Resistance, and is
# dropped onto the target's hull, so a player rides her as one does in play. Its position is logged at every mark.
client_dir="run/ship-launch-client"
display_number="${LAUNCH_DISPLAY:-:89}"
player="Rider599"
xvfb_pid=""
client_pid=""
cleanup() {
    local pid
    for pid in $(pgrep java; pgrep -f gradlew); do
        if tr '\0' '\n' < "/proc/${pid}/environ" 2>/dev/null | grep -qx "DISPLAY=${display_number}"; then
            kill "${pid}" 2>/dev/null
        fi
    done
    [ -n "${client_pid}" ] && kill "${client_pid}" 2>/dev/null
    pkill -f "Xvfb ${display_number} " 2>/dev/null
}
trap cleanup EXIT

start_client() {
    mkdir -p "${client_dir}"
    printf 'renderDistance:10\nsimulationDistance:6\nonboardAdvancementTutorial:false\ntutorialStep:none\npauseOnLostFocus:false\n' \
        > "${client_dir}/options.txt"
    command -v Xvfb >/dev/null 2>&1 || { echo "say LAUNCH ALL NOCLIENT xvfb-missing"; return; }
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/${tag}-xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${report_dir}/${tag}-client.log" 2>&1 &
    client_pid=$!
}

# Puts the rider on top of a ship: above the centre her last `9 pose:` line gave, high enough to clear her, and lets
# her fall onto the hull.
board() {
    local ship="$1"
    echo "voidcraftdev inspect flight ${ship}"
    sleep 2
    local at
    at="$(grep -oE '9 pose: at \([-0-9.]+, [-0-9.]+, [-0-9.]+\)' "${log_file}" | tail -1 \
        | sed -E 's/.* at \(//; s/\)$//; s/,//g')"
    [ -z "${at}" ] && return
    read -r px py pz <<< "${at}"
    echo "gamemode survival ${player}"
    echo "effect give ${player} minecraft:resistance 100000 4 true"
    echo "effect give ${player} minecraft:saturation 100000 4 true"
    echo "tp ${player} ${px} $(awk -v y="${py}" 'BEGIN{print y + 14}') ${pz}"
    sleep 6
    echo "say LAUNCH ALL boarded"
}

rider() {
    [ "${LAUNCH_CLIENT:-0}" = "1" ] || return 0
    echo "data get entity ${player} Pos"
}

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
    rider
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

# Stall (LAUNCH_MODE=stall): one hull at a time, and at each chosen moment the server thread is held for
# LAUNCH_STALL_MS (default 3000) with `/voidcraftdev stall` while Valkyrien Skies' physics thread keeps stepping her
# under the last wrench Voidcraft published: as Up is pressed, hovering, flying forward, held down on the ground,
# and falling with her support off. Each stall is marked before and after and followed by `inspect flight`.
stall_one() {
    local kind="$1"
    local offset="$2"
    local leg="$3"
    local ms="${LAUNCH_STALL_MS:-3000}"
    local x=$((base_x + offset))
    echo "forceload add $((x - 120)) $((base_z - 120)) $((x + 120)) $((base_z + 120))"
    sleep 3
    echo "voidcraftdev ship spawn ${kind} ${x} ${base_y} ${base_z}"
    local spawned=""
    local waited=0
    while [ "${waited}" -lt 900 ] && [ -z "${spawned}" ]; do
        sleep 2
        waited=$((waited + 2))
        spawned="$(grep -oE "spawned as ship#[0-9]+" "${log_file}" | sed -n "${leg}p" | grep -oE '[0-9]+$' || true)"
    done
    [ -z "${spawned}" ] && { echo "say LAUNCH ${kind} NOSPAWN"; return; }
    echo "say LAUNCH ${kind} SHIP ${spawned}"
    sleep 15
    mark "${kind}" rest "${spawned}"
    # As Up is pressed: the climb demand is largest before she has any speed. A second and a half, so the climb frame
    # has been published (and a clamped capital hull let go) before the stall: the console queue runs both in one tick
    # otherwise, and the stall then holds a frame from before the press.
    echo "voidcraftdev helm ${spawned} up"; sleep 1.5
    echo "voidcraftdev stall ${ms}"
    mark "${kind}" stall-climb "${spawned}"
    sleep 3
    mark "${kind}" after-climb "${spawned}"
    echo "voidcraftdev helm ${spawned} stop"; sleep 10
    mark "${kind}" hover "${spawned}"
    echo "voidcraftdev stall ${ms}"
    mark "${kind}" stall-hover "${spawned}"
    sleep 3
    mark "${kind}" after-hover "${spawned}"
    echo "voidcraftdev helm ${spawned} forward"; sleep 0.3
    echo "voidcraftdev stall ${ms}"
    mark "${kind}" stall-forward "${spawned}"
    sleep 2
    echo "voidcraftdev helm ${spawned} stop"; sleep 8
    mark "${kind}" after-forward "${spawned}"
    echo "voidcraftdev helm ${spawned} down"; sleep 20
    mark "${kind}" grounded "${spawned}"
    echo "voidcraftdev stall ${ms}"
    mark "${kind}" stall-ground "${spawned}"
    sleep 3
    mark "${kind}" after-ground "${spawned}"
    echo "voidcraftdev helm ${spawned} up"; sleep 8
    echo "voidcraftdev helm ${spawned} stop"; sleep 6
    mark "${kind}" dropheight "${spawned}"
    echo "voidcraftdev helm ${spawned} idle"; sleep 1
    echo "voidcraftdev stall ${ms}"
    mark "${kind}" stall-fall "${spawned}"
    sleep 10
    mark "${kind}" after-fall "${spawned}"
    echo "say LAUNCH ${kind} DONE"
    echo "voidcraftdev ship despawn all"
    sleep 10
}

# Fire (LAUNCH_MODE=fire): the first hull in LAUNCH_SHIPS is the target, the second the attacker. The target hovers,
# then sits on the ground with Down held, then hovers again, while the attacker hunts her with ENGAGE ALL PURSUE and
# nothing else touches its controls. LAUNCH_FIRE_S seconds per phase (default 90).
spawn_at() {
    local kind="$1"
    local x="$2"
    local leg="$3"
    echo "voidcraftdev ship spawn ${kind} ${x} ${base_y} ${base_z}" >&2
    echo "voidcraftdev ship spawn ${kind} ${x} ${base_y} ${base_z}"
    local spawned=""
    local waited=0
    while [ "${waited}" -lt 900 ] && [ -z "${spawned}" ]; do
        sleep 2
        waited=$((waited + 2))
        spawned="$(grep -oE "spawned as ship#[0-9]+" "${log_file}" | sed -n "${leg}p" | grep -oE '[0-9]+$' || true)"
    done
    printf '%s' "${spawned}" > "${report_dir}/${tag}.spawn${leg}"
}

fire_programme() {
    local phase_s="${LAUNCH_FIRE_S:-90}"
    local target_kind attacker_kind
    read -r target_kind attacker_kind _ <<< "${ships}"
    echo "forceload add $((base_x - 200)) $((base_z - 200)) $((base_x + 200)) $((base_z + 200))"
    sleep 3
    spawn_at "${target_kind}" "${base_x}" 1 2>/dev/null
    spawn_at "${attacker_kind}" "$((base_x + ${LAUNCH_SOAK_GAP:-150}))" 2 2>/dev/null
    local target attacker
    target="$(cat "${report_dir}/${tag}.spawn1")"
    attacker="$(cat "${report_dir}/${tag}.spawn2")"
    if [ -z "${target}" ] || [ -z "${attacker}" ]; then
        echo "say LAUNCH ALL NOSPAWN"
        return
    fi
    echo "say LAUNCH ${target_kind} SHIP ${target}"
    echo "say LAUNCH ${attacker_kind} SHIP ${attacker}"
    sleep 15
    if [ "${LAUNCH_CLIENT:-0}" = "1" ]; then
        start_client
        if wait_for_line "${player} joined the game" 600; then
            echo "op ${player}"
            sleep 3
            board "${target}"
        else
            echo "say LAUNCH ALL NOCLIENT join-timeout"
        fi
    fi
    mark "${target_kind}" rest "${target}"
    echo "voidcraftdev helm ${target} up"; sleep 5
    echo "voidcraftdev helm ${target} stop"; sleep 5
    echo "voidcraftdev engage ${attacker} on pursue-${target}"
    local i
    for i in $(seq 1 $((phase_s / 10))); do
        sleep 10
        mark "${target_kind}" "hoverfire${i}" "${target}"
    done
    echo "voidcraftdev helm ${target} down"
    for i in $(seq 1 $((phase_s / 10))); do
        sleep 10
        mark "${target_kind}" "groundfire${i}" "${target}"
    done
    echo "voidcraftdev helm ${target} up"; sleep 5
    echo "voidcraftdev helm ${target} stop"
    for i in $(seq 1 $((phase_s / 10))); do
        sleep 10
        mark "${target_kind}" "hoverfire2-${i}" "${target}"
    done
    echo "voidcraftdev engage ${attacker} off"
    sleep 3
    echo "voidcraftdev inspect combat ${attacker}"
    sleep 2
    mark "${target_kind}" soakend "${target}"
    echo "say LAUNCH ALL DONE"
}

# Ram (LAUNCH_MODE=ram): the first hull in LAUNCH_SHIPS is spawned ahead, the second LAUNCH_SOAK_GAP metres (default
# 150) astern of her on the same heading. Both climb for four seconds and hold, then the one astern flies Forward into
# her stern; then, with the first landed, the second flies low into her again.
ram_programme() {
    local front_kind back_kind
    read -r front_kind back_kind _ <<< "${ships}"
    local gap="${LAUNCH_SOAK_GAP:-150}"
    echo "forceload add $((base_x - 120)) $((base_z - gap - 120)) $((base_x + 120)) $((base_z + 400))"
    sleep 3
    spawn_at "${front_kind}" "${base_x}" 1 2>/dev/null
    local front back
    front="$(cat "${report_dir}/${tag}.spawn1")"
    base_z=$((base_z - gap)) spawn_at "${back_kind}" "${base_x}" 2 2>/dev/null
    back="$(cat "${report_dir}/${tag}.spawn2")"
    if [ -z "${front}" ] || [ -z "${back}" ]; then
        echo "say LAUNCH ALL NOSPAWN"
        return
    fi
    echo "say LAUNCH front SHIP ${front}"
    echo "say LAUNCH back SHIP ${back}"
    sleep 15
    mark front rest "${front}"
    mark back rest "${back}"
    echo "voidcraftdev helm ${front} up"
    echo "voidcraftdev helm ${back} up"
    sleep 4
    echo "voidcraftdev helm ${front} stop"
    echo "voidcraftdev helm ${back} stop"
    sleep 8
    mark front hover "${front}"
    echo "voidcraftdev helm ${back} forward"
    local i
    for i in $(seq 1 12); do
        sleep 2
        mark front "ram${i}" "${front}"
        mark back "ram${i}" "${back}"
    done
    echo "voidcraftdev helm ${back} stop"
    sleep 6
    mark front afterram "${front}"
    mark back afterram "${back}"
    echo "voidcraftdev helm ${front} down"
    echo "voidcraftdev helm ${back} back"
    sleep 6
    echo "voidcraftdev helm ${back} down"
    sleep 14
    mark front landed "${front}"
    mark back landed "${back}"
    echo "voidcraftdev helm ${back} forward"
    for i in $(seq 1 10); do
        sleep 2
        mark front "groundram${i}" "${front}"
        mark back "groundram${i}" "${back}"
    done
    echo "voidcraftdev helm ${back} stop"
    sleep 8
    mark front soakend "${front}"
    mark back soakend "${back}"
    echo "say LAUNCH ALL DONE"
}

# Owner (LAUNCH_MODE=owner): the owner's 2026-11-07 15:11 bug recording, replayed on the first hull in LAUNCH_SHIPS:
# Up, then Forward, then Pitch Down at her Helm, and the server stalls for LAUNCH_STALL_MS (default 18000, the
# recording's `Running 17920ms behind`) with that frame the last one published. LAUNCH_OWNER_FORWARD_S (default 5) is
# how long Forward is held, LAUNCH_OWNER_GAP (default 1.5) how long after Pitch Down the stall starts.
owner_programme() {
    local kind
    read -r kind _ <<< "${ships}"
    local ms="${LAUNCH_STALL_MS:-18000}"
    echo "forceload add $((base_x - 200)) $((base_z - 200)) $((base_x + 200)) $((base_z + 400))"
    sleep 3
    spawn_at "${kind}" "${base_x}" 1 2>/dev/null
    local id
    id="$(cat "${report_dir}/${tag}.spawn1")"
    [ -z "${id}" ] && { echo "say LAUNCH ${kind} NOSPAWN"; return; }
    echo "say LAUNCH ${kind} SHIP ${id}"
    sleep 15
    mark "${kind}" rest "${id}"
    echo "voidcraftdev helm ${id} up"; sleep 8
    mark "${kind}" climbed "${id}"
    echo "voidcraftdev helm ${id} forward"; sleep "${LAUNCH_OWNER_FORWARD_S:-5}"
    mark "${kind}" forward "${id}"
    # LAUNCH_OWNER_GAP (default 1.5 s) is how long after Pitch Down the server stalls: the owner's stall came while
    # she was still turning to the new attitude, when the Helm's pitch torque was largest.
    echo "voidcraftdev helm ${id} pitchdown"; sleep "${LAUNCH_OWNER_GAP:-1.5}"
    mark "${kind}" before-stall "${id}"
    echo "voidcraftdev stall ${ms}"
    mark "${kind}" stall-owner "${id}"
    sleep 2
    mark "${kind}" after-stall "${id}"
    sleep 6
    mark "${kind}" after-stall-late "${id}"
    echo "voidcraftdev helm ${id} estop"; sleep 10
    mark "${kind}" soakend "${id}"
    echo "say LAUNCH ALL DONE"
}

drive() {
    wait_for_line 'For help, type' 400 || { echo "stop"; return 0; }
    if [ "${LAUNCH_MODE:-programme}" = "owner" ]; then
        sleep 5
        owner_programme
        echo "stop"
        return 0
    fi
    if [ "${LAUNCH_MODE:-programme}" = "ram" ]; then
        sleep 5
        ram_programme
        echo "stop"
        return 0
    fi
    if [ "${LAUNCH_MODE:-programme}" = "fire" ]; then
        sleep 5
        fire_programme
        echo "stop"
        return 0
    fi
    if [ "${LAUNCH_MODE:-programme}" = "stall" ]; then
        sleep 5
        local o=0
        local l=0
        local k
        for k in ${ships}; do
            l=$((l + 1))
            stall_one "${k}" "${o}" "${l}"
            o=$((o + 600))
        done
        echo "stop"
        return 0
    fi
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
    -Dvoidcraft.bridgeDiagnostics=true \
    "-Dvoidcraft.flightTrace.residual=${LAUNCH_RESIDUAL:-2}" \
    "-Dvoidcraft.flightTrace.speed=${LAUNCH_SPEED:-60}" \
    ${LAUNCH_EXTRA_JVM:-} \
    "-Dvoidcraft.runHeap=${heap}" \
    --console=plain 2>&1 | tee "${log_file}" > /dev/null
status="${PIPESTATUS[1]}"
echo "runServer exit ${status}" >> "${log_file}"

if [ "${LAUNCH_MODE:-programme}" = "stall" ] || [ "${LAUNCH_MODE:-programme}" = "owner" ]; then
    python3 scripts/ship-launch-judge.py --stall "${log_file}" ${ships}
elif [ "${LAUNCH_MODE:-programme}" = "ram" ]; then
    python3 scripts/ship-launch-judge.py --soak "${log_file}" front back
elif [ "${LAUNCH_MODE:-programme}" = "soak" ] || [ "${LAUNCH_MODE:-programme}" = "fire" ]; then
    python3 scripts/ship-launch-judge.py --soak "${log_file}" ${ships}
else
    python3 scripts/ship-launch-judge.py "${log_file}" ${ships}
fi
