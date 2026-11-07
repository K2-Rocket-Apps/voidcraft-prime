#!/usr/bin/env bash
#
# Plan section 19.6's live crash-recovery check of the transporter journal (ADR-0153), on a dedicated server with one
# real client under Xvfb. For each journal fault point it boots a server with
# -Dvoidcraft.transporter.faultPause=<point> (the server logs TRANSPORTER_FAULT_POINT <point> and sleeps 5 s there),
# spawns an Endeavour and a Strake in voidcraft:space, has client A choose the Strake at the Endeavour's Transporter
# console, lock, open the shield windows and ENERGIZE SELF onto the source pad, saves the world and records A's
# inventory (vanilla /data get) just before, and kill -KILLs the server the moment it logs the point. It then boots
# the same world again without the pause and lets A rejoin.
#
# scripts/transporter-crash-recovery-judge.py decides, PASS or FAIL per point: the point was reached; the reboot's
# journal settled the operation (for every point after the intent is acknowledged) and moved nobody; A is at the
# source or aboard the Strake, never both, and once; A's inventory is what it was. It also proves every point ran.
#
# Usage: scripts/transporter-crash-recovery-smoke.sh
#   TCR_POINTS   the fault points (default: all five)
#   TCR_TAG      a name for this run's reports (default "run")
#   TCR_DISPLAY  the X display (default :85)
# Reports go to build/reports/runtime/transporter-crash-recovery-<tag>/. Run nothing else under Gradle meanwhile:
# the witness is compiled into the shared build outputs.

set -uo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

points="${TCR_POINTS:-BEFORE_INTENT_ACK AFTER_INTENT_ACK BEFORE_RELOCATE AFTER_RELOCATE_BEFORE_COMMITTED AFTER_COMMITTED}"
tag="${TCR_TAG:-run}"
report_dir="build/reports/runtime/transporter-crash-recovery-${tag}"
run_dir="run"
display="${TCR_DISPLAY:-:85}"
witness_src="verification/transporter-ship-to-ship/TransporterMpWitness.java.txt"
witness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/transporter/TransporterMpWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
name="TCRPassenger"
game_dir="${run_dir}/tcr-a"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${witness_dst}" ] && { echo "FAIL: ${witness_dst} already exists; a previous run was not cleaned up" >&2; exit 2; }

