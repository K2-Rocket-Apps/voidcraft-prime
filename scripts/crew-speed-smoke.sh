#!/usr/bin/env bash
#
# Issue #513's live check: crew walking a ship's deck while she flies fast stay aboard.
#
# A dedicated server and one real development client under Xvfb. For each hull the server builds her in
# voidcraft:space with `ship spawn`, lets her settle, and puts the client beside her in Creative (not flying). The
# client's harness (verification/issue-513-crew-speed/CrewSpeedWalker.java.txt, copied in for the run and taken out
# again) boards her by a /tp to a deck cell beside one of her gravity generators and then walks that deck with the
# movement keys, round and round, while the Helm (`/voidcraftdev helm <ship> forward`, a server grant in place of a
# console's lease) drives her up to each speed in CREW_SPEED_SPEEDS and lets her coast there for CREW_SPEED_CRUISE
# seconds, with a turn at the middle speed. Then, still under way, every generator of hers is removed: the one
# release that must happen. `scripts/crew-speed-judge.py` decides from both logs:
#
#   1. the client boarded and the field held it;
#   2. she reached each speed (the server's `inspect flight` pose line);
#   3. while walking at speed, neither the server nor the client let go (no `gravity released` line, no
#      `HOLD server=false` before the control), and every release that did happen is named with its cause;
#   4. removing her generators released the walker, with the cause NO_FIELD, while she was still under way.
#
# CREW_SPEED_POSE=off runs the same build with -Dvoidcraft.gravity.pose=off: the server ignores the client's report
# of its feet and applies the rule before the fix, which is the before half of the before-and-after.
#
# Environment:
#   CREW_SPEED_SHIPS    hulls, in order (default: endeavour strake halcyon; tempest wants CREW_SPEED_HEAP=6G)
#   CREW_SPEED_SPEEDS   target speeds in m/s (default: 25 50 100 150 200 250)
#   CREW_SPEED_CRUISE   seconds walked at each speed (default: 12)
#   CREW_SPEED_POSE     on (default) or off
#   CREW_SPEED_DISPLAY  X display (default :84)
#   CREW_SPEED_HEAP     the server's heap (default 4G)
#   CREW_SPEED_TAG      report subdirectory (default: pose-<on|off>)
#   CREW_SPEED_CLIENT   0 flies the hulls with no client at all (no boarding, no walking: the server's own cost)
#   CREW_SPEED_JFR      1 records the server with Java Flight Recorder into the report directory
#
# Every run writes the server's G1 log (gc.log) and, after each speed, `/voidcraftdev space stats` (the server's
# whole-tick percentiles) and `/voidcraftdev residency` into the server log.
#
# Shares Gradle's build outputs with the client run: run nothing else under Gradle meanwhile.
# Usage: scripts/crew-speed-smoke.sh
# Exit:  0 only when the judge passes.

set -uo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export PATH="${JAVA_HOME}/bin:${PATH}"

pose="${CREW_SPEED_POSE:-on}"
tag="${CREW_SPEED_TAG:-pose-${pose}}"
report_dir="build/reports/runtime/crew-speed/${tag}"
log_file="${report_dir}/server.log"
client_log="${report_dir}/client.log"
summary_file="${report_dir}/summary.txt"
run_dir="run"
client_dir="run/crew-speed-client"
level_name="voidcraft-crew-speed-smoke"
display_number="${CREW_SPEED_DISPLAY:-:84}"
player="CrewWalker"
ships="${CREW_SPEED_SHIPS:-endeavour strake halcyon}"
speeds="${CREW_SPEED_SPEEDS:-25 50 100 150 200 250}"
cruise="${CREW_SPEED_CRUISE:-12}"
heap="${CREW_SPEED_HEAP:-4G}"
with_client="${CREW_SPEED_CLIENT:-1}"
harness_source="verification/issue-513-crew-speed/CrewSpeedWalker.java.txt"
harness="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge/CrewSpeedWalker.java"
bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
max_tick_time=60000
case " ${ships} " in
    *" tempest "*) max_tick_time=-1 ;;
esac
# Far from the default pack's Cradle Field; each hull flies off towards -x.
base_x=-8000
base_y=100
base_z=-9000

mkdir -p "${report_dir}" "${run_dir}" "${client_dir}"
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports" "${client_dir}/screenshots"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${log_file}"
: > "${summary_file}"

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
view-distance=6
simulation-distance=4
max-players=2
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
max-tick-time=${max_tick_time}
PROPERTIES

