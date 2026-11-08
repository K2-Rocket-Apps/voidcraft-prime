#!/usr/bin/env bash
#
# The Captain crew page and the invitation inbox, with two real clients on one dedicated server.
# A invites B from the Captain page. B is told, rejoins, accepts from the inbox, pairs, and asks to
# be recalled. A plate with one core has no bound installation, so that recall is refused as offline
# rather than unpaired. B rejoins and pairs again. A removes B from the page and the old recall is
# unpaired. A match then leaves A's ownership file unchanged.
#
# Judged by scripts/survival-crew-gui-judge.py. Exit 0 only when that judge exits 0.
# Run nothing else under Gradle meanwhile: the witness is compiled into the shared build outputs.
#
#   CREW_GUI_DISPLAY_A / CREW_GUI_DISPLAY_B   X displays (default :82 and :81)

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime/survival-crew-gui"
run_dir="run"
world="voidcraft-crew-gui-smoke"
display_a="${CREW_GUI_DISPLAY_A:-:82}"
display_b="${CREW_GUI_DISPLAY_B:-:81}"
witness_src="verification/survival-crew-gui/CrewGuiWitness.java.txt"
witness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/ownership/CrewGuiWitness.java"
client_bootstrap="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.java"
name_a="OwnA"
name_b="OwnB"

java_bin="${JAVA_HOME:+${JAVA_HOME}/bin/}java"
java_major="$("${java_bin}" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
[ "${java_major}" = "17" ] || { echo "FAIL: run under Java 17 (found: ${java_major:-no java})" >&2; exit 1; }
[ -e "${witness_dst}" ] && { echo "FAIL: ${witness_dst} already exists; a previous run was not cleaned up" >&2; exit 2; }

mkdir -p "${report_dir}" "${run_dir}" "${run_dir}/own-a" "${run_dir}/own-b"
rm -rf "${run_dir:?}/${world}"
printf 'eula=true\n' > "${run_dir}/eula.txt"
: > "${run_dir}/own-a/own-requests.txt"
: > "${run_dir}/own-b/own-requests.txt"
summary_file="${report_dir}/summary.txt"
server_log="${report_dir}/boot1.log"
restart_log="${report_dir}/boot2.log"
client_log_a="${report_dir}/client-a.log"
client_log_b="${report_dir}/client-b.log"
: > "${summary_file}"; : > "${server_log}"; : > "${restart_log}"; : > "${client_log_a}"; : > "${client_log_b}"
cp "${client_bootstrap}" "${report_dir}/VoidcraftClientBootstrap.java.before"

installed=0
restore() {
    set +e
    local who group xvfb
    for who in a b; do
        group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null
        [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null
        pgrep -f -- "--gameDir ${repository_root}/${run_dir}/own-${who}( |$)" | xargs -r kill -TERM 2>/dev/null || true
    done
    if [ "${installed}" = 1 ]; then
        rm -f "${witness_dst}"
        cp "${report_dir}/VoidcraftClientBootstrap.java.before" "${client_bootstrap}"
    fi
}
trap restore EXIT

mkdir -p "$(dirname "${witness_dst}")"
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
    needle,
    needle + "\n        dev.voidcraft.adapter.fabric.client.ownership.CrewGuiWitness.register();",
    1))
PY

export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}"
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
view-distance=6
simulation-distance=6
max-players=4
online-mode=false
enforce-secure-profile=false
sync-chunk-writes=false
enable-status=false
spawn-protection=0
server-ip=127.0.0.1
server-port=${port}
PROPERTIES

