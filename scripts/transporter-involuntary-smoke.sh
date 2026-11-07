#!/usr/bin/env bash
#
# Plan T12's live involuntary transport (ADR-0156 D5), with TWO real development clients under Xvfb on one dedicated
# server, reusing the ship-to-ship rig's witness (verification/transporter-ship-to-ship/TransporterMpWitness.java.txt,
# copied in for the run and removed afterwards). The server's rules are turned on for the run only:
# run/config/voidcraft-transporter.properties gets involuntary=true, and is put back as it was on exit.
#
# An Endeavour and a Strake are spawned in voidcraft:space. Player A (TSOperator) crews the Endeavour, at her
# Transporter console with it open, so her sensors have an observer; her arrays face forward, onto the Strake off her
# bow (the Strake's own face forward, away from her: run 2 never held the Endeavour at DEEP from the Strake). Player B
# (TSBystander), in a sealed suit (all four pieces), stands in the Strake's Engineering, at her stern, inside half the
# Endeavour LIGHT core's 256 m range. The Endeavour's transporter scans the Strake (retried until A's picture holds her
# at DEEP), holds a pattern lock on B's life sign, her Captain authorizes (the dev suite's grants stand in for the
# keys), and every face of both ships is stood down by transport windows. Then: INVOLUNTARY TO SPACE. B's client must
# show the warning banner and play its tone at least 2.4 s before it leaves the Strake (both on B's own clock). After
# the cooldown and B's immunity, B is put back in Engineering with a personal scrambler armed to switch on the moment
# the next warning arrives, and the second attempt must abort with SCRAMBLED, B unmoved.
#
# scripts/transporter-involuntary-judge.py decides each assertion, PASS or FAIL, from B's client log and the server's.
#
# Usage: scripts/transporter-involuntary-smoke.sh
#   TSTS_TAG               a name for this run's reports (default "involuntary")
#   TSTS_DISPLAY_A / _B    X displays (default :87 and :86)
# Reports go to build/reports/runtime/transporter-involuntary-<tag>/. Run nothing else under Gradle meanwhile: the
# witness is compiled into the shared build outputs.
# Exit: 0 only when the judge passes every assertion.

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

tag="${TSTS_TAG:-involuntary}"
report_dir="build/reports/runtime/transporter-involuntary-${tag}"
run_dir="run"
world="voidcraft-transporter-involuntary"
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
rules="${run_dir}/config/voidcraft-transporter.properties"
rules_written=0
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
    if [ -f "${report_dir}/voidcraft-transporter.properties.before" ]; then
        cp "${report_dir}/voidcraft-transporter.properties.before" "${rules}"
    elif [ "${rules_written}" = 1 ]; then
        rm -f "${rules}"
    fi
    if [ "${installed}" = 1 ]; then
        rm -f "${witness_dst}"
        cp "${report_dir}/VoidcraftClientBootstrap.java.before" "${client_bootstrap}"
    fi
}
trap restore EXIT

# The server's rules, for this run only: involuntary transport on (it is off by default).
mkdir -p "${run_dir}/config"
[ -f "${rules}" ] && cp "${rules}" "${report_dir}/voidcraft-transporter.properties.before"
{ [ -f "${report_dir}/voidcraft-transporter.properties.before" ] && grep -v '^involuntary=' \
    "${report_dir}/voidcraft-transporter.properties.before"; echo "involuntary=true"; } > "${rules}.new" || true
mv "${rules}.new" "${rules}"
rules_written=1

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
# The Endeavour's operator cell and what it faces (EndeavourHull.TRANSPORTER_CONSOLE (4, 2, 7), facing south).
OPERATOR="4.5 2.0 8.5 4.5 2.0 7.5"

hit_all() {
    # hit_all <ship> <x,y,z centre>: a hit with more energy than a face holds, out from her centre along each axis.
    local ship="$1" centre="$2" hit
    while read -r hit; do
        [ -n "${hit}" ] && echo "voidcraftdev shield hit ${ship} ${hit} 100000"
    done <<< "$(python3 -I -c "
c=[float(v) for v in '${centre}'.split(',')]
for axis, reach in ((0, 150), (1, 60), (2, 150)):
    for sign in (1, -1):
        p=list(c); p[axis]+=sign*reach
        print(' '.join(str(round(v, 1)) for v in p))")"
}

centre_of() {
    # centre_of <strakeAt|endeavourAt>: the ship's centre as A's client last found it.
    grep -oE "TSTS-FIND player=${name_a} .* $1=[-0-9.]+,[-0-9.]+,[-0-9.]+" "${client_log_a}" | tail -1 \
        | sed "s/.*$1=//; s/ .*//"
}

