#!/usr/bin/env bash
#
# Plan section 18.8's live ship-to-ship transport, with TWO real development clients under Xvfb on one dedicated
# server (the tour in verification/transporter-tour/ runs an integrated server and one client). An Endeavour and a
# Strake are spawned in voidcraft:space. Player A (TSOperator) stands at the Endeavour's Transporter console, chooses
# the Strake on the SHIPS tab once her sensors hold her, LOCKs, opens both ships' shield faces with REQUEST WINDOW,
# presses ENERGIZE SELF and steps onto the source pad. Player B (TSBystander) watches from beside the Strake. The
# Strake is flown on her autopilot from just before ENERGIZE, so the beam lands on a moving deck.
#
# Each client's temporary witness (verification/transporter-ship-to-ship/TransporterMpWitness.java.txt, copied in for
# the run and removed afterwards) runs the script's requests and logs what its own client holds: the ship each player
# stands in, both ships' positions, how many transports it draws and whether it hides the other player's body.
# scripts/transporter-ship-to-ship-judge.py decides each assertion, PASS or FAIL, from both clients' logs and the
# server's `inspect transporter` replies.
#
# Usage: scripts/transporter-ship-to-ship-smoke.sh
#   TSTS_TAG               a name for this run's reports (default "run")
#   TSTS_DISPLAY_A / _B    X displays (default :87 and :86)
#   TSTS_STRAKE_MOVES=0    leave the Strake at rest (default: flown on her autopilot during the beam)
#   TSTS_THROTTLE          her throttle while she flies (default 25)
#   TSTS_GOTO_X            how far along world x her autopilot waypoint lies (default 60 m)
#   TSTS_YAW=1             3 s into the countdown, yaw her to starboard for 3 s, then let her coast (plan T4)
#   TSTS_MIN_SPEED         the judge also requires at least this speed, in m/s, as the operator arrives
# Reports go to build/reports/runtime/transporter-ship-to-ship-<tag>/, frames to its screenshots/ directory.
# Run nothing else under Gradle meanwhile: the witness is compiled into the shared build outputs.
# Exit: 0 only when the judge passes every assertion.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

tag="${TSTS_TAG:-run}"
report_dir="build/reports/runtime/transporter-ship-to-ship-${tag}"
run_dir="run"
world="voidcraft-transporter-ship-to-ship"
display_a="${TSTS_DISPLAY_A:-:87}"
display_b="${TSTS_DISPLAY_B:-:86}"
strake_moves="${TSTS_STRAKE_MOVES:-1}"
throttle="${TSTS_THROTTLE:-25}"
goto_x="${TSTS_GOTO_X:-60}"
yaw="${TSTS_YAW:-0}"
min_speed="${TSTS_MIN_SPEED:-}"
witness_src="verification/transporter-ship-to-ship/TransporterMpWitness.java.txt"
witness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/transporter/TransporterMpWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
name_a="TSOperator"
name_b="TSBystander"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${witness_dst}" ] && { echo "FAIL: ${witness_dst} already exists; a previous run was not cleaned up" >&2; exit 2; }

