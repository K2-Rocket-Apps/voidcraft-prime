#!/usr/bin/env bash
#
# The player-usability acceptance run: a real dedicated server, a real development client, and a
# pair of hands on that client (verification/player-usability/PlayerDriver.java.txt) doing what a
# player does — walking with the movement keys, right-clicking consoles, pressing their buttons —
# while the server console reads authoritative state (`/voidcraftdev inspect ...`, `scenario status`).
#
# Phases (PLAYER_USABILITY_PHASES, default "airlock flight fleet"):
#   airlock  survival player on the pad outside the sandbox Endeavour walks up to the outer door,
#            waits for the lock, walks through both doors to the bridge, and back out again
#   flight   at her Helm console, from rest on the pad: UP, All Stop (hover), Forward, Back, Port,
#            Starboard, Down, both yaws, both pitches, both rolls, Emergency Stop; the server's
#            `inspect flight` pose line is recorded before and after each
#   fleet    `scenario fleet 1` stages (player put on her bridge, nothing fires), `fleet start`
#            starts it once, a second start is refused, `fleet 8` stages and starts, and stop cleans up
#
# Output: build/reports/player-usability/{server,client}.log, screenshots, video, checks.
# The harness is copied into the client source tree for the run and removed afterwards.
#
# Usage: scripts/player-usability-live.sh     Needs: JDK 17, Xvfb, ffmpeg.

set -uo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"
phases="${PLAYER_USABILITY_PHASES:-airlock flight fleet}"
out_dir="${PLAYER_USABILITY_OUT:-build/reports/player-usability}"
server_log="${out_dir}/server.log"
client_log="${out_dir}/client.log"
video="${out_dir}/player-usability.mp4"
state_file="${out_dir}/state.txt"
run_dir="run"
client_dir="${repository_root}/run/usability-client"
control_file="${client_dir}/driver-control.txt"
level_name="voidcraft-player-usability"
display_number="${PLAYER_USABILITY_DISPLAY:-:97}"
player="Pilot"

harness_src="verification/player-usability/PlayerDriver.java.txt"
harness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/PlayerDriver.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
server_pattern="-Dfabric.dli.config=${repository_root}/.gradle/loom-cache/launch.cfg -Dfabric.dli.env=server"

mkdir -p "${out_dir}" "${run_dir}" "${client_dir}"
backup_dir="$(mktemp -d)"
started_server=""

