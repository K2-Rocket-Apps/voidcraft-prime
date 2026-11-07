#!/usr/bin/env bash
#
# Plan T9's live recall (section 9.4), with TWO real development clients under Xvfb on one dedicated server, reusing the
# ship-to-ship rig's witness (verification/transporter-ship-to-ship/TransporterMpWitness.java.txt, copied in for the run
# and removed afterwards). An Endeavour and a Strake are spawned in voidcraft:space.
#
# Player A (TSOperator) is crew: given a communicator, A pairs it on the Endeavour's transporter core by right-clicking
# it, goes out into open space 30 m above her and, while her autopilot flies her, RECALLs (the command the
# communicator's overlay and its recall key send). Her own dorsal face stands between A and home, so the crew opens a
# transport window in it first, as Tactical's REQUEST WINDOW does. A then stands inside the Strake and RECALLs again:
# the Strake's shields stand between A and home, so it must be refused and A must stay. Shield hits then collapse each
# of the Strake's faces, the Endeavour opens windows in her forward and port faces (the Strake is off both), and A's
# third RECALL must bring A home. Player B (TSBystander) watches from the Endeavour.
#
# scripts/transporter-recall-judge.py decides each assertion, PASS or FAIL, from both clients' logs (A's communicator
# status as the server last told it, where each client stands) and the server's own lines.
#
# Usage: scripts/transporter-recall-smoke.sh
#   TSTS_TAG               a name for this run's reports (default "recall")
#   TSTS_DISPLAY_A / _B    X displays (default :87 and :86)
# Reports go to build/reports/runtime/transporter-recall-<tag>/. Run nothing else under Gradle meanwhile: the witness
# is compiled into the shared build outputs.
# Exit: 0 only when the judge passes every assertion.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

tag="${TSTS_TAG:-recall}"
report_dir="build/reports/runtime/transporter-recall-${tag}"
run_dir="run"
world="voidcraft-transporter-recall"
display_a="${TSTS_DISPLAY_A:-:87}"
display_b="${TSTS_DISPLAY_B:-:86}"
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
# Standing on the Endeavour's pad (EndeavourHull.TRANSPORTER_PAD (4, 1, 6)), facing her core two cells east.
BY_CORE="4.5 2.0 6.5 6.5 2.5 6.5"

