#!/usr/bin/env bash
#
# Issue #607's live acceptance for the Bug Recorder (ADR-0159): a real dedicated server and one real development
# client under Xvfb (display :89, BUG_RECORDER_DISPLAY), driven by verification/bug-recorder/RecorderDriver.java.txt,
# which acts only through a player's keys and clicks: right-clicking consoles, pressing their buttons, and pressing
# the Bug Recorder screen's own widgets. Judged by scripts/bug-recorder-judge.py with PASS/FAIL per assertion.
#
# Phases (BUG_RECORDER_PHASES, default "setup off normal replay detailed refused"):
#   setup     the sandbox Endeavour and drone, and a hand-built fixture plate with a powered beam and a Tactical
#             console (the second ship); nothing recorded
#   off       frame times at the Endeavour's Tactical console and the server's whole tick, recording off
#   normal    Start Recording (Normal), the Endeavour's Tactical console (next target, fire, launch), her Helm
#             (all stop, emergency stop), the plate's Tactical console (fire twice), a marked incident with
#             expected and observed typed in, Stop, Copy Steps, Export Full Bug Report ZIP; frames and tick measured
#   replay    Replay Latest: the exported recording played back through the same client paths, compared
#   detailed  the Tactical presses again at the Detailed scope, frames and tick measured, exported
#   refused   the player deopped: Start Recording gets the client half and a named server refusal
#
# BUG_REPLAY=<recording.json> skips the recording phases and replays that file instead (a regression candidate).
#
# Output: build/reports/bug-recorder/{server,client}.log, steps.txt, the reports the client wrote, checks.txt.
# Usage: scripts/bug-recorder-smoke.sh     Needs: JDK 17, Xvfb. Run nothing else under Gradle meanwhile.

set -uo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"
phases="${BUG_RECORDER_PHASES:-setup off normal replay detailed refused}"
replay_file="${BUG_REPLAY:-}"
[ -n "${replay_file}" ] && phases="setup external"
out_dir="${BUG_RECORDER_OUT:-build/reports/bug-recorder}"
server_log="${out_dir}/server.log"
client_log="${out_dir}/client.log"
state_file="${out_dir}/state.txt"
run_dir="run"
client_dir="${repository_root}/run/bug-recorder-client"
control_file="${client_dir}/driver-control.txt"
level_name="voidcraft-bug-recorder"
display_number="${BUG_RECORDER_DISPLAY:-:89}"
player="Pilot"

harness_src="verification/bug-recorder/RecorderDriver.java.txt"
harness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/RecorderDriver.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
server_pattern="-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server"

mkdir -p "${out_dir}" "${run_dir}" "${client_dir}"
backup_dir="$(mktemp -d)"
started_server=""