restore() {
    set +e
    ffmpeg_pid="$(grep -E '^FFMPEG_PID=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    client_group="$(grep -E '^CLIENT_GROUP=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    xvfb_pid="$(grep -E '^XVFB_PID=' "${state_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    [ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 3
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

if [ -e "${harness_dst}" ] || grep -q "PlayerDriver.register()" "${client_bootstrap}"; then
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
                    "public void onInitializeClient() {\n        PlayerDriver.register();", 1)
open(path, "w").write(text)
PY

echo "==> compiling once"
./gradlew classes --no-daemon --console=plain -q --offline || exit 1

rm -rf "${run_dir:?}/${level_name}" "${run_dir}/crash-reports" "${client_dir}/screenshots"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${state_file}"; : > "${control_file}"; : > "${server_log}"; : > "${client_log}"
rm -f "${video}"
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
autoJump:false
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
count_server() { grep -cE -- "$1" "${server_log}" || true; }
seq_no=0
# d <verb> [args]: hands one line to the driver and waits for its acknowledgement.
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
ship_id() {
    grep -oE "Endeavour=ship#[0-9]+" "${server_log}" | tail -1 | sed 's/.*#//'
}
flight() {
    # $1 label: records the server's own reading of the flight chain.
    echo "say FLIGHT $1"
    echo "voidcraftdev inspect flight $(ship_id)"
    sleep 1
}

start_client() {
    Xvfb "${display_number}" -screen 0 1280x720x24 -nolisten tcp > "${out_dir}/xvfb.log" 2>&1 &
    remember XVFB_PID $!
    sleep 2
    DISPLAY="${display_number}" setsid ./gradlew runClient --no-daemon --console=plain \
        --args="--gameDir ${client_dir} --width 1280 --height 720 --username ${player} --quickPlayMultiplayer 127.0.0.1:${server_port}" \
        > "${client_log}" 2>&1 < /dev/null &
    local client_pid=$!
    sleep 1
    remember CLIENT_GROUP "$(ps -o pgid= -p "${client_pid}" 2>/dev/null | tr -d ' ')"
}
start_recording() {
    ffmpeg -y -loglevel error -f x11grab -video_size 1280x720 -framerate 12 -i "${display_number}" \
        -c:v libx264 -preset veryfast -crf 28 -pix_fmt yuv420p "${video}" < /dev/null > "${out_dir}/ffmpeg.log" 2>&1 &
    remember FFMPEG_PID $!
}

phase_airlock() {
    note "PHASE airlock"
    d cmd voidcraftdev scenario sandbox
    wait_server "\[SANDBOX\] .*Bridge, forward" 600 || { note "sandbox never became ready"; return; }
    sleep 3
    d find || return
    echo "gamemode survival ${player}"
    sleep 2
    d tpship -12.5 0.2 4.5 -7 2.5 4.5
    d wait 40
    d pos
    d shot 01-outside-the-hull
    note "walk up to the outer door"
    d walk -9.5 4.5
    D_TIMEOUT=200 d waitdoors outer open 2400
    d look -7 2.8 4.5
    d shot 02-outer-door-open
    d doors
    note "through the outer door into the lock"
    d walk -8.6 4.5
    d walk -5.5 4.5
    d pos
    D_TIMEOUT=200 d waitdoors outer open 40 || true
    D_TIMEOUT=300 d waitdoors inner open 3600
    d doors
    d look -2 2.8 4.5
    d shot 03-inner-door-open
    note "through the inner door and forward to the bridge"
    d walk -2.5 4.5
    d walk 0.5 4.5
    d walk 0.5 8.5
    d walk 0.5 10.5
    d walk 1.5 11.2
    d walk 1.5 13.5
    d walk 0.5 14.5
    d look 0.5 4 18.5
    d pos
    d shot 04-on-the-bridge
    note "back out the way she came"
    d walk 1.5 13.5
    d walk 1.5 11.2
    d walk 0.5 10.5
    d walk 0.5 8.5
    d walk 0.5 4.5
    d walk -2.5 4.5
    D_TIMEOUT=300 d waitdoors inner open 3600
    d walk -5.5 4.5
    D_TIMEOUT=300 d waitdoors inner open 40 || true
    D_TIMEOUT=300 d waitdoors outer open 3600
    d look -9 2.8 4.5
    d shot 05-outer-door-open-to-leave
    d walk -8.6 4.5
    d walk -12.5 4.5
    d pos
    d shot 06-back-outside
    note "PHASE airlock done"
}

phase_flight() {
    note "PHASE flight"
    if ! grep -q "Endeavour=ship#" "${server_log}"; then
        d cmd voidcraftdev scenario sandbox
        wait_server "\[SANDBOX\] .*Bridge, forward" 600 || return
        sleep 3
        d find || return
    fi
    echo "voidcraftdev scenario status"
    sleep 2
    echo "gamemode creative ${player}"
    d tpship -1.5 2.05 15.1 -1.5 2.6 16.5
    d wait 30
    d use -2 2 16 north
    d shot 10-helm-console
    flight rest
    local key
    for step in "UP 12 80" "ALL_STOP 18 60" "FORWARD 10 60" "ALL_STOP 18 40" "BACK 11 60" "ALL_STOP 18 40" \
            "PORT 15 60" "ALL_STOP 18 40" "STARBOARD 14 60" "ALL_STOP 18 40" "DOWN 13 20" "ALL_STOP 18 40" \
            "YAW_LEFT 17 60" "ALL_STOP 18 40" "YAW_RIGHT 16 60" "ALL_STOP 18 40" \
            "PITCH_UP 80 40" "ALL_STOP 18 60" "PITCH_DOWN 81 40" "ALL_STOP 18 60" \
            "ROLL_LEFT 82 40" "ALL_STOP 18 60" "ROLL_RIGHT 83 40" "ALL_STOP 18 60" "EMERGENCY_STOP 19 100"; do
        set -- ${step}
        d press "$2"
        flight "${1}-start"
        d wait "$3"
        flight "${1}-end"
        [ "$1" = "UP" ] && d shot 11-climbing
    done
    d close
    d shot 12-after-the-envelope
    note "PHASE flight done"
}

phase_fleet() {
    note "PHASE fleet"
    echo "voidcraftdev scenario stop"
    sleep 8
    echo "gamemode creative ${player}"
    d cmd voidcraftdev scenario fleet start
    sleep 2
    d cmd voidcraftdev scenario fleet 1
    wait_server "\[FLEET ACTION\] STAGED" 900 || { note "fleet never staged"; return; }
    sleep 4
    d find
    d pos
    d shot 20-staged-on-the-bridge
    echo "voidcraftdev scenario fleet status"
    d wait 400
    echo "voidcraftdev scenario fleet status"
    sleep 2
    d cmd voidcraftdev scenario fleet start
    sleep 2
    d cmd voidcraftdev scenario fleet start
    wait_server "OPEN FIRE: 1 corvette" 60
    d wait 300
    echo "voidcraftdev scenario fleet status"
    sleep 2
    d shot 21-active
    d cmd voidcraftdev scenario fleet stop
    sleep 10
    d cmd voidcraftdev scenario fleet 8
    wait_server "\[FLEET ACTION\] STAGED" 1500 || { note "fleet 8 never staged"; return; }
    sleep 3
    d pos
    d shot 22-staged-eight
    d cmd voidcraftdev scenario fleet start
    wait_server "OPEN FIRE: 8 corvettes" 60
    d wait 300
    echo "voidcraftdev scenario fleet status"
    sleep 2
    d cmd voidcraftdev scenario fleet stop
    sleep 10
    echo "voidcraftdev ship list"
    note "PHASE fleet done"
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
    start_recording
    for phase in ${phases}; do
        "phase_${phase}"
    done
    echo "voidcraftdev scenario stop"
    sleep 6
    echo "say MARKER-END"
    sleep 2
    echo stop
}

echo "==> dedicated server + client"
started_server=1
: > "${out_dir}/steps.txt"
drive | ./gradlew runServer --no-daemon --offline --console=plain -Dvoidcraft.devCommands=true \
    2>&1 | tee -a "${server_log}" > /dev/null &
wait $!

ffmpeg_pid="$(grep -E '^FFMPEG_PID=' "${state_file}" | tail -1 | cut -d= -f2- || true)"
[ -n "${ffmpeg_pid}" ] && kill -INT "${ffmpeg_pid}" 2>/dev/null && sleep 4
cp -f "${client_dir}"/screenshots/*.png "${out_dir}/" 2>/dev/null || true
echo "==> steps"
cat "${out_dir}/steps.txt"