phase_inspect() {
    echo "voidcraftdev inspect transporter ${endeavour}"
    echo "voidcraftdev inspect transporter ${strake}"
    sleep 3
}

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
    sleep 20
    ask a find
    ask b find
    offset="$(wc -l < "${server_log}")"
    phase_inspect
    # The Strake's second pad: a cell inside her hull, behind her shields.
    local strake_pad
    strake_pad="$(tail -n "+$((offset + 1))" "${server_log}" | grep -A4 "transporter ship#${strake}:" \
        | grep -oE 'pad [0-9]+ at cell\(-?[0-9]+, -?[0-9]+, -?[0-9]+\)' | sed -n 2p | grep -oE '\(.*\)' | tr -d '(),')"
    echo "STRAKE_PAD=${strake_pad}" >> "${summary_file}"

    mark "PHASE pair"
    echo "give ${name_a} voidcraft:communicator"
    sleep 2
    ask a local ${BY_CORE}
    sleep 2
    ask a pair
    sleep 2
    ask a cmd transporter communicator status
    sleep 2
    ask a commstatus paired

    # B watches from her deck, beside the pad A will be recalled onto.
    ask b local 4.5 2.0 9.5 4.5 2.0 6.5

    mark "PHASE eva"
    local at x y z
    at="$(grep -oE "TSTS-FIND player=${name_a} .* endeavourAt=[-0-9.]+,[-0-9.]+,[-0-9.]+" "${client_log_a}" | tail -1 \
        | sed 's/.*endeavourAt=//')"
    IFS=, read -r x y z <<< "${at}"
    if [ -n "${x}" ]; then
        echo "voidcraftdev helm ${endeavour} throttle 25"
        echo "voidcraftdev helm ${endeavour} autopilot goto $(python3 -c "print(round(${x} - 60))") $(python3 -c "print(round(${y}))") $(python3 -c "print(round(${z}))")"
        echo "ENDEAVOUR_GOTO=${x},${y},${z}-60x" >> "${summary_file}"
    fi
    sleep 3
    ask a eva 0 30 0
    sleep 3
    ask a cmd transporter communicator status
    sleep 2
    ask a commstatus eva
    ask b sample 300 "${name_a}"
    ask a sample 300 "${name_b}"
    # Her own dorsal face stands between the crew member above her and home: the crew opens a window in it, as
    # Tactical's REQUEST WINDOW does (a dev grant in place of a seat), at once before the recall, since a window
    # lasts 10 s and the sequence must finish inside it (run 2's closed during DEMATERIALIZING: SHIELD_RESTORED).
    echo "voidcraftdev transporter ${endeavour} window dorsal 200"
    mark "RECALL eva"
    ask a cmd transporter communicator recall
    sleep 12
    ask a cmd transporter communicator status
    sleep 2
    ask a commstatus home
    phase_inspect
    echo "voidcraftdev helm ${endeavour} autopilot off"
    sleep 4

    mark "PHASE strake"
    ask a strakecell ${strake_pad}
    sleep 3
    ask a cmd transporter communicator status
    sleep 2
    ask a commstatus aboard-strake
    ask a sample 200 "${name_b}"
    mark "RECALL shielded"
    ask a cmd transporter communicator recall
    sleep 10
    ask a cmd transporter communicator status
    sleep 2
    ask a commstatus refused
    phase_inspect

    mark "PHASE collapse"
    # A sequence that began heats the core and starts its cooldown (about 3.6 minutes for her LIGHT core), so wait
    # until her installation reports none left before the last recall.
    local waited=0
    while [ "${waited}" -lt 300 ]; do
        offset="$(wc -l < "${server_log}")"
        echo "voidcraftdev inspect transporter ${endeavour}"
        sleep 3
        tail -n "+$((offset + 1))" "${server_log}" | grep -qE "operation core .* cooldown=0t " && break
        sleep 10
        waited=$((waited + 13))
    done
    echo "COOLDOWN_WAITED=${waited}" >> "${summary_file}"
    # Then, at once, as an attacker's fire does: every Strake face down, the Endeavour's forward face windowed, and
    # the recall, so neither the faces' recharge nor the 10 s window runs out first.
    ask a find
    local s
    s="$(grep -oE "TSTS-FIND player=${name_a} .* strakeAt=[-0-9.]+,[-0-9.]+,[-0-9.]+" "${client_log_a}" | tail -1 \
        | sed 's/.*strakeAt=//; s/ .*//')"
    local hit
    while read -r hit; do
        [ -n "${hit}" ] || continue
        echo "HIT=${hit}" >> "${summary_file}"
        echo "voidcraftdev shield hit ${strake} ${hit} 100000"
    done <<< "$(python3 -I -c "
c=[float(v) for v in '${s}'.split(',')]
for axis, reach in ((0, 150), (1, 60), (2, 150)):
    for sign in (1, -1):
        p=list(c); p[axis]+=sign*reach
        print(' '.join(str(round(v, 1)) for v in p))")"
    echo "voidcraftdev inspect shield ${strake}"
    ask a cmd transporter communicator status
    sleep 1
    ask a commstatus collapsed
    ask a sample 300 "${name_b}"
    # Her faces recharge within seconds (run 4's recall found them up again), so they are hit again at once before
    # the windows and the recall.
    while read -r hit; do
        [ -n "${hit}" ] && echo "voidcraftdev shield hit ${strake} ${hit} 100000"
    done <<< "$(grep -E '^HIT=' "${summary_file}" | cut -d= -f2-)"
    # The Strake lies off her bow and, once she has flown 60 m west, off her port side as well, by about as much
    # either way against her box: the beam home may enter through either face, so both are windowed.
    echo "voidcraftdev transporter ${endeavour} window forward 200"
    echo "voidcraftdev transporter ${endeavour} window port 200"
    mark "RECALL collapsed"
    ask a cmd transporter communicator recall
    sleep 12
    ask a cmd transporter communicator status
    sleep 2
    ask a commstatus home-again
    phase_inspect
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

python3 -I scripts/transporter-recall-judge.py "${report_dir}" "${name_a}" "${name_b}" | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
