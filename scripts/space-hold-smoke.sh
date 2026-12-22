#!/usr/bin/env bash
#
# Live check that a ship in voidcraft:space stops where the pilot lets go, as she does in the overworld.
#
# A dedicated server and one real development client under Xvfb. For each hull (the Endeavour and the
# Strake; the Tempest too with SPACE_HOLD_TEMPEST=1) the server builds her in voidcraft:space with
# `ship spawn`, the client is put beside her in spectator so she is drawn, and the Helm flies her with
# `/voidcraftdev helm <ship> up|stop|down` (the Helm's own intents, through FlightController, the allocator and
# P10, under a server grant in place of a console's lease). `scripts/space-hold-judge.py` then decides,
# from the server's own `inspect flight` pose lines:
#
#   1. the Helm reports env=SPACE for her;
#   2. Up climbs her;
#   3. All Stop brings her to rest (|vertical speed| < 0.10 m/s) and she stays (moves < 0.5 m in 6 s);
#   4. Down sinks her, and All Stop holds her again, lower;
#   5. the client joined, was put in space beside her, and its framebuffer was captured at each hold.
#
# Before flying, each hull is let go by her drydock clamps and the harness waits until the physics engine holds her
# (not static, its physics thread within 30 frames of the server); the judge fails a hull that never settled.
#
# What it does NOT establish: that a seated pilot's keys reach the Helm (scripts/player-usability-live.sh and
# scripts/solo-shuttle-smoke.sh cover that path); frame times (Mesa's software rasteriser).
#
# Environment:
#   SPACE_HOLD_DISPLAY   X display for the client (default :93)
#   SPACE_HOLD_TEMPEST   1 adds a Tempest leg (her build takes a minute or two and wants a 4 GB server heap; the
#                        server watchdog is turned off for it, as the capital-hull scripts do)
#   SPACE_HOLD_SHIPS     the hulls to fly instead, e.g. "tempest"
#   SPACE_HOLD_EVIDENCE  1 keeps the screenshots and summary under verification/space-hold/
#
# Usage: scripts/space-hold-smoke.sh
# Exit:  0 only when every assertion holds.

set -uo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
export PATH="${JAVA_HOME}/bin:${PATH}"

report_dir="build/reports/runtime"
log_file="${report_dir}/space-hold-smoke.log"
summary_file="${report_dir}/space-hold-smoke.txt"
shots_dir="${report_dir}/space-hold-shots"
run_dir="run"
client_dir="run/space-hold-client"
level_name="voidcraft-space-hold-smoke"
display_number="${SPACE_HOLD_DISPLAY:-:93}"
player="SpaceHold"
ships="endeavour strake"
if [ "${SPACE_HOLD_TEMPEST:-0}" = "1" ]; then
    ships="${ships} tempest"
fi
ships="${SPACE_HOLD_SHIPS:-${ships}}"
# A capital hull can keep the server waiting on Valkyrien Skies' physics thread for longer than vanilla's 60 s watchdog
# allows on a small host; the capital-hull scripts turn it off for the same reason.
max_tick_time=60000
case " ${ships} " in
    *" tempest "*) max_tick_time=-1 ;;
esac
# Far from the default pack's Cradle Field, so no content object is near.
base_x=-6000
base_y=100
base_z=-6000

mkdir -p "${report_dir}" "${run_dir}" "${client_dir}"
rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports" "${shots_dir}"
mkdir -p "${shots_dir}"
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
view-distance=16
simulation-distance=6
max-players=2
online-mode=false
sync-chunk-writes=false
enable-status=false
server-ip=127.0.0.1
server-port=${server_port}
max-tick-time=${max_tick_time}
PROPERTIES

xvfb_pid=""
client_pid=""
cleanup() {
    # setsid forks, so the background pid is not the client's process group, and Loom keeps the client's arguments
    # off its command line. Only the client's tree (its Gradle process and the game) runs on this display.
    local pid
    for pid in $(pgrep java; pgrep -f gradlew); do
        if tr '\0' '\n' < "/proc/${pid}/environ" 2>/dev/null | grep -qx "DISPLAY=${display_number}"; then
            kill "${pid}" 2>/dev/null
        fi
    done
    [ -n "${client_pid}" ] && kill "${client_pid}" 2>/dev/null
    pkill -f "Xvfb ${display_number} " 2>/dev/null
    # Give the client's JVM time to exit, so the next run starts with its memory back.
    local waited=0
    while [ "${waited}" -lt 30 ] && pgrep -f "Xvfb ${display_number} " >/dev/null; do
        sleep 1
        waited=$((waited + 1))
    done
    sleep 5
}
trap cleanup EXIT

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