bootstrap_backup="$(mktemp)"
cp "${bootstrap}" "${bootstrap_backup}"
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
    local waited=0
    while [ "${waited}" -lt 30 ] && pgrep -f "Xvfb ${display_number} " >/dev/null; do
        sleep 1
        waited=$((waited + 1))
    done
    rm -f "${harness}"
    cp "${bootstrap_backup}" "${bootstrap}"
    rm -f "${bootstrap_backup}"
    sleep 3
}
trap cleanup EXIT

cp "${harness_source}" "${harness}"
python3 - "${bootstrap}" <<'PY'
import sys
path = sys.argv[1]
source = open(path).read()
anchor = "        ClientTickEvents.END_CLIENT_TICK.register(client -> {"
assert anchor in source, "the bootstrap's client-tick registration moved; update crew-speed-smoke.sh"
source = source.replace(
    anchor, "        dev.voidcraft.adapter.fabric.client.bridge.CrewSpeedWalker.register();\n" + anchor, 1)
open(path, "w").write(source)
PY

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

start_client() {
    if [ -f "${client_dir}/options.txt" ]; then
        sed -i 's/^renderDistance:.*/renderDistance:6/; s/^pauseOnLostFocus:.*/pauseOnLostFocus:false/' \
            "${client_dir}/options.txt"
    else
        printf 'renderDistance:6\nonboardAdvancementTutorial:false\ntutorialStep:none\npauseOnLostFocus:false\n' \
            > "${client_dir}/options.txt"
    fi
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 &
    client_pid=$!
}

mark() {
    echo "say CREWSPEED MARK $1"
    sleep 1
}

order() {
    echo "say CREWSPEED DO $1"
}

# The latest `9 pose:` speed for a ship, after asking for it.
speed_of() {
    local ship="$1"
    local before
    before="$(grep -c '9 pose:' "${log_file}")"
    # Called inside $(...): the console is file descriptor 3, which drive() points at the server's input.
    echo "voidcraftdev inspect flight ${ship}" >&3
    local waited=0
    while [ "${waited}" -lt 10 ]; do
        sleep 0.5
        waited=$((waited + 1))
        if [ "$(grep -c '9 pose:' "${log_file}")" -gt "${before}" ]; then
            break
        fi
    done
    grep -oE '9 pose: .*' "${log_file}" | tail -1 | python3 -c '
import re, sys, math
line = sys.stdin.read()
m = re.search(r"\| v \(([-+0-9.eE]+), ([-+0-9.eE]+), ([-+0-9.eE]+)\) m/s", line)
print("%.1f" % math.sqrt(sum(float(v) ** 2 for v in m.groups())) if m else "nan")'
}

settle() {
    local ship="$1"
    echo "voidcraftdev helm ${ship} up"
    sleep 1
    echo "voidcraftdev helm ${ship} stop"
    sleep 8
}