mkdir -p "${report_dir}" "${run_dir}"
rm -f "${report_dir}"/*.log "${report_dir}"/*.txt
printf 'eula=true\n' > "${run_dir}/eula.txt"
cp "${client_bootstrap}" "${report_dir}/VoidcraftClientBootstrap.java.before"
summary="${report_dir}/processes.txt"
: > "${summary}"

installed=0
client_group=""
xvfb_pid=""
restore() {
    set +e
    [ -n "${client_group}" ] && kill -TERM "-${client_group}" 2>/dev/null
    local pid pids
    pids="$(client_pids)" && kill -KILL ${pids} 2>/dev/null
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    pid="$(server_pid)" && kill -KILL "${pid}" 2>/dev/null
    if [ "${installed}" = 1 ]; then
        rm -f "${witness_dst}"
        cp "${report_dir}/VoidcraftClientBootstrap.java.before" "${client_bootstrap}"
    fi
}
trap restore EXIT

server_pid() {
    local pid
    for pid in $(pgrep -f 'knot.KnotServer' || true); do
        if [ "$(readlink "/proc/${pid}/cwd" 2>/dev/null)" = "${repository_root}/${run_dir}" ]; then
            echo "${pid}"
            return 0
        fi
    done
    return 1
}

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
mkdir -p "${game_dir}"
printf 'onboardAccessibility:false\npauseOnLostFocus:false\nguiScale:2\nrenderDistance:8\nnarrator:0\ntutorialStep:none\n' \
    > "${game_dir}/options.txt"

./gradlew classes clientClasses --no-daemon --console=plain -q

wait_for() {
    # wait_for <file> <pattern> <seconds> [offset-lines]
    local file="$1" pattern="$2" timeout_seconds="$3" offset="${4:-0}" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if tail -n "+$((offset + 1))" "${file}" 2>/dev/null | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    echo "WAIT-TIMEOUT ${pattern}" >> "${summary}"
    return 1
}

start_client() {
    local log="$1" port="$2" offset
    Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/xvfb.log" 2>&1 &
    xvfb_pid=$!
    sleep 2
    : > "${game_dir}/tsts-requests.txt"
    sequence=0
    DISPLAY="${display}" setsid ./gradlew runClient --no-daemon --console=plain -Dvoidcraft.space.motes=off \
        --args="--gameDir ${repository_root}/${game_dir} --width 1280 --height 720 --username ${name} --quickPlayMultiplayer 127.0.0.1:${port}" \
        >> "${log}" 2>&1 < /dev/null &
    local pid=$!
    sleep 1
    client_group="$(ps -o pgid= -p "${pid}" | tr -d ' ')"
}

# The wrapper's process group holds only the wrapper: Gradle runs the build, and the game under it, in a session of
# its own. So the client is also found by its game directory, and waited for, before the next boot starts one more.
client_pids() {
    pgrep -f -- "--gameDir ${repository_root}/${game_dir}( |$)"
}

stop_client() {
    [ -n "${client_group}" ] && kill -TERM "-${client_group}" 2>/dev/null
    local waited=0 pids
    pids="$(client_pids)" && kill -TERM ${pids} 2>/dev/null
    while client_pids > /dev/null && [ "${waited}" -lt 20 ]; do
        sleep 1
        waited=$((waited + 1))
    done
    pids="$(client_pids)" && kill -KILL ${pids} 2>/dev/null
    [ -n "${xvfb_pid}" ] && kill "${xvfb_pid}" 2>/dev/null
    pkill -f "^Xvfb ${display} " 2>/dev/null
    client_group=""
    xvfb_pid=""
    sleep 6
}

sequence=0
ask() {
    # ask <client-log> <verb> [arguments]
    local log="$1"; shift
    local offset
    offset="$(wc -l < "${log}")"
    sequence=$((sequence + 1))
    printf '%s %s\n' "${sequence}" "$*" >> "${game_dir}/tsts-requests.txt"
    wait_for "${log}" "TSTS-REQUEST player=${name} ${sequence} " 60 "${offset}" || true
}

OPERATOR="4.5 2.0 8.5 4.5 2.5 7.5"

write_properties() {
    local world="$1" port="$2"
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
sync-chunk-writes=true
enable-status=false
spawn-protection=0
server-ip=127.0.0.1
server-port=${port}
PROPERTIES
}

crash_drive() {
    local point="$1" server_log="$2" client_log="$3" port="$4"
    wait_for "${server_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    start_client "${client_log}" "${port}"
    wait_for "${server_log}" "${name} joined the game" 600 || { echo "stop"; return 0; }
    wait_for "${client_log}" "TSTS harness installed" 60 || true
    echo "op ${name}"
    echo "gamerule doDaylightCycle false"
    echo "gamemode creative ${name}"
    echo "execute as ${name} run voidcraftdev space go"
    sleep 6
    local offset
    offset="$(wc -l < "${server_log}")"
    echo "execute as ${name} at @s run voidcraftdev ship spawn endeavour"
    wait_for "${server_log}" "Endeavour spawned as ship#[0-9]+" 600 "${offset}" || { echo "stop"; return 0; }
    sleep 15
    ask "${client_log}" find
    offset="$(wc -l < "${server_log}")"
    ask "${client_log}" spawnstrake
    wait_for "${server_log}" "Strake spawned as ship#[0-9]+" 600 "${offset}" || { echo "stop"; return 0; }
    sleep 20
    ask "${client_log}" find
    ask "${client_log}" local ${OPERATOR}
    sleep 2
    ask "${client_log}" console
    sleep 3
    local tries=0
    until tail -n 400 "${client_log}" | grep -qE "TSTS-PICK player=${name} row=[0-9]+"; do
        tries=$((tries + 1))
        [ "${tries}" -gt 40 ] && break
        ask "${client_log}" pickstrake
        sleep 3
    done
    ask "${client_log}" lock
    sleep 6
    # What a crash must not change: the world and the passenger as last saved, and A's inventory.
    echo "give ${name} minecraft:diamond 7"
    echo "give ${name} minecraft:compass 1"
    sleep 1
    echo "save-all flush"
    sleep 4
    echo "say TCR-INVENTORY-BEFORE"
    echo "data get entity ${name} Inventory"
    sleep 2
    ask "${client_log}" sample 300 none
    ask "${client_log}" go
    if wait_for "${server_log}" "TRANSPORTER_FAULT_POINT ${point}" 120; then
        local pid
        pid="$(server_pid)" && kill -KILL "${pid}" 2>/dev/null
        echo "KILLED ${point} $(date +%s)" >> "${summary}"
    else
        echo "NOT-REACHED ${point}" >> "${summary}"
    fi
    sleep 2
    echo "stop"
}

reboot_drive() {
    local server_log="$1" client_log="$2" port="$3"
    wait_for "${server_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    start_client "${client_log}" "${port}"
    wait_for "${server_log}" "${name} joined the game" 600 || { echo "stop"; return 0; }
    wait_for "${client_log}" "TSTS harness installed" 60 || true
    sleep 15
    echo "say TCR-INVENTORY-AFTER"
    echo "data get entity ${name} Inventory"
    echo "list"
    sleep 2
    ask "${client_log}" find
    ask "${client_log}" sample 20 "${name}"
    sleep 4
    stop_client
    sleep 2
    echo "stop"
}

for point in ${points}; do
    world="voidcraft-tcr-$(echo "${point}" | tr 'A-Z_' 'a-z-')"
    rm -rf "${run_dir:?}/${world}"
    port="$(python3 -I -c 'import socket
s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()')"
    write_properties "${world}" "${port}"
    crash_log="${report_dir}/${point}-crash-server.log"
    reboot_log="${report_dir}/${point}-reboot-server.log"
    crash_client="${report_dir}/${point}-crash-client.log"
    reboot_client="${report_dir}/${point}-reboot-client.log"
    : > "${crash_log}"; : > "${reboot_log}"; : > "${crash_client}"; : > "${reboot_client}"
    echo "==> ${point}: crash boot" >&2
    crash_drive "${point}" "${crash_log}" "${crash_client}" "${port}" \
        | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
            -Dvoidcraft.bridgeDiagnostics=true -Dvoidcraft.transporter.faultPause="${point}" 2>&1 \
        | tee -a "${crash_log}" > /dev/null
    stop_client
    pid="$(server_pid)" && kill -KILL "${pid}" 2>/dev/null
    sleep 3
    echo "==> ${point}: reboot" >&2
    reboot_drive "${reboot_log}" "${reboot_client}" "${port}" \
        | ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
            -Dvoidcraft.bridgeDiagnostics=true 2>&1 \
        | tee -a "${reboot_log}" > /dev/null
    stop_client
done

python3 -I scripts/transporter-crash-recovery-judge.py "${report_dir}" "${name}" ${points} | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