# Puts the client's camera off her quarter, at a distance scaled to her size, looking at where the server last said
# she was (the latest `9 pose:` line), then captures the display.
shot() {
    local tag="$1"
    local distance="$2"
    local at
    at="$(grep -oE '9 pose: at \([-0-9.]+, [-0-9.]+, [-0-9.]+\)' "${log_file}" | tail -1 \
        | sed -E 's/.* at \(//; s/\)$//; s/,//g')"
    if [ -n "${at}" ]; then
        read -r px py pz <<< "${at}"
        echo "execute in voidcraft:space run tp ${player} $(awk -v a="${px}" -v d="${distance}" 'BEGIN{print a + d}') \
$(awk -v a="${py}" -v d="${distance}" 'BEGIN{print a + d / 3}') $(awk -v a="${pz}" -v d="${distance}" 'BEGIN{print a - d}') \
facing ${px} ${py} ${pz}"
        sleep 5
    fi
    import -display "${display_number}" -window root "${shots_dir}/${tag}.png" 2>/dev/null \
        && echo "say SPACEHOLD SHOT ${tag}" || echo "say SPACEHOLD NOSHOT ${tag}"
}

start_client() {
    # Far enough to draw the Tempest from her quarter.
    if [ -f "${client_dir}/options.txt" ]; then
        sed -i 's/^renderDistance:.*/renderDistance:16/; s/^tutorialStep:.*/tutorialStep:none/' "${client_dir}/options.txt"
    else
        printf 'renderDistance:16\nonboardAdvancementTutorial:false\ntutorialStep:none\n' > "${client_dir}/options.txt"
    fi
    command -v Xvfb >/dev/null 2>&1 || { echo "say SPACEHOLD NOCLIENT xvfb-missing"; return; }
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/space-hold-xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${repository_root}/${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${report_dir}/space-hold-client.log" 2>&1 &
    client_pid=$!
}

mark() {
    echo "say SPACEHOLD $1 $2"
    sleep 1
}

# Lets go of her drydock clamps (a capital hull is held until her first thrust) and waits until Valkyrien Skies has
# her: not pinned static, and its physics thread within 30 frames of what the server published. A 244,000-block hull
# can take a while; flying her before then measures a body the backend is not yet moving.
settle() {
    local ship="$1"
    local kind="$2"
    echo "voidcraftdev helm ${ship} up"
    sleep 1
    echo "voidcraftdev helm ${ship} stop"
    local attempt
    for attempt in $(seq 1 60); do
        mark "${kind}" "settle${attempt}"
        echo "voidcraftdev inspect flight ${ship}"
        sleep 4
        local block published consumed
        block="$(awk -v m="SPACEHOLD ${kind} settle${attempt}\$" '$0 ~ m {f=1} f' "${log_file}")"
        published="$(grep -oE '5 published:v[0-9]+' <<< "${block}" | head -1 | grep -oE '[0-9]+$' || true)"
        consumed="$(grep -oE 'physics consumed: .* frame=v[0-9]+' <<< "${block}" | head -1 | grep -oE '[0-9]+$' || true)"
        if grep -q 'static=false' <<< "${block}" && [ -n "${published}" ] && [ -n "${consumed}" ] \
                && [ $((published - consumed)) -lt 30 ]; then
            echo "say SPACEHOLD SETTLED ${kind} after ${attempt}"
            sleep 6
            return
        fi
    done
    echo "say SPACEHOLD UNSETTLED ${kind}"
}

fly_one() {
    local kind="$1"
    local offset="$2"
    local x=$((base_x + offset))
    local view=60
    case "${kind}" in
        strake) view=110 ;;
        tempest) view=150 ;;
    esac
    echo "execute in voidcraft:space run forceload add $((x - 96)) $((base_z - 128)) $((x + 96)) $((base_z + 128))"
    sleep 3
    echo "execute in voidcraft:space run voidcraftdev ship spawn ${kind} ${x} ${base_y} ${base_z}"
    local leg="$3"
    local spawned=""
    local waited=0
    # Each leg despawns its ship, so the leg-th spawn line in the log is this leg's.
    while [ "${waited}" -lt 600 ] && [ -z "${spawned}" ]; do
        sleep 2
        waited=$((waited + 2))
        spawned="$(grep -oE "spawned as ship#[0-9]+" "${log_file}" | sed -n "${leg}p" | grep -oE '[0-9]+$' || true)"
    done
    if [ -z "${spawned}" ]; then
        echo "say SPACEHOLD NOSPAWN ${kind}"
        return
    fi
    echo "say SPACEHOLD SHIP ${kind} ${spawned}"
    sleep 20
    echo "execute in voidcraft:space run tp ${player} $((x + 70)) $((base_y + 30)) $((base_z - 70)) 45 15"
    sleep 6
    settle "${spawned}" "${kind}"
    mark "${kind}" rest; echo "voidcraftdev inspect flight ${spawned}"; sleep 3
    echo "voidcraftdev helm ${spawned} up"; sleep 4
    mark "${kind}" climbing; echo "voidcraftdev inspect flight ${spawned}"; sleep 2
    echo "voidcraftdev helm ${spawned} stop"; sleep 14
    mark "${kind}" held1; echo "voidcraftdev inspect flight ${spawned}"; sleep 6
    mark "${kind}" held2; echo "voidcraftdev inspect flight ${spawned}"; sleep 1
    shot "${kind}-held" "${view}"
    echo "voidcraftdev helm ${spawned} down"; sleep 3
    mark "${kind}" sinking; echo "voidcraftdev inspect flight ${spawned}"; sleep 2
    echo "voidcraftdev helm ${spawned} stop"; sleep 14
    mark "${kind}" lowheld1; echo "voidcraftdev inspect flight ${spawned}"; sleep 6
    mark "${kind}" lowheld2; echo "voidcraftdev inspect flight ${spawned}"; sleep 1
    shot "${kind}-low-held" "${view}"
    echo "voidcraftdev ship despawn all"
    sleep 10
}