fly_one() {
    local kind="$1"
    local offset="$2"
    local leg="$3"
    local z=$((base_z + offset))
    echo "execute in voidcraft:space run forceload add $((base_x - 96)) $((z - 160)) $((base_x + 96)) $((z + 160))"
    sleep 3
    echo "execute in voidcraft:space run voidcraftdev ship spawn ${kind} ${base_x} ${base_y} ${z}"
    local spawned=""
    local waited=0
    while [ "${waited}" -lt 900 ] && [ -z "${spawned}" ]; do
        sleep 2
        waited=$((waited + 2))
        spawned="$(grep -oE "spawned as ship#[0-9]+" "${log_file}" | sed -n "${leg}p" | grep -oE '[0-9]+$' || true)"
    done
    if [ -z "${spawned}" ]; then
        echo "say CREWSPEED NOSPAWN ${kind}"
        return
    fi
    echo "say CREWSPEED SHIP ${kind} ${spawned}"
    sleep 15
    if [ "${with_client}" = "1" ]; then
        echo "gamemode creative ${player}"
        echo "execute in voidcraft:space run tp ${player} $((base_x + 40)) $((base_y + 20)) $((z - 40))"
        sleep 8
    fi
    settle "${spawned}"
    if [ "${with_client}" = "1" ]; then
        mark "${kind}-board"
        order "BOARD"
        if ! wait_for_line "CREWSPEED (BOARDED|NOBOARD)" 60 || grep -qE "CREWSPEED NOBOARD" "${log_file}"; then
            echo "say CREWSPEED LEGFAIL ${kind} noboard"
            echo "voidcraftdev ship despawn all"
            sleep 10
            return
        fi
        sleep 3
        order "WALK"
    fi
    echo "voidcraftdev space stats reset"
    mark "${kind}-rest"
    sleep "${cruise}"
    order "SHOT ${kind}-rest"
    local index=0
    local count
    count="$(wc -w <<< "${speeds}")"
    for target in ${speeds}; do
        index=$((index + 1))
        mark "${kind}-ramp-${target}"
        echo "voidcraftdev helm ${spawned} forward"
        local current="0"
        local tries=0
        while [ "${tries}" -lt 240 ]; do
            current="$(speed_of "${spawned}")"
            tries=$((tries + 1))
            if [ "${current}" != "nan" ] && awk -v c="${current}" -v t="${target}" 'BEGIN{exit !(c >= t)}'; then
                break
            fi
        done
        echo "voidcraftdev helm ${spawned} idle"
        mark "${kind}-cruise-${target} reached=${current}"
        if [ "${index}" -eq $(((count + 1) / 2)) ]; then
            echo "voidcraftdev helm ${spawned} yawleft"
            sleep 3
            echo "voidcraftdev helm ${spawned} rollright"
            sleep 2
            echo "voidcraftdev helm ${spawned} idle"
            mark "${kind}-turned-${target}"
        fi
        sleep "${cruise}"
        echo "say CREWSPEED SPEED ${kind} ${target} $(speed_of "${spawned}")"
        echo "voidcraftdev space stats"
        echo "voidcraftdev residency"
        echo "voidcraftdev space stats reset"
        order "SHOT ${kind}-${target}"
    done
    mark "${kind}-control"
    order "NOFIELD"
    sleep 6
    echo "say CREWSPEED SPEED ${kind} control $(speed_of "${spawned}")"
    mark "${kind}-end"
    order "STILL"
    echo "gamemode spectator ${player}"
    echo "voidcraftdev ship despawn all"
    sleep 12
}

drive() {
    exec 3>&1
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    if [ "${with_client}" = "1" ]; then
        start_client
        if wait_for_line "${player} joined the game" 480; then
            echo "op ${player}"
            sleep 5
        else
            echo "say CREWSPEED NOCLIENT join-timeout"
        fi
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

jfr_flag=()
if [ "${CREW_SPEED_JFR:-0}" = "1" ]; then
    jfr_flag=("-Dvoidcraft.runJfr=${repository_root}/${report_dir}/server.jfr")
fi
# Her hulls are built near the origin, inside Sol, and this rig judges flight, not heat (ADR-0180).
drive | ./gradlew runServer \
    -Dvoidcraft.devCommands=true \
    -Dvoidcraft.environment=off \
    "-Dvoidcraft.runGcLog=${repository_root}/${report_dir}/gc.log" \
    "${jfr_flag[@]}" \
    "-Dvoidcraft.gravity.pose=${pose}" \
    "-Dvoidcraft.runHeap=${heap}" \
    --console=plain 2>&1 | tee "${log_file}"
status="${PIPESTATUS[1]}"

cp "${client_dir}"/screenshots/*.png "${report_dir}/" 2>/dev/null
{
    echo "# Issue #513 crew speed live smoke"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm), $(nproc) cpus, $(free -g | awk '/Mem:/ {print $2}') GB"
    echo "java: $(java -version 2>&1 | grep -v JAVA_TOOL_OPTIONS | head -1)"
    echo "commit: $(git rev-parse --short HEAD)$(git diff --quiet -- modules || echo '+dirty')"
    echo "pose: ${pose}"
    echo "ships: ${ships}"
    echo "speeds: ${speeds}, cruise ${cruise}s"
    echo "gradleExitStatus: ${status}"
} >> "${summary_file}"

if [ "${with_client}" = "1" ]; then
    python3 scripts/crew-speed-judge.py "${log_file}" "${client_log}" ${ships} | tee -a "${summary_file}"
    verdict="${PIPESTATUS[0]}"
else
    grep -E "CREWSPEED SPEED|server whole tick|Can't keep up|took [0-9.]+ seconds" "${log_file}" | tee -a "${summary_file}"
    verdict=0
fi
if [ "${status}" -ne 0 ]; then
    echo "FAIL: runServer exited with status ${status}" | tee -a "${summary_file}"
    verdict=1
fi
exit "${verdict}"