mkdir -p "${report_dir}/screenshots" "${run_dir}"
rm -f "${report_dir}"/screenshots/*.png
printf 'eula=true\n' > "${run_dir}/eula.txt"
summary_file="${report_dir}/processes.txt"
server_log="${report_dir}/server.log"
client_log_a="${report_dir}/client-a.log"
client_log_b="${report_dir}/client-b.log"
: > "${summary_file}"; : > "${server_log}"; : > "${client_log_a}"; : > "${client_log_b}"
echo "STRAKE_MOVES=${strake_moves}" >> "${summary_file}"
printf 'THROTTLE=%s\nGOTO_X=%s\nYAW=%s\n' "${throttle}" "${goto_x}" "${yaw}" >> "${summary_file}"
[ -n "${min_speed}" ] && echo "MIN_SPEED=${min_speed}" >> "${summary_file}"
cp "${client_bootstrap}" "${report_dir}/VoidcraftClientBootstrap.java.before"

# The wrapper's process group holds only the wrapper: Gradle runs the game in a session of its own. So each client is
# also found by its game directory.
game_pids() { pgrep -f -- "--gameDir ${repository_root}/${run_dir}/tsts-$1( |$)" || true; }

installed=0
restore() {
    set +e
    local who group xvfb
    for who in a b; do
        group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null
        [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null
        game_pids "${who}" | xargs -r kill -KILL 2>/dev/null
    done
    if [ "${installed}" = 1 ]; then
        rm -f "${witness_dst}"
        cp "${report_dir}/VoidcraftClientBootstrap.java.before" "${client_bootstrap}"
    fi
}
trap restore EXIT

cp "${witness_src}" "${witness_dst}"
installed=1
python3 -I - "${client_bootstrap}" <<'PY'
import sys
path = sys.argv[1]
needle = "public void onInitializeClient() {"
text = open(path, encoding="utf-8").read()
if text.count(needle) != 1:
    raise SystemExit("initializer signature was not unique in " + path)
open(path, "w", encoding="utf-8").write(text.replace(
    needle, needle + "\n        dev.voidcraft.adapter.fabric.client.transporter.TransporterMpWitness.register();", 1))
PY

for who in a b; do
    mkdir -p "${run_dir}/tsts-${who}"
    rm -rf "${run_dir:?}/tsts-${who}/screenshots"
    : > "${run_dir}/tsts-${who}/tsts-requests.txt"
    printf 'onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:8\nnarrator:0\ntutorialStep:none\n' \
        > "${run_dir}/tsts-${who}/options.txt"
done

# Compile once with the witness in, so the Gradle runs below find everything up to date.
./gradlew classes clientClasses --no-daemon --console=plain -q

port="$(python3 -I -c 'import socket
s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()')"
cat > "${run_dir}/server.properties" <<PROPERTIES
level-name=${world}
level-type=minecraft\\:flat
generate-structures=false
spawn-npcs=false
spawn-animals=false
spawn-monsters=false
view-distance=10
simulation-distance=8
max-players=4
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
spawn-protection=0
server-ip=127.0.0.1
server-port=${port}
PROPERTIES
rm -rf "${run_dir:?}/${world}"

wait_for() {
    # wait_for <file> <pattern> <seconds> [offset-lines]
    local file="$1" pattern="$2" timeout_seconds="$3" offset="${4:-0}" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if tail -n "+$((offset + 1))" "${file}" | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    echo "WAIT-TIMEOUT ${pattern}" >> "${summary_file}"
    return 1
}

client_log_of() { if [ "$1" = a ]; then echo "${client_log_a}"; else echo "${client_log_b}"; fi; }
display_of() { if [ "$1" = a ]; then echo "${display_a}"; else echo "${display_b}"; fi; }
name_of() { if [ "$1" = a ]; then echo "${name_a}"; else echo "${name_b}"; fi; }

start_client() {
    local who="$1" display log name offset client_offset
    display="$(display_of "${who}")"; log="$(client_log_of "${who}")"; name="$(name_of "${who}")"
    offset="$(wc -l < "${server_log}")"
    Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/xvfb-${who}.log" 2>&1 &
    local xvfb_pid=$!
    sleep 2
    client_offset="$(wc -l < "${log}")"
    # openal-soft's null backend: a client under Xvfb has no audio device, so its sound engine never started and no
    # cue was ever played (involuntary run 5); with it, sounds play into nothing and the witness hears them.
    DISPLAY="${display}" ALSOFT_DRIVERS=null setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.space.motes=off \
        --args="--gameDir ${repository_root}/${run_dir}/tsts-${who} --width 1280 --height 720 --username ${name} --quickPlayMultiplayer 127.0.0.1:${port}" \
        >> "${log}" 2>&1 < /dev/null &
    local pid=$!
    sleep 1
    printf 'CLIENT_GROUP_%s=%s\nXVFB_PID_%s=%s\n' "${who}" "$(ps -o pgid= -p "${pid}" | tr -d ' ')" "${who}" "${xvfb_pid}" \
        >> "${summary_file}"
    wait_for "${server_log}" "${name} joined the game" 600 "${offset}" || return 1
    wait_for "${log}" "TSTS harness installed" 60 "${client_offset}" || true
}

stop_client() {
    local who="$1" group xvfb
    group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" | tail -1 | cut -d= -f2-)"
    [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null || true
    local waited=0
    game_pids "${who}" | xargs -r kill -TERM 2>/dev/null || true
    while [ -n "$(game_pids "${who}")" ] && [ "${waited}" -lt 20 ]; do sleep 1; waited=$((waited + 1)); done
    game_pids "${who}" | xargs -r kill -KILL 2>/dev/null || true
    [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null || true
    sleep 6
}

sequence=0
# ask <a|b> <verb> [arguments]: one request to one client's witness, waited for until that client picked it up.
ask() {
    local who="$1"; shift
    local log offset
    log="$(client_log_of "${who}")"
    offset="$(wc -l < "${log}")"
    sequence=$((sequence + 1))
    printf '%s %s\n' "${sequence}" "$*" >> "${run_dir}/tsts-${who}/tsts-requests.txt"
    wait_for "${log}" "TSTS-REQUEST player=$(name_of "${who}") ${sequence} " 60 "${offset}" || true
}

mark() { echo "say TSTS-$1"; sleep 1; }

# The Endeavour's operator cell and what it faces (EndeavourHull.TRANSPORTER_CONSOLE (4, 2, 7), facing south).
OPERATOR="4.5 2.0 8.5 4.5 2.5 7.5"

drive() {
    wait_for "${server_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    start_client a || { echo "stop"; return 0; }
    echo "op ${name_a}"
    echo "gamerule doDaylightCycle false"
    echo "time set 1000"
    echo "gamemode creative ${name_a}"
    echo "execute as ${name_a} run voidcraftdev space go"
    sleep 6
    start_client b || { echo "stop"; return 0; }
    echo "op ${name_b}"
    echo "gamemode creative ${name_b}"
    echo "tp ${name_b} ${name_a}"
    sleep 8

    mark "PHASE spawn"
    local offset
    offset="$(wc -l < "${server_log}")"
    echo "execute as ${name_a} at @s run voidcraftdev ship spawn endeavour"
    wait_for "${server_log}" "Endeavour spawned as ship#[0-9]+" 600 "${offset}" || { echo "stop"; return 0; }
    endeavour="$(tail -n "+$((offset + 1))" "${server_log}" | grep -oE 'Endeavour spawned as ship#[0-9]+' | head -1 \
        | grep -oE '[0-9]+$')"
    echo "ENDEAVOUR=${endeavour}" >> "${summary_file}"
    sleep 15
    ask a find
    offset="$(wc -l < "${server_log}")"
    ask a spawnstrake
    wait_for "${server_log}" "Strake spawned as ship#[0-9]+" 600 "${offset}" || { echo "stop"; return 0; }
    strake="$(tail -n "+$((offset + 1))" "${server_log}" | grep -oE 'Strake spawned as ship#[0-9]+' | head -1 \
        | grep -oE '[0-9]+$')"
    echo "STRAKE=${strake}" >> "${summary_file}"
    # Her hull scan, power and shields settle; both clients find both ships.
    sleep 20
    ask a find
    ask b find
    ask b gamemode spectator
    ask b strakecam -24 10 0
    sleep 4

    mark "PHASE console"
    ask a local ${OPERATOR}
    sleep 2
    ask a console
    sleep 3
    # Her sensors must hold the Strake before the SHIPS tab offers her (ADR-0152 Amendment 24).
    local tries=0
    until tail -n 400 "${client_log_a}" | grep -qE "TSTS-PICK player=${name_a} row=[0-9]+"; do
        tries=$((tries + 1))
        [ "${tries}" -gt 40 ] && break
        ask a pickstrake
        sleep 3
    done
    ask a view chosen
    ask a lock
    tries=0
    until tail -n 400 "${client_log_a}" | grep -qE "TSTS-VIEW player=${name_a} when=locked stage=LOCKED"; do
        tries=$((tries + 1))
        [ "${tries}" -gt 30 ] && break
        sleep 2
        ask a view locked
    done
    echo "voidcraftdev inspect transporter ${endeavour}"
    # Her pads' cells, for the judge's landing check in her own frame.
    echo "voidcraftdev inspect transporter ${strake}"
    sleep 2

    # Plan 6.11 item 2: a bystander 2 m from the console sees its projection while the operator works it.
    mark "PHASE projection"
    ask b endeavourlocal 4.5 2.0 9.5 4.0 3.6 7.5
    sleep 4
    ask b projection
    ask b shot projection
    sleep 3
    ask b strakecam -24 10 0
    sleep 4

    mark "PHASE beam"
    if [ "${strake_moves}" = "1" ]; then
        local at x y z
        at="$(grep -oE "TSTS-FIND player=${name_a} endeavour=[-0-9]+ strake=[-0-9]+ strakeAt=[-0-9.]+,[-0-9.]+,[-0-9.]+" \
            "${client_log_a}" | tail -1 | sed 's/.*strakeAt=//')"
        IFS=, read -r x y z <<< "${at}"
        if [ -n "${x}" ]; then
            echo "voidcraftdev helm ${strake} throttle ${throttle}"
            echo "voidcraftdev helm ${strake} autopilot goto $(python3 -c "print(round(${x} + ${goto_x}))") $(python3 -c "print(round(${y}))") $(python3 -c "print(round(${z}))")"
            echo "STRAKE_GOTO=${x},${y},${z}+${goto_x}x" >> "${summary_file}"
        fi
    fi
    ask b sample 400 "${name_a}"
    ask a sample 400 "${name_b}"
    # Open both shield faces and press ENERGIZE SELF in one go, as a player does (the windows last 10 s).
    ask a go
    if [ "${strake_moves}" = "1" ] && [ "${yaw}" = "1" ]; then
        # A turn during the charge: the countdown is five seconds and the sequence about three more.
        sleep 3
        # Her pose either side of the turn, for the judge to measure the turn by the server's own numbers.
        echo "say TSTS-YAW before"
        echo "voidcraftdev inspect flight ${strake}"
        echo "voidcraftdev helm ${strake} yawright"
        echo "YAW_AT=$(date +%s)" >> "${summary_file}"
        sleep 3
        echo "say TSTS-YAW turning"
        echo "voidcraftdev inspect flight ${strake}"
        echo "voidcraftdev helm ${strake} idle"
    else
        sleep 6
    fi
    ask b shot beam-1
    sleep 2
    ask b shot beam-2
    sleep 14
    echo "voidcraftdev inspect transporter ${endeavour}"
    sleep 3
    if [ "${strake_moves}" = "1" ]; then
        echo "voidcraftdev helm ${strake} autopilot off"
    fi
    ask b shot after
    sleep 4
    mark "PHASE end"
    stop_client a
    stop_client b
    sleep 3
    echo "stop"
}

set +e
drive | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
    -Dvoidcraft.bridgeDiagnostics=true 2>&1 | tee -a "${server_log}" > /dev/null
echo "SERVER_STATUS=${PIPESTATUS[1]}" >> "${summary_file}"
set -e
stop_client a
stop_client b
for who in a b; do
    cp "${run_dir}/tsts-${who}/screenshots/"tsts-*.png "${report_dir}/screenshots/" 2>/dev/null || true
done

python3 -I scripts/transporter-ship-to-ship-judge.py "${report_dir}" "${name_a}" "${name_b}" | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