restore() {
    set +e
    client_group="$(grep -E '^CLIENT_GROUP=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    xvfb_pid="$(grep -E '^XVFB_PID=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    [ -n "${client_group}" ] && kill -TERM "-${client_group}" 2>/dev/null && sleep 5 && kill -KILL "-${client_group}" 2>/dev/null
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    [ -n "${started_server}" ] && pkill -f -- "${server_pattern}" 2>/dev/null
    rm -f "${harness_dst}"
    [ -f "${backup_dir}/client-bootstrap" ] && cp "${backup_dir}/client-bootstrap" "${client_bootstrap}"
    if [ -f "${backup_dir}/server.properties" ]; then
        cp "${backup_dir}/server.properties" "${run_dir}/server.properties"
    else
        rm -f "${run_dir}/server.properties"
    fi
    rm -rf "${backup_dir}"
}
trap restore EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

if [ -e "${harness_dst}" ] || grep -q "RecorderDriver.register()" "${client_bootstrap}"; then
    echo "a previous run's harness is still installed; rm ${harness_dst}; git checkout -- ${client_bootstrap}" >&2
    trap - EXIT; exit 2
fi
if pgrep -f -- "${server_pattern}" > /dev/null; then
    echo "a development server from this checkout is already running" >&2
    trap - EXIT; exit 2
fi

cp "${client_bootstrap}" "${backup_dir}/client-bootstrap"
cp "${harness_src}" "${harness_dst}"
python3 - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
text = text.replace("public void onInitializeClient() {",
                    "public void onInitializeClient() {\n        RecorderDriver.register();", 1)
open(path, "w").write(text)
PY

echo "==> compiling once"
./gradlew classes --no-daemon --console=plain -q --offline || exit 1

rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports" "${client_dir}/screenshots" "${client_dir}/voidcraft/bug-reports"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${state_file}"; : > "${control_file}"; : > "${server_log}"; : > "${client_log}"; : > "${out_dir}/steps.txt"
[ -f "${run_dir}/server.properties" ] && cp "${run_dir}/server.properties" "${backup_dir}/server.properties"
server_port="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1])')"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${level_name}
level-type=minecraft\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
spawn-protection=0
allow-flight=true
view-distance=12
simulation-distance=10
max-players=2
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
difficulty=peaceful
server-ip=127.0.0.1
server-port=${server_port}
PROPERTIES
cat > "${client_dir}/options.txt" <<'OPTIONS'
onboardAccessibility:false
pauseOnLostFocus:false
guiScale:2
renderDistance:12
simulationDistance:10
narrator:0
tutorialStep:none
joinedFirstServer:true
OPTIONS

remember() { printf '%s=%s\n' "$1" "$2" >> "${state_file}"; }
wait_server() {
    local waited=0
    while [ "${waited}" -lt "$2" ]; do
        grep -qE -- "$1" "${server_log}" && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
count_client() { grep -cE -- "$1" "${client_log}" || true; }
wait_client_new() {
    # wait_client_new <before> <pattern> <seconds>
    local waited=0
    while [ "${waited}" -lt "$3" ]; do
        [ "$(count_client "$2")" -gt "$1" ] && return 0
        sleep 1; waited=$((waited + 1))
    done
    return 1
}
seq_no=0
d() {
    seq_no=$((seq_no + 1))
    printf '%s %s\n' "${seq_no}" "$*" >> "${control_file}"
    local waited=0
    while [ "${waited}" -lt "${D_TIMEOUT:-120}" ]; do
        if grep -qE "DRIVER ${seq_no} (OK|FAIL) " "${client_log}"; then
            grep -E "DRIVER ${seq_no} (OK|FAIL) " "${client_log}" | tail -1 | sed -E 's/^.*DRIVER /DRIVER /' >> "${out_dir}/steps.txt"
            grep -qE "DRIVER ${seq_no} OK " "${client_log}" && return 0
            return 1
        fi
        sleep 1; waited=$((waited + 1))
    done
    echo "DRIVER ${seq_no} LOST $*" >> "${out_dir}/steps.txt"
    return 1
}
note() { echo "say MARK $*"; echo "MARK $*" >> "${out_dir}/steps.txt"; sleep 1; }
tick_stats() {
    # $1 label: the server's whole-tick percentiles over the window since the last reset.
    echo "say TICK $1"
    echo "voidcraftdev space stats"
    sleep 2
}
rec() { d rec open && d wait 5 && d button "$@" ; d wait 5; d close >/dev/null 2>&1 || true; }

# Issue #662: while the real client is recording, drive the A6 ground fixture on the server.
# The recorder must see the real book's open and final retirement, not a synthetic client event.
collision_crash() {
    note "COLLISION fixture"
    echo "execute in minecraft:overworld run tp ${player} 0 90 20"
    echo "execute in minecraft:overworld run voidcraftdev collide fixture stone 0 80 0"
    sleep 3
    echo "execute in minecraft:overworld run voidcraftdev collide hull hull_plate 0 100 0"
    local ship="" attempt
    for attempt in $(seq 1 60); do
        echo "execute in minecraft:overworld run voidcraftdev collide status"
        sleep 2
        ship="$(after_marker 'MARK COLLISION fixture' | sed -nE \
            's/.*collision hull engine=[0-9]+ ship=ship#([0-9]+).*/\1/p' | tail -1)"
        [ -n "${ship}" ] && break
    done
    [ -n "${ship}" ] || { note "collision fixture did not register"; return 1; }
    wait_server "lifecycle ship ${ship} ACTIVE" 90 || { note "collision ship not active"; return 1; }
    sleep 6
    echo "execute in minecraft:overworld run voidcraftdev collide record 220"
    echo "execute in minecraft:overworld run voidcraftdev collide drop ${ship} 10"
    wait_server 'COLLISION-REPORT .*reason=complete' 180 || { note "collision report did not finish"; return 1; }
    echo "voidcraftdev collide reset"
    sleep 5
    note "COLLISION complete ship=${ship}"
}

start_client() {
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out_dir}/xvfb.log" 2>&1 &
    remember XVFB_PID $!
    sleep 2
    local extra=""
    [ -n "${replay_file}" ] && extra="-Dvoidcraft.bugReplay=${replay_file}"
    DISPLAY="${display_number}" JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} ${extra}" setsid ./gradlew runClient \
        --no-daemon --console=plain \
        --args="--gameDir ${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    local client_pid=$!
    sleep 1
    remember CLIENT_GROUP "$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ')"
}

spawn_plate() {
    echo "forceload add $(($2 - 8)) $(($3 - 8)) $(($2 + 8)) $(($3 + 8))"
    echo "voidcraftdev ship spawnfixture $2 -60 $3"
    sleep 25
}
layer_of() {
    python3 - "${server_log}" "$1" <<'PY'
import math, re, sys
log = open(sys.argv[1], errors="replace").read()
marker = "[Server] MARK LAYER " + sys.argv[2]
tail = log[log.rindex(marker):] if marker in log else ""
m = re.search(r"modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]", tail)
print("NONE" if not m else "%d %d %d" % (math.floor(float(m.group(1))), math.floor(float(m.group(2))) + 1,
                                           math.floor(float(m.group(3)))))
PY
}
after_marker() {
    python3 - "${server_log}" "$1" <<'PY'
import sys
lines = open(sys.argv[1], errors="replace").read().splitlines()
marker = sys.argv[2]
last = max((i for i, line in enumerate(lines) if line.endswith("[Server] " + marker)), default=None)
if last is not None:
    for line in lines[last + 1:]:
        print(line.split("(Minecraft) ", 1)[-1])
PY
}

plate_x=60
plate_z=-300
phase_setup() {
    note "PHASE setup"
    echo "gamemode creative ${player}"
    # The second ship first, away from the sandbox: a fixture plate with a powered beam and a Tactical console.
    echo "tp ${player} $((plate_x + 4)) -59 $((plate_z - 6))"
    sleep 3
    spawn_plate attacker "${plate_x}" "${plate_z}"
    echo "voidcraftdev ship list"
    sleep 2
    local ids id z a=""
    ids="$(grep -oE 'active ships: .*' "${server_log}" | tail -1 | grep -oE 'ship#[0-9]+' | sed 's/ship#//')"
    for id in ${ids}; do
        note "LAYER ${id}"
        echo "voidcraftdev inspect ship ${id}"
        sleep 2
        z="$(after_marker "MARK LAYER ${id}" | grep -oE 'worldAnchor=WorldPoint\[x=[-0-9.eE+]+, y=[-0-9.eE+]+, z=[-0-9.eE+]+' | head -1 | sed 's/.*z=//')"
        [ -z "${z}" ] && continue
        if python3 -c "import sys; sys.exit(0 if abs(float('${z}') - (${plate_z} + 0.5)) < 4 else 1)"; then a="${id}"; fi
    done
    [ -n "${a}" ] || { note "setup: plate not found (${ids})"; return; }
    read -r ax ay az <<< "$(layer_of "${a}")"
    note "PLATE ${a} at ${ax} ${ay} ${az}"
    echo "setblock $((ax - 2)) ${ay} ${az} voidcraft:power_generator"
    echo "setblock $((ax + 2)) ${ay} ${az} voidcraft:power_generator"
    echo "fill $((ax - 1)) ${ay} ${az} $((ax + 1)) ${ay} ${az} voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 1)) voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 2)) voidcraft:power_conduit"
    echo "setblock ${ax} ${ay} $((az + 3)) voidcraft:beam_mount[facing=south]"
    echo "setblock ${ax} ${ay} $((az - 2)) voidcraft:tactical_console[facing=south]"
    sleep 20
    plate_x0="${ax}"; plate_y0="${ay}"; plate_z0="${az}"
    # The Endeavour and her drone.
    d cmd voidcraftdev scenario sandbox ship endeavour
    wait_server "\[SANDBOX\] .*Bridge, forward" 600 || { note "sandbox never became ready"; return; }
    sleep 3
    d find
    note "PHASE setup done"
}

at_tactical() {
    d find
    d tpship 2.5 2.05 15.1 2.5 2.6 16.5
    d wait 30
    d slot 8
}
fight() {
    d use 2 2 16 north
    d wait 20
    d press 37
    d wait 200
    d press 32
    d wait 60
    d press 33
    d wait 60
    d close
}
helm() {
    d tpship -1.5 2.05 15.1 -1.5 2.6 16.5
    d wait 30
    d use -2 2 16 north
    d wait 20
    d press 18
    d wait 40
    d press 19
    d wait 40
    d close
}
plate() {
    [ -n "${plate_x0:-}" ] || return
    d origin "${plate_x0}" "$((plate_y0 - 1))" "${plate_z0}"
    d tpship 0.5 1.05 -3.5 0.5 1.6 -1.5
    d wait 30
    d use 0 1 -2 north
    d wait 20
    d press 32
    d wait 80
    d press 32
    d wait 80
    d close
}

phase_off() {
    note "PHASE off"
    at_tactical
    echo "voidcraftdev space stats reset"
    d frames 400 off
    tick_stats off
}

phase_normal() {
    note "PHASE normal"
    at_tactical
    echo "voidcraftdev space stats reset"
    rec "Start Recording"
    d frames 400 normal
    tick_stats normal
    fight
    helm
    if [ "${BUG_RECORDER_COLLISION:-0}" = "1" ]; then
        collision_crash || note "collision crash failed"
    else
        plate
    fi
    d rec open
    d wait 5
    d rec type expected the beam fires and the console says HIT
    d rec type observed nothing obvious happened at the plate console
    d button "Mark Bug"
    d wait 5
    d button "Stop Recording"
    D_TIMEOUT=30 d wait 60
    d button "Copy Reproduction"
    local before
    before="$(count_client 'Bug report written: ')"
    d button "Export Full"
    wait_client_new "${before}" 'Bug report written: ' 60 || note "no bug report written"
    d rec status
    d close
    note "PHASE normal done"
}

phase_replay() {
    note "PHASE replay"
    at_tactical
    local before
    before="$(count_client 'BUG REPLAY WRITTEN')"
    d rec open
    d wait 5
    D_TIMEOUT=30 d button "Replay Latest"
    wait_client_new "${before}" 'BUG REPLAY WRITTEN' 900 || note "the replay never finished"
    note "PHASE replay done"
}

phase_external() {
    note "PHASE external replay of ${replay_file}"
    wait_client_new 0 'BUG REPLAY WRITTEN' 1200 || note "the replay never finished"
}

phase_detailed() {
    note "PHASE detailed"
    at_tactical
    echo "voidcraftdev space stats reset"
    d rec open
    d wait 5
    d button "Recording Scope"
    d button "Start Recording"
    d close
    d frames 400 detailed
    tick_stats detailed
    at_tactical
    fight
    d rec open
    d wait 5
    d button "Stop Recording"
    D_TIMEOUT=30 d wait 60
    local before
    before="$(count_client 'Bug report written: ')"
    d button "Export Full"
    wait_client_new "${before}" 'Bug report written: ' 60 || note "no detailed report written"
    d close
    note "PHASE detailed done"
}

phase_refused() {
    note "PHASE refused"
    echo "deop ${player}"
    sleep 3
    local before
    before="$(count_client 'Server trace refused')"
    rec "Start Recording"
    wait_client_new "${before}" 'Server trace refused' 30 || note "no refusal seen"
    rec "Stop Recording"
    echo "op ${player}"
    sleep 2
    note "PHASE refused done"
}

drive() {
    wait_server 'For help, type' 600 || { echo stop; return 0; }
    start_client
    wait_server "${player} joined the game" 900 || { echo stop; return 0; }
    local waited=0
    until grep -q "DRIVER JOINED" "${client_log}" || [ "${waited}" -ge 120 ]; do sleep 1; waited=$((waited + 1)); done
    echo "op ${player}"
    echo "time set noon"
    echo "gamerule doDaylightCycle false"
    echo "gamerule doWeatherCycle false"
    sleep 8
    for phase in ${phases}; do
        "phase_${phase}"
    done
    echo "voidcraftdev scenario stop"
    sleep 6
    echo "say MARKER-END"
    sleep 2
    echo stop
}

echo "==> dedicated server + client (${phases})"
started_server=1
drive | ./gradlew runServer --no-daemon --offline --console=plain -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true \
    2>&1 | tee -a "${server_log}" > /dev/null &
wait $!

rm -rf "${out_dir}/reports"
cp -r "${client_dir}/voidcraft/bug-reports" "${out_dir}/reports" 2>/dev/null || true
echo "==> steps"
cat "${out_dir}/steps.txt"
echo "==> judge"
judge_args=()
[ "${BUG_RECORDER_COLLISION:-0}" = "1" ] && judge_args+=(--collision-only)
python3 scripts/bug-recorder-judge.py "${out_dir}" "${judge_args[@]}" ${replay_file:+--external}
