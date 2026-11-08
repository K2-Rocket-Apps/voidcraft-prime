#!/usr/bin/env bash
#
# ADR-0160's live check with TWO real development clients on one dedicated server.
# A assembles a ship. B is refused, is invited as officer, pairs, loses the role, and still owns a second ship.
# A restart keeps both files. A Fleet Battle then stages, and A's ownership file is unchanged.
#
# The judge is scripts/survival-ownership-security-judge.py. Exit 0 only when every assertion passes.
# Run nothing else under Gradle meanwhile: the witness is compiled into the shared build outputs.
#
#   OWN_DISPLAY_A / OWN_DISPLAY_B   X displays (default :84 and :83)

set -euo pipefail

repository_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "${repository_root}"

report_dir="build/reports/runtime/survival-ownership-security"
run_dir="run"
world="voidcraft-ownership-smoke"
display_a="${OWN_DISPLAY_A:-:84}"
display_b="${OWN_DISPLAY_B:-:83}"
witness_src="verification/survival-ownership/OwnershipSecurityWitness.java.txt"
witness_dst="modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/ownership/OwnershipSecurityWitness.java"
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
    needle + "\n        dev.voidcraft.adapter.fabric.client.ownership.OwnershipSecurityWitness.register();",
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
    wait_for "${log}" "OWN harness installed" 120 "${client_offset}" || true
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
    wait_for "${log}" "OWN-REQUEST player=$(name_of "${who}") ${sequence} " 30 "${offset}" || true
}

mark() { echo "say $1"; sleep 1; }