wait_for() {
    local file="$1" pattern="$2" timeout_seconds="$3" offset="${4:-0}" waited=0
    while [ "${waited}" -lt "${timeout_seconds}" ]; do
        if tail -n "+$((offset + 1))" "${file}" | grep -qE -- "${pattern}"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

client_log_of() { if [ "$1" = a ]; then echo "${client_log_a}"; else echo "${client_log_b}"; fi; }
display_of() { if [ "$1" = a ]; then echo "${display_a}"; else echo "${display_b}"; fi; }
name_of() { if [ "$1" = a ]; then echo "${name_a}"; else echo "${name_b}"; fi; }

start_client() {
    local who="$1" display log name
    display="$(display_of "${who}")"; log="$(client_log_of "${who}")"; name="$(name_of "${who}")"
    local offset client_offset
    offset="$(wc -l < "${server_log}")"
    Xvfb "${display}" -screen 0 1280x720x24 -nolisten tcp > "${report_dir}/xvfb-${who}.log" 2>&1 &
    local xvfb_pid=$!
    sleep 2
    client_offset="$(wc -l < "${log}")"
    DISPLAY="${display}" ALSOFT_DRIVERS=null setsid ./gradlew runClient --no-daemon --console=plain \
        -Dvoidcraft.space.motes=off \
        --args="--gameDir ${repository_root}/${run_dir}/own-${who} --width 1280 --height 720 --username ${name} --quickPlayMultiplayer 127.0.0.1:${port}" \
        >> "${log}" 2>&1 < /dev/null &
    local pid=$!
    sleep 1
    printf 'CLIENT_GROUP_%s=%s\nXVFB_PID_%s=%s\n' "${who}" "$(ps -o pgid= -p "${pid}" | tr -d ' ')" "${who}" "${xvfb_pid}" \
        >> "${summary_file}"
    wait_for "${server_log}" "${name} joined the game" 600 "${offset}" || return 1
    wait_for "${log}" "CREW harness installed" 120 "${client_offset}" || true
}

restart_client() {
    local who="$1" group xvfb
    group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
    [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null || true
    pgrep -f -- "--gameDir ${repository_root}/${run_dir}/own-${who}( |$)" | xargs -r kill -TERM 2>/dev/null || true
    [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null || true
    sleep 4
    : > "${run_dir}/own-${who}/own-requests.txt"
    start_client "${who}"
}

stop_clients() {
    local who group xvfb
    for who in a b; do
        group="$(grep -E "^CLIENT_GROUP_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        xvfb="$(grep -E "^XVFB_PID_${who}=" "${summary_file}" 2>/dev/null | tail -1 | cut -d= -f2-)"
        [ -n "${group}" ] && kill -TERM "-${group}" 2>/dev/null || true
        pgrep -f -- "--gameDir ${repository_root}/${run_dir}/own-${who}( |$)" | xargs -r kill -TERM 2>/dev/null || true
        [ -n "${xvfb}" ] && kill "${xvfb}" 2>/dev/null || true
    done
    sleep 4
}

sequence=0
ask() {
    local who="$1"; shift
    local log offset
    log="$(client_log_of "${who}")"
    offset="$(wc -l < "${log}")"
    sequence=$((sequence + 1))
    printf '%s %s\n' "${sequence}" "$*" >> "${run_dir}/own-${who}/own-requests.txt"
    wait_for "${log}" "CREW-REQUEST player=$(name_of "${who}") ${sequence} " 40 "${offset}" || true
}

mark() { echo "say $1"; sleep 1; }

hold_ship() {
    local log="$1" slug attempt
    for attempt in 1 2 3 4 5 6 7 8; do
        slug="$(grep -oE 'Shipified to [^!]+' "${log}" | tail -1 | sed 's/^Shipified to //')"
        if [ -n "${slug}" ]; then
            echo "vs set-static ${slug} true"
            return 0
        fi
        sleep 0.4
    done
}

drive() {
    wait_for "${server_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    start_client a || { echo "stop"; return 0; }
    start_client b || { echo "stop"; return 0; }
    echo "gamerule doDaylightCycle false"
    echo "gamemode creative ${name_a}"
    echo "gamemode creative ${name_b}"
    echo "tp ${name_b} 80 100 80"
    echo "forceload add -3 -3 3 3"
    echo "fill -2 100 -2 2 104 2 minecraft:stone"
    echo "setblock 0 101 0 minecraft:air"
    echo "setblock 0 102 0 minecraft:air"
    echo "setblock 0 103 0 minecraft:air"
    echo "clear ${name_a}"
    echo "give ${name_a} valkyrienskies:ship_assembler 1"
    echo "tp ${name_a} 0.5 102 0.5"
    sleep 4
    mark "MARKER-assembled"
    ask a slot 0
    ask a use 0 100 0
    hold_ship "${client_log_a}"
    echo "tp ${name_a} 0.5 102 8"
    sleep 2
    echo "voidcraftdev inspect ship 1"
    sleep 3
    local anchor ax=0 ay=0 az=0 wx=0.5 wy=102 wz=0.5
    anchor="$(python3 - "${server_log}" <<'PY'
import math, re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
matches = re.findall(
    r"frame: ShipFrame\[.*?modelAnchor=ModelPoint\[x=(-?[0-9.eE+]+), "
    r"y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]",
    log)
if not matches:
    print("NONE")
else:
    x, y, z = (float(v) for v in matches[-1])
    worlds = re.findall(
        r"worldAnchor=WorldPoint\[x=(-?[0-9.eE+]+), y=(-?[0-9.eE+]+), z=(-?[0-9.eE+]+)\]",
        log)
    wx, wy, wz = worlds[-1] if worlds else ("0.5", "102", "0.5")
    print(f"{math.floor(x)} {math.floor(y)} {math.floor(z)} {wx} {wy} {wz}")
PY
)"
    if [ "${anchor}" != "NONE" ]; then
        read -r ax ay az wx wy wz <<< "${anchor}"
        echo "forceload add $((ax - 8)) $((az - 8)) $((ax + 8)) $((az + 8))"
        sleep 2
        echo "setblock $((ax + 2)) ${ay} ${az} voidcraft:transporter_core"
        echo "setblock $((ax - 1)) ${ay} ${az} voidcraft:captain_console"
    fi
    echo "tp ${name_a} ${wx} ${wy} ${wz}"
    echo "tp ${name_b} ${wx} ${wy} ${wz}"
    sleep 2
    mark "MARKER-page"
    ask a use "$((ax - 1))" "${ay}" "${az}"
    sleep 2
    ask a crew
    sleep 1
    ask a invite "${name_b}" officer
    sleep 2
    ask a cancel "${name_b}"
    sleep 2
    ask a invite "${name_b}" officer
    sleep 3
    restart_client b || true
    echo "gamemode creative ${name_b}"
    echo "tp ${name_b} ${wx} ${wy} ${wz}"
    echo "clear ${name_b}"
    echo "give ${name_b} voidcraft:communicator 1"
    sleep 2
    ask b inbox
    sleep 2
    ask b accept
    sleep 2
    ask b close
    sleep 1
    ask a role "${name_b}" crew
    sleep 2
    ask b slot 0
    ask b use "$((ax + 2))" "${ay}" "${az}"
    sleep 2
    echo "execute as ${name_b} run transporter communicator recall"
    sleep 3
    restart_client b || true
    echo "gamemode creative ${name_b}"
    echo "tp ${name_b} ${wx} ${wy} ${wz}"
    echo "clear ${name_b}"
    echo "give ${name_b} voidcraft:communicator 1"
    sleep 2
    ask b slot 0
    ask b use "$((ax + 2))" "${ay}" "${az}"
    sleep 2
    mark "MARKER-removed"
    ask a remove "${name_b}"
    sleep 2
    echo "execute as ${name_b} run transporter communicator recall"
    sleep 2
    echo "stop"
}

run_server() {
    ./gradlew runServer --no-daemon --console=plain -Dvoidcraft.devCommands=true \
        -Dvoidcraft.bridgeDiagnostics=true 2>&1
}

echo "==> boot 1" >&2
set +e
drive | run_server | tee -a "${server_log}" > /dev/null
echo "BOOT1=${PIPESTATUS[1]}" >> "${summary_file}"
set -e
stop_clients

ship_a="$(grep -oE 'lifecycle ship [0-9]+ DISCOVERED' "${server_log}" | head -1 | awk '{print $3}' || true)"
echo "SHIP_A=${ship_a}" >> "${summary_file}"
ownership_dir="${run_dir}/${world}/voidcraft/ownership"
if [ -n "${ship_a}" ] && [ -f "${ownership_dir}/ship-${ship_a}.dat" ]; then
    cp "${ownership_dir}/ship-${ship_a}.dat" "${report_dir}/ship-a-before.dat"
fi

echo "==> boot 2" >&2
# A fresh client replays every request still in the file. Empty them so joining for the match does not
# invite or remove anyone, which would change the ownership file the match is supposed to leave alone.
: > "${run_dir}/own-a/own-requests.txt"
: > "${run_dir}/own-b/own-requests.txt"
server_log="${restart_log}"
drive_restart() {
    wait_for "${restart_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    start_client a || { echo "stop"; return 0; }
    start_client b || { echo "stop"; return 0; }
    echo "gamemode creative ${name_a}"
    echo "gamemode creative ${name_b}"
    sleep 2
    echo "execute as ${name_a} run shipcrew roster"
    sleep 2
    echo "vcmatch start 1 20"
    local offset
    offset="$(wc -l < "${restart_log}")"
    if wait_for "${restart_log}" 'IDLE -> STAGING' 600 "${offset}"; then
        echo "vcmatch abort"
        sleep 20
    fi
    echo "stop"
}
set +e
drive_restart | run_server | tee -a "${restart_log}" > /dev/null
echo "BOOT2=${PIPESTATUS[1]}" >> "${summary_file}"
set -e
stop_clients

if [ -n "${ship_a}" ] && [ -f "${report_dir}/ship-a-before.dat" ] && [ -f "${ownership_dir}/ship-${ship_a}.dat" ] \
        && cmp -s "${report_dir}/ship-a-before.dat" "${ownership_dir}/ship-${ship_a}.dat"; then
    echo "OWNERSHIP_UNCHANGED=yes" >> "${summary_file}"
else
    echo "OWNERSHIP_UNCHANGED=no" >> "${summary_file}"
fi

python3 -I scripts/survival-crew-gui-judge.py "${report_dir}" | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