drive() {
    wait_for_line 'For help, type' 300 || { echo "stop"; return 0; }
    start_client
    if wait_for_line "${player} joined the game" 420; then
        echo "op ${player}"
        echo "gamemode spectator ${player}"
        sleep 5
    else
        echo "say SPACEHOLD NOCLIENT join-timeout"
    fi
    local offset=0
    local leg=0
    for kind in ${ships}; do
        leg=$((leg + 1))
        fly_one "${kind}" "${offset}" "${leg}"
        offset=$((offset + 400))
    done
    echo "stop"
}

heap="3G"
if [ "${SPACE_HOLD_TEMPEST:-0}" = "1" ]; then
    heap="5G"
fi

# Her hulls are built near the origin, inside Sol, and this rig judges flight, not heat (ADR-0180).
drive | ./gradlew runServer \
    -Dvoidcraft.devCommands=true \
    -Dvoidcraft.environment=off \
    "-Dvoidcraft.runHeap=${heap}" \
    --console=plain 2>&1 | tee "${log_file}"
status="${PIPESTATUS[1]}"

{
    echo "# space hold live smoke"
    echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "host: $(uname -srm)"
    echo "java: $(java -version 2>&1 | grep -v JAVA_TOOL_OPTIONS | head -1)"
    echo "commit: $(git rev-parse --short HEAD)$(git diff --quiet || echo '+dirty')"
    echo "ships: ${ships}"
    echo "gradleExitStatus: ${status}"
} >> "${summary_file}"

python3 scripts/space-hold-judge.py "${log_file}" "${shots_dir}" ${ships} | tee -a "${summary_file}"
verdict="${PIPESTATUS[0]}"
if [ "${status}" -ne 0 ]; then
    echo "FAIL: runServer exited with status ${status}" | tee -a "${summary_file}"
    verdict=1
fi

if [ "${SPACE_HOLD_EVIDENCE:-0}" = "1" ]; then
    evidence="verification/space-hold"
    mkdir -p "${evidence}"
    cp "${summary_file}" "${evidence}/summary.txt"
    cp "${shots_dir}"/*.png "${evidence}/" 2>/dev/null
    grep -E "SPACEHOLD|1a nav:|9 pose:" "${log_file}" > "${evidence}/evidence-lines.txt"
fi
exit "${verdict}"