engineering_cell() {
    # A deck cell beside the Strake's aft Engineering console (StrakeHull.ENGINEERING_AFT (0, 2, -27)), two cells
    # forward of it: the console's shipyard cell comes from the server's own binding line.
    local cell
    cell="$(grep -oE "voidcraft:engineering console at BlockPos\{x=-?[0-9]+, y=-?[0-9]+, z=-?[0-9]+\} in \S+ is bound: \w+ on ship#${strake} " \
        "${server_log}" | sort -t= -k4 -n | head -1 | grep -oE 'x=-?[0-9]+, y=-?[0-9]+, z=-?[0-9]+' | tr -d 'xyz=,')"
    [ -n "${cell}" ] || return 0
    local x y z
    read -r x y z <<< "${cell}"
    echo "${x} $((y - 1)) $((z + 2))"
}

keep_down() {
    # keep_down <seconds>: every face of both ships stood down by a transport window, renewed every 4 s. Collapsing them
    # with hits raced their recharge (run 4): a face back up for one sweep loses B's track, and a lost track drops the
    # pattern lock (PersonnelSensing.sweep). A window is the region stood down, as Tactical's REQUEST WINDOW does it.
    local until=$(( $(date +%s) + $1 )) region
    while [ "$(date +%s)" -lt "${until}" ]; do
        for region in forward aft port starboard dorsal ventral; do
            echo "voidcraftdev transporter ${strake} window ${region} 200"
            echo "voidcraftdev transporter ${endeavour} window ${region} 200"
        done
        sleep 4
    done
}

attempt() {
    # attempt <label>: the Endeavour scans the Strake; the Strake's faces fall so the scan sees B fresh (a raised
    # region stales every track: run 3's was LOST, shielded=true); B's pattern is locked and held; her Captain
    # authorizes; INVOLUNTARY TO SPACE, the faces kept down through the charge and the warning.
    local label="$1" offset tries=0 sign=""
    mark "PHASE scan-${label}"
    ask a find
    while [ "${tries}" -lt 40 ]; do
        offset="$(wc -l < "${server_log}")"
        echo "voidcraftdev transporter ${endeavour} scan ${strake}"
        sleep 3
        tail -n "+$((offset + 1))" "${server_log}" | grep -qE "scan: core [0-9]+ set to ${strake}" && break
        tries=$((tries + 1))
        sleep 3
    done
    echo "SCAN_TRIES_${label}=${tries}" >> "${summary_file}"
    tries=0
    while [ "${tries}" -lt 30 ]; do
        keep_down 4
        offset="$(wc -l < "${server_log}")"
        echo "voidcraftdev inspect transporter ${endeavour}"
        sleep 2
        # A fresh track only: a LOST one cannot be locked (NO_TRACK).
        sign="$(tail -n "+$((offset + 1))" "${server_log}" | grep -E "life sign [0-9]+ ${name_b} " | grep -v " LOST" \
            | head -1 | grep -oE 'life sign [0-9]+' | grep -oE '[0-9]+')"
        [ -n "${sign}" ] && break
        tries=$((tries + 1))
    done
    echo "LIFE_SIGN_${label}=${sign}" >> "${summary_file}"
    echo "voidcraftdev transporter ${endeavour} pattern ${sign:-0}"
    # PersonnelSensing.PATTERN_HOLD_TICKS (40) on a current track makes a level-4 lock; the server here may run well
    # under 20 ticks a second, so the faces are kept down for 20 s.
    keep_down 20
    echo "voidcraftdev inspect transporter ${endeavour}"
    echo "voidcraftdev transporter ${endeavour} authorize"
    mark "INVOLUNTARY ${label}"
    echo "voidcraftdev transporter ${endeavour} involuntary space"
    keep_down 18
    echo "voidcraftdev inspect transporter ${endeavour}"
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

    mark "PHASE suit"
    local piece
    for piece in head:space_helmet chest:space_suit legs:space_leggings feet:space_boots; do
        echo "item replace entity ${name_b} armor.${piece%%:*} with voidcraft:${piece##*:}"
    done
    # A crews the Endeavour: standing at her Transporter console with it open makes A one of her observers.
    ask a local ${OPERATOR}
    sleep 2
    ask a console
    sleep 3
    local cell
    cell="$(engineering_cell)"
    echo "ENGINEERING_CELL=${cell}" >> "${summary_file}"
    [ -n "${cell}" ] && ask b strakecell ${cell}
    sleep 3
    ask b sample 600 "${name_a}"
    attempt first

    mark "PHASE second"
    # B's 60 s immunity and the installation's 30 s cooldown run out; B is put back on the deck with a scrambler in
    # hand, armed to switch it on the moment the next warning reaches B's client.
    sleep 65
    ask b find
    [ -n "${cell}" ] && ask b strakecell ${cell}
    echo "item replace entity ${name_b} weapon.offhand with voidcraft:personal_scrambler"
    sleep 2
    ask b scrambleronwarn
    ask b sample 600 "${name_a}"
    attempt second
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

python3 -I scripts/transporter-involuntary-judge.py "${report_dir}" "${name_a}" "${name_b}" | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