# A new hull falls under gravity until something holds it. Put it back on the plate and pin it.
hold_ship() {
    local log="$1" x="$2" y="$3" z="$4" slug attempt
    for attempt in 1 2 3 4 5 6 7 8; do
        slug="$(grep -oE 'Shipified to [^!]+' "${log}" | tail -1 | sed 's/^Shipified to //')"
        if [ -n "${slug}" ]; then
            # Leave the hull where it is. Teleporting it updates the frame and not the intersection index, so a
            # player at the new spot is within reach of the core and still not aboard.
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
    # A hollow 5x5x5, up in the air. The centre shaft is air so a player at the centre of mass is
    # inside the hull volume and not inside a block. A plate at the void falls out from under them.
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
    hold_ship "${client_log_a}" 0.5 102.5 0.5
    echo "tp ${name_a} 0.5 102 8"
    sleep 2
    echo "execute as ${name_a} run shipcrew roster"
    sleep 1
    # setblock at a world coordinate writes the ordinary world. The consoles have to be placed in the
    # shipyard, which is the frame's model anchor.
    echo "voidcraftdev inspect ship 1"
    sleep 3
    local anchor ax=0 ay=0 az=0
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
    local wx=0.5 wy=102 wz=0.5
    if [ "${anchor}" != "NONE" ]; then
        read -r ax ay az wx wy wz <<< "${anchor}"
        echo "forceload add $((ax - 8)) $((az - 8)) $((ax + 8)) $((az + 8))"
        sleep 2
        # The centre cell stays air: that is where the player stands. The core is two blocks over,
        # still inside a 4.5 m reach.
        echo "setblock $((ax + 2)) ${ay} ${az} voidcraft:transporter_core"
        echo "setblock $((ax + 1)) ${ay} ${az} voidcraft:helm_console"
        echo "setblock $((ax - 1)) ${ay} ${az} voidcraft:captain_console"
    fi
    # Clicks name the shipyard cell. Valkyrien Skies skips the use-item distance check, and the player stays
    # at the hull's world position so the pairing reach test sees them beside the core.
    # Feet inside the plate. Standing on its top face is outside the hull volume, so pairing says not aboard.
    echo "tp ${name_b} ${wx} ${wy} ${wz}"
    echo "clear ${name_b}"
    echo "give ${name_b} voidcraft:communicator 1"
    sleep 3
    mark "MARKER-stranger"
    echo "execute as ${name_b} run shipcrew roster"
    sleep 1
    echo "tp ${name_b} ${wx} ${wy} ${wz}"
    sleep 1
    ask b slot 0
    ask b use "$((ax + 2))" "${ay}" "${az}"
    sleep 2
    ask b use "$((ax + 1))" "${ay}" "${az}"
    sleep 2
    echo "tp ${name_b} ${ax}.5 $((ay + 1)) $((az + 2)).5"
    sleep 2
    ask b break "${ax}" "${ay}" "$((az + 1))"
    sleep 1
    echo "tp ${name_b} ${wx} ${wy} ${wz}"
    sleep 2
    mark "MARKER-invited"
    echo "execute as ${name_a} run shipcrew invite ${name_b} officer"
    sleep 2
    echo "execute as ${name_b} run shipcrew invites"
    sleep 2
    local invite
    invite="$(tail -n 80 "${server_log}" | grep -oE "command ${name_b} : [0-9]+" | tail -1 | grep -oE '[0-9]+$' || true)"
    echo "INVITE=${invite}" >> "${summary_file}"
    if [ -n "${invite}" ]; then
        echo "execute as ${name_b} run shipcrew accept ${invite}"
    fi
    sleep 2
    mark "MARKER-joined"
    echo "execute as ${name_b} run shipcrew roster"
    ask b use "$((ax - 1))" "${ay}" "${az}"
    sleep 2
    ask b use "$((ax + 1))" "${ay}" "${az}"
    sleep 2
    echo "tp ${name_b} ${wx} ${wy} ${wz}"
    sleep 1
    ask b use "$((ax + 2))" "${ay}" "${az}"
    sleep 2
    mark "MARKER-removed"
    echo "execute as ${name_a} run shipcrew remove ${name_b}"
    sleep 2
    ask b use "$((ax + 1))" "${ay}" "${az}"
    sleep 2
    echo "execute as ${name_b} run transporter communicator recall"
    sleep 2
    mark "MARKER-second"
    echo "fill 28 100 -2 32 100 2 minecraft:stone"
    echo "clear ${name_b}"
    echo "give ${name_b} valkyrienskies:ship_assembler 1"
    echo "tp ${name_b} 30.5 101 0.5"
    sleep 3
    echo "forceload add 27 -3 33 3"
    ask b slot 0
    ask b use 30 100 0
    hold_ship "${client_log_b}" 30.5 -59.5 0.5
    sleep 2
    echo "execute as ${name_b} run shipcrew roster"
    sleep 1
    echo "voidcraftdev inspect ship 2"
    sleep 3
    local second
    second="$(python3 - "${server_log}" <<'PY'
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
    print(f"{math.floor(x)} {math.floor(y)} {math.floor(z)}")
PY
)"
    if [ "${second}" != "NONE" ]; then
        local bx by bz
        read -r bx by bz <<< "${second}"
        echo "tp ${name_b} ${bx}.5 $((by + 1)) $((bz + 2)).5"
        sleep 2
        ask b break "${bx}" "${by}" "$((bz + 1))"
    fi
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

ship_a="$(grep -oE 'ship [0-9]+ owner' "${server_log}" | head -1 | awk '{print $2}' || true)"
echo "SHIP_A=${ship_a}" >> "${summary_file}"
ownership_dir="${run_dir}/${world}/voidcraft/ownership"
if [ -n "${ship_a}" ] && [ -f "${ownership_dir}/ship-${ship_a}.dat" ]; then
    cp "${ownership_dir}/ship-${ship_a}.dat" "${report_dir}/ship-a-before.dat"
fi

echo "==> boot 2" >&2
# The second boot reads the same world. Clients join again so the roster commands have players.
server_log="${restart_log}"
drive_restart() {
    wait_for "${restart_log}" 'For help, type' 600 || { echo "stop"; return 0; }
    start_client a || { echo "stop"; return 0; }
    start_client b || { echo "stop"; return 0; }
    echo "gamemode creative ${name_a}"
    echo "gamemode creative ${name_b}"
    echo "tp ${name_a} 0.5 120 0.5"
    echo "tp ${name_b} 30.5 120 0.5"
    sleep 3
    echo "execute as ${name_a} run shipcrew roster"
    echo "execute as ${name_b} run shipcrew roster"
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

python3 -I scripts/survival-ownership-security-judge.py "${report_dir}" | tee "${report_dir}/judge.txt"
exit "${PIPESTATUS[0]}"
